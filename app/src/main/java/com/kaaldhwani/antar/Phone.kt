package com.kaaldhwani.antar

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.system.Os
import com.kaaldhwani.antar.engine.DeviceFacts
import com.kaaldhwani.antar.engine.MemorySample
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everything the app reads from Android about the phone itself. */
class Phone(private val context: Context) {
    private val activity = context.getSystemService(ActivityManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val network = context.getSystemService(ConnectivityManager::class.java)

    fun facts() = memoryInfo().let {
        DeviceFacts(
            model = Build.MODEL,
            soc = Build.SOC_MODEL,
            totalMb = mb(it.totalMem),
            availableMb = mb(it.availMem),
            lowMemoryMb = mb(it.threshold),
            npuLibrary = File(context.applicationInfo.nativeLibraryDir, NPU_LIBRARY).exists()
        )
    }

    fun memory(): MemorySample {
        val status = readStatus()
        return memoryInfo().let { MemorySample(mb(it.availMem), status("VmSwap"), status("VmRSS"), it.lowMemory) }
    }

    fun thermalStatus() = power.currentThermalStatus

    private var forecastAt = 0L
    private var forecast = 0f

    /** How warm Android expects the phone to be in ten seconds; 1.0 is where it slows the phone hard. 0 if unknown. */
    @Synchronized
    fun thermalForecast(): Float {
        val now = SystemClock.elapsedRealtime()
        // Android wants to be asked every ten seconds at most, by the whole app, and may give no answer otherwise.
        if (now - forecastAt >= FORECAST_EVERY_MS) {
            forecastAt = now
            power.getThermalHeadroom(FORECAST_S).takeIf { !it.isNaN() }?.let { forecast = it }
        }
        return forecast
    }

    fun freeStorage() = StatFs(context.filesDir.path).availableBytes

    fun totalStorage() = StatFs(context.filesDir.path).totalBytes

    fun appVersion() = packageInfo().versionName

    private fun packageInfo() = context.packageManager.getPackageInfo(context.packageName, 0)

    fun appFacts() = packageInfo().let {
        AppFacts(
            version = it.versionName.orEmpty(),
            number = it.longVersionCode,
            made = BuildConfig.MADE,
            installed = Instant.ofEpochMilli(it.lastUpdateTime).atZone(ZoneId.systemDefault()).format(installTime),
            id = it.packageName
        )
    }

    /** [graphics]: what the engine's library says of the graphics chip and its driver, line by line. */
    fun system(graphics: List<String>) = Os.uname().let {
        SystemFacts(
            phone = Build.MODEL,
            chip = Build.SOC_MODEL,
            android = "${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}",
            build = Build.DISPLAY,
            securityUpdate = Build.VERSION.SECURITY_PATCH,
            kernel = it.release,
            kernelBuilt = it.version,
            graphics = graphics
        )
    }

    /** Null when the download may run, else what it is waiting for. */
    fun downloadBlocker(allowMobileData: Boolean): String? {
        val caps = network.getNetworkCapabilities(network.activeNetwork)
        return when {
            caps == null || !caps.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_INTERNET
            ) -> "Waiting for a connection"

            !allowMobileData && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ->
                "Waiting for Wi-Fi"

            else -> null
        }
    }

    /** Why Android last closed the app, when it did so for a reason worth knowing. */
    fun lastExit(): String? = exits(1).firstOrNull()?.let(::reason)

    fun wasClosedForMemory() = exits(1).firstOrNull()?.reason == ApplicationExitInfo.REASON_LOW_MEMORY

    /** The last times the app was closed, newest first, for the report. */
    fun recentExits(): List<String> = exits(REPORTED_EXITS).map {
        val at = Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).format(exitTime)
        "$at ${reason(it) ?: "Closed normally (${it.reason})"}, using ${it.rss / 1024} MB, importance ${it.importance}"
    }

    private fun exits(count: Int) = activity.getHistoricalProcessExitReasons(context.packageName, 0, count)

    private fun reason(exit: ApplicationExitInfo): String? = exit.let {
        when (it.reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Android closed Antar to free memory"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "The engine crashed (${it.description ?: "no detail"})"
            ApplicationExitInfo.REASON_CRASH -> "The app crashed (${it.description ?: "no detail"})"
            ApplicationExitInfo.REASON_ANR -> "The app stopped responding"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android closed Antar for using too much"
            ApplicationExitInfo.REASON_SIGNALED -> "Antar was stopped by signal ${it.status}"
            else -> null
        }
    }

    private fun memoryInfo() = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)

    private fun mb(bytes: Long) = (bytes shr 20).toInt()

    private fun readStatus(): (String) -> Int {
        // Only Linux has it, and the tests run on Windows too.
        val lines = File("/proc/self/status").takeIf { it.exists() }?.readLines().orEmpty()
        return { key ->
            val kb = lines.firstOrNull { it.startsWith("$key:") }?.filter(Char::isDigit)?.toIntOrNull() ?: 0
            kb / 1024
        }
    }

    private companion object {
        const val REPORTED_EXITS = 8
        val exitTime: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        val installTime: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)
        const val NPU_LIBRARY = "libhmx_prefill_skel.so"
        const val FORECAST_S = 10
        const val FORECAST_EVERY_MS = 10_000L
    }
}
