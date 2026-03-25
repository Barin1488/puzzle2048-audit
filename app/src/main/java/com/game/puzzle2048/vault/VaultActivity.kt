package com.game.puzzle2048.vault

import com.game.puzzle2048.BuildConfig
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.game.puzzle2048.App
import com.game.puzzle2048.R
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.crypto.VaultPasswordBridge
import com.game.puzzle2048.network.SyncManager
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.*
import javax.crypto.spec.SecretKeySpec

/**
 * Экран хранилища: 3 вкладки (Камера, МК, Заметки).
 * Хостит фрагменты через BottomNavigationView.
 */
class VaultActivity : AppCompatActivity(), VaultCameraHost, VaultInboxHost, VaultNotesHost {

    companion object {
        const val EXTRA_PASSWORD = "password"
    }

    var masterKey: SecretKeySpec? = null
        private set
    private var password: String? = null

    val db by lazy { VaultDatabase.getInstance(this) }
    val storage by lazy { VaultStorage(this) }
    val crypto by lazy { CryptoManager(this) }
    override val syncController: VaultSyncController by lazy { SyncManager(this, masterKey) }
    override val photoService by lazy { VaultPhotoService(this, masterKey, syncController) }
    override val inboxService by lazy { VaultInboxService(this, masterKey) }
    override val notesService by lazy { VaultNotesService(this, masterKey) }
    override val importService by lazy { VaultImportService(this) }
    override val hasMasterKey: Boolean
        get() = masterKey != null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var bottomNav: BottomNavigationView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // FLAG_SECURE: запрет скриншотов
        if (!BuildConfig.IS_DEMO) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        }

        setContentView(R.layout.activity_vault)

        masterKey = VaultPasswordBridge.withdrawKey() ?: App.cachedMasterKey
        password = VaultPasswordBridge.withdraw()
        if (masterKey == null) {
            masterKey = password?.let { crypto.getMasterKey(it) }
        }
        if (masterKey == null) { finish(); return }

        if (App.cachedMasterKey == null) {
            App.cacheCredentials(masterKey!!, password.orEmpty())
        }

        setupUI()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val frag = supportFragmentManager.findFragmentById(R.id.fragmentContainer)
                if (frag is CameraFragment && frag.handleBackPress()) return
                finish()
            }
        })
        syncController.startNetworkMonitoring()
        password = null

        if (savedInstanceState == null) {
            switchFragment(CameraFragment())
        }
    }

    private fun setupUI() {
        // Кнопка назад
        findViewById<View>(R.id.btnBack).setOnClickListener {
            finish()
        }

        // Кнопка настроек
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // Нижняя навигация
        bottomNav = findViewById(R.id.bottomNav)
        bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_camera -> switchFragment(CameraFragment())
                R.id.nav_inbox -> switchFragment(InboxFragment())
                R.id.nav_notes -> switchFragment(NotesFragment())
            }
            true
        }
    }

    private fun switchFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }

    /** Авто-блокировка: сброс таймера при любом касании */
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

    override fun onDestroy() {
        super.onDestroy()
        syncController.stopNetworkMonitoring()
        scope.cancel()
    }
}
