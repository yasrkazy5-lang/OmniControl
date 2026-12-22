package com.omnicontrol.security

import android.annotation.SuppressLint
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID

/**
 * Stable per-installation identity. The identifier and the signing key are
 * created once and persisted, so reopening the app or rebooting the phone does
 * not regenerate either value. The private signing key never leaves Android
 * Keystore.
 */
@SuppressLint("ApplySharedPref") // written synchronously so the ID survives an immediate crash
class DeviceIdentity(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("device_identity", Context.MODE_PRIVATE)

    val deviceId: String
        get() {
            val existing = prefs.getString(KEY_DEVICE_ID, null)
            if (existing != null) return existing
            val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val created = "OC-" + bytes.joinToString("") { "%02X".format(it) }
            // commit() makes the identity durable before it is shown or sent,
            // so a crash right after first launch cannot create a second ID.
            prefs.edit().putString(KEY_DEVICE_ID, created).commit()
            return prefs.getString(KEY_DEVICE_ID, null) ?: created
        }

    fun ensureSigningKey(): Boolean = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) return true

        val generator = KeyPairGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_EC,
            ANDROID_KEY_STORE
        )
        generator.initialize(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setUserAuthenticationRequired(false)
                .build()
        )
        generator.generateKeyPair()
        true
    }.getOrDefault(false)

    fun publicKeyFingerprint(): String? = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val certificate = keyStore.getCertificate(KEY_ALIAS) ?: return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(certificate.publicKey.encoded)
        digest.take(12).joinToString("") { "%02X".format(it) }
    }.getOrNull()

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "omnicontrol_device_signing_v1"
        private const val KEY_DEVICE_ID = "device_id"
        private val UUID_PLACEHOLDER = UUID.randomUUID()
    }
}
