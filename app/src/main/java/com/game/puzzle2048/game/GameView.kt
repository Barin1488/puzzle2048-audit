package com.game.puzzle2048.game

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import com.game.puzzle2048.R
import kotlin.math.abs
import kotlin.math.min

/**
 * Кастомный View для отрисовки игровой доски 2048.
 * Рисует плитки, числа, анимации.
 */
class GameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface OnSwipeListener {
        fun onSwipe(direction: Direction)
    }

    var swipeListener: OnSwipeListener? = null

    private var board: Array<IntArray> = Array(4) { IntArray(4) }
    private var cellSize = 0f
    private var spacing = 12f
    private var cornerRadius = 8f
    private var boardLeft = 0f
    private var boardTop = 0f
    private var boardSize = 0f

    // Краски
    private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BBADA0")
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CDC1B4")
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Цвета плиток
    private val tileColors = mapOf(
        2 to Color.parseColor("#EEE4DA"),
        4 to Color.parseColor("#EDE0C8"),
        8 to Color.parseColor("#F2B179"),
        16 to Color.parseColor("#F59563"),
        32 to Color.parseColor("#F67C5F"),
        64 to Color.parseColor("#F65E3B"),
        128 to Color.parseColor("#EDCF72"),
        256 to Color.parseColor("#EDCC61"),
        512 to Color.parseColor("#EDC850"),
        1024 to Color.parseColor("#EDC53F"),
        2048 to Color.parseColor("#EDC22E")
    )

    private val darkTextColor = Color.parseColor("#776E65")
    private val lightTextColor = Color.parseColor("#F9F6F2")

    // Свайпы
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        private val SWIPE_THRESHOLD = 50
        private val SWIPE_VELOCITY_THRESHOLD = 50

        override fun onDown(e: MotionEvent): Boolean = true

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            if (e1 == null) return false
            val diffX = e2.x - e1.x
            val diffY = e2.y - e1.y

            if (abs(diffX) > abs(diffY)) {
                if (abs(diffX) > SWIPE_THRESHOLD && abs(velocityX) > SWIPE_VELOCITY_THRESHOLD) {
                    swipeListener?.onSwipe(if (diffX > 0) Direction.RIGHT else Direction.LEFT)
                    return true
                }
            } else {
                if (abs(diffY) > SWIPE_THRESHOLD && abs(velocityY) > SWIPE_VELOCITY_THRESHOLD) {
                    swipeListener?.onSwipe(if (diffY > 0) Direction.DOWN else Direction.UP)
                    return true
                }
            }
            return false
        }
    })

    fun updateBoard(newBoard: Array<IntArray>) {
        board = newBoard
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val size = min(width, height)
        setMeasuredDimension(size, size)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val size = min(w, h).toFloat()
        spacing = size * 0.02f
        cornerRadius = size * 0.015f
        boardSize = size
        boardLeft = (w - size) / 2f
        boardTop = (h - size) / 2f
        cellSize = (size - spacing * 5) / 4
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Фон доски
        val boardRect = RectF(boardLeft, boardTop, boardLeft + boardSize, boardTop + boardSize)
        canvas.drawRoundRect(boardRect, cornerRadius * 2, cornerRadius * 2, boardPaint)

        // Плитки
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                val left = boardLeft + spacing + j * (cellSize + spacing)
                val top = boardTop + spacing + i * (cellSize + spacing)
                val rect = RectF(left, top, left + cellSize, top + cellSize)

                val value = board[i][j]
                if (value == 0) {
                    canvas.drawRoundRect(rect, cornerRadius, cornerRadius, emptyPaint)
                } else {
                    drawTile(canvas, rect, value)
                }
            }
        }
    }

    private fun drawTile(canvas: Canvas, rect: RectF, value: Int) {
        // Цвет плитки
        val color = if (value > 2048) {
            Color.parseColor("#3C3A32")
        } else {
            tileColors[value] ?: Color.parseColor("#CDC1B4")
        }
        cellPaint.color = color
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, cellPaint)

        // Цвет текста
        textPaint.color = if (value <= 4) darkTextColor else lightTextColor

        // Размер текста
        val text = value.toString()
        textPaint.textSize = when {
            text.length <= 2 -> cellSize * 0.45f
            text.length == 3 -> cellSize * 0.35f
            text.length == 4 -> cellSize * 0.28f
            else -> cellSize * 0.22f
        }

        // Центрирование текста
        val metrics = textPaint.fontMetrics
        val textY = rect.centerY() - (metrics.ascent + metrics.descent) / 2
        canvas.drawText(text, rect.centerX(), textY, textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        return true
    }
}
