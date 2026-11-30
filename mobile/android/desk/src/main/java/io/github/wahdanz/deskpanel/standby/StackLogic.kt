package io.github.wahdanz.deskpanel.standby

/**
 * Track 03 — Pure Smart Stack selection logic for Today view's two independent widget stacks.
 *
 * Priority order (when stack is in SMART mode and manual pick has expired):
 *   1. Meeting starting within 10 minutes or currently running ("meeting")
 *   2. Claude Code session waiting for user input ("claude")
 *   3. Focus timer actively running ("focus")
 *   4. Music playing on Mac or phone ("mac_music" / "music")
 *   5. First card in the stack
 *
 * MANUAL and PINNED modes are never overridden automatically.
 */
enum class StackMode { SMART, MANUAL, PINNED }

data class StackSignals(
    val meetingSoonOrActive: Boolean = false,
    val claudeNeedsInput: Boolean = false,
    val focusRunning: Boolean = false,
    val macMusicPlaying: Boolean = false,
    val phoneMusicPlaying: Boolean = false,
)

data class StackState(
    val cards: List<String>,
    val mode: StackMode = StackMode.SMART,
    val selectedCard: String? = null,
    val manualUntilMs: Long = 0L,
)

object StackLogic {
    const val MANUAL_RETENTION_MS = 120_000L

    fun top(state: StackState, signals: StackSignals, nowMs: Long): String? {
        if (state.cards.isEmpty()) return null
        val validSelection = state.selectedCard?.takeIf { it in state.cards }
        if (state.mode == StackMode.PINNED || state.mode == StackMode.MANUAL) {
            return validSelection ?: state.cards.first()
        }
        if (validSelection != null && nowMs < state.manualUntilMs) {
            return validSelection
        }
        val candidates = buildList {
            if (signals.meetingSoonOrActive) add("meeting")
            if (signals.claudeNeedsInput) add("claude")
            if (signals.focusRunning) add("focus")
            if (signals.macMusicPlaying) add("mac_music")
            if (signals.phoneMusicPlaying) add("music")
        }
        return candidates.firstOrNull { it in state.cards } ?: state.cards.first()
    }

    fun userPicked(state: StackState, cardId: String, nowMs: Long): StackState =
        if (cardId in state.cards) {
            state.copy(selectedCard = cardId, manualUntilMs = nowMs + MANUAL_RETENTION_MS)
        } else {
            state
        }
}
