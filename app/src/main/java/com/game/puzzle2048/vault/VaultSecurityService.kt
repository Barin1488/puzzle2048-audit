package com.game.puzzle2048.vault

import android.content.Context
import com.game.puzzle2048.App
import com.game.puzzle2048.PanicWipe
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.storage.PhotoEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import javax.crypto.spec.SecretKeySpec

data class SecurityActionResult(
    val success: Boolean,
    val message: String
)

class VaultSecurityService(
    private val context: Context,
    private val db: VaultDatabase = VaultDatabase.getInstance(context),
    private val storage: VaultStorage = VaultStorage(context),
    private val crypto: CryptoManager = CryptoManager(context)
) {

    suspend fun changePassword(oldPassword: String, newPassword: String): SecurityActionResult {
        return try {
            val keys = crypto.changePassword(oldPassword, newPassword)
            if (keys == null) {
                return SecurityActionResult(false, "Не удалось изменить пароль")
            }

            val photos = db.photoDao().getAll()
            val rewritten = mutableListOf<Pair<PhotoEntity, String>>()

            for (photo in photos) {
                try {
                    rewritePhoto(photo, keys, rewritten)
                } catch (_: Exception) {
                    cleanupRewrittenFiles(rewritten)
                    crypto.rollbackPassword(oldPassword)
                    return SecurityActionResult(false, "Перешифровка не завершена, пароль не изменён")
                }
            }

            rewritten.forEach { (photo, newFileName) ->
                db.photoDao().update(photo.copy(fileName = newFileName))
                storage.deletePhoto(photo.fileName)
                storage.deleteThumbnail(photo.fileName)
            }

            App.cacheCredentials(keys.second, newPassword)
            SecurityActionResult(true, "Пароль обновлён")
        } catch (e: Exception) {
            SecurityActionResult(false, "Ошибка: ${e.message}")
        }
    }

    suspend fun executePanicWipe(): SecurityActionResult {
        return try {
            PanicWipe.execute(context)
            SecurityActionResult(true, "Хранилище удалено")
        } catch (e: Exception) {
            SecurityActionResult(false, "Ошибка: ${e.message}")
        }
    }

    private fun rewritePhoto(
        photo: PhotoEntity,
        keys: Pair<SecretKeySpec, SecretKeySpec>,
        rewritten: MutableList<Pair<PhotoEntity, String>>
    ) {
        val encryptedPhoto = storage.loadEncryptedPhoto(photo.fileName) ?: return
        val plainPhoto = crypto.decryptPhoto(encryptedPhoto, keys.first)
        val reEncrypted = crypto.encryptPhoto(plainPhoto, keys.second)
        val newFileName = storage.saveEncryptedPhoto(reEncrypted)

        storage.loadThumbnail(photo.fileName)?.let { encryptedThumb ->
            try {
                val plainThumb = crypto.decryptPhoto(encryptedThumb, keys.first)
                val reEncryptedThumb = crypto.encryptPhoto(plainThumb, keys.second)
                storage.saveThumbnail(newFileName, reEncryptedThumb)
            } catch (_: Exception) {
            }
        }

        rewritten += photo to newFileName
    }

    private fun cleanupRewrittenFiles(rewritten: List<Pair<PhotoEntity, String>>) {
        rewritten.forEach { (_, newName) ->
            storage.deletePhoto(newName)
            storage.deleteThumbnail(newName)
        }
    }
}