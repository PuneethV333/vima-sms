package com.vimasms.sender.data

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
 * Local settings for the sender phone.
 *
 * The device API key is encrypted with an AES/GCM key that never leaves the
 * Android Keystore. Everything else (server URL, chosen SIM, pause flag, cache)
 * is non-secret and kept in regular SharedPreferences.
 */
class SecurePrefs(context: Context) {
    private val app = context.applicationContext
    private val secure = app.getSharedPreferences("vima_secure", Context.MODE_PRIVATE)
    private val plain = app.getSharedPreferences("vima_prefs", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = plain.getString(KEY_SERVER_URL, null)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_SERVER_URL
        set(value) = plain.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply()

    var deviceKey: String?
        get() = secure.getString(KEY_DEVICE_KEY_ENC, null)?.let { decrypt(it) }
        set(value) {
            val editor = secure.edit()
            if (value.isNullOrBlank()) {
                editor.remove(KEY_DEVICE_KEY_ENC)
            } else {
                editor.putString(KEY_DEVICE_KEY_ENC, encrypt(value))
            }
            editor.apply()
        }

    val hasDeviceKey: Boolean
        get() = !secure.getString(KEY_DEVICE_KEY_ENC, null).isNullOrBlank()

    val isConfigured: Boolean
        get() = serverUrl.startsWith("https://") && hasDeviceKey

    var simSubscriptionId: Int
        get() = plain.getInt(KEY_SIM_ID, -1)
        set(value) = plain.edit().putInt(KEY_SIM_ID, value).apply()

    var simLabel: String
        get() = plain.getString(KEY_SIM_LABEL, "Default SIM") ?: "Default SIM"
        set(value) = plain.edit().putString(KEY_SIM_LABEL, value).apply()

    var paused: Boolean
        get() = plain.getBoolean(KEY_PAUSED, false)
        set(value) = plain.edit().putBoolean(KEY_PAUSED, value).apply()

    var lastAutoDate: String?
        get() = plain.getString(KEY_LAST_AUTO_DATE, null)
        set(value) = plain.edit().putString(KEY_LAST_AUTO_DATE, value).apply()

    var cachedTodayJson: String?
        get() = plain.getString(KEY_CACHED_TODAY, null)
        set(value) = plain.edit().putString(KEY_CACHED_TODAY, value).apply()

    var cachedTodayDate: String?
        get() = plain.getString(KEY_CACHED_DATE, null)
        set(value) = plain.edit().putString(KEY_CACHED_DATE, value).apply()

    var fcmToken: String?
        get() = plain.getString(KEY_FCM_TOKEN, null)
        set(value) = plain.edit().putString(KEY_FCM_TOKEN, value).apply()

    /** Store an FCM token encrypted too; it is not an API key but is device-linked. */
    fun rememberToken(token: String) {
        fcmToken = token
    }

    fun clearConnection() {
        serverUrl = ""
        deviceKey = null
        cachedTodayJson = null
        cachedTodayDate = null
        lastAutoDate = null
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + ciphertext.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String? {
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            val ivSize = combined[0].toInt()
            val iv = combined.copyOfRange(1, 1 + ivSize)
            val ciphertext = combined.copyOfRange(1 + ivSize, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val DEFAULT_SERVER_URL = "https://vima-sms.onrender.com"
        private const val ALIAS = "vima_device_key_master"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_DEVICE_KEY_ENC = "device_key_enc"
        private const val KEY_SIM_ID = "sim_subscription_id"
        private const val KEY_SIM_LABEL = "sim_label"
        private const val KEY_PAUSED = "paused"
        private const val KEY_LAST_AUTO_DATE = "last_auto_date"
        private const val KEY_CACHED_TODAY = "cached_today_json"
        private const val KEY_CACHED_DATE = "cached_today_date"
        private const val KEY_FCM_TOKEN = "fcm_token"
    }
}
