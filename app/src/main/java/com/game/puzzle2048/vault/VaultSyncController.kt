package com.game.puzzle2048.vault

interface VaultSyncController {
    fun startNetworkMonitoring()

    fun stopNetworkMonitoring()

    suspend fun syncPendingPhotos()
}