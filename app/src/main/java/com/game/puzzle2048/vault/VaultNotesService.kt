package com.game.puzzle2048.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.storage.PhotoNoteEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import java.util.Arrays
import javax.crypto.spec.SecretKeySpec

data class VaultNotesSnapshot(
    val notes: List<PhotoNoteEntity>,
    val photoFileNames: Map<String, String>
)

class VaultNotesService(
    context: Context,
    private val masterKey: SecretKeySpec?
) {
    private val db = VaultDatabase.getInstance(context)
    private val storage = VaultStorage(context)
    private val crypto = CryptoManager(context)

    suspend fun loadNotes(): VaultNotesSnapshot {
        val notes = db.photoNoteDao().getAll()
        val photos = db.photoDao().getAll()
        return VaultNotesSnapshot(
            notes = notes,
            photoFileNames = photos.associate { it.id to it.fileName }
        )
    }

    suspend fun updateNote(note: PhotoNoteEntity, description: String?) {
        db.photoNoteDao().update(note.copy(description = description))
    }

    suspend fun deleteNote(note: PhotoNoteEntity) {
        db.photoNoteDao().delete(note.id)
    }

    suspend fun loadThumbnailBitmap(photoId: String, fileNameMap: Map<String, String>): Bitmap? {
        val key = masterKey ?: return null
        val fileName = fileNameMap[photoId] ?: return null
        val encrypted = storage.loadThumbnail(fileName) ?: return null
        val decrypted = crypto.decryptPhoto(encrypted, key)
        return try {
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            BitmapFactory.decodeByteArray(decrypted, 0, decrypted.size, options)
        } finally {
            Arrays.fill(decrypted, 0.toByte())
        }
    }
}