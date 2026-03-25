package com.game.puzzle2048

import android.content.Context
import com.game.puzzle2048.camera.PhotoEditorActivity
import com.game.puzzle2048.crypto.BiometricHelper
import com.game.puzzle2048.crypto.CryptoManager
import com.game.puzzle2048.crypto.VaultPasswordBridge
import com.game.puzzle2048.storage.VaultDatabase
import com.game.puzzle2048.storage.VaultStorage
import java.io.File

object PanicWipe {

    private val vaultSharedPrefs = listOf(
        "vault_settings",
        "vault_secure_creds",
        "vault_biometric",
        "vault_auth_guard",
        "vault_db_prefs",
        "vault_prefs",
        "_sc"
    )

    private val vaultDatabases = listOf(
        "vault_enc.db",
        "vault.db"
    )

    suspend fun execute(context: Context) {
        try { App.lockVault() } catch (_: Exception) {}
        try { VaultPasswordBridge.clear() } catch (_: Exception) {}
        try { BiometricHelper(context).clearSavedPassword() } catch (_: Exception) {}
        try {
            PhotoEditorActivity.pendingPhotoBytes = null
            PhotoEditorActivity.pendingLocation = null
            PhotoEditorActivity.pendingAddress = null
        } catch (_: Exception) {}

        try { VaultDatabase.closeInstance() } catch (_: Exception) {}

        try {
            val storage = VaultStorage(context)
            storage.clearAll()
        } catch (_: Exception) {}

        try {
            val crypto = CryptoManager(context)
            crypto.clearVault()
        } catch (_: Exception) {}

        for (prefsName in vaultSharedPrefs) {
            try { context.deleteSharedPreferences(prefsName) } catch (_: Exception) {}
        }

        for (databaseName in vaultDatabases) {
            deleteDatabaseFiles(context, databaseName)
        }

        deleteDirectoryContents(context.filesDir)
        deleteDirectoryContents(context.cacheDir)
        deleteDirectoryContents(context.codeCacheDir)
        deleteDirectoryContents(context.noBackupFilesDir)
        context.externalCacheDir?.let(::deleteDirectoryContents)
    }

    private fun deleteDatabaseFiles(context: Context, name: String) {
        try { context.deleteDatabase(name) } catch (_ : Exception) {}
        val path = context.getDatabasePath(name)
        try { path.delete() } catch (_: Exception) {}
        try { File(path.absolutePath + "-journal").delete() } catch (_: Exception) {}
        try { File(path.absolutePath + "-wal").delete() } catch (_: Exception) {}
        try { File(path.absolutePath + "-shm").delete() } catch (_: Exception) {}
    }

    private fun deleteDirectoryContents(dir: File?) {
        if (dir == null || !dir.exists()) return
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                deleteDirectoryContents(child)
            }
            try { child.delete() } catch (_: Exception) {}
        }
    }
}
