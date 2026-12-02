package io.github.wahdanz.intelligence

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

data class DeviceCapabilities(
    val model: String,
    val socModel: String,
    val androidVersion: String,
    val apiLevel: Int,
    val cpuCores: Int,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val supportedAbis: List<String>,
    val hasHexagonFastRpc: Boolean,
    val hasQnnRuntimeLibs: Boolean,
    val availableBackends: List<InferenceBackend>,
    val recommendedProfile: PerformanceProfile,
)

/**
 * Probes device hardware and runtime libraries without assuming NPU availability.
 * On Qualcomm Snapdragon SoCs, `libcdsprpc.so` indicates Hexagon FastRPC presence,
 * while actual QNN HTP execution additionally requires bundled `libQnnHtp.so` libraries.
 */
object DeviceCapabilityDetector {
    fun detect(context: Context): DeviceCapabilities {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / 1_048_576L
        val availRamMb = memInfo.availMem / 1_048_576L
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(2)
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.orEmpty().ifBlank { Build.HARDWARE.orEmpty() }
        } else {
            Build.HARDWARE.orEmpty()
        }

        val hasFastRpc = File("/vendor/lib64/libcdsprpc.so").exists() ||
            File("/system/vendor/lib64/libcdsprpc.so").exists()
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val hasQnnLibs = File(nativeLibDir, "libQnnHtp.so").exists() ||
            File("/vendor/lib64/libQnnHtp.so").exists()

        val backends = buildList {
            add(InferenceBackend.CPU)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                add(InferenceBackend.NNAPI)
            }
            if (hasFastRpc && hasQnnLibs) {
                add(InferenceBackend.QNN)
            }
        }

        val recommended = when {
            totalRamMb >= 6_000L && cores >= 8 -> PerformanceProfile.BALANCED
            totalRamMb >= 4_000L -> PerformanceProfile.EFFICIENCY
            else -> PerformanceProfile.EFFICIENCY
        }

        return DeviceCapabilities(
            model = Build.MODEL.orEmpty().ifBlank { "Android" },
            socModel = soc,
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            apiLevel = Build.VERSION.SDK_INT,
            cpuCores = cores,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            hasHexagonFastRpc = hasFastRpc,
            hasQnnRuntimeLibs = hasQnnLibs,
            availableBackends = backends,
            recommendedProfile = recommended,
        )
    }

    fun thermalStatusLabel(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "unsupported"
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return "unknown"
        return when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "none"
            PowerManager.THERMAL_STATUS_LIGHT -> "light"
            PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
            PowerManager.THERMAL_STATUS_SEVERE -> "severe"
            PowerManager.THERMAL_STATUS_CRITICAL -> "critical"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "emergency"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "shutdown"
            else -> "unknown"
        }
    }
}
