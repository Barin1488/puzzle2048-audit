package com.game.puzzle2048.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class CryptoManager(private val context: Context) {

    companion object {
        private const val AES_MODE = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12          // GCM стандарт (NIST SP 800-38D)
        private const val LEGACY_IV_SIZE = 16    // старый формат, для обратной совместимости
        private const val TAG_SIZE = 128
        private const val KEY_SIZE = 256
        private const val PBKDF2_ITERATIONS = 600_000
        private const val SALT_SIZE = 32
        private val COMBO: String get() {
            val b = byteArrayOf(0x38, 0x38, 0x38)
            return String(b, Charsets.US_ASCII)
        }
        private const val PREFS_NAME = "vault_prefs"
        private const val KEY_SALT = "vault_salt"
        private const val KEY_VERIFICATION = "vault_verify"

        private val VERIFICATION_TOKEN: ByteArray get() {
            val base = 'A'.code
            return byteArrayOf(
                (base + 21).toByte(), (base).toByte(), (base + 20).toByte(),
                (base + 11).toByte(), (base + 19).toByte(), 0x5F,
                (base + 14).toByte(), (base + 10).toByte()
            )
        }

        private fun verifyToken(data: ByteArray): Boolean {
            val expected = VERIFICATION_TOKEN
            if (data.size != expected.size) return false
            var result = 0
            for (i in data.indices) {
                result = result or (data[i].toInt() xor expected[i].toInt())
            }
            return result == 0
        }
    }

    private val encryptedPrefs by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun isVaultInitialized(): Boolean {
        return encryptedPrefs.contains(KEY_SALT) && encryptedPrefs.contains(KEY_VERIFICATION)
    }

    fun initializeVault(password: String): SecretKeySpec {
        val salt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
        val masterKey = deriveMasterKey(password, salt)

        val verificationData = VERIFICATION_TOKEN
        val encrypted = encryptData(verificationData, masterKey)

        encryptedPrefs.edit()
            .putString(KEY_SALT, salt.toHexString())
            .putString(KEY_VERIFICATION, encrypted.toHexString())
            .apply()

        return masterKey
    }

    fun verifyMasterPassword(password: String): Boolean {
        if (!isVaultInitialized()) return false

        val salt = encryptedPrefs.getString(KEY_SALT, null)?.hexToByteArray() ?: return false
        val verification = encryptedPrefs.getString(KEY_VERIFICATION, null)?.hexToByteArray() ?: return false

        val masterKey = deriveMasterKey(password, salt)

        return try {
            val decrypted = decryptData(verification, masterKey)
            val result = verifyToken(decrypted)
            Arrays.fill(decrypted, 0)
            result
        } catch (e: Exception) {
            false
        } finally {
            masterKey.encoded?.let { Arrays.fill(it, 0) }
        }
    }

    fun deriveMasterKey(password: String, salt: ByteArray): SecretKeySpec {
        val input = "${COMBO}$password"
        val spec = PBEKeySpec(input.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_SIZE)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val keyBytes = factory.generateSecret(spec).encoded
        spec.clearPassword()
        val key = SecretKeySpec(keyBytes, "AES")
        // Обнуляем промежуточный массив (SecretKeySpec хранит свою копию)
        Arrays.fill(keyBytes, 0.toByte())
        return key
    }

    fun getMasterKey(password: String): SecretKeySpec? {
        if (!isVaultInitialized()) return null

        val salt = encryptedPrefs.getString(KEY_SALT, null)?.hexToByteArray() ?: return null
        val verification = encryptedPrefs.getString(KEY_VERIFICATION, null)?.hexToByteArray() ?: return null

        val masterKey = deriveMasterKey(password, salt)

        return try {
            val decrypted = decryptData(verification, masterKey)
            val isValid = verifyToken(decrypted)
            Arrays.fill(decrypted, 0)
            if (isValid) masterKey else {
                masterKey.encoded?.let { Arrays.fill(it, 0) }
                null
            }
        } catch (e: Exception) {
            masterKey.encoded?.let { Arrays.fill(it, 0) }
            null
        }
    }

    fun getSalt(): ByteArray? {
        return encryptedPrefs.getString(KEY_SALT, null)?.hexToByteArray()
    }

    fun encryptPhoto(photoBytes: ByteArray, masterKey: SecretKeySpec): ByteArray {
        val iv = ByteArray(IV_SIZE).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.ENCRYPT_MODE, masterKey, GCMParameterSpec(TAG_SIZE, iv))

        val encrypted = cipher.doFinal(photoBytes)
        val originalLength = photoBytes.size

        Arrays.fill(photoBytes, 0)

        val result = ByteArrayOutputStream(iv.size + 4 + encrypted.size).apply {
            write(iv)
            write(ByteBuffer.allocate(4).putInt(originalLength).array())
            write(encrypted)
        }.toByteArray()

        return result
    }

    fun decryptPhoto(encryptedData: ByteArray, masterKey: SecretKeySpec): ByteArray {
        // Попробовать новый формат (12-byte IV), затем legacy (16-byte IV)
        return try {
            decryptPhotoWithIvSize(encryptedData, masterKey, IV_SIZE)
        } catch (_: Exception) {
            decryptPhotoWithIvSize(encryptedData, masterKey, LEGACY_IV_SIZE)
        }
    }

    private fun decryptPhotoWithIvSize(encryptedData: ByteArray, masterKey: SecretKeySpec, ivSize: Int): ByteArray {
        val iv = encryptedData.copyOfRange(0, ivSize)
        val originalLength = ByteBuffer.wrap(
            encryptedData.copyOfRange(ivSize, ivSize + 4)
        ).int
        val ciphertext = encryptedData.copyOfRange(ivSize + 4, encryptedData.size)

        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.DECRYPT_MODE, masterKey, GCMParameterSpec(TAG_SIZE, iv))

        val decrypted = cipher.doFinal(ciphertext)
        return decrypted.copyOfRange(0, originalLength)
    }

    fun encryptData(data: ByteArray, key: SecretKeySpec): ByteArray {
        val iv = ByteArray(IV_SIZE).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_SIZE, iv))
        val encrypted = cipher.doFinal(data)
        return iv + encrypted
    }

    fun decryptData(encryptedData: ByteArray, key: SecretKeySpec): ByteArray {
        // Попробовать новый формат (12-byte IV), затем legacy (16-byte IV)
        return try {
            decryptDataWithIvSize(encryptedData, key, IV_SIZE)
        } catch (_: Exception) {
            decryptDataWithIvSize(encryptedData, key, LEGACY_IV_SIZE)
        }
    }

    private fun decryptDataWithIvSize(encryptedData: ByteArray, key: SecretKeySpec, ivSize: Int): ByteArray {
        val iv = encryptedData.copyOfRange(0, ivSize)
        val ciphertext = encryptedData.copyOfRange(ivSize, encryptedData.size)
        val cipher = Cipher.getInstance(AES_MODE)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE, iv))
        return cipher.doFinal(ciphertext)
    }

    fun changePassword(oldPassword: String, newPassword: String): Pair<SecretKeySpec, SecretKeySpec>? {
        val oldKey = getMasterKey(oldPassword) ?: return null

        // Сохранить старые значения для возможного отката
        _backupSalt = encryptedPrefs.getString(KEY_SALT, null)
        _backupVerify = encryptedPrefs.getString(KEY_VERIFICATION, null)

        val newSalt = ByteArray(SALT_SIZE).also { SecureRandom().nextBytes(it) }
        val newKey = deriveMasterKey(newPassword, newSalt)

        val verificationData = VERIFICATION_TOKEN
        val encrypted = encryptData(verificationData, newKey)

        encryptedPrefs.edit()
            .putString(KEY_SALT, newSalt.toHexString())
            .putString(KEY_VERIFICATION, encrypted.toHexString())
            .apply()

        return oldKey to newKey
    }

    @Volatile private var _backupSalt: String? = null
    @Volatile private var _backupVerify: String? = null

    /** Откатить пароль после неудачной перешифровки */
    fun rollbackPassword(@Suppress("UNUSED_PARAMETER") oldPassword: String) {
        val salt = _backupSalt ?: return
        val verify = _backupVerify ?: return
        encryptedPrefs.edit()
            .putString(KEY_SALT, salt)
            .putString(KEY_VERIFICATION, verify)
            .apply()
        _backupSalt = null
        _backupVerify = null
    }

    fun clearVault() {
        encryptedPrefs.edit()
            .remove(KEY_SALT)
            .remove(KEY_VERIFICATION)
            .apply()
    }
}

private fun ByteArray.toHexString(): String =
    joinToString("") { "%02x".format(it) }

private fun String.hexToByteArray(): ByteArray =
    chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private class ByteArrayOutputStream(size: Int = 32) : java.io.ByteArrayOutputStream(size)
