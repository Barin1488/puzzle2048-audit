package com.game.puzzle2048.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.crypto.DemoLimiter
import com.game.puzzle2048.storage.PhotoEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import com.game.puzzle2048.vault.VaultSettingsRepository
import com.shared.vault.network.ImgbbUploader
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.delay

class PhotoDeliveryService(
    private val context: Context,
    private val masterKey: SecretKeySpec?
) {
    companion object {
        private const val TAG = "PhotoDeliveryService"
        private const val MAX_RETRIES = 5
        private val BACKOFF_DELAYS = longArrayOf(30_000, 60_000, 120_000, 240_000, 480_000)
    }

    private val db = VaultDatabase.getInstance(context)
    private val storage = VaultStorage(context)
    private val crypto = CryptoManager(context)
    private val telegram = TelegramSender(context)
    private val settingsRepository = VaultSettingsRepository(context)

    suspend fun syncPendingDeliveries() {
        val pending = db.photoDao().getPendingPhotos()
        for (photo in pending) {
            if (photo.retryCount >= MAX_RETRIES) {
                db.photoDao().updateStatus(photo.id, "failed")
                continue
            }
            sendPhotoToTelegram(photo.id, photo.fileName)
        }

        applyDeletePolicy()
    }

    private fun getDeliveryMode(): String {
        return settingsRepository.getDeliverySettings().mode
    }

    private suspend fun sendPhotoToTelegram(photoId: String, fileName: String) {
        val key = masterKey ?: return

        if (!DemoLimiter.canSend(context)) {
            db.photoDao().updateStatus(photoId, "failed")
            return
        }

        var attempt = 0
        while (attempt <= MAX_RETRIES) {
            try {
                db.photoDao().updateStatus(photoId, "sending")

                val encryptedData = storage.loadEncryptedPhoto(fileName)
                if (encryptedData == null) {
                    db.photoDao().updateStatus(photoId, "failed")
                    return
                }

                var decryptedBytes = crypto.decryptPhoto(encryptedData, key)

                val sendQuality = getSendQuality()
                if (sendQuality < 95) {
                    decryptedBytes = compressJpeg(decryptedBytes, sendQuality)
                }

                val photo = db.photoDao().getById(photoId)
                val caption = buildCaption(photo)

                val mode = getDeliveryMode()
                val success = when (mode) {
                    "imgbb_link" -> sendViaImgBB(decryptedBytes, caption, photoId)
                    else -> telegram.sendPhoto(decryptedBytes, caption)
                }

                java.util.Arrays.fill(decryptedBytes, 0.toByte())
                @Suppress("UNUSED_VALUE")
                decryptedBytes = ByteArray(0)
                System.gc()

                if (success) {
                    db.photoDao().updateStatus(photoId, "delivered")
                    DemoLimiter.recordSend(context)
                    applyImmediateDeletePolicy(photoId, fileName)
                    Log.d(TAG, "Photo $photoId delivered (mode=$mode)")
                    vibrateDelivery()
                    return
                } else {
                    db.photoDao().incrementRetry(photoId, "pending")
                    Log.w(TAG, "Photo $photoId send failed, attempt ${attempt + 1}/$MAX_RETRIES")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error sending photo $photoId: ${e.message}")
                db.photoDao().incrementRetry(photoId, "pending")
            }

            attempt++
            if (attempt >= MAX_RETRIES) {
                db.photoDao().updateStatus(photoId, "failed")
                return
            }

            val delayMs = BACKOFF_DELAYS.getOrElse(attempt) { BACKOFF_DELAYS.last() }
            delay(delayMs)
        }
    }

    private suspend fun sendViaImgBB(photoBytes: ByteArray, caption: String, photoId: String): Boolean {
        val imageUrl = uploadToImgBB(photoBytes)
        if (imageUrl == null) {
            Log.e(TAG, "ImgBB upload failed for $photoId")
            return false
        }

        val message = buildString {
            append("\uD83D\uDCF7 <a href=\"$imageUrl\">Фото</a>\n")
            if (caption.isNotBlank()) {
                append("\n$caption")
            }
        }

        return telegram.sendTextMessage(message)
    }

    private fun uploadToImgBB(photoBytes: ByteArray): String? {
        val apiKey = settingsRepository.getImgBbApiKey()
        if (apiKey.isBlank()) {
            Log.e(TAG, "ImgBB API key not configured")
            return null
        }

        return ImgbbUploader.upload(
            httpClient = TelegramSender.httpClient,
            apiKey = apiKey,
            photoBytes = photoBytes
        )
    }

    private fun compressJpeg(jpegBytes: ByteArray, quality: Int): ByteArray {
        return try {
            val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return jpegBytes
            val output = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)
            bitmap.recycle()
            val result = output.toByteArray()
            java.util.Arrays.fill(jpegBytes, 0.toByte())
            result
        } catch (_: Exception) {
            jpegBytes
        }
    }

    private fun getSendQuality(): Int {
        return settingsRepository.getDeliverySettings().sendQuality
    }

    private fun vibrateDelivery() {
        try {
            if (!settingsRepository.getDeliverySettings().vibrateOnDelivery) return

            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vibratorManager.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }

            val pattern = longArrayOf(0, 50, 100, 50)
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (_: Exception) {
        }
    }

    private fun buildCaption(photo: PhotoEntity?): String {
        if (photo == null) return ""

        val parts = mutableListOf<String>()

        if (photo.latitude != null && photo.longitude != null) {
            val lat = String.format(Locale.US, "%.4f", photo.latitude)
            val lon = String.format(Locale.US, "%.4f", photo.longitude)
            parts.add("\uD83D\uDCCD $lat, $lon")
        }

        if (!photo.address.isNullOrBlank()) {
            parts.add("\uD83C\uDFE0 ${photo.address}")
        }

        val dateStr = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
            .format(Date(photo.createdAt))
        parts.add("\uD83D\uDD52 $dateStr")

        if (!photo.description.isNullOrBlank()) {
            parts.add("\uD83D\uDCDD ${photo.description}")
        }

        if (!photo.userText.isNullOrBlank()) {
            parts.add("\u270F\uFE0F ${photo.userText}")
        }

        parts.add("\uD83C\uDD94 ${photo.id.take(8)}")
        return parts.joinToString("\n")
    }

    private suspend fun applyDeletePolicy() {
        when (settingsRepository.getDeliverySettings().deletePolicy) {
            "after_delivery" -> {
                val delivered = db.photoDao().getByStatus("delivered")
                for (photo in delivered) {
                    deleteDeliveredPhoto(photo)
                }
            }
            "keep_7_days" -> deleteOlderThan(7)
            "keep_30_days" -> deleteOlderThan(30)
        }
    }

    private suspend fun applyImmediateDeletePolicy(photoId: String, fileName: String) {
        if (settingsRepository.getDeliverySettings().deletePolicy != "after_delivery") return
        deleteDeliveredPhoto(photoId, fileName)
    }

    private suspend fun deleteDeliveredPhoto(photo: PhotoEntity) {
        deleteDeliveredPhoto(photo.id, photo.fileName)
    }

    private suspend fun deleteDeliveredPhoto(photoId: String, fileName: String) {
        storage.deletePhoto(fileName)
        storage.deleteThumbnail(fileName)
        db.photoNoteDao().deleteByPhotoId(photoId)
        db.photoDao().delete(photoId)
    }

    private suspend fun deleteOlderThan(days: Int) {
        val cutoff = System.currentTimeMillis() - days * 24 * 60 * 60 * 1000L
        val delivered = db.photoDao().getByStatus("delivered")
        for (photo in delivered) {
            if (photo.createdAt < cutoff) {
                deleteDeliveredPhoto(photo)
            }
        }
    }

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}