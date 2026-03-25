package com.game.puzzle2048.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.game.puzzle2048.vault.VaultSyncController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.crypto.spec.SecretKeySpec

/**
 * Менеджер синхронизации.
 * Отслеживает состояние сети, отправляет pending-фото в Telegram при появлении интернета.
 * 5 попыток с экспоненциальным backoff (30, 60, 120, 240, 480 сек).
 */
class SyncManager(
    private val context: Context,
    private val masterKey: SecretKeySpec? = null
) : VaultSyncController {
    companion object {
        private const val TAG = "SyncManager"
        private val syncMutex = Mutex()
    }

    private val telegramUpdateService = TelegramUpdateService(context)
    private val photoDeliveryService = PhotoDeliveryService(context, masterKey)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Начать мониторинг сети */
    override fun startNetworkMonitoring() {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { syncPendingPhotos() }
            }
        }

        connectivityManager.registerNetworkCallback(request, networkCallback!!)
        if (isNetworkAvailable()) {
            scope.launch { syncPendingPhotos() }
        }
    }

    /** Остановить мониторинг */
    override fun stopNetworkMonitoring() {
        networkCallback?.let {
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(it)
            } catch (_: Exception) {
            }
        }
        networkCallback = null
    }

    override suspend fun syncPendingPhotos() {
        syncMutex.withLock {
            if (!telegramUpdateService.isConfigured()) {
                Log.d(TAG, "Telegram not configured, skipping sync")
                return
            }

            val key = masterKey
            if (key == null) {
                Log.w(TAG, "Master key is missing, skipping sync")
                return
            }

            val pollResult = telegramUpdateService.pollUpdates(key)
            if (pollResult.downloadedCount > 0 || pollResult.wipeRequested) {
                Log.d(
                    TAG,
                    "Telegram updates downloaded=${pollResult.downloadedCount}, wipeRequested=${pollResult.wipeRequested}"
                )
            }

            if (photoDeliveryService.isNetworkAvailable()) {
                photoDeliveryService.syncPendingDeliveries()
            }
        }
    }

    /** Проверка наличия интернета */
    fun isNetworkAvailable(): Boolean {
        return photoDeliveryService.isNetworkAvailable()
    }
}
