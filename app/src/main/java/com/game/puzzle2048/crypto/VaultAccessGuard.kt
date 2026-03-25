package com.game.puzzle2048.crypto

import android.content.Context
import android.text.format.DateUtils

data class VaultAccessState(
    val failureCount: Int,
    val lockoutMs: Long,
    val attemptsBeforeNextLock: Int
)

class VaultAccessGuard(context: Context) {

    companion object {
        private const val PREFS_NAME = "vault_auth_guard"
        private const val KEY_FAILURE_COUNT = "failure_count"
        private const val KEY_LAST_FAILURE_AT = "last_failure_at"
        private const val KEY_LOCKED_UNTIL = "locked_until"
        private const val FAILURE_RESET_WINDOW_MS = 12 * 60 * 60 * 1000L
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun remainingLockoutMs(now: Long = System.currentTimeMillis()): Long {
        val lockedUntil = prefs.getLong(KEY_LOCKED_UNTIL, 0L)
        return (lockedUntil - now).coerceAtLeast(0L)
    }

    fun getLockoutMessage(now: Long = System.currentTimeMillis()): String? {
        val remainingMs = remainingLockoutMs(now)
        if (remainingMs <= 0L) return null
        val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
        return "Слишком много попыток. Повторите через ${DateUtils.formatElapsedTime(seconds)}"
    }

    fun recordFailure(now: Long = System.currentTimeMillis()): VaultAccessState {
        var failureCount = prefs.getInt(KEY_FAILURE_COUNT, 0)
        val lastFailureAt = prefs.getLong(KEY_LAST_FAILURE_AT, 0L)
        if (lastFailureAt == 0L || now - lastFailureAt > FAILURE_RESET_WINDOW_MS) {
            failureCount = 0
        }
        failureCount += 1

        val lockoutMs = when {
            failureCount >= 9 -> 12 * 60 * 60 * 1000L
            failureCount >= 7 -> 30 * 60 * 1000L
            failureCount >= 5 -> 5 * 60 * 1000L
            failureCount >= 3 -> 30 * 1000L
            else -> 0L
        }

        prefs.edit().apply {
            putInt(KEY_FAILURE_COUNT, failureCount)
            putLong(KEY_LAST_FAILURE_AT, now)
            if (lockoutMs > 0L) {
                putLong(KEY_LOCKED_UNTIL, now + lockoutMs)
            } else {
                remove(KEY_LOCKED_UNTIL)
            }
        }.apply()

        return VaultAccessState(
            failureCount = failureCount,
            lockoutMs = lockoutMs,
            attemptsBeforeNextLock = attemptsBeforeNextLock(failureCount)
        )
    }

    fun recordSuccess() {
        prefs.edit().clear().apply()
    }

    private fun attemptsBeforeNextLock(failureCount: Int): Int {
        return when {
            failureCount < 3 -> 3 - failureCount
            failureCount < 5 -> 5 - failureCount
            failureCount < 7 -> 7 - failureCount
            failureCount < 9 -> 9 - failureCount
            else -> 0
        }
    }
}