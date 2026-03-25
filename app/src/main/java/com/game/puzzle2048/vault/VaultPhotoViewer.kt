package com.game.puzzle2048.vault

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment

class VaultPhotoViewer(private val fragment: Fragment) {

    fun show(
        bitmap: Bitmap,
        overlayText: String? = null,
        overlayTextSizeSp: Float = 14f,
        overlayBackgroundColor: Int = 0x99000000.toInt(),
        overlayBold: Boolean = false
    ) {
        if (!fragment.isAdded) {
            bitmap.recycle()
            return
        }
        val context = fragment.requireContext()

        val imageView = ImageView(context).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.MATRIX
            val matrix = Matrix()
            post {
                val viewW = width.toFloat()
                val viewH = height.toFloat()
                val bmpW = bitmap.width.toFloat()
                val bmpH = bitmap.height.toFloat()
                val scale = minOf(viewW / bmpW, viewH / bmpH)
                matrix.setScale(scale, scale)
                matrix.postTranslate((viewW - bmpW * scale) / 2f, (viewH - bmpH * scale) / 2f)
                imageMatrix = matrix
            }
        }

        val container = FrameLayout(context).apply {
            addView(
                imageView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            if (!overlayText.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = overlayText
                    setTextColor(android.graphics.Color.WHITE)
                    textSize = overlayTextSizeSp
                    setPadding(24, 18, 24, 18)
                    setBackgroundColor(overlayBackgroundColor)
                    if (overlayBold) {
                        typeface = Typeface.DEFAULT_BOLD
                    }
                }, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                ))
            }
        }

        val dialog = AlertDialog.Builder(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            .setView(container)
            .create()

        var scaleFactor = 1f
        val scaleDetector = ScaleGestureDetector(
            context,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    scaleFactor *= detector.scaleFactor
                    scaleFactor = scaleFactor.coerceIn(0.5f, 5.0f)
                    val matrix = Matrix()
                    val viewW = imageView.width.toFloat()
                    val viewH = imageView.height.toFloat()
                    val bmpW = bitmap.width.toFloat()
                    val bmpH = bitmap.height.toFloat()
                    val baseScale = minOf(viewW / bmpW, viewH / bmpH)
                    val totalScale = baseScale * scaleFactor
                    matrix.setScale(totalScale, totalScale)
                    matrix.postTranslate(
                        (viewW - bmpW * totalScale) / 2f,
                        (viewH - bmpH * totalScale) / 2f
                    )
                    imageView.imageMatrix = matrix
                    return true
                }
            }
        )

        imageView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP && !scaleDetector.isInProgress && scaleFactor < 1.1f) {
                dialog.dismiss()
            }
            true
        }

        dialog.setOnDismissListener { bitmap.recycle() }
        dialog.show()
    }
}