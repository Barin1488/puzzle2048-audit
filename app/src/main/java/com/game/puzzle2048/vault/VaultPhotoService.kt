package com.game.puzzle2048.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.storage.PhotoEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import java.util.Arrays
import javax.crypto.spec.SecretKeySpec

class VaultPhotoService(
    context: Context,
    private val masterKey: SecretKeySpec?,
    private val syncController: VaultSyncController
) {
    private val db = VaultDatabase.getInstance(context)
    private val storage = VaultStorage(context)
    private val crypto = CryptoManager(context)

    suspend fun loadPhotos(): List<PhotoEntity> {
        return db.photoDao().getAll()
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

    suspend fun deletePhotos(photoIds: Collection<String>) {
        for (photoId in photoIds) {
            val photo = db.photoDao().getById(photoId) ?: continue
            deletePhoto(photo)
        }
    }

    suspend fun retryPhotos(photoIds: Collection<String>) {
        for (photoId in photoIds) {
            db.photoDao().updateStatus(photoId, "pending")
        }
        syncController.syncPendingPhotos()
    }

    suspend fun updatePhotoNote(photo: PhotoEntity, description: String?) {
        db.photoDao().update(photo.copy(description = description))
    }

    suspend fun deletePhoto(photo: PhotoEntity) {
        storage.deletePhoto(photo.fileName)
        storage.deleteThumbnail(photo.fileName)
        db.photoDao().delete(photo.id)
    }
}