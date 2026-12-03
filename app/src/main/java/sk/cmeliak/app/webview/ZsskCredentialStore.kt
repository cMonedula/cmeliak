package sk.cmeliak.app.webview

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ZsskAccountStatus(
    val isConfigured: Boolean = false,
    val autoLogin: Boolean = true
)

data class ZsskCredentials(
    val email: String = "",
    val password: String = "",
    val autoLogin: Boolean = true
) {
    val isConfigured: Boolean
        get() = email.isNotBlank() && password.isNotBlank()

    override fun toString(): String =
        "ZsskCredentials(email=<redacted>, password=<redacted>, autoLogin=$autoLogin)"
}

/**
 * Hardware-backed Android Keystore (AES-256-GCM) credential storage for local ZSSK WebView autofill.
 * Credentials never leave the device and are encrypted at rest inside app-private SharedPreferences.
 */
class ZsskCredentialStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadStatus(): ZsskAccountStatus {
        val hasEmail = !prefs.getString(KEY_EMAIL, null).isNullOrBlank()
        val hasPass = !prefs.getString(KEY_PASS, null).isNullOrBlank()
        val autoLogin = prefs.getBoolean(KEY_AUTO_LOGIN, true)
        return ZsskAccountStatus(isConfigured = hasEmail && hasPass, autoLogin = autoLogin)
    }

    fun load(): ZsskCredentials {
        val emailEnc = prefs.getString(KEY_EMAIL, null)
        val passEnc = prefs.getString(KEY_PASS, null)
        val autoLogin = prefs.getBoolean(KEY_AUTO_LOGIN, true)
        return ZsskCredentials(
            email = emailEnc?.let { decrypt(it) }.orEmpty(),
            password = passEnc?.let { decrypt(it) }.orEmpty(),
            autoLogin = autoLogin
        )
    }

    fun save(credentials: ZsskCredentials) {
        prefs.edit()
            .putString(KEY_EMAIL, if (credentials.email.isNotBlank()) encrypt(credentials.email.trim()) else null)
            .putString(KEY_PASS, if (credentials.password.isNotBlank()) encrypt(credentials.password) else null)
            .putBoolean(KEY_AUTO_LOGIN, credentials.autoLogin)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun encrypt(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 2) return ""
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen !in 12..16 || combined.size < 1 + ivLen + 16) return ""
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "cmeliak_zssk_cred_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "cmeliak_zssk_creds_enc"
        private const val KEY_EMAIL = "email_gcm"
        private const val KEY_PASS = "pass_gcm"
        private const val KEY_AUTO_LOGIN = "auto_login"
    }
}
