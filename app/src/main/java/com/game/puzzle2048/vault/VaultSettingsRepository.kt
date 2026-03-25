package com.game.puzzle2048.vault

import android.content.Context
import android.content.SharedPreferences
import com.shared.vault.security.SecurePrefsFactory

data class ComboRule(
    val tile: Int,
    val count: Int
)

data class DeliverySettings(
    val mode: String,
    val deletePolicy: String,
    val sendQuality: Int,
    val vibrateOnDelivery: Boolean,
    val imgbbApiKey: String
)

class VaultSettingsRepository(private val context: Context) {

    companion object {
        const val PREFS_NAME = "vault_settings"

        private const val SECURE_PREFS_NAME = "vault_secure_creds"
        private const val SECURE_MIGRATION_FLAG = "_vault_settings_secure_migrated"
        private const val KEY_DEFAULT_TEXT = "default_text"
        private const val KEY_COMBO_TILE = "combo_tile"
        private const val KEY_COMBO_COUNT = "combo_count"
        private const val KEY_IMGBB_API_KEY = "imgbb_api_key"
        private const val KEY_DELIVERY_MODE = "delivery_mode"
        private const val KEY_DELETE_POLICY = "delete_policy"
        private const val KEY_SEND_QUALITY = "send_quality"
        private const val KEY_DELIVERY_VIBRATE = "delivery_vibrate"
    }

    private val prefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val securePrefs: SharedPreferences by lazy {
        SecurePrefsFactory.create(
            context = context,
            securePrefsName = SECURE_PREFS_NAME,
            legacyPrefsName = PREFS_NAME,
            migrationFlag = SECURE_MIGRATION_FLAG,
            keysToMigrate = listOf(KEY_IMGBB_API_KEY)
        )
    }

    fun migrateLegacyPreferenceTypes() {
        val updates = linkedMapOf<String, String>()
        migrateIntToString("auto_lock_minutes")?.let { updates["auto_lock_minutes"] = it }
        migrateIntToString("self_destruct_days")?.let { updates["self_destruct_days"] = it }

        if (updates.isNotEmpty()) {
            prefs.edit().apply {
                for ((key, value) in updates) {
                    putString(key, value)
                }
            }.apply()
        }
    }

    fun getDefaultText(): String = prefs.getString(KEY_DEFAULT_TEXT, "").orEmpty()

    fun setDefaultText(value: String) {
        prefs.edit().putString(KEY_DEFAULT_TEXT, value.trim()).apply()
    }

    fun getComboRule(): ComboRule {
        return ComboRule(
            tile = prefs.getInt(KEY_COMBO_TILE, 8),
            count = prefs.getInt(KEY_COMBO_COUNT, 3)
        )
    }

    fun setComboRule(tile: Int, count: Int) {
        prefs.edit()
            .putInt(KEY_COMBO_TILE, tile)
            .putInt(KEY_COMBO_COUNT, count)
            .apply()
    }

    fun getImgBbApiKey(): String = securePrefs.getString(KEY_IMGBB_API_KEY, "").orEmpty()

    fun setImgBbApiKey(value: String) {
        securePrefs.edit().putString(KEY_IMGBB_API_KEY, value.trim()).apply()
    }

    fun hasImgBbApiKey(): Boolean = getImgBbApiKey().isNotBlank()

    fun getDeliverySettings(): DeliverySettings {
        return DeliverySettings(
            mode = prefs.getString(KEY_DELIVERY_MODE, "telegram_direct") ?: "telegram_direct",
            deletePolicy = prefs.getString(KEY_DELETE_POLICY, "keep_always") ?: "keep_always",
            sendQuality = prefs.getInt(KEY_SEND_QUALITY, 95).coerceIn(30, 95),
            vibrateOnDelivery = prefs.getBoolean(KEY_DELIVERY_VIBRATE, true),
            imgbbApiKey = getImgBbApiKey()
        )
    }

    private fun migrateIntToString(key: String): String? {
        return try {
            prefs.getString(key, null)
            null
        } catch (_: ClassCastException) {
            prefs.getInt(key, 0).toString()
        }
    }
}