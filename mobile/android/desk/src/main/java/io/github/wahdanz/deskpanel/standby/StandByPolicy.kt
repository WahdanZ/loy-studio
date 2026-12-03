package io.github.wahdanz.deskpanel.standby

/**
 * Track 03 — Pure StandBy activation & Adaptive Red Night hysteresis state machines.
 *
 * Rules:
 * - Default mode "charging": auto-enters StandBy when landscape + charging.
 * - Mode "always": enters StandBy whenever landscape.
 * - Mode "off": never auto-enters (manual trigger only).
 * - Manual exit suppresses re-entry until the trigger condition resets (e.g. rotated upright
 *   or unplugged in charging mode).
 */
enum class StandByTriggerMode(val key: String) {
    CHARGING("charging"),
    ALWAYS("always"),
    OFF("off");

    companion object {
        fun fromKey(raw: String?): StandByTriggerMode =
            entries.firstOrNull { it.key == raw } ?: CHARGING
    }
}

data class StandByActivationState(
    val active: Boolean = false,
    val manuallyExited: Boolean = false,
)

object StandByPolicy {
    fun shouldTrigger(
        mode: StandByTriggerMode,
        landscape: Boolean,
        charging: Boolean,
        allowPortrait: Boolean = false,
    ): Boolean {
        val orientationOk = landscape || allowPortrait
        return when (mode) {
            StandByTriggerMode.OFF -> false
            StandByTriggerMode.ALWAYS -> orientationOk
            StandByTriggerMode.CHARGING -> orientationOk && charging
        }
    }

    fun step(
        current: StandByActivationState,
        mode: StandByTriggerMode,
        landscape: Boolean,
        charging: Boolean,
        allowPortrait: Boolean = false,
    ): StandByActivationState {
        val triggered = shouldTrigger(mode, landscape, charging, allowPortrait)
        if (!triggered) {
            // Reset manual-exit suppression once the trigger condition clears
            return StandByActivationState(active = false, manuallyExited = false)
        }
        return if (current.manuallyExited) {
            current.copy(active = false)
        } else {
            StandByActivationState(active = true, manuallyExited = false)
        }
    }

    fun manualExit(current: StandByActivationState): StandByActivationState =
        current.copy(active = false, manuallyExited = true)

    fun manualEnter(): StandByActivationState =
        StandByActivationState(active = true, manuallyExited = false)
}

/**
 * Ambient light hysteresis for Adaptive Red Night (proposed thresholds: <5 lux / >15 lux for 20s).
 * Unverified on physical Samsung SM-A175F; falls back to schedule when sensor is absent.
 */
data class NightHysteresisState(
    val isDark: Boolean = false,
    val pendingDark: Boolean? = null,
    val pendingSinceMs: Long = 0L,
)

object NightHysteresis {
    const val ENTER_DARK_LUX = 5f
    const val EXIT_DARK_LUX = 15f
    const val HOLD_MS = 20_000L

    fun update(state: NightHysteresisState, lux: Float, nowMs: Long): NightHysteresisState {
        val wantDark: Boolean? = when {
            !state.isDark && lux < ENTER_DARK_LUX -> true
            state.isDark && lux > EXIT_DARK_LUX -> false
            else -> null
        }
        if (wantDark == null) {
            return state.copy(pendingDark = null, pendingSinceMs = 0L)
        }
        if (state.pendingDark != wantDark) {
            return state.copy(pendingDark = wantDark, pendingSinceMs = nowMs)
        }
        return if (nowMs - state.pendingSinceMs >= HOLD_MS) {
            NightHysteresisState(isDark = wantDark, pendingDark = null, pendingSinceMs = 0L)
        } else {
            state
        }
    }
}
