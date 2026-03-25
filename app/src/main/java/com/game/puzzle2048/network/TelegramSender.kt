package com.game.puzzle2048.network

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.CertificatePinner
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay

/**
 * Отправка фото напрямую в Telegram через Bot API.
 * Не требует промежуточного сервера.
 *
 * Обрабатывает rate limit (429) с Retry-After.
 */
class TelegramSender(private val context: Context) {

    companion object {
        private const val TAG = "TelegramSender"
        private const val TELEGRAM_API = "https://api.telegram.org/bot"
        private const val PREFS_NAME = "vault_settings"
        private const val KEY_BOT_TOKEN = "telegram_token"
        private const val KEY_CHAT_ID = "chat_id"
        private const val KEY_UPDATE_OFFSET = "telegram_update_offset"
        private const val KEY_PHOTO_UPDATE_OFFSET = "telegram_photo_update_offset"
        private const val KEY_WIPE_UPDATE_OFFSET = "telegram_wipe_update_offset"
        private const val KEY_LAST_POLL_RESET_AT = "telegram_last_poll_reset_at"
        private const val KEY_LAST_HANDLED_WIPE_UPDATE_ID = "telegram_last_handled_wipe_update_id"
        private const val MAX_RATE_LIMIT_WAIT = 60_000L
        private const val OFFSET_RESET_COOLDOWN_MS = 60_000L

        val httpClient: OkHttpClient by lazy {
            val pinner = CertificatePinner.Builder()
                // Current api.telegram.org leaf certificate
                .add("api.telegram.org", "sha256/AgyCmTysFOI6aQCSyQJ+QIXpnGn0v7n+D+mv6jWAtQc=")
                // Go Daddy Secure Certificate Authority - G2 intermediate
                .add("api.telegram.org", "sha256/8Rw90Ej3Ttt8RRkrg+WYDS9n7IS03bk5bjP/UXPtaY8=")
                // Go Daddy Root Certificate Authority - G2
                .add("api.telegram.org", "sha256/Ko8tivDrEjiY90yGasP6ZpBU4jwXvHqVvQI0GS3GNdA=")
                // ISRG Root X1 (Let's Encrypt)
                .add("api.telegram.org", "sha256/C5+lpZ7tcVwmwQIMcRtPbsQtWLABXhQzejna0wHFr8M=")
                // ISRG Root X2
                .add("api.telegram.org", "sha256/diGVwiVYbubAI3RW4hB9xU8e/CH2GnkuvVFZE8zmgzI=")
                // DigiCert Global Root G2
                .add("api.telegram.org", "sha256/i7WTqTvh0OioIruIfFR4kMPnBqrS2rdiVPl/s2uC/CY=")
                .build()
            OkHttpClient.Builder()
                .certificatePinner(pinner)
                .connectTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .connectionPool(okhttp3.ConnectionPool(5, 5, TimeUnit.MINUTES))
                .build()
        }
    }

    private val client get() = httpClient

    /** Получить сохранённый bot token */
    fun getBotToken(): String? {
        return getPrefs().getString(KEY_BOT_TOKEN, null)?.takeIf { it.isNotBlank() }
    }

    /** Получить сохранённый chat ID */
    fun getChatId(): String? {
        return getPrefs().getString(KEY_CHAT_ID, null)?.takeIf { it.isNotBlank() }
    }

    /** Сохранить настройки Telegram */
    fun saveSettings(botToken: String, chatId: String) {
        getPrefs().edit()
            .putString(KEY_BOT_TOKEN, botToken.trim())
            .putString(KEY_CHAT_ID, chatId.trim())
            .apply()
    }

    /** Очистить настройки Telegram */
    fun clearSettings() {
        getPrefs().edit()
            .remove(KEY_BOT_TOKEN)
            .remove(KEY_CHAT_ID)
            .remove(KEY_UPDATE_OFFSET)
            .remove(KEY_PHOTO_UPDATE_OFFSET)
            .remove(KEY_WIPE_UPDATE_OFFSET)
            .remove(KEY_LAST_POLL_RESET_AT)
            .remove(KEY_LAST_HANDLED_WIPE_UPDATE_ID)
            .apply()
    }

    /** Проверить, настроен ли Telegram */
    fun isConfigured(): Boolean {
        return getBotToken() != null && getChatId() != null
    }

    fun getUpdateOffset(): Long {
        val prefs = getPrefs()
        return maxOf(
            prefs.getLong(KEY_UPDATE_OFFSET, 0L),
            prefs.getLong(KEY_PHOTO_UPDATE_OFFSET, 0L),
            prefs.getLong(KEY_WIPE_UPDATE_OFFSET, 0L),
            prefs.getLong("telegram_update_offset", 0L)
        )
    }

    fun setUpdateOffset(offset: Long) {
        getPrefs().edit()
            .putLong(KEY_UPDATE_OFFSET, offset)
            .putLong(KEY_PHOTO_UPDATE_OFFSET, offset)
            .putLong(KEY_WIPE_UPDATE_OFFSET, offset)
            .apply()
    }

    /** Получить текущий offset для polling входящих фото */
    fun getPhotoUpdateOffset(): Long {
        return getUpdateOffset()
    }

    /** Обновить offset после обработки входящих фото */
    fun setPhotoUpdateOffset(offset: Long) {
        setUpdateOffset(offset)
    }

    fun shouldAutoResetPhotoOffset(now: Long = System.currentTimeMillis()): Boolean {
        val prefs = getPrefs()
        val lastReset = prefs.getLong(KEY_LAST_POLL_RESET_AT, 0L)
        return now - lastReset > OFFSET_RESET_COOLDOWN_MS
    }

    fun markPhotoOffsetReset(now: Long = System.currentTimeMillis()) {
        getPrefs().edit().putLong(KEY_LAST_POLL_RESET_AT, now).apply()
    }

    /** Получить offset для remote wipe polling */
    fun getWipeUpdateOffset(): Long {
        return getUpdateOffset()
    }

    fun setWipeUpdateOffset(offset: Long) {
        setUpdateOffset(offset)
    }

    fun getLastHandledWipeUpdateId(): Long {
        val prefs = getPrefs()
        val legacyWipeOffset = prefs.getLong(KEY_WIPE_UPDATE_OFFSET, 0L)
        return maxOf(
            prefs.getLong(KEY_LAST_HANDLED_WIPE_UPDATE_ID, 0L),
            (legacyWipeOffset - 1L).coerceAtLeast(0L)
        )
    }

    fun markWipeCommandHandled(updateId: Long) {
        getPrefs().edit().putLong(KEY_LAST_HANDLED_WIPE_UPDATE_ID, updateId).apply()
    }

    /**
     * Отправить фото в Telegram как document (без сжатия).
     * Обрабатывает rate limit (429) с автоматическим retry.
     * @param photoBytes — расшифрованные байты JPEG
     * @param caption — подпись к фото (геометка, время и т.д.)
     * @return true если успешно
     */
    suspend fun sendPhoto(photoBytes: ByteArray, caption: String? = null): Boolean {
        val token = getBotToken() ?: return false
        val chatId = getChatId() ?: return false

        val url = "${TELEGRAM_API}${token}/sendDocument"

        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart(
                "document",
                "photo_${System.currentTimeMillis()}.jpg",
                photoBytes.toRequestBody("image/jpeg".toMediaType())
            )

        if (!caption.isNullOrBlank()) {
            bodyBuilder.addFormDataPart("caption", caption.take(1024))
        }

        val request = Request.Builder()
            .url(url)
            .post(bodyBuilder.build())
            .build()

        return executeWithRateLimit(request)
    }

    /**
     * Отправить сжатое фото (Telegram покажет как изображение, а не файл).
     */
    suspend fun sendCompressedPhoto(photoBytes: ByteArray, caption: String? = null): Boolean {
        val token = getBotToken() ?: return false
        val chatId = getChatId() ?: return false

        val url = "${TELEGRAM_API}${token}/sendPhoto"

        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("chat_id", chatId)
            .addFormDataPart(
                "photo",
                "photo_${System.currentTimeMillis()}.jpg",
                photoBytes.toRequestBody("image/jpeg".toMediaType())
            )

        if (!caption.isNullOrBlank()) {
            bodyBuilder.addFormDataPart("caption", caption.take(1024))
        }

        val request = Request.Builder()
            .url(url)
            .post(bodyBuilder.build())
            .build()

        return executeWithRateLimit(request)
    }

    /**
     * Выполнить запрос с обработкой rate limit (429).
     * При получении 429 ждёт Retry-After секунд и повторяет.
     */
    private suspend fun executeWithRateLimit(request: Request, retries: Int = 2): Boolean {
        return try {
            val response = client.newCall(request).execute()
            val code = response.code

            if (code == 429 && retries > 0) {
                // Rate limit — ждём и повторяем
                val retryAfter = response.header("Retry-After")?.toLongOrNull() ?: 5L
                val waitMs = (retryAfter * 1000).coerceAtMost(MAX_RATE_LIMIT_WAIT)
                response.close()
                Log.w(TAG, "Rate limited, waiting ${waitMs}ms")
                delay(waitMs)
                return executeWithRateLimit(request, retries - 1)
            }

            val success = response.isSuccessful
            if (!success) {
                val body = response.body?.string()
                Log.e(TAG, "Telegram error $code: $body")
            }
            response.close()
            success
        } catch (e: IOException) {
            Log.e(TAG, "Network error: ${e.message}")
            false
        }
    }

    /**
     * Тест подключения: отправить getMe запрос.
     * @return имя бота или null
     */
    fun testConnection(botToken: String): String? {
        val url = "${TELEGRAM_API}${botToken}/getMe"
        val request = Request.Builder().url(url).get().build()

        return try {
            val response = client.newCall(request).execute()
            val body = response.body?.string()
            response.close()

            if (response.isSuccessful && body != null) {
                val json = JsonParser.parseString(body).asJsonObject
                val result = json.getAsJsonObject("result")
                result?.get("first_name")?.asString ?: "OK"
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Test connection failed: ${e.message}")
            null
        }
    }

    /**
     * Тест: отправить текстовое сообщение.
     */
    fun sendTestMessage(botToken: String, chatId: String): Boolean {
        val url = "${TELEGRAM_API}${botToken}/sendMessage"

        val body = FormBody.Builder()
            .add("chat_id", chatId)
            .add("text", "✅ Vault подключён!\n\nФото будут приходить сюда.")
            .build()

        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()

        return try {
            val response = client.newCall(request).execute()
            val success = response.isSuccessful
            response.close()
            success
        } catch (e: Exception) {
            Log.e(TAG, "Test message failed: ${e.message}")
            false
        }
    }

    /**
     * Отправить текстовое сообщение в Telegram (для ссылок ImgBB).
     */
    suspend fun sendTextMessage(text: String): Boolean {
        val token = getBotToken() ?: return false
        val chatId = getChatId() ?: return false

        val url = "${TELEGRAM_API}${token}/sendMessage"

        val body = FormBody.Builder()
            .add("chat_id", chatId)
            .add("text", text)
            .add("parse_mode", "HTML")
            .add("disable_web_page_preview", "false")
            .build()

        val request = Request.Builder()
            .url(url)
            .post(body)
            .build()

        return executeWithRateLimit(request)
    }

    private fun getPrefs() = getSecurePrefs()

    /**
     * EncryptedSharedPreferences для токена, chat_id.
     * При первом вызове мигрирует данные из обычных SharedPreferences.
     */
    private fun getSecurePrefs(): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        val secure = EncryptedSharedPreferences.create(
            context,
            "vault_secure_creds",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )

        // Одноразовая миграция из обычных SharedPreferences
        if (!secure.getBoolean("_migrated", false)) {
            val old = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val editor = secure.edit()
            old.getString(KEY_BOT_TOKEN, null)?.let { editor.putString(KEY_BOT_TOKEN, it) }
            old.getString(KEY_CHAT_ID, null)?.let { editor.putString(KEY_CHAT_ID, it) }
            val legacyOffset = old.getLong(KEY_UPDATE_OFFSET, 0L)
            val legacyPhotoOffset = old.getLong(KEY_PHOTO_UPDATE_OFFSET, 0L)
            val legacyWipeOffset = old.getLong(KEY_WIPE_UPDATE_OFFSET, 0L)
            val offset = maxOf(legacyOffset, legacyPhotoOffset, legacyWipeOffset)
            if (offset > 0L) {
                editor.putLong(KEY_UPDATE_OFFSET, offset)
                editor.putLong(KEY_PHOTO_UPDATE_OFFSET, offset)
                editor.putLong(KEY_WIPE_UPDATE_OFFSET, offset)
            }
            if (legacyWipeOffset > 0L) {
                editor.putLong(KEY_LAST_HANDLED_WIPE_UPDATE_ID, (legacyWipeOffset - 1L).coerceAtLeast(0L))
            }
            editor.putBoolean("_migrated", true)
            editor.apply()
            // Удалить из обычных prefs
            old.edit()
                .remove(KEY_BOT_TOKEN)
                .remove(KEY_CHAT_ID)
                .remove(KEY_UPDATE_OFFSET)
                .remove(KEY_PHOTO_UPDATE_OFFSET)
                .remove(KEY_WIPE_UPDATE_OFFSET)
                .remove(KEY_LAST_HANDLED_WIPE_UPDATE_ID)
                .apply()
        }

        return secure
    }

    // === Remote Wipe ===

    /**
     * Проверить наличие команды /wipe в Telegram чате.
     * Использует getUpdates API для получения последних сообщений.
     * Хранит offset чтобы не обрабатывать старые сообщения повторно.
     *
     * @return true если команда /wipe обнаружена
     */
    fun checkForWipeCommand(): Boolean {
        val token = getBotToken() ?: return false
        val chatId = getChatId() ?: return false

        val offset = getWipeUpdateOffset()
        val url = "${TELEGRAM_API}${token}/getUpdates?offset=$offset&limit=100&timeout=0"

        val request = Request.Builder().url(url).get().build()

        return try {
            val response = client.newCall(request).execute()
            val body = response.body?.string()
            response.close()

            if (!response.isSuccessful || body == null) return false

            var wipeFound = false
            var maxUpdateId = offset

            val json = JsonParser.parseString(body).asJsonObject
            val result = json.getAsJsonArray("result") ?: return false

            for (element in result) {
                val update = element.asJsonObject
                val uid = update.get("update_id")?.asLong ?: continue
                if (uid > maxUpdateId) maxUpdateId = uid

                val message = update.getAsJsonObject("message") ?: continue
                val chat = message.getAsJsonObject("chat") ?: continue
                val msgChatId = chat.get("id")?.asString ?: continue
                val text = message.get("text")?.asString?.trim()?.lowercase() ?: continue

                if (msgChatId == chatId) {
                    if (text == "/wipe" || text.startsWith("/wipe@")) {
                        wipeFound = true
                        Log.w(TAG, "Remote wipe command detected! update_id=$uid from chat=$msgChatId")
                    }
                }
            }

            // Обновить offset чтобы не обрабатывать эти сообщения повторно
            if (maxUpdateId >= offset) {
                setWipeUpdateOffset(maxUpdateId + 1)
            }

            wipeFound
        } catch (e: Exception) {
            Log.e(TAG, "Check for wipe failed: ${e.message}")
            false
        }
    }

}
