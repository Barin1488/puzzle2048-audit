package com.shared.vault.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

object SecurePrefsFactory {
    fun create(
        context: Context,
        securePrefsName: String,
        legacyPrefsName: String,
        migrationFlag: String,
        keysToMigrate: List<String>
    ): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        val secure = EncryptedSharedPreferences.create(
            context,
            securePrefsName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        if (!secure.getBoolean(migrationFlag, false)) {
            val legacy = context.getSharedPreferences(legacyPrefsName, Context.MODE_PRIVATE)
            val secureEditor = secure.edit()
            val legacyEditor = legacy.edit()

            keysToMigrate.forEach { key ->
                legacy.all[key]?.let { value ->
                    when (value) {
                        is String -> secureEditor.putString(key, value)
                        is Boolean -> secureEditor.putBoolean(key, value)
                        is Int -> secureEditor.putInt(key, value)
                        is Long -> secureEditor.putLong(key, value)
                        is Float -> secureEditor.putFloat(key, value)
                    }
                    legacyEditor.remove(key)
                }
            }

            secureEditor.putBoolean(migrationFlag, true).apply()
            legacyEditor.apply()
        }

        return secure
    }
}