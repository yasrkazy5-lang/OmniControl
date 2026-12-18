package com.omnicontrol.mcp

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Persists an MCP bearer secret encrypted with a non-exportable Android Keystore AES key. */
class McpCredentialStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("mcp_credentials", Context.MODE_PRIVATE)

    @Synchronized
    fun getOrCreateToken(): String {
        val encrypted = prefs.getString(ENCRYPTED_TOKEN, null)
        if (encrypted != null) {
            runCatching { decrypt(encrypted) }.getOrNull()?.let { return it }
        }
        val token = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        prefs.edit().putString(ENCRYPTED_TOKEN, encrypt(token)).apply()
        return token
    }

    @Synchronized
    fun getOrCreatePublicLinkKey(): String {
        val encrypted = prefs.getString(ENCRYPTED_PUBLIC_LINK_KEY, null)
        if (encrypted != null) {
            runCatching { decrypt(encrypted) }.getOrNull()?.let { return it }
        }
        val key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        prefs.edit().putString(ENCRYPTED_PUBLIC_LINK_KEY, encrypt(key)).commit()
        return key
    }

    /** Replaces the per-device public URL secret. The relay must reconnect to activate it. */
    @Synchronized
    fun rotatePublicLinkKey(): String {
        val key = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        check(prefs.edit().putString(ENCRYPTED_PUBLIC_LINK_KEY, encrypt(key)).commit()) {
            "Could not persist the new MCP link key"
        }
        return key
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + encrypted
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        val iv = combined.copyOfRange(0, 12)
        val encrypted = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val KEY_ALIAS = "omnicontrol_mcp_aes_v1"
        private const val ENCRYPTED_TOKEN = "encrypted_bearer_token"
        private const val ENCRYPTED_PUBLIC_LINK_KEY = "encrypted_public_link_key"
    }
}
