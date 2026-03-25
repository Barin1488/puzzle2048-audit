package com.game.puzzle2048.camera

import com.game.puzzle2048.BuildConfig
import android.graphics.*
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.game.puzzle2048.App
import com.game.puzzle2048.R
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.storage.PhotoEntity
import com.game.puzzle2048.storage.PhotoNoteEntity
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.util.*
import javax.crypto.spec.SecretKeySpec

/**
 * Редактор фото: добавление текста перед сохранением.
 * Получает сырые байты JPEG через статический буфер (не через Intent — слишком большой).
 */
class PhotoEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PASSWORD = "password"
        private const val PREFS_NAME = "vault_settings"

        @Volatile
        var pendingPhotoBytes: ByteArray? = null
        @Volatile
        var pendingLocation: android.location.Location? = null
        @Volatile
        var pendingAddress: String? = null
    }

    private var password: String? = null
    private var masterKey: SecretKeySpec? = null
    private var originalBytes: ByteArray? = null
    private var previewImageView: ImageView? = null
    private var userTextInput: EditText? = null
    private var descriptionInput: EditText? = null
    private var selectedColor = Color.WHITE
    private var textYPosition = 1.0f  // 0.0=top, 1.0=bottom
    private var textSizeFactor = 0.05f

    // Debounce для обновления превью (300мс)
    private val debounceHandler = Handler(Looper.getMainLooper())
    private var debounceRunnable: Runnable? = null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // FLAG_SECURE: запрет скриншотов и показа в Recent Apps
        if (!BuildConfig.IS_DEMO) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }

        // Берём ключ из App-кэша
        masterKey = App.cachedMasterKey
        password = App.cachedPassword
        if (masterKey == null) {
            // Fallback: из Intent
            val pw = intent.getStringExtra(EXTRA_PASSWORD)
            if (pw != null) {
                val crypto = CryptoManager(this)
                masterKey = crypto.getMasterKey(pw)
                password = pw
            }
        }
        if (masterKey == null) { finish(); return }

        originalBytes = pendingPhotoBytes
        if (originalBytes == null) { finish(); return }

        // Загрузить настройки по умолчанию
        loadDefaults()
        buildUI()
    }

    private fun loadDefaults() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val size = prefs.getString("default_text_size", "medium") ?: "medium"
        textSizeFactor = when (size) {
            "small" -> 0.035f
            "large" -> 0.07f
            else -> 0.05f
        }
    }

    private fun getDefaultText(): String {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString("default_text", "") ?: ""
    }

    private fun buildUI() {
        val scrollView = ScrollView(this).apply {
            setBackgroundColor(resources.getColor(R.color.vault_background, theme))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 20, 24, 28)
        }

        // === Превью ===
        previewImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        val bitmap = BitmapFactory.decodeByteArray(originalBytes, 0, originalBytes!!.size)
        previewImageView!!.setImageBitmap(bitmap)

        val previewContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                resources.displayMetrics.heightPixels * 2 / 5
            ).apply { bottomMargin = 12 }
        }
        previewContainer.addView(previewImageView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.addView(previewContainer)

        // === Описание (не отображается на фото) ===
        val descLabel = TextView(this).apply {
            text = getString(R.string.photo_description_label)
            setTextColor(resources.getColor(R.color.vault_text_muted, theme))
            textSize = 12f
            setPadding(0, 8, 0, 4)
        }
        root.addView(descLabel)

        descriptionInput = EditText(this).apply {
            hint = getString(R.string.photo_description_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(resources.getColor(R.color.vault_text_muted, theme))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(resources.getColor(R.color.vault_surface, theme))
                cornerRadius = 16f * resources.displayMetrics.density
                setStroke(1, resources.getColor(R.color.vault_text_muted, theme))
            }
            setPadding(24, 18, 24, 18)
        }
        root.addView(descriptionInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 12 })

        // === Текст на фото ===
        val defaultText = getDefaultText()
        userTextInput = EditText(this).apply {
            hint = getString(R.string.photo_overlay_hint)
            setText(defaultText)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3
            textSize = 14f
            setTextColor(Color.WHITE)
            setHintTextColor(resources.getColor(R.color.vault_text_muted, theme))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(resources.getColor(R.color.vault_surface, theme))
                cornerRadius = 16f * resources.displayMetrics.density
                setStroke(1, resources.getColor(R.color.vault_text_muted, theme))
            }
            setPadding(24, 18, 24, 18)
        }
        userTextInput!!.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updatePreviewDebounced() }
        })
        root.addView(userTextInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 8 })

        // === Цвет текста ===
        val colorLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4, 0, 4)
        }
        colorLayout.addView(makeLabel(getString(R.string.photo_color_label)))

        val colorBtns = mutableListOf<TextView>()
        val colors = listOf(
            "⬜" to Color.WHITE,
            "🟡" to Color.YELLOW,
            "⬛" to Color.BLACK,
            "🔴" to Color.RED
        )
        for ((emoji, color) in colors) {
            val btn = TextView(this).apply {
                text = emoji
                textSize = 18f
                gravity = Gravity.CENTER
                setPadding(20, 8, 20, 8)
                setBackgroundColor(if (selectedColor == color) 0xFF444444.toInt() else 0x00000000)
                setOnClickListener {
                    selectedColor = color
                    colorBtns.forEach { it.setBackgroundColor(0x00000000) }
                    setBackgroundColor(0xFF444444.toInt())
                    updatePreviewDebounced()
                }
            }
            colorBtns.add(btn)
            colorLayout.addView(btn)
        }
        root.addView(colorLayout)

        // === Размер шрифта ===
        val sizeLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 4, 0, 4)
        }
        sizeLayout.addView(makeLabel(getString(R.string.photo_size_label)))

        val sizeBtns = mutableListOf<TextView>()
        val sizes = listOf(
            "S" to 0.035f,
            "M" to 0.05f,
            "L" to 0.07f
        )
        for ((label, factor) in sizes) {
            val btn = TextView(this).apply {
                text = "  $label  "
                textSize = 14f
                setTextColor(0xFFFFFFFF.toInt())
                gravity = Gravity.CENTER
                setPadding(20, 8, 20, 8)
                setBackgroundColor(if (textSizeFactor == factor) 0xFF444444.toInt() else 0x00000000)
                setOnClickListener {
                    textSizeFactor = factor
                    sizeBtns.forEach { it.setBackgroundColor(0x00000000) }
                    setBackgroundColor(0xFF444444.toInt())
                    updatePreviewDebounced()
                }
            }
            sizeBtns.add(btn)
            sizeLayout.addView(btn)
        }
        root.addView(sizeLayout)

        // === Позиция (слайдер) ===
        val posLabel = TextView(this).apply {
            text = getString(R.string.photo_position_bottom)
            setTextColor(0xFFBBBBBB.toInt())
            textSize = 13f
            setPadding(0, 8, 0, 4)
        }
        root.addView(posLabel)

        val posSeekBar = SeekBar(this).apply {
            max = 100
            progress = 100 // снизу по умолчанию
            setPadding(0, 0, 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    textYPosition = progress / 100f
                    posLabel.text = when {
                        progress < 20 -> getString(R.string.photo_position_top)
                        progress < 45 -> getString(R.string.photo_position_upper)
                        progress < 55 -> getString(R.string.photo_position_center)
                        progress < 80 -> getString(R.string.photo_position_lower)
                        else -> getString(R.string.photo_position_bottom)
                    }
                    updatePreviewDebounced()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(posSeekBar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 12 })

        // === Кнопки ===
        val btnLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        btnLayout.addView(TextView(this).apply {
            text = getString(R.string.photo_save)
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.04f
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(resources.getColor(R.color.vault_primary, theme))
                setStroke((1 * resources.displayMetrics.density).toInt(), 0x80FFFFFF.toInt())
                cornerRadius = 16f * resources.displayMetrics.density
            }
            setPadding(32, 28, 32, 28)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = 6 }
            setOnClickListener { savePhoto() }
        })

        btnLayout.addView(TextView(this).apply {
            text = getString(R.string.photo_save_plain)
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.04f
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF2D6A4F.toInt())
                setStroke((1 * resources.displayMetrics.density).toInt(), 0x80FFFFFF.toInt())
                cornerRadius = 16f * resources.displayMetrics.density
            }
            setPadding(32, 28, 32, 28)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 4; marginEnd = 4 }
            setOnClickListener { savePhotoWithoutText() }
        })

        btnLayout.addView(TextView(this).apply {
            text = getString(R.string.photo_cancel)
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.04f
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(resources.getColor(R.color.vault_surface, theme))
                setStroke((1 * resources.displayMetrics.density).toInt(), 0x99F3B27A.toInt())
                cornerRadius = 16f * resources.displayMetrics.density
            }
            setPadding(32, 28, 32, 28)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.5f).apply { marginStart = 6 }
            setOnClickListener { clearPendingData(); finish() }
        })

        root.addView(btnLayout, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = 12 })

        scrollView.addView(root)
        setContentView(scrollView)

        // Обновить превью если есть дефолтный текст
        if (defaultText.isNotBlank()) {
            updatePreviewDebounced()
        }
    }

    private fun makeLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFFBBBBBB.toInt())
        textSize = 13f
        setPadding(0, 0, 12, 0)
    }

    /** Debounce: обновить превью через 300мс после последнего изменения */
    private fun updatePreviewDebounced() {
        debounceRunnable?.let { debounceHandler.removeCallbacks(it) }
        debounceRunnable = Runnable { updatePreview() }
        debounceHandler.postDelayed(debounceRunnable!!, 300)
    }

    private fun updatePreview() {
        val bytes = originalBytes ?: return
        val text = userTextInput?.text?.toString() ?: ""

        scope.launch {
            val bitmap = withContext(Dispatchers.Default) {
                var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (text.isNotBlank()) {
                    val processor = PhotoProcessor(this@PhotoEditorActivity)
                    val result = processor.addUserText(bmp, text, selectedColor, textSizeFactor, textYPosition)
                    bmp.recycle()
                    result
                } else {
                    bmp
                }
            }
            previewImageView?.setImageBitmap(bitmap)
        }
    }

    private fun savePhoto() {
        doSave(userTextInput?.text?.toString()?.trim() ?: "")
    }

    private fun savePhotoWithoutText() {
        doSave("")
    }

    private fun doSave(text: String) {
        val bytes = originalBytes ?: return
        val key = masterKey ?: return

        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    var bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

                    if (text.isNotBlank()) {
                        val processor = PhotoProcessor(this@PhotoEditorActivity)
                        val withText = processor.addUserText(bitmap, text, selectedColor, textSizeFactor, textYPosition)
                        bitmap.recycle()
                        bitmap = withText
                    }

                    val output = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)
                    val photoBytes = output.toByteArray()

                    // === Генерация зашифрованной миниатюры ===
                    val thumbSize = 200
                    val scale = minOf(thumbSize.toFloat() / bitmap.width, thumbSize.toFloat() / bitmap.height)
                    val thumbBitmap = Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * scale).toInt().coerceAtLeast(1),
                        (bitmap.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                    bitmap.recycle()

                    val thumbOutput = ByteArrayOutputStream()
                    thumbBitmap.compress(Bitmap.CompressFormat.JPEG, 70, thumbOutput)
                    thumbBitmap.recycle()
                    val thumbBytes = thumbOutput.toByteArray()

                    val crypto = CryptoManager(this@PhotoEditorActivity)
                    val encrypted = crypto.encryptPhoto(photoBytes, key)
                    val encryptedThumb = crypto.encryptPhoto(thumbBytes, key)
                    java.util.Arrays.fill(thumbBytes, 0.toByte())

                    val storage = VaultStorage(this@PhotoEditorActivity)
                    val fileName = storage.saveEncryptedPhoto(encrypted)

                    // Сохранить зашифрованную миниатюру
                    storage.saveThumbnail(fileName, encryptedThumb)

                    val loc = pendingLocation
                    val addr = pendingAddress
                    val db = VaultDatabase.getInstance(this@PhotoEditorActivity)
                    val desc = withContext(Dispatchers.Main) {
                        descriptionInput?.text?.toString()?.trim() ?: ""
                    }
                    val entity = PhotoEntity(
                        id = UUID.randomUUID().toString(),
                        fileName = fileName,
                        status = "pending",
                        latitude = loc?.latitude,
                        longitude = loc?.longitude,
                        address = addr,
                        userText = text.takeIf { it.isNotBlank() },
                        description = desc.takeIf { it.isNotBlank() },
                        createdAt = System.currentTimeMillis()
                    )
                    db.photoDao().insert(entity)

                    // Автоматически создать заметку к фото
                    val noteEntity = PhotoNoteEntity(
                        id = UUID.randomUUID().toString(),
                        photoId = entity.id,
                        timestamp = entity.createdAt,
                        latitude = loc?.latitude,
                        longitude = loc?.longitude,
                        address = addr,
                        description = desc.takeIf { it.isNotBlank() }
                    )
                    db.photoNoteDao().insert(noteEntity)
                }

                Toast.makeText(this@PhotoEditorActivity, getString(R.string.photo_saved), Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                clearPendingData()
                finish()
            } catch (e: Exception) {
                Toast.makeText(this@PhotoEditorActivity, getString(R.string.photo_save_error, e.message ?: "-"), Toast.LENGTH_SHORT).show()
                clearPendingData()
            }
        }
    }

    private fun clearPendingData() {
        pendingPhotoBytes?.let { java.util.Arrays.fill(it, 0.toByte()) }
        pendingPhotoBytes = null
        pendingLocation = null
        pendingAddress = null
    }

    /** Авто-блокировка: сброс таймера при касании */
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        App.resetAutoLockTimer()
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        if (App.isAutoLockExpired()) {
            App.lockVault()
            clearPendingData()
            finish()
            return
        }
        App.resetAutoLockTimer()
    }

    override fun onDestroy() {
        super.onDestroy()
        debounceRunnable?.let { debounceHandler.removeCallbacks(it) }
        originalBytes = null
        clearPendingData()
        scope.cancel()
    }
}
