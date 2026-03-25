package com.game.puzzle2048.crypto

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Debug
import android.provider.Settings
import com.game.puzzle2048.BuildConfig
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest

object SecurityChecker {

    fun isEnvironmentCompromised(context: Context): Boolean {
        if (BuildConfig.DEBUG) return false
        return isDebuggable(context) ||
               isDebuggerAttached() ||
               hasTracerPid() ||
             hasTestKeys() ||
               isAdbEnabled(context) ||
             isDeveloperOptionsEnabled(context) ||
               hasFridaServer() ||
             hasSuspiciousProcesses() ||
               hasSuspiciousLibraries() ||
               isEmulator() ||
               isRooted() ||
               isRepackaged(context)
    }

    private fun isDebuggable(context: Context): Boolean {
        // В debug-сборках FLAG_DEBUGGABLE всегда установлен — пропускаем
        if (BuildConfig.DEBUG) return false
        return (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    private fun isDebuggerAttached(): Boolean {
        return Debug.isDebuggerConnected() || Debug.waitingForDebugger()
    }

    private fun hasTracerPid(): Boolean {
        return try {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("TracerPid:") }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.toIntOrNull()
                    ?.let { it > 0 } == true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun isAdbEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    private fun isDeveloperOptionsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        } catch (_: Exception) {
            false
        }
    }

    private fun hasTestKeys(): Boolean {
        return Build.TAGS?.contains("test-keys", ignoreCase = true) == true
    }

    private fun hasFridaServer(): Boolean {
        val ports = intArrayOf(27042, 27043)
        for (port in ports) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 150)
                    return true
                }
            } catch (_: Exception) {
            }
        }
        return false
    }

    private fun hasSuspiciousLibraries(): Boolean {
        val markers = listOf("frida", "gum-js", "xposed", "substrate", "magisk", "riru")
        return try {
            File("/proc/self/maps").useLines { lines ->
                lines.any { line -> markers.any { marker -> line.contains(marker, ignoreCase = true) } }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun hasSuspiciousProcesses(): Boolean {
        val markers = listOf("frida", "gdbserver", "gum-js-loop", "magisk", "xposed", "substrate", "riru", "zygisk")
        return try {
            File("/proc").listFiles()?.any { entry ->
                if (!entry.isDirectory || entry.name.toIntOrNull() == null) return@any false
                val cmdline = runCatching {
                    File(entry, "cmdline").readText()
                }.getOrNull().orEmpty()
                markers.any { marker -> cmdline.contains(marker, ignoreCase = true) }
            } == true
        } catch (_: Exception) {
            false
        }
    }

    private fun isEmulator(): Boolean {
        val indicators = listOf(
            Build.FINGERPRINT.contains("generic", true),
            Build.FINGERPRINT.contains("emulator", true),
            Build.MODEL.contains("Emulator", true),
            Build.MODEL.contains("Android SDK", true),
            Build.MANUFACTURER.contains("Genymotion", true),
            Build.BRAND.startsWith("generic", true),
            Build.DEVICE.startsWith("generic", true),
            Build.PRODUCT.contains("sdk", true),
            Build.HARDWARE.contains("goldfish", true),
            Build.HARDWARE.contains("ranchu", true),
            (Build.BOARD?.lowercase()?.contains("nox") == true),
            (Build.BOOTLOADER?.lowercase() == "unknown"),
            Build.HOST?.contains("Build") == true
        )
        return indicators.count { it } >= 3
    }

    private fun isRooted(): Boolean {
        val paths = arrayOf(
            "/system/app/Superuser.apk",
            "/sbin/su", "/system/bin/su", "/system/xbin/su",
            "/data/local/xbin/su", "/data/local/bin/su",
            "/system/sd/xbin/su", "/system/bin/failsafe/su",
            "/data/local/su", "/su/bin/su",
            "/system/app/SuperSU.apk",
            "/system/app/KingRoot.apk",
            "/system/app/Kinguser.apk"
        )
        for (path in paths) {
            if (File(path).exists()) return true
        }
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("which", "su"))
            val result = process.inputStream.bufferedReader().readLine()
            process.destroy()
            result != null
        } catch (_: Exception) {
            false
        }
    }

    private fun isRepackaged(context: Context): Boolean {
        return try {
            if (context.packageManager.checkSignatures(context.packageName, context.packageName) != PackageManager.SIGNATURE_MATCH) {
                return true
            }
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                ).signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_SIGNATURES
                ).signatures
            }
            if (signatures == null || signatures.isEmpty()) return true
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(signatures[0].toByteArray())
                .joinToString("") { "%02x".format(it) }
            val stored = context.getSharedPreferences("_sc", Context.MODE_PRIVATE)
            val savedSig = stored.getString("_h", null)
            if (savedSig == null) {
                stored.edit().putString("_h", digest).apply()
                false
            } else {
                savedSig != digest
            }
        } catch (_: Exception) {
            false
        }
    }
}
