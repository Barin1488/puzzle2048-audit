package com.game.puzzle2048.vault

import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.biometric.BiometricManager
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.game.puzzle2048.App
import com.game.puzzle2048.info.InfoPageActivity
import com.game.puzzle2048.R
import com.game.puzzle2048.crypto.BiometricHelper
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.crypto.PasswordPolicy
import com.game.puzzle2048.crypto.VaultAccessGuard
import com.game.puzzle2048.network.TelegramSettingsService
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsFragment : PreferenceFragmentCompat() {

    companion object {
        private const val PREFS_NAME = VaultSettingsRepository.PREFS_NAME
    }

    private val db by lazy { VaultDatabase.getInstance(requireContext()) }
    private val storage by lazy { VaultStorage(requireContext()) }
    private val crypto by lazy { CryptoManager(requireContext()) }
    private val settingsRepository by lazy { VaultSettingsRepository(requireContext()) }
    private val telegramService by lazy { TelegramSettingsService(requireContext()) }
    private val securityService by lazy { VaultSecurityService(requireContext()) }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.sharedPreferencesName = PREFS_NAME
        preferenceManager.sharedPreferencesMode = Context.MODE_PRIVATE
        settingsRepository.migrateLegacyPreferenceTypes()
        setPreferencesFromResource(R.xml.preferences_vault, rootKey)
        bindPreferences()
    }

    override fun onResume() {
        super.onResume()
        updateCustomSummaries()
        refreshStats()
    }

    private fun bindPreferences() {
        findPreference<Preference>("telegram_credentials")?.setOnPreferenceClickListener {
            showTelegramCredentialsDialog()
            true
        }
        findPreference<Preference>("telegram_test")?.setOnPreferenceClickListener {
            testTelegram()
            true
        }
        findPreference<Preference>("telegram_offset_reset")?.setOnPreferenceClickListener {
            telegramService.resetOffsets()
            toast("Offset сброшен")
            true
        }
        findPreference<Preference>("imgbb_api_key")?.setOnPreferenceClickListener {
            showImgBbDialog()
            true
        }
        findPreference<Preference>("default_text")?.setOnPreferenceClickListener {
            showDefaultTextDialog()
            true
        }
        findPreference<Preference>("combo_rule")?.setOnPreferenceClickListener {
            showComboDialog()
            true
        }
        findPreference<Preference>("change_password")?.setOnPreferenceClickListener {
            showChangePasswordDialog()
            true
        }
        findPreference<Preference>("clear_vault")?.setOnPreferenceClickListener {
            confirmPanicWipe()
            true
        }
        findPreference<Preference>("author_info")?.setOnPreferenceClickListener {
            startActivity(InfoPageActivity.createAuthorIntent(requireContext()))
            true
        }
        findPreference<Preference>("audit_info")?.setOnPreferenceClickListener {
            startActivity(InfoPageActivity.createAuditIntent(requireContext()))
            true
        }

        findPreference<SwitchPreferenceCompat>("biometric_enabled")?.setOnPreferenceChangeListener { _, newValue ->
            if (!(newValue as Boolean)) {
                BiometricHelper(requireContext()).clearSavedPassword()
            }
            true
        }

        findPreference<ListPreference>("auto_lock_minutes")?.setOnPreferenceChangeListener { _, newValue ->
            App.setAutoLockTimeout((newValue as String).toInt())
            true
        }

        val biometricPref = findPreference<SwitchPreferenceCompat>("biometric_enabled")
        val biometricAvailable = BiometricManager.from(requireContext())
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
        biometricPref?.isEnabled = biometricAvailable
        if (!biometricAvailable) {
            biometricPref?.summary = "Биометрия недоступна на этом устройстве"
        }
    }

    private fun updateCustomSummaries() {
        val telegramCredentials = telegramService.getCredentials()
        val chatId = telegramCredentials.chatId
        val telegramSummary = when {
            telegramCredentials.botToken.isNullOrBlank() || chatId.isNullOrBlank() -> "Не настроено"
            else -> "Настроено: chat ${chatId.takeLast(5)}"
        }
        findPreference<Preference>("telegram_credentials")?.summary = telegramSummary

        findPreference<Preference>("imgbb_api_key")?.summary =
            if (settingsRepository.hasImgBbApiKey()) "Ключ сохранён" else "Не задан"

        val defaultText = settingsRepository.getDefaultText()
        findPreference<Preference>("default_text")?.summary =
            if (defaultText.isBlank()) "Не задан" else defaultText.take(60)

        val comboRule = settingsRepository.getComboRule()
        findPreference<Preference>("combo_rule")?.summary = "${comboRule.count} плитки со значением ${comboRule.tile}"
    }

    private fun refreshStats() {
        val statsPreference = findPreference<Preference>("stats") ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                val total = db.photoDao().getCount()
                val delivered = db.photoDao().getDeliveredCount()
                val pending = db.photoDao().getByStatus("pending").size
                val failed = db.photoDao().getByStatus("failed").size
                val sizeMb = storage.getStorageSize() / (1024.0 * 1024.0)
                "Фото: $total\nДоставлено: $delivered\nОжидают: $pending\nОшибки: $failed\nРазмер: ${String.format("%.1f", sizeMb)} МБ"
            }
            statsPreference.summary = summary
        }
    }

    private fun showTelegramCredentialsDialog() {
        val context = requireContext()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding / 2)
        }
        val credentials = telegramService.getCredentials()
        val tokenInput = EditText(context).apply {
            hint = "Bot Token"
            setText(credentials.botToken.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val chatIdInput = EditText(context).apply {
            hint = "Chat ID"
            setText(credentials.chatId.orEmpty())
            inputType = InputType.TYPE_CLASS_TEXT
        }
        layout.addView(tokenInput)
        layout.addView(chatIdInput)

        AlertDialog.Builder(context)
            .setTitle("Подключение Telegram")
            .setView(layout)
            .setPositiveButton("Сохранить") { _, _ ->
                val token = tokenInput.text.toString().trim()
                val chatId = chatIdInput.text.toString().trim()
                if (token.isBlank() || chatId.isBlank()) {
                    toast("Заполните Bot Token и Chat ID")
                } else {
                    telegramService.saveCredentials(token, chatId)
                    updateCustomSummaries()
                    toast("Telegram сохранён")
                }
            }
            .setNeutralButton("Очистить") { _, _ ->
                telegramService.clearCredentials()
                updateCustomSummaries()
                toast("Настройки Telegram удалены")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun testTelegram() {
        if (!telegramService.isConfigured()) {
            toast("Сначала сохраните Telegram")
            return
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val progress = AlertDialog.Builder(requireContext())
                .setMessage("Проверка подключения...")
                .setCancelable(false)
                .show()

            val result = telegramService.testConnection()
            progress.dismiss()
            if (result.botName != null) {
                if (result.testMessageSent) {
                    toast("Бот ${result.botName} отвечает, сообщение доставлено")
                } else {
                    toast("Бот найден, но сообщение не отправилось")
                }
            } else {
                toast("Проверка не пройдена")
            }
        }
    }

    private fun showImgBbDialog() {
        val input = EditText(requireContext()).apply {
            hint = "API key"
            setText(settingsRepository.getImgBbApiKey())
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(requireContext())
            .setTitle("ImgBB API key")
            .setView(dialogContainer(input))
            .setPositiveButton("Сохранить") { _, _ ->
                settingsRepository.setImgBbApiKey(input.text.toString())
                updateCustomSummaries()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showDefaultTextDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Текст по умолчанию"
            setText(settingsRepository.getDefaultText())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
        }
        AlertDialog.Builder(requireContext())
            .setTitle("Текст по умолчанию")
            .setView(dialogContainer(input))
            .setPositiveButton("Сохранить") { _, _ ->
                settingsRepository.setDefaultText(input.text.toString())
                updateCustomSummaries()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showComboDialog() {
        val context = requireContext()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding / 2)
        }
        val comboRule = settingsRepository.getComboRule()
        val tileValues = arrayOf("4", "8", "16", "32", "64")
        val countValues = arrayOf("2", "3", "4")
        val tileSpinner = Spinner(context).apply {
            adapter = android.widget.ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, tileValues)
            setSelection(tileValues.indexOf(comboRule.tile.toString()).coerceAtLeast(0))
        }
        val countSpinner = Spinner(context).apply {
            adapter = android.widget.ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, countValues)
            setSelection(countValues.indexOf(comboRule.count.toString()).coerceAtLeast(1))
        }
        layout.addView(TextView(context).apply { text = "Плитка" })
        layout.addView(tileSpinner)
        layout.addView(TextView(context).apply { text = "Количество" })
        layout.addView(countSpinner)

        AlertDialog.Builder(context)
            .setTitle("Секретная комбинация")
            .setView(layout)
            .setPositiveButton("Сохранить") { _, _ ->
                settingsRepository.setComboRule(
                    tile = tileValues[tileSpinner.selectedItemPosition].toInt(),
                    count = countValues[countSpinner.selectedItemPosition].toInt()
                )
                updateCustomSummaries()
                toast("Комбинация обновлена")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showChangePasswordDialog() {
        val context = requireContext()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding / 2)
        }
        val oldPw = EditText(context).apply {
            hint = "Текущий пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val newPw = EditText(context).apply {
            hint = "Новый пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val confirmPw = EditText(context).apply {
            hint = "Повторите пароль"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(oldPw)
        layout.addView(newPw)
        layout.addView(confirmPw)

        AlertDialog.Builder(context)
            .setTitle("Смена пароля")
            .setView(layout)
            .setPositiveButton("Сменить") { _, _ ->
                val oldValue = oldPw.text.toString()
                val newValue = newPw.text.toString()
                val confirmValue = confirmPw.text.toString()
                val validationError = PasswordPolicy.validateNewSecret(newValue, oldValue)
                when {
                    !crypto.verifyMasterPassword(oldValue) -> toast("Неверный текущий пароль")
                    validationError != null -> toast(validationError)
                    newValue != confirmValue -> toast("Пароли не совпадают")
                    else -> doChangePassword(oldValue, newValue)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun doChangePassword(oldPassword: String, newPassword: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                securityService.changePassword(oldPassword, newPassword)
            }
            if (result.success) {
                BiometricHelper(requireContext()).clearSavedPassword()
                VaultAccessGuard(requireContext()).recordSuccess()
            }
            toast(result.message)
        }
    }

    private fun confirmPanicWipe() {
        AlertDialog.Builder(requireContext())
            .setTitle("Полный panic wipe")
            .setMessage("Будут удалены все файлы и настройки хранилища. Игра останется доступной.")
            .setPositiveButton("Удалить") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        securityService.executePanicWipe()
                    }
                    toast(result.message)
                    if (result.success) {
                        requireActivity().finish()
                    }
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun dialogContainer(vararg views: View): LinearLayout {
        return LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding / 2)
            views.forEach(::addView)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
    }
}