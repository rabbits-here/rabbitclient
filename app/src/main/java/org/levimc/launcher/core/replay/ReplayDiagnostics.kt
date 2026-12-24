package org.levimc.launcher.core.replay

import android.content.Context
import android.os.Build
import android.util.Log
import org.levimc.launcher.BuildConfig
import java.io.File

/**
 * Device diagnostics for native ReplayCore. The snapshot file and crash log go into the
 * app external files `diagnostics` directory so `adb` can pull them without root.
 * Crash capture is installed only in the `diagnostic` build type.
 */
object ReplayDiagnostics {
    private const val TAG = "RabbitReplay"

    @JvmStatic
    fun directory(context: Context): File =
        context.applicationContext.getExternalFilesDir("diagnostics")
            ?: File(context.applicationContext.filesDir, "diagnostics")

    @JvmStatic
    fun writeSnapshot(context: Context, reason: String): Boolean {
        val outDir = directory(context)
        if (!outDir.isDirectory && !outDir.mkdirs() && !outDir.isDirectory) {
            Log.w(TAG, "diagnostics directory unavailable reason=$reason")
            return false
        }
        val path = File(outDir, "rabbit-replay-status.txt").absolutePath
        val ok = NativeReplayCore.available &&
            runCatching { NativeReplayCore.nativeWriteDiagnostics(path) }.getOrElse { false }
        Log.i(
            TAG,
            "snapshot reason=$reason ok=$ok buildType=${BuildConfig.BUILD_TYPE} " +
                "appVersion=${BuildConfig.VERSION_NAME} device=${Build.MODEL} " +
                "android=${Build.VERSION.RELEASE} api=${Build.VERSION.SDK_INT} " +
                "abis=${Build.SUPPORTED_ABIS.joinToString(",")} path=$path"
        )
        return ok
    }

    @JvmStatic
    fun installCrashHandler(context: Context) {
        if (BuildConfig.BUILD_TYPE != "diagnostic") return
        if (!NativeReplayCore.available) {
            Log.w(TAG, "crash handler skipped: native library unavailable")
            return
        }
        val outDir = directory(context)
        if (!outDir.isDirectory && !outDir.mkdirs() && !outDir.isDirectory) {
            Log.w(TAG, "crash handler skipped: diagnostics directory unavailable")
            return
        }
        val path = File(outDir, "rabbit-replay-crash.log").absolutePath
        val ok = runCatching { NativeReplayCore.nativeInstallCrashHandler(path) }.getOrElse { false }
        Log.i(TAG, "crash handler request ok=$ok path=$path")
    }

    @JvmStatic
    fun logBootstrap(context: Context, reason: String, detail: String = "") {
        Log.i(
            TAG,
            "bootstrap reason=$reason detail=$detail buildType=${BuildConfig.BUILD_TYPE} " +
                "appVersion=${BuildConfig.VERSION_NAME} device=${Build.MODEL} " +
                "android=${Build.VERSION.RELEASE} api=${Build.VERSION.SDK_INT} " +
                "abis=${Build.SUPPORTED_ABIS.joinToString(",")}"
        )
    }
}
