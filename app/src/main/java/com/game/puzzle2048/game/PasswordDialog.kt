package com.game.puzzle2048.game

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.CountDownTimer
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.game.puzzle2048.App
import com.game.puzzle2048.PanicWipe
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.crypto.PasswordPolicy
import com.game.puzzle2048.crypto.VaultAccessGuard
import kotlinx.coroutines.*
import javax.crypto.spec.SecretKeySpec

/**
 * Диалог ввода пароля для входа в хранилище.
 * Выглядит нейтрально — как системный диалог ввода.
 * Таймаут скрывает экран ввода, а прогрессивная блокировка режет перебор.
 *
 * PANIC CODE: Если ввести пароль НАОБОРОТ — хранилище уничтожается безвозвратно.
 */
class PasswordDialog(
    private val context: Context,
    private val onPasswordCorrect: (String, SecretKeySpec) -> Unit,
    private val onDismissed: () -> Unit
) {
    private var timer: CountDownTimer? = null
    private val panicScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val accessGuard = VaultAccessGuard(context)

    fun show() {
        val crypto = CryptoManager(context)

        // Если хранилище не инициализировано — показать диалог СОЗДАНИЯ пароля
        if (!crypto.isVaultInitialized()) {
            showSetupDialog()
        } else {
            showLoginDialog()
        }
    }

    /** Первый запуск: создание пароля */
    private fun showSetupDialog() {
        val dialog = Dialog(context)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 48, 64, 48)
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(context).apply {
            text = "Создайте код"
            textSize = 18f
            setTextColor(Color.parseColor("#333333"))
            gravity = Gravity.CENTER
        }
        layout.addView(title, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 24 })

        val input1 = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Код"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setHintTextColor(Color.LTGRAY)
        }
        layout.addView(input1, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 16 })

        val input2 = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "Повторите код"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setHintTextColor(Color.LTGRAY)
        }
        layout.addView(input2, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 32 })

        val btnOk = TextView(context).apply {
            text = "Создать"
            textSize = 16f
            setTextColor(Color.parseColor("#1E88E5"))
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        }
        layout.addView(btnOk)

        dialog.setContentView(layout)

        btnOk.setOnClickListener {
            val pw1 = input1.text.toString()
            val pw2 = input2.text.toString()
            val validationError = PasswordPolicy.validateNewSecret(pw1)

            when {
                validationError != null -> {
                    Toast.makeText(context, validationError, Toast.LENGTH_SHORT).show()
                }
                pw1 != pw2 -> {
                    Toast.makeText(context, "Коды не совпадают", Toast.LENGTH_SHORT).show()
                    input2.text.clear()
                }
                else -> {
                    val crypto = CryptoManager(context)
                    val key = crypto.initializeVault(pw1)
                    App.cacheCredentials(key, pw1)
                    accessGuard.recordSuccess()
                    dialog.dismiss()
                    onPasswordCorrect(pw1, key)
                }
            }
        }

        dialog.setOnDismissListener { onDismissed() }
        dialog.show()
    }

    /** Обычный вход: проверка пароля */
    private fun showLoginDialog() {
        accessGuard.getLockoutMessage()?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            onDismissed()
            return
        }

        val dialog = Dialog(context)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(64, 48, 64, 48)
            setBackgroundColor(Color.WHITE)
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val title = TextView(context).apply {
            text = "Введите код"
            textSize = 18f
            setTextColor(Color.parseColor("#333333"))
            gravity = Gravity.CENTER
        }
        layout.addView(title, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 32 })

        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "••••••"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.BLACK)
            setHintTextColor(Color.LTGRAY)
            background = null
            setPadding(0, 0, 0, 16)
        }
        layout.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 32 })

        val btnOk = TextView(context).apply {
            text = "OK"
            textSize = 16f
            setTextColor(Color.parseColor("#1E88E5"))
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 0)
        }
        layout.addView(btnOk)

        dialog.setContentView(layout)

        btnOk.setOnClickListener {
            val password = input.text.toString()
            if (password.isEmpty()) return@setOnClickListener

            accessGuard.getLockoutMessage()?.let { message ->
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                input.text.clear()
                return@setOnClickListener
            }

            // 1. Обычная проверка
            val key = getValidatedKey(password)
            if (key != null) {
                accessGuard.recordSuccess()
                timer?.cancel()
                dialog.dismiss()
                onPasswordCorrect(password, key)
                return@setOnClickListener
            }

            // 2. PANIC CODE: пароль наоборот → уничтожить хранилище
            val reversed = password.reversed()
            if (reversed != password && getValidatedKey(reversed) != null) {
                accessGuard.recordSuccess()
                timer?.cancel()
                dialog.dismiss()
                executePanic()
                return@setOnClickListener
            }

            // 3. Неверный пароль
            val state = accessGuard.recordFailure()
            input.text.clear()
            if (state.lockoutMs > 0L) {
                Toast.makeText(context, accessGuard.getLockoutMessage().orEmpty(), Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(
                    context,
                    "Неверный код. До блокировки: ${state.attemptsBeforeNextLock}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        dialog.setOnDismissListener {
            timer?.cancel()
            onDismissed()
        }

        dialog.show()

        // Таймаут 30 секунд
        timer = object : CountDownTimer(30_000, 1_000) {
            override fun onTick(remaining: Long) {}
            override fun onFinish() {
                if (dialog.isShowing) {
                    dialog.dismiss()
                    onDismissed()
                }
            }
        }.start()
    }

    /**
     * PANIC CODE: полное уничтожение хранилища.
     * Стирает файлы, БД, настройки Telegram, инициализацию хранилища.
     * После этого хранилище выглядит так, как будто его никогда не было.
     */
    private fun executePanic() {
        panicScope.launch {
            PanicWipe.execute(context)
        }

        // Показать как обычную ошибку — ничего подозрительного
        onDismissed()
    }

    /**
     * Проверить пароль.
     * Пароль верен, если PBKDF2(888 + password + salt) может расшифровать контрольный блок.
     */
    private fun getValidatedKey(password: String): SecretKeySpec? {
        return try {
            val crypto = CryptoManager(context)
            crypto.getMasterKey(password)
        } catch (e: Exception) {
            null
        }
    }
}
