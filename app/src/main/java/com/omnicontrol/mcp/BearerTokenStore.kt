package com.omnicontrol.mcp

import android.annotation.SuppressLint
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local, Keystore-encrypted copy of the optional bearer token. The relay keeps
 * only the SHA-256 hash, so the phone must retain the value to let the owner
 * copy it again without re-issuing. The token is never logged or shown in full.
 * Metadata (preview and expiry) is not secret.
 */
@SuppressLint("ApplySharedPref")
class BearerTokenStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("bearer_token", Context.MODE_PRIVATE)

    @Synchronized
    fun save(token: String, createdAt: Long, expiresAt: Long, preview: String) {
        prefs.edit()
            .putString(ENCRYPTED_TOKEN, encrypt(token))
            .putLong(KEY_CREATED_AT, createdAt)
            .putLong(KEY_EXPIRES_AT, expiresAt)
            .putString(KEY_PREVIEW, preview)
            .commit()
    }

    @Synchronized
    fun getToken(): String? {
        val encrypted = prefs.getString(ENCRYPTED_TOKEN, null) ?: return null
        return runCatching { decrypt(encrypted) }.getOrNull()
    }

    fun hasToken(): Boolean = prefs.contains(ENCRYPTED_TOKEN)

    fun preview(): String = prefs.getString(KEY_PREVIEW, "").orEmpty()

    fun createdAt(): Long = prefs.getLong(KEY_CREATED_AT, 0L)

    fun expiresAt(): Long = prefs.getLong(KEY_EXPIRES_AT, 0L)

    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        BearerTokenRules.isExpired(expiresAt(), now)

    @Synchronized
    fun clear() {
        prefs.edit().clear().commit()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= 12) error("invalid stored token")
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
        private const val KEY_ALIAS = "omnicontrol_bearer_aes_v1"
        private const val ENCRYPTED_TOKEN = "encrypted_bearer_token"
        private const val KEY_CREATED_AT = "created_at"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_PREVIEW = "preview"
    }
}
