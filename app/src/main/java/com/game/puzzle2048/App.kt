package com.game.puzzle2048

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import com.game.puzzle2048.location.LocationWarmupManager
import com.game.puzzle2048.crypto.SecurityChecker
import com.game.puzzle2048.crypto.VaultPasswordBridge
import javax.crypto.spec.SecretKeySpec

/**
 * Синглтон приложения.
 * Кэширует мастер-ключ в RAM, управляет таймером авто-блокировки (5 мин).
 * Очищает ключи из RAM при уходе в фон (RAM cleanup).
 */
class App : Application() {

    companion object {
        /** Тайм-аут неактивности по умолчанию — 5 минут */
        private const val DEFAULT_AUTO_LOCK_TIMEOUT = 5 * 60 * 1000L

        /** Задержка перед очисткой RAM при уходе в фон — 30 секунд */
        private const val BACKGROUND_WIPE_DELAY = 30_000L

        private const val PREFS_NAME = "vault_settings"

        @Volatile
        var cachedMasterKey: SecretKeySpec? = null
            private set

        /** Сырые байты ключа для корректного обнуления (SecretKeySpec.encoded возвращает копию) */
        @Volatile
        private var cachedKeyBytes: ByteArray? = null

        @Volatile
        var cachedPassword: String? = null
            private set

        @Volatile
        var lastInteractionTime: Long = 0L
            private set

        @Volatile
        private var autoLockTimeout: Long = DEFAULT_AUTO_LOCK_TIMEOUT

        /** Задать тайм-аут из настроек */
        fun setAutoLockTimeout(minutes: Int) {
            autoLockTimeout = minutes * 60 * 1000L
        }

        /** Кэшировать ключ и пароль после успешного входа */
        fun cacheCredentials(key: SecretKeySpec, @Suppress("UNUSED_PARAMETER") password: String) {
            // Сохраняем копию байтов ключа для последующего обнуления
            cachedKeyBytes = key.encoded.copyOf()
            cachedMasterKey = key
            cachedPassword = null
            lastInteractionTime = System.currentTimeMillis()
        }

        /** Сбросить таймер неактивности (вызывается при каждом касании) */
        fun resetAutoLockTimer() {
            lastInteractionTime = System.currentTimeMillis()
        }

        /** Проверить, истёк ли тайм-аут */
        fun isAutoLockExpired(): Boolean {
            if (cachedMasterKey == null) return true
            return System.currentTimeMillis() - lastInteractionTime > autoLockTimeout
        }

        /** Заблокировать хранилище — очистить ключ и пароль из RAM */
        fun lockVault() {
            // Обнуляем сохранённые байты ключа
            try {
                cachedKeyBytes?.let { java.util.Arrays.fill(it, 0.toByte()) }
            } catch (_: Exception) {}
            cachedKeyBytes = null
            cachedMasterKey = null
            cachedPassword = null
            VaultPasswordBridge.clear()
            lastInteractionTime = 0L
        }

        /** Открыто ли хранилище */
        fun isVaultUnlocked(): Boolean = cachedMasterKey != null
    }

    private var foregroundActivityCount = 0
    private var securityViolationTriggered = false
    private val backgroundWipeHandler = Handler(Looper.getMainLooper())
    private var backgroundWipeRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        // Загрузить настройку тайм-аута авто-блокировки
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val minutes = readIntSetting(prefs, "auto_lock_minutes", 5)
        setAutoLockTimeout(minutes)
        LocationWarmupManager.start(this)
        registerActivityLifecycleCallbacks(VaultLifecycleCallbacks())
    }

    private fun readIntSetting(
        prefs: android.content.SharedPreferences,
        key: String,
        defaultValue: Int
    ): Int {
        return try {
            prefs.getInt(key, defaultValue)
        } catch (_: ClassCastException) {
            prefs.getString(key, null)?.toIntOrNull() ?: defaultValue
        }
    }

    /**
     * Отслеживание foreground/background.
     * Когда все Activity уходят в фон, запускается таймер очистки RAM (30 сек).
     * Если Activity вернулась раньше — таймер отменяется.
     */
    private inner class VaultLifecycleCallbacks : ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            foregroundActivityCount++
            enforceRuntimeHardening(activity)
            LocationWarmupManager.start(activity.applicationContext)
            // Отменить запланированную очистку — пользователь вернулся
            backgroundWipeRunnable?.let { backgroundWipeHandler.removeCallbacks(it) }
            backgroundWipeRunnable = null
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            enforceRuntimeHardening(activity)
        }

        override fun onActivityResumed(activity: Activity) {
            enforceRuntimeHardening(activity)
            LocationWarmupManager.start(activity.applicationContext)
        }

        override fun onActivityStopped(activity: Activity) {
            foregroundActivityCount--
            if (foregroundActivityCount <= 0) {
                foregroundActivityCount = 0
                LocationWarmupManager.stop()
                // Все Activity ушли в фон — запланировать очистку RAM
                if (isVaultUnlocked()) {
                    backgroundWipeRunnable = Runnable {
                        lockVault()
                    }
                    backgroundWipeHandler.postDelayed(backgroundWipeRunnable!!, BACKGROUND_WIPE_DELAY)
                }
            }
        }

        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    private fun enforceRuntimeHardening(activity: Activity) {
        if (BuildConfig.DEBUG) return

        activity.window?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        if (securityViolationTriggered) return
        if (!SecurityChecker.isEnvironmentCompromised(activity)) return

        securityViolationTriggered = true
        lockVault()
        activity.finishAffinity()
        Handler(Looper.getMainLooper()).post {
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }
}
