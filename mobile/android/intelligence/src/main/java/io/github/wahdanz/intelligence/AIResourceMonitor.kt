package io.github.wahdanz.intelligence

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager

data class ResourceSnapshot(
    val pssRamMb: Int,
    val nativeHeapMb: Int,
    val thermalStatus: Int,
    val thermalLabel: String,
    val batteryPercent: Int,
    val batteryTempC: Float,
    val isCharging: Boolean,
    val advisory: String? = null,
)

/**
 * Samples process memory (PSS), thermal status, and battery state for adaptive throttling
 * and reproducible benchmarking. Never silently switches models; surfaces advisories instead.
 */
class AIResourceMonitor(private val context: Context) {

    fun sample(): ResourceSnapshot {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val pssMb = memInfo.totalPss / 1024
        val nativeHeapMb = (Debug.getNativeHeapAllocatedSize() / 1_048_576L).toInt()

        val thermalCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.currentThermalStatus
                ?: PowerManager.THERMAL_STATUS_NONE
        } else {
            0
        }
        val thermalLabel = DeviceCapabilityDetector.thermalStatusLabel(context)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = tempTenths / 10f
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0

        val advisory = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalCode >= PowerManager.THERMAL_STATUS_SEVERE ->
                "Device is hot ($thermalLabel). Partial updates slowed; consider switching to Efficiency (Whisper Tiny)."
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalCode == PowerManager.THERMAL_STATUS_MODERATE ->
                "Moderate thermal load ($thermalLabel). Reducing partial caption frequency."
            else -> null
        }

        return ResourceSnapshot(
            pssRamMb = pssMb,
            nativeHeapMb = nativeHeapMb,
            thermalStatus = thermalCode,
            thermalLabel = thermalLabel,
            batteryPercent = batteryPct,
            batteryTempC = tempC,
            isCharging = plugged != 0,
            advisory = advisory,
        )
    }

    /** Adaptive multiplier for partial caption interval under thermal pressure. */
    fun partialIntervalMultiplier(snapshot: ResourceSnapshot): Double {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 1.0
        return when {
            snapshot.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> 2.5
            snapshot.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> 1.6
            else -> 1.0
        }
    }
}
