package sk.cmeliak.app.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) helper for encrypting local ticket vault JSON files.
 * Transparently handles migration from legacy unencrypted JSON files on existing installations.
 */
object LocalVaultCipher {

    const val ENC_PREFIX = "CMELIAK_ENC_V1:"

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "cmeliak_vault_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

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

    fun encryptText(plainText: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    /**
     * Returns Pair(plainText, needsMigration).
     * Encrypted blobs return (decrypted, false). Legacy plaintext JSON returns (raw, true).
     */
    fun decryptTextOrLegacy(raw: String): Pair<String, Boolean> {
        val trimmed = raw.trimStart()
        if (!trimmed.startsWith(ENC_PREFIX)) {
            return raw to true
        }
        val payloadB64 = trimmed.removePrefix(ENC_PREFIX)
        val combined = Base64.decode(payloadB64, Base64.NO_WRAP)
        if (combined.size < 2) {
            throw IllegalArgumentException("Corrupted encrypted vault payload")
        }
        val ivLen = combined[0].toInt() and 0xFF
        if (ivLen !in 12..16 || combined.size < 1 + ivLen + 16) {
            throw IllegalArgumentException("Invalid GCM IV or tag length")
        }
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        val plain = String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        return plain to false
    }
}
