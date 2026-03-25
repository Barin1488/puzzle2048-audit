package com.game.puzzle2048.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.game.puzzle2048.camera.PhotoProcessor
import java.io.ByteArrayOutputStream
import java.util.Arrays

class VaultImportService(private val context: Context) {

    fun prepareImportedPhoto(uri: Uri): ByteArray? {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        val bytes = inputStream.use { it.readBytes() }
        val originalBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: run {
            Arrays.fill(bytes, 0.toByte())
            return null
        }

        Arrays.fill(bytes, 0.toByte())

        val processor = PhotoProcessor(context)
        val cleanBitmap = processor.stripExif(originalBitmap)
        originalBitmap.recycle()
        val watermarkedBitmap = processor.addWatermark(cleanBitmap, null, null)
        cleanBitmap.recycle()

        return ByteArrayOutputStream().use { output ->
            watermarkedBitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)
            watermarkedBitmap.recycle()
            output.toByteArray()
        }
    }
}