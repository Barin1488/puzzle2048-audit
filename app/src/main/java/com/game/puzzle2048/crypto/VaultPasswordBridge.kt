package com.game.puzzle2048.crypto

import javax.crypto.spec.SecretKeySpec

/**
 * In-memory transfer of vault password between Activities.
 * Avoids passing password through Intent extras (which Android may log).
 *
 * Usage:
 *   Sender: VaultPasswordBridge.deposit(password)
 *   Receiver: val pw = VaultPasswordBridge.withdraw()
 *
 * withdraw() clears the value — single-use, not replayable.
 */
object VaultPasswordBridge {

    @Volatile
    private var pending: String? = null

    @Volatile
    private var pendingKey: SecretKeySpec? = null

    /** Store password for the next Activity to pick up */
    fun deposit(password: String) {
        pending = password
    }

    /** Store master key for the next Activity to pick up */
    fun depositKey(key: SecretKeySpec) {
        pendingKey = key
    }

    /** Retrieve and clear the stored password (single-use) */
    fun withdraw(): String? {
        val pw = pending
        pending = null
        return pw
    }

    /** Retrieve and clear the stored master key (single-use) */
    fun withdrawKey(): SecretKeySpec? {
        val key = pendingKey
        pendingKey = null
        return key
    }

    /** Force-clear (called from PanicWipe / lockVault) */
    fun clear() {
        pending = null
        pendingKey = null
    }
}
