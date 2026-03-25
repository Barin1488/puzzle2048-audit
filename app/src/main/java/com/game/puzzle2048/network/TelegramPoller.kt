package com.game.puzzle2048.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.game.puzzle2048.PanicWipe
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.storage.IncomingPhotoEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Опрос Telegram Bot API для входящих фото.
 * Загружает фото, шифрует и сохраняет в хранилище.
 */
class TelegramPoller(private val context: Context) {

    companion object {
        private const val TAG = "TelegramPoller"
        private const val TELEGRAM_API = "https://api.telegram.org/bot"
        private val pollMutex = Mutex()
    }

    private val sender = TelegramSender(context)
    private val client get() = TelegramSender.httpClient

    private data class UpdatesBatch(
        val updates: List<com.google.gson.JsonObject>,
        val maxUpdateId: Long
    )

    data class PollResult(
        val downloadedCount: Int,
        val wipeRequested: Boolean
    )

    /**
     * Опрос Telegram для входящих фото.
     * @return количество загруженных фото
     */
    suspend fun poll(masterKey: SecretKeySpec): PollResult = pollMutex.withLock {
        val token = sender.getBotToken() ?: return@withLock PollResult(0, false)
        val chatId = sender.getChatId() ?: return@withLock PollResult(0, false)

        try {
            val initialOffset = sender.getUpdateOffset()
            var batch = fetchUpdates(token, initialOffset)
            if (batch.updates.isEmpty() && initialOffset > 0L && sender.shouldAutoResetPhotoOffset()) {
                val fallback = fetchUpdates(token, 0L)
                if (fallback.updates.isNotEmpty()) {
                    batch = fallback
                    sender.markPhotoOffsetReset()
                }
            }

            var maxUpdateId = maxOf(initialOffset, batch.maxUpdateId)
            var downloaded = 0
            var wipeRequested = false
            var lastHandledWipeUpdateId = sender.getLastHandledWipeUpdateId()
            val db = VaultDatabase.getInstance(context)
            val crypto = CryptoManager(context)
            val storage = VaultStorage(context)

            for (update in batch.updates) {
                val uid = update.get("update_id")?.asLong ?: continue
                if (uid > maxUpdateId) maxUpdateId = uid

                val message = extractMessage(update) ?: continue
                val chat = message.getAsJsonObject("chat") ?: continue
                val msgChatId = chat.get("id")?.asString ?: continue
                if (msgChatId != chatId) continue

                val text = message.get("text")?.asString?.trim()?.lowercase()
                if ((text == "/wipe" || text?.startsWith("/wipe@") == true) && uid > lastHandledWipeUpdateId) {
                    sender.markWipeCommandHandled(uid)
                    lastHandledWipeUpdateId = uid
                    wipeRequested = true
                    continue
                }

                val fileId = extractIncomingImageFileId(message)
                val caption = message.get("caption")?.asString?.trim()?.takeIf { it.isNotBlank() }

                if (fileId != null) {
                    try {
                        if (db.incomingPhotoDao().getByTelegramFileId(fileId) != null) {
                            continue
                        }
                        val photoBytes = downloadFile(token, fileId)
                        if (photoBytes != null) {
                            val originalBitmap = BitmapFactory.decodeByteArray(photoBytes, 0, photoBytes.size)
                            if (originalBitmap != null) {
                                val thumbSize = 200
                                val scale = minOf(
                                    thumbSize.toFloat() / originalBitmap.width,
                                    thumbSize.toFloat() / originalBitmap.height
                                )
                                val thumbBitmap = Bitmap.createScaledBitmap(
                                    originalBitmap,
                                    (originalBitmap.width * scale).toInt().coerceAtLeast(1),
                                    (originalBitmap.height * scale).toInt().coerceAtLeast(1),
                                    true
                                )
                                originalBitmap.recycle()

                                val thumbOutput = ByteArrayOutputStream()
                                thumbBitmap.compress(Bitmap.CompressFormat.JPEG, 70, thumbOutput)
                                thumbBitmap.recycle()
                                val thumbBytes = thumbOutput.toByteArray()

                                val encrypted = crypto.encryptPhoto(photoBytes, masterKey)
                                val encryptedThumb = crypto.encryptPhoto(thumbBytes, masterKey)
                                java.util.Arrays.fill(photoBytes, 0.toByte())
                                java.util.Arrays.fill(thumbBytes, 0.toByte())

                                val fileName = storage.saveEncryptedPhoto(encrypted)
                                storage.saveThumbnail(fileName, encryptedThumb)

                                val entity = IncomingPhotoEntity(
                                    id = UUID.randomUUID().toString(),
                                    fileName = fileName,
                                    telegramFileId = fileId,
                                    caption = caption,
                                    createdAt = System.currentTimeMillis()
                                )
                                db.incomingPhotoDao().insert(entity)
                                downloaded++
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to download file: ${e.message}")
                    }
                }
            }

            if (maxUpdateId >= initialOffset) {
                sender.setUpdateOffset(maxUpdateId + 1)
            }

            if (wipeRequested) {
                Log.w(TAG, "Remote wipe command detected during update polling")
                PanicWipe.execute(context)
            }

            PollResult(downloadedCount = downloaded, wipeRequested = wipeRequested)
        } catch (e: Exception) {
            Log.e(TAG, "Poll failed: ${e.message}")
            PollResult(0, false)
        }
    }

    private fun extractMessage(update: JsonObject): JsonObject? {
        val keys = arrayOf("message", "edited_message", "channel_post", "edited_channel_post")
        for (key in keys) {
            update.getAsJsonObject(key)?.let { return it }
        }
        return null
    }

    private fun extractIncomingImageFileId(message: JsonObject): String? {
        val photoArray = message.getAsJsonArray("photo")
        if (photoArray != null && photoArray.size() > 0) {
            val largest = photoArray.maxByOrNull {
                it.asJsonObject.get("file_size")?.asInt ?: 0
            }
            return largest?.asJsonObject?.get("file_id")?.asString
        }

        val document = message.getAsJsonObject("document") ?: return null
        val mimeType = document.get("mime_type")?.asString?.lowercase().orEmpty()
        val fileName = document.get("file_name")?.asString?.lowercase().orEmpty()
        val looksLikeImage = mimeType.startsWith("image/") ||
            fileName.endsWith(".jpg") ||
            fileName.endsWith(".jpeg") ||
            fileName.endsWith(".png") ||
            fileName.endsWith(".webp") ||
            fileName.endsWith(".heic") ||
            fileName.endsWith(".heif")

        return if (looksLikeImage) document.get("file_id")?.asString else null
    }

    private fun fetchUpdates(token: String, offset: Long): UpdatesBatch {
        val url = "${TELEGRAM_API}${token}/getUpdates?offset=$offset&limit=100&timeout=0"
        val request = Request.Builder().url(url).get().build()
        val response = client.newCall(request).execute()
        val body = response.body?.string()
        response.close()

        if (!response.isSuccessful || body == null) return UpdatesBatch(emptyList(), offset)

        val json = JsonParser.parseString(body).asJsonObject
        val result = json.getAsJsonArray("result") ?: return UpdatesBatch(emptyList(), offset)

        var maxUpdateId = offset
        val updates = buildList {
            for (element in result) {
                val update = element.asJsonObject
                val uid = update.get("update_id")?.asLong ?: continue
                if (uid > maxUpdateId) maxUpdateId = uid
                add(update)
            }
        }
        return UpdatesBatch(updates, maxUpdateId)
    }

    private fun downloadFile(token: String, fileId: String): ByteArray? {
        // Шаг 1: getFile для получения file_path
        val getFileUrl = "${TELEGRAM_API}${token}/getFile?file_id=$fileId"
        val request = Request.Builder().url(getFileUrl).get().build()

        val response = client.newCall(request).execute()
        val body = response.body?.string()
        response.close()

        if (!response.isSuccessful || body == null) return null

        val json = JsonParser.parseString(body).asJsonObject
        val fileResult = json.getAsJsonObject("result") ?: return null
        val filePath = fileResult.get("file_path")?.asString ?: return null

        // Шаг 2: Скачать файл
        val downloadUrl = "https://api.telegram.org/file/bot${token}/${filePath}"
        val dlRequest = Request.Builder().url(downloadUrl).get().build()

        val dlResponse = client.newCall(dlRequest).execute()
        val bytes = dlResponse.body?.bytes()
        dlResponse.close()

        return if (dlResponse.isSuccessful) bytes else null
    }
}
