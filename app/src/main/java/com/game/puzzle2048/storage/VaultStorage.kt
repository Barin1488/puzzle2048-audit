package com.game.puzzle2048.storage

import android.content.Context
import java.io.File

class VaultStorage(private val context: Context) {

    private val vaultDir: File by lazy {
        File(context.filesDir, "vault").also { dir ->
            dir.mkdirs()
            File(dir, ".nomedia").apply {
                if (!exists()) createNewFile()
            }
        }
    }

    fun saveEncryptedPhoto(encryptedData: ByteArray): String {
        val timestamp = System.currentTimeMillis()
        val uid = java.util.UUID.randomUUID().toString().take(8)
        val fileName = "cache_${timestamp}_${uid}.bin"
        val file = File(vaultDir, fileName)
        file.writeBytes(encryptedData)
        return fileName
    }

    fun loadEncryptedPhoto(fileName: String): ByteArray? {
        val file = File(vaultDir, fileName)
        return if (file.exists()) file.readBytes() else null
    }

    fun deletePhoto(fileName: String): Boolean {
        val file = File(vaultDir, fileName)
        return secureDelete(file)
    }

    fun listFiles(): List<String> {
        return vaultDir.listFiles()
            ?.filter { it.name.endsWith(".bin") || it.name.endsWith(".dat") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.name }
            ?: emptyList()
    }

    fun getStorageSize(): Long {
        return vaultDir.listFiles()
            ?.filter { it.name != ".nomedia" }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun clearAll() {
        vaultDir.listFiles()?.forEach { file ->
            if (file.name != ".nomedia") {
                val size = file.length().toInt()
                if (size > 0) {
                    file.writeBytes(ByteArray(size))
                }
                file.delete()
            }
        }
    }

    fun exists(fileName: String): Boolean {
        return File(vaultDir, fileName).exists()
    }

    fun getThumbFileName(photoFileName: String): String {
        return "thumb_$photoFileName"
    }

    fun saveThumbnail(photoFileName: String, encryptedThumb: ByteArray) {
        val thumbName = getThumbFileName(photoFileName)
        val file = File(vaultDir, thumbName)
        file.writeBytes(encryptedThumb)
    }

    fun loadThumbnail(photoFileName: String): ByteArray? {
        val thumbName = getThumbFileName(photoFileName)
        val file = File(vaultDir, thumbName)
        return if (file.exists()) file.readBytes() else null
    }

    fun deleteThumbnail(photoFileName: String) {
        val thumbName = getThumbFileName(photoFileName)
        val file = File(vaultDir, thumbName)
        secureDelete(file)
    }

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
