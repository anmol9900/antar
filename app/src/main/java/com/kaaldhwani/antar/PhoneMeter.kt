package com.kaaldhwani.antar

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.kaaldhwani.antar.bench.Climate
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

typealias Facts = List<Pair<String, Any?>>

/**
 * Measures what the app does to the phone, for the test report. It reads only what Android shows every app about
 * itself and the phone; what a phone keeps to itself (often the graphics chip's load) is simply left out.
 */
class PhoneMeter(
    private val context: Context,
    /** Android's forecast of the heat, 0 if unknown. The whole app asks for it in one place; see [Phone]. */
    private val forecast: () -> Float
) {
    private val activity = context.getSystemService(ActivityManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val battery = context.getSystemService(BatteryManager::class.java)
    private val usage = context.getSystemService(UsageStatsManager::class.java)
    private val cores = Runtime.getRuntime().availableProcessors()

    private class Mark(val at: Long, val cpuMs: Long, val readBytes: Long, val faults: Long)

    private var last = mark()

    /** Everything right now. Rates (processor, storage, page faults) are since the previous call. */
    @Synchronized
    fun sample(): Facts {
        val before = last
        val after = mark().also { last = it }
        val seconds = ((after.at - before.at) / 1000.0).coerceAtLeast(0.001)
        val rates = listOf(
            // 100% is one core working flat out.
            "cpu" to "${((after.cpuMs - before.cpuMs) / 10 / seconds).toInt()}%",
            "read_mb_s" to ((after.readBytes - before.readBytes) / 1e6 / seconds).toInt(),
            "major_faults" to after.faults - before.faults
        )
        return memory() + heatAndPower() + rates + chips()
    }

    private fun mark() = Mark(
        SystemClock.elapsedRealtime(),
        Process.getElapsedCpuTime(),
        number(read("/proc/self/io"), "read_bytes") ?: 0,
        majorFaults(read("/proc/self/stat"))
    )

    private fun memory(): Facts {
        val info = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        val own = read("/proc/self/status")
        val all = read("/proc/meminfo")
        fun mb(text: String, key: String) = number(text, key)?.let { it / 1024 }
        return listOf(
            "free_mb" to (info.availMem shr 20),
            "low_memory" to info.lowMemory.takeIf { it },
            "app_mb" to mb(own, "VmRSS"),
            "app_private_mb" to mb(own, "RssAnon"),
            "app_shared_mb" to mb(own, "RssShmem"),
            "app_swapped_mb" to mb(own, "VmSwap"),
            "phone_cached_mb" to mb(all, "Cached"),
            "phone_swap_free_mb" to mb(all, "SwapFree")
        )
    }

    private fun heatAndPower(): Facts {
        val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return listOf(
            "heat" to power.currentThermalStatus,
            // 1.0 is where Android starts to slow the phone.
            "headroom" to forecast().takeIf { it > 0 }?.let { "%.2f".format(it) },
            "battery" to b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)?.let { "$it%" },
            "battery_c" to b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.let { it / 10.0 },
            "volts" to b?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)?.let { "%.2f".format(it / 1000.0) },
            // As the phone reports it: some give thousandths, some millionths of an amp; signs differ too.
            "current_raw" to battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW).known(),
            "charge_uah" to battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).known(),
            "plugged" to b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)?.let { it != 0 }
        )
    }

    private fun Long.known() = takeIf { it != Long.MIN_VALUE && it != 0L }

    /** Heat, battery and chip speed right now, for the ten-minute test. */
    fun climate(): Climate {
        val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val cpu = (0 until cores).mapNotNull {
            read("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq").trim().toLongOrNull()
        }.maxOrNull()
        return Climate(
            power.currentThermalStatus,
            forecast().takeIf { it > 0 },
            b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)?.takeIf { it >= 0 },
            b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.let { it / 10.0 },
            read("/sys/class/kgsl/kgsl-3d0/gpuclk").trim().toLongOrNull()?.let { it / 1_000_000 },
            cpu?.let { it / 1000 }
        )
    }

    private fun chips(): Facts {
        val mhz = (0 until cores).map {
            read("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq").trim().toLongOrNull()?.let { khz ->
                khz /
                    1000
            }
        }
        return listOf(
            "cpu_mhz" to mhz.joinToString("/") { it?.toString() ?: "-" }.takeIf { mhz.any { f -> f != null } },
            "gpu" to read("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage").filterNot(Char::isWhitespace).ifEmpty {
                null
            },
            "gpu_mhz" to read("/sys/class/kgsl/kgsl-3d0/gpuclk").trim().toLongOrNull()?.let { it / 1_000_000 }
        )
    }

    fun batterySaver() = power.isPowerSaveMode

    /** What Android's battery saving does to this app. */
    fun batterySaving(): Facts = listOf(
        "Battery saver on" to power.isPowerSaveMode,
        "Exempt from battery optimisation" to power.isIgnoringBatteryOptimizations(context.packageName),
        "Restricted in the background" to activity.isBackgroundRestricted,
        "Standby group" to when (val b = usage.appStandbyBucket) {
            UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "active"
            UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "used often"
            UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "used regularly"
            UsageStatsManager.STANDBY_BUCKET_RARE -> "rarely used"
            UsageStatsManager.STANDBY_BUCKET_RESTRICTED -> "restricted"
            else -> "exempt or unknown ($b)"
        }
    )

    /** What Android wrote down about the last crash or freeze, cut to the part that says where it happened. */
    fun crashTrace(): String {
        val exit = activity.getHistoricalProcessExitReasons(context.packageName, 0, 0).firstOrNull {
            it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || it.reason == ApplicationExitInfo.REASON_ANR
        } ?: return ""
        val bytes = try {
            exit.traceInputStream?.use { it.readBytes() }
        } catch (_: IOException) {
            null
        } ?: return ""
        val text = if (exit.reason == ApplicationExitInfo.REASON_ANR) {
            bytes.decodeToString()
        } else {
            Tombstone.describe(bytes)
        }
        return text.take(TRACE_CHARS)
    }

    /** The app's own warnings and errors from Android's log. Android shows an app only its own lines. */
    fun systemLog(): String = try {
        val p = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "300", "*:W").redirectErrorStream(true).start()
        val text = p.inputStream.bufferedReader().use { it.readText() }
        if (!p.waitFor(5, TimeUnit.SECONDS)) p.destroy()
        text.takeLast(SYSTEM_LOG_CHARS)
    } catch (e: IOException) {
        "Not available: ${e.message}"
    }

    companion object {
        private const val TRACE_CHARS = 12_000
        private const val SYSTEM_LOG_CHARS = 24_000

        private fun read(path: String) = try {
            File(path).readText()
        } catch (_: IOException) {
            ""
        }

        /** The number after "key:" in the kernel's lists. */
        fun number(text: String, key: String): Long? = text.lineSequence().firstOrNull { it.startsWith("$key:") }
            ?.substringAfter(':')?.trim()?.substringBefore(' ')?.toLongOrNull()

        /** Reads from storage that had to be waited for. The app's name can hold spaces, so count from its bracket. */
        fun majorFaults(stat: String): Long =
            stat.substringAfterLast(") ", "").split(' ').getOrNull(9)?.toLongOrNull() ?: 0
    }
}
