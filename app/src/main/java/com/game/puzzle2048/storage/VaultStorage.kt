package com.game.puzzle2048.storage

import android.content.Context
import java.io.File

/**
 * Файловое хранилище для зашифрованных фотографий.
 *
 * Директория: /data/data/com.game.puzzle2048/files/vault/
 * Имена файлов: cache_<timestamp>.bin — маскировка под кэш.
 * .nomedia — исключение из медиа-индексации.
 */
class VaultStorage(private val context: Context) {

    private val vaultDir: File by lazy {
        File(context.filesDir, "vault").also { dir ->
            dir.mkdirs()
            // .nomedia исключает из галереи и медиа-сканера
            File(dir, ".nomedia").apply {
                if (!exists()) createNewFile()
            }
        }
    }

    /** Сохранить зашифрованное фото. Возвращает имя файла */
    fun saveEncryptedPhoto(encryptedData: ByteArray): String {
        val timestamp = System.currentTimeMillis()
        val uid = java.util.UUID.randomUUID().toString().take(8)
        val fileName = "cache_${timestamp}_${uid}.bin"
        val file = File(vaultDir, fileName)
        file.writeBytes(encryptedData)
        return fileName
    }

    /** Загрузить зашифрованное фото */
    fun loadEncryptedPhoto(fileName: String): ByteArray? {
        val file = File(vaultDir, fileName)
        return if (file.exists()) file.readBytes() else null
    }

    /** Удалить файл */
    fun deletePhoto(fileName: String): Boolean {
        val file = File(vaultDir, fileName)
        return secureDelete(file)
    }

    /** Список всех зашифрованных файлов */
    fun listFiles(): List<String> {
        return vaultDir.listFiles()
            ?.filter { it.name.endsWith(".bin") || it.name.endsWith(".dat") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.name }
            ?: emptyList()
    }

    /** Размер хранилища в байтах */
    fun getStorageSize(): Long {
        return vaultDir.listFiles()
            ?.filter { it.name != ".nomedia" }
            ?.sumOf { it.length() }
            ?: 0L
    }

    /** Полная очистка хранилища */
    fun clearAll() {
        vaultDir.listFiles()?.forEach { file ->
            if (file.name != ".nomedia") {
                // Перезапись нулями перед удалением
                val size = file.length().toInt()
                if (size > 0) {
                    file.writeBytes(ByteArray(size))
                }
                file.delete()
            }
        }
    }

    /** Существует ли файл */
    fun exists(fileName: String): Boolean {
        return File(vaultDir, fileName).exists()
    }

    // === Миниатюры (Encrypted Thumbnails) ===

    /** Получить имя файла миниатюры из имени фото */
    fun getThumbFileName(photoFileName: String): String {
        return "thumb_$photoFileName"
    }

    /** Сохранить зашифрованную миниатюру */
    fun saveThumbnail(photoFileName: String, encryptedThumb: ByteArray) {
        val thumbName = getThumbFileName(photoFileName)
        val file = File(vaultDir, thumbName)
        file.writeBytes(encryptedThumb)
    }

    /** Загрузить зашифрованную миниатюру */
    fun loadThumbnail(photoFileName: String): ByteArray? {
        val thumbName = getThumbFileName(photoFileName)
        val file = File(vaultDir, thumbName)
        return if (file.exists()) file.readBytes() else null
    }

    /** Удалить миниатюру */
    fun deleteThumbnail(photoFileName: String) {
        val thumbName = getThumbFileName(photoFileName)
        val file = File(vaultDir, thumbName)
        secureDelete(file)
    }

    /** Перезапись нулями перед удалением: затрудняет forensic-восстановление */
    private fun secureDelete(file: File): Boolean {
        if (!file.exists()) return false
        try {
            val size = file.length().toInt()
            if (size > 0) {
                file.writeBytes(ByteArray(size))
            }
        } catch (_: Exception) {}
        return file.delete()
    }
}
