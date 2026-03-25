package com.game.puzzle2048

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import com.game.puzzle2048.crypto.SecurityChecker
import com.game.puzzle2048.location.LocationWarmupManager
import com.game.puzzle2048.crypto.VaultPasswordBridge
import javax.crypto.spec.SecretKeySpec

class App : Application() {

    companion object {
        private const val DEFAULT_AUTO_LOCK_TIMEOUT = 5 * 60 * 1000L
        private const val BACKGROUND_WIPE_DELAY = 30_000L

        private const val PREFS_NAME = "vault_settings"

        @Volatile
        var cachedMasterKey: SecretKeySpec? = null
            private set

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

        fun setAutoLockTimeout(minutes: Int) {
            autoLockTimeout = minutes * 60 * 1000L
        }

        fun cacheCredentials(key: SecretKeySpec, @Suppress("UNUSED_PARAMETER") password: String) {
            cachedKeyBytes = key.encoded.copyOf()
            cachedMasterKey = key
            cachedPassword = null
            lastInteractionTime = System.currentTimeMillis()
        }

        fun resetAutoLockTimer() {
            lastInteractionTime = System.currentTimeMillis()
        }

        fun isAutoLockExpired(): Boolean {
            if (cachedMasterKey == null) return true
            return System.currentTimeMillis() - lastInteractionTime > autoLockTimeout
        }

        fun lockVault() {
            try {
                cachedKeyBytes?.let { java.util.Arrays.fill(it, 0.toByte()) }
            } catch (_: Exception) {}
            cachedKeyBytes = null
            cachedMasterKey = null
            cachedPassword = null
            VaultPasswordBridge.clear()
            lastInteractionTime = 0L
        }

        fun isVaultUnlocked(): Boolean = cachedMasterKey != null
    }

    private var foregroundActivityCount = 0
    private var securityViolationTriggered = false
    private val backgroundWipeHandler = Handler(Looper.getMainLooper())
    private var backgroundWipeRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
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

    private inner class VaultLifecycleCallbacks : ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            foregroundActivityCount++
            enforceRuntimeHardening(activity)
            LocationWarmupManager.start(activity.applicationContext)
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
