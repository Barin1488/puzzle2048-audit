package com.game.puzzle2048.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.network.TelegramPoller
import com.game.puzzle2048.storage.IncomingPhotoEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import java.util.Arrays
import javax.crypto.spec.SecretKeySpec

class VaultInboxService(
    context: Context,
    private val masterKey: SecretKeySpec?
) {
    private val db = VaultDatabase.getInstance(context)
    private val storage = VaultStorage(context)
    private val crypto = CryptoManager(context)
    private val telegramPoller = TelegramPoller(context)

    suspend fun pollUpdates(): TelegramPoller.PollResult? {
        val key = masterKey ?: return null
        return telegramPoller.poll(key)
    }

    suspend fun loadPhotos(): List<IncomingPhotoEntity> {
        return db.incomingPhotoDao().getAll()
    }

    suspend fun loadDecryptedPhotoBytes(fileName: String): ByteArray? {
        val key = masterKey ?: return null
        val encrypted = storage.loadEncryptedPhoto(fileName) ?: return null
        return crypto.decryptPhoto(encrypted, key)
    }

    suspend fun loadThumbnailBitmap(fileName: String): Bitmap? {
        val key = masterKey ?: return null
        val encrypted = storage.loadThumbnail(fileName) ?: return null
        val decrypted = crypto.decryptPhoto(encrypted, key)
        return try {
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            BitmapFactory.decodeByteArray(decrypted, 0, decrypted.size, opts)
        } finally {
            Arrays.fill(decrypted, 0.toByte())
        }
    }

    suspend fun deletePhoto(photo: IncomingPhotoEntity) {
        storage.deletePhoto(photo.fileName)
        storage.deleteThumbnail(photo.fileName)
        db.incomingPhotoDao().delete(photo.id)
    }
}