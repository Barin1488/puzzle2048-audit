package com.game.puzzle2048.camera

import android.content.Context
import android.graphics.*
import android.location.Location
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.*

/**
 * Обработка фотографий: удаление EXIF, наложение водяного знака + крестик.
 * Все операции — только в оперативной памяти.
 */
class PhotoProcessor(private val context: Context) {

    /**
     * Удалить EXIF через перекодирование Bitmap.
     * BitmapFactory.decodeByteArray не сохраняет метаданные.
     */
    fun stripExif(bitmap: Bitmap): Bitmap {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 100, stream)
        val bytes = stream.toByteArray()
        val clean = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        java.util.Arrays.fill(bytes, 0.toByte())
        return clean
    }

    /**
     * Наложить водяной знак с GPS-координатами, адресом, временем и ID.
     * Адрес передаётся параметром (geocoding выполняется вызывающей стороной в IO-потоке).
     */
    fun addWatermark(bitmap: Bitmap, location: Location?, address: String? = null): Bitmap {
        val result = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)

        // === Крестик по центру фото ===
        drawCrosshair(canvas, result.width, result.height)

        // Полупрозрачный фон для текста
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 0, 0, 0)
            style = Paint.Style.FILL
        }

        // Текст водяного знака
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = result.width * 0.035f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            setShadowLayer(2f, 1f, 1f, Color.BLACK)
        }

        val dateTime = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date())
        val photoId = generatePhotoId()

        val lines = mutableListOf<String>()

        if (location != null) {
            val lat = String.format(Locale.US, "%.4f", location.latitude)
            val lon = String.format(Locale.US, "%.4f", location.longitude)
            lines.add("📍 ${lat}° N, ${lon}° E")

            if (!address.isNullOrBlank()) {
                lines.add("🏠 $address")
            }
        } else {
            lines.add("📍 GPS недоступен")
        }

        lines.add("🕒 $dateTime")
        lines.add("🆔 ID: $photoId")

        // Вычисляем размеры фона
        val lineHeight = textPaint.textSize * 1.5f
        val padding = textPaint.textSize * 0.5f
        val totalHeight = lines.size * lineHeight + padding * 2
        val bgTop = result.height - totalHeight

        // Рисуем фон
        canvas.drawRect(
            0f, bgTop,
            result.width.toFloat(), result.height.toFloat(),
            bgPaint
        )

        // Рисуем текст
        var y = bgTop + padding + textPaint.textSize
        for (line in lines) {
            canvas.drawText(line, padding, y, textPaint)
            y += lineHeight
        }

        return result
    }

    /**
     * Нарисовать полупрозрачный крестик (перекрестие) в центре фото.
     * Тонкие линии с тенью — видны на любом фоне, но не мешают.
     */
    private fun drawCrosshair(canvas: Canvas, width: Int, height: Int) {
        val cx = width / 2f
        val cy = height / 2f
        val armLen = minOf(width, height) * 0.07f  // длина луча — 7% (крупнее)
        val gap = armLen * 0.25f  // зазор в центре

        // Тёмная обводка для контраста на любом фоне
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 0, 0, 0)
            strokeWidth = width * 0.007f + 3f
            strokeCap = Paint.Cap.ROUND
        }
        // Красный основной штрих — жирный и яркий
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 255, 0, 0)
            strokeWidth = width * 0.005f
            strokeCap = Paint.Cap.ROUND
        }

        // 4 луча: вверх, вниз, влево, вправо (с зазором в центре)
        val lines = floatArrayOf(
            cx, cy - gap, cx, cy - gap - armLen,  // вверх
            cx, cy + gap, cx, cy + gap + armLen,  // вниз
            cx - gap, cy, cx - gap - armLen, cy,  // влево
            cx + gap, cy, cx + gap + armLen, cy   // вправо
        )
        canvas.drawLines(lines, shadowPaint)
        canvas.drawLines(lines, linePaint)

        // Красная центральная точка
        canvas.drawCircle(cx, cy, width * 0.004f + 2f, linePaint)
    }

    /**
     * Добавить пользовательский текст на фото.
     * @param yPosition 0.0 = верх, 1.0 = низ
     * @param textSizeFactor множитель размера шрифта от ширины фото
     */
    fun addUserText(
        bitmap: Bitmap,
        text: String,
        textColor: Int = Color.WHITE,
        textSizeFactor: Float = 0.05f,
        yPosition: Float = 1.0f
    ): Bitmap {
        if (text.isBlank()) return bitmap

        val result = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(result)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = result.width * textSizeFactor
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(3f, 1f, 1f, Color.BLACK)
        }

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(100, 0, 0, 0)
        }

        val padding = paint.textSize * 0.5f
        val lineHeight = paint.textSize * 1.4f

        val maxWidth = result.width - padding * 2
        val lines = wrapText(text, paint, maxWidth)
        val totalHeight = lines.size * lineHeight + padding * 2

        // yPosition: 0.0 = верх, 1.0 = низ
        val maxTop = result.height - totalHeight
        val bgTop = (maxTop * yPosition).coerceIn(0f, maxTop)
        canvas.drawRect(0f, bgTop, result.width.toFloat(), bgTop + totalHeight, bgPaint)

        var y = bgTop + padding + paint.textSize
        for (line in lines) {
            canvas.drawText(line, padding, y, paint)
            y += lineHeight
        }

        return result
    }

    /** Разбить текст на строки по ширине */
    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val words = text.split(" ")
        val lines = mutableListOf<String>()
        var currentLine = ""

        for (word in words) {
            val testLine = if (currentLine.isEmpty()) word else "$currentLine $word"
            if (paint.measureText(testLine) <= maxWidth) {
                currentLine = testLine
            } else {
                if (currentLine.isNotEmpty()) lines.add(currentLine)
                currentLine = word
            }
        }
        if (currentLine.isNotEmpty()) lines.add(currentLine)

        return lines
    }

    /** Генерация уникального ID фото */
    private fun generatePhotoId(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val prefix = (1..4).map { chars.random() }.joinToString("")
        val timestamp = System.currentTimeMillis() / 1000
        return "${prefix}_$timestamp"
    }
}
