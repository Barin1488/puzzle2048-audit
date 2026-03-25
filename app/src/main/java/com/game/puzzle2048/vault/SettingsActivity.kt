package com.game.puzzle2048.vault

import android.os.Bundle
import android.view.MotionEvent
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import com.game.puzzle2048.App
import com.game.puzzle2048.BuildConfig
import com.game.puzzle2048.R
import com.google.android.material.appbar.MaterialToolbar

class SettingsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_PASSWORD = "password"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!BuildConfig.IS_DEMO) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }

        setContentView(R.layout.activity_settings)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener {
            finish()
        }

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.settingsContainer, SettingsFragment())
                .commit()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        App.resetAutoLockTimer()
        return super.dispatchTouchEvent(ev)
    }

    override fun onResume() {
        super.onResume()
        if (App.isAutoLockExpired()) {
            App.lockVault()
            finish()
            return
        }
        App.resetAutoLockTimer()
    }
}
