package com.game.puzzle2048.crypto

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object DemoLimiter {

    private const val MAX_SENDS = 20
    private const val PREFS_NAME = "_dl"
    private const val KEY_COUNT = "_c"
    private const val KEY_HMAC = "_h"
    private const val KEY_TS = "_t"

    private fun getPrefs(context: Context): SharedPreferences {
        val mk = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context, PREFS_NAME, mk,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun getDeviceSeed(context: Context): ByteArray {
        val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "x"
        val pkg = context.packageName
        return MessageDigest.getInstance("SHA-256").digest("$id:$pkg".toByteArray())
    }

    private fun computeHmac(seed: ByteArray, count: Int, ts: Long): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(seed, "HmacSHA256"))
        val data = "$count:$ts".toByteArray()
        return mac.doFinal(data).joinToString("") { "%02x".format(it) }
    }

    fun canSend(context: Context): Boolean {
        if (!com.game.puzzle2048.BuildConfig.IS_DEMO) return true
        return getSentCount(context) < MAX_SENDS
    }

    fun getSentCount(context: Context): Int {
        val prefs = getPrefs(context)
        val count = prefs.getInt(KEY_COUNT, 0)
        val ts = prefs.getLong(KEY_TS, 0L)
        val storedHmac = prefs.getString(KEY_HMAC, "") ?: ""

        if (count == 0 && ts == 0L) return 0

        val expectedHmac = computeHmac(getDeviceSeed(context), count, ts)
        return if (storedHmac == expectedHmac) count else MAX_SENDS
    }

    fun getRemaining(context: Context): Int {
        return (MAX_SENDS - getSentCount(context)).coerceAtLeast(0)
    }

    fun recordSend(context: Context) {
        if (!com.game.puzzle2048.BuildConfig.IS_DEMO) return
        val prefs = getPrefs(context)
        val currentCount = getSentCount(context) + 1
        val ts = System.currentTimeMillis()
        val hmac = computeHmac(getDeviceSeed(context), currentCount, ts)

        prefs.edit()
            .putInt(KEY_COUNT, currentCount)
            .putLong(KEY_TS, ts)
            .putString(KEY_HMAC, hmac)
            .apply()
    }
}
