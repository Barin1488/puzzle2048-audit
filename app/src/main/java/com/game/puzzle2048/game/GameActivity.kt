package com.game.puzzle2048.game

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.game.puzzle2048.App
import com.game.puzzle2048.PanicWipe
import com.game.puzzle2048.crypto.BiometricHelper
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.crypto.SecurityChecker
import com.game.puzzle2048.crypto.VaultAccessGuard
import com.game.puzzle2048.crypto.VaultPasswordBridge
import com.game.puzzle2048.databinding.ActivityGameBinding
import com.game.puzzle2048.location.LocationWarmupManager
import com.game.puzzle2048.vault.VaultActivity
import com.shared.vault.ui.startAnimatedActivity
import kotlinx.coroutines.*
import javax.crypto.spec.SecretKeySpec

/**
 * Основной экран — игра 2048.
 * Выглядит и работает как обычная игра.
 * Проверяет self-destruct таймер при каждом запуске.
 */
class GameActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGameBinding
    private val viewModel: GameViewModel by viewModels()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val bioHelper by lazy { BiometricHelper(this) }
    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            LocationWarmupManager.start(applicationContext)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGameBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ensurePreciseLocationWarmup()

        // Проверка self-destruct таймера
        checkSelfDestructTimer()

        setupGameView()
        setupButtons()
        observeState()
    }

    private fun ensurePreciseLocationWarmup() {
        val fineGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fineGranted || coarseGranted) {
            LocationWarmupManager.start(applicationContext)
            return
        }

        locationPermissionLauncher.launch(arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ))
    }

    private fun setupGameView() {
        binding.gameView.swipeListener = object : GameView.OnSwipeListener {
            override fun onSwipe(direction: Direction) {
                viewModel.move(direction)
            }
        }
    }

    private fun setupButtons() {
        binding.btnNewGame.setOnClickListener {
            viewModel.newGame()
        }
        binding.btnUndo.setOnClickListener {
            viewModel.undo()
        }
    }

    private fun observeState() {
        viewModel.grid.observe(this) { grid ->
            binding.gameView.updateBoard(grid)
        }

        viewModel.score.observe(this) { score ->
            binding.tvScore.text = score.toString()
        }

        viewModel.bestScore.observe(this) { best ->
            binding.tvBestScore.text = best.toString()
        }

        viewModel.statsSummary.observe(this) { summary ->
            binding.tvStatsSummary.text = summary
        }

        viewModel.achievementSummary.observe(this) { summary ->
            binding.tvAchievementSummary.text = summary
        }

        viewModel.isGameOver.observe(this) { isOver ->
            if (isOver) showGameOverDialog()
        }

        viewModel.hasWon.observe(this) { won ->
            if (won) showWinDialog()
        }

        // Детектор секретной комбинации
        viewModel.comboDetected.observe(this) { detected ->
            if (detected) {
                tryBiometricOrPassword()
                viewModel.resetComboDetected()
            }
        }
    }

    // ---- Биометрика ----

    /** Попробовать биометрику; если нельзя — сразу пароль */
    private fun tryBiometricOrPassword() {
        VaultAccessGuard(this).getLockoutMessage()?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            return
        }

        val crypto = CryptoManager(this)
        if (!crypto.isVaultInitialized()) {
            // Первый запуск — только пароль
            showPasswordDialog()
            return
        }

        if (!bioHelper.isBiometricEnabled() || !bioHelper.hasEncryptedPassword()) {
            showPasswordDialog()
            return
        }

        val bioManager = BiometricManager.from(this)
        if (bioManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            != BiometricManager.BIOMETRIC_SUCCESS
        ) {
            showPasswordDialog()
            return
        }

        val cipher = bioHelper.getDecryptCipher()
        if (cipher == null) {
            showPasswordDialog()
            return
        }

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val decCipher = result.cryptoObject?.cipher ?: return showPasswordDialog()
                    val pw = bioHelper.decryptPassword(decCipher)
                    val key = pw?.let { crypto.getMasterKey(it) }
                    if (pw != null && key != null) {
                        VaultAccessGuard(this@GameActivity).recordSuccess()
                        openVault(pw, key)
                    } else {
                        // Ключ инвалидирован или пароль изменён
                        bioHelper.clearSavedPassword()
                        showPasswordDialog()
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // Пользователь отменил или ошибка — фоллбэк на пароль
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_CANCELED) {
                        Toast.makeText(this@GameActivity, errString, Toast.LENGTH_SHORT).show()
                    }
                    showPasswordDialog()
                }

                override fun onAuthenticationFailed() {
                    // Палец не распознан — BiometricPrompt сам покажет повторную попытку
                }
            })

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Подтверждение")
            .setSubtitle("Используйте биометрию для быстрого входа")
            .setNegativeButtonText("Ввести код")
            .build()

        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    /** Показать диалог ввода пароля (выглядит нейтрально) */
    private fun showPasswordDialog() {
        val dialog = PasswordDialog(
            context = this,
            onPasswordCorrect = { password, key ->
                openVault(password, key)
            },
            onDismissed = {
                // Ничего не делаем, игра продолжается
            }
        )
        dialog.show()
    }

    /** Открыть хранилище */
    private fun openVault(password: String, resolvedKey: SecretKeySpec? = null) {
        if (SecurityChecker.isEnvironmentCompromised(this)) return

        val key = resolvedKey ?: App.cachedMasterKey ?: run {
            val crypto = CryptoManager(this)
            crypto.getMasterKey(password)
        }
        if (key == null) {
            Toast.makeText(this, "Ошибка авторизации хранилища", Toast.LENGTH_SHORT).show()
            return
        }

        VaultAccessGuard(this).recordSuccess()
        App.cacheCredentials(key, password)

        // Обновить время последнего доступа (для self-destruct таймера)
        getSharedPreferences("vault_settings", MODE_PRIVATE)
            .edit().putLong("last_vault_access", System.currentTimeMillis()).apply()

        // Сохранить пароль для биометрики (через BiometricPrompt)
        if (bioHelper.isBiometricEnabled() && !bioHelper.hasEncryptedPassword()) {
            saveBiometricPassword(password)
        }

        VaultPasswordBridge.depositKey(key)
        VaultPasswordBridge.deposit(password)
        val intent = Intent(this, VaultActivity::class.java)
        startAnimatedActivity(intent, 0, 0)
    }

    /**
     * Сохранить пароль для биометрики.
     * Требует BiometricPrompt для аутентификации encrypt cipher.
     */
    private fun saveBiometricPassword(password: String) {
        val encCipher = bioHelper.getEncryptCipher() ?: return

        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(this, executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val cipher = result.cryptoObject?.cipher ?: return
                    try {
                        bioHelper.encryptAndSavePassword(cipher, password)
                    } catch (_: Exception) {}
                }
                // Ошибки игнорируем — пользователь может сохранить в следующий раз
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {}
                override fun onAuthenticationFailed() {}
            })

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Быстрый вход")
            .setSubtitle("Подтвердите для сохранения")
            .setNegativeButtonText("Пропустить")
            .build()

        prompt.authenticate(info, BiometricPrompt.CryptoObject(encCipher))
    }

    /**
     * Self-destruct таймер.
     * Если прошло больше N дней без доступа к хранилищу — полное уничтожение.
     */
    private fun checkSelfDestructTimer() {
        val prefs = getSharedPreferences("vault_settings", MODE_PRIVATE)
        val selfDestructDays = try {
            prefs.getInt("self_destruct_days", 0)
        } catch (_: ClassCastException) {
            prefs.getString("self_destruct_days", null)?.toIntOrNull() ?: 0
        }
        if (selfDestructDays <= 0) return // Отключено

        val lastAccess = prefs.getLong("last_vault_access", 0L)
        if (lastAccess <= 0) return // Хранилище ещё не было открыто

        val elapsed = System.currentTimeMillis() - lastAccess
        val limitMs = selfDestructDays.toLong() * 24 * 60 * 60 * 1000

        if (elapsed > limitMs) {
            // Таймер истёк — уничтожить хранилище и дождаться завершения
            scope.launch {
                withContext(Dispatchers.IO) {
                    PanicWipe.execute(this@GameActivity)
                }
            }
        }
    }

    private fun showGameOverDialog() {
        AlertDialog.Builder(this)
            .setTitle("Игра окончена!")
            .setMessage("Ваш счёт: ${viewModel.score.value}")
            .setPositiveButton("Новая игра") { _, _ -> viewModel.newGame() }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showWinDialog() {
        AlertDialog.Builder(this)
            .setTitle("Поздравляем!")
            .setMessage("Вы собрали 2048! Счёт: ${viewModel.score.value}")
            .setPositiveButton("Продолжить", null)
            .setNegativeButton("Новая игра") { _, _ -> viewModel.newGame() }
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
