package com.example.capture

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.example.model.PerformanceMode

data class AdaptiveThrottleSnapshot(
    val effectiveIntervalMs: Long,
    val isThermalThrottled: Boolean,
    val isLowMemoryThrottled: Boolean
)

/**
 * Monitors device memory pressure and thermal state so low-end 2-4 GB devices
 * and sustained gaming sessions never drop FPS due to translation overhead.
 */
class DevicePerformanceMonitor(context: Context) {
    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val memoryInfo = ActivityManager.MemoryInfo()

    fun evaluate(
        mode: PerformanceMode,
        adaptiveEnabled: Boolean,
        lastProcessingCostMs: Long
    ): AdaptiveThrottleSnapshot {
        var interval = mode.baseIntervalMs
        if (!adaptiveEnabled) {
            return AdaptiveThrottleSnapshot(interval, false, false)
        }

        var lowMem = false
        var thermal = false

        activityManager?.let { am ->
            am.getMemoryInfo(memoryInfo)
            val availMb = memoryInfo.availMem / (1024L * 1024L)
            val totalMb = memoryInfo.totalMem / (1024L * 1024L)
            if (memoryInfo.lowMemory || availMb < 380L || totalMb <= 3200L && availMb < 550L) {
                lowMem = true
                interval = (interval * 1.6f).toLong().coerceAtMost(2400L)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val status = powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
                thermal = true
                val multiplier = if (status >= PowerManager.THERMAL_STATUS_SEVERE) 2.2f else 1.5f
                interval = (interval * multiplier).toLong().coerceAtLeast(1400L).coerceAtMost(3000L)
            }
        }

        // Self-backpressure if OCR/frame work took longer than 40% of interval
        if (lastProcessingCostMs > interval * 0.4f) {
            interval = (interval + lastProcessingCostMs).coerceAtMost(2600L)
        }

        return AdaptiveThrottleSnapshot(
            effectiveIntervalMs = interval,
            isThermalThrottled = thermal,
            isLowMemoryThrottled = lowMem
        )
    }
}
