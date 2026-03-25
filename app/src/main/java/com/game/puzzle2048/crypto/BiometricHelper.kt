package com.game.puzzle2048.crypto

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Хранение пароля хранилища под защитой биометрии.
 * AES-256/GCM ключ в Android Keystore с setUserAuthenticationRequired(true).
 *
 * Поток:
 * 1. После ручного ввода пароля — getEncryptCipher() → CryptoObject →
 *    BiometricPrompt → encryptAndSavePassword(cipher, password).
 * 2. При биометрическом входе — getDecryptCipher() → CryptoObject →
 *    BiometricPrompt → decryptPassword(cipher).
 */
class BiometricHelper(private val context: Context) {

    companion object {
        private const val KEYSTORE_ALIAS = "vault_biometric_key"
        private const val PREFS = "vault_biometric"
        private const val KEY_ENC_PW = "encrypted_password"
        private const val KEY_IV = "iv"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH = 128
    }

    /** Генерировать (или получить) биометрический ключ */
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        ks.getKey(KEYSTORE_ALIAS, null)?.let { return it as SecretKey }

        val specBuilder = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            specBuilder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        } else {
            @Suppress("DEPRECATION")
            specBuilder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            specBuilder.setUnlockedDeviceRequired(true)
        }

        val spec = specBuilder.build()

        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    /** Получить Cipher для шифрования (передать в BiometricPrompt.CryptoObject) */
    fun getEncryptCipher(): Cipher? {
        return try {
            val key = getOrCreateKey()
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, key)
            }
        } catch (e: Exception) {
            // Ключ мог быть инвалидирован — пересоздать
            try {
                clearSavedPassword()
                val key = getOrCreateKey()
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, key)
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Зашифровать и сохранить пароль через аутентифицированный cipher из CryptoObject */
    fun encryptAndSavePassword(cipher: Cipher, password: String) {
        val encrypted = cipher.doFinal(password.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENC_PW, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    /** Получить Cipher для расшифровки (передать в BiometricPrompt.CryptoObject) */
    fun getDecryptCipher(): Cipher? {
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val ivStr = prefs.getString(KEY_IV, null) ?: return null
            val iv = Base64.decode(ivStr, Base64.NO_WRAP)

            val key = getOrCreateKey()
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH, iv))
            }
        } catch (e: Exception) {
            clearSavedPassword()
            null
        }
    }

    /** Расшифровать пароль после успешной биометрии */
    fun decryptPassword(cipher: Cipher): String? {
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val encStr = prefs.getString(KEY_ENC_PW, null) ?: return null
            val encrypted = Base64.decode(encStr, Base64.NO_WRAP)
            String(cipher.doFinal(encrypted), Charsets.UTF_8)
        } catch (e: Exception) {
            clearSavedPassword()
            null
        }
    }

    /** Есть ли сохранённый пароль? */
    fun hasEncryptedPassword(): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ENC_PW, null) != null
    }

    /** Очистить (при смене пароля, сбросе, panic wipe) */
    fun clearSavedPassword() {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        try {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            ks.deleteEntry(KEYSTORE_ALIAS)
        } catch (_: Exception) {}
    }

    /** Включена ли биометрика в настройках */
    fun isBiometricEnabled(): Boolean {
        return context.getSharedPreferences("vault_settings", Context.MODE_PRIVATE)
            .getBoolean("biometric_enabled", false)
    }
}
