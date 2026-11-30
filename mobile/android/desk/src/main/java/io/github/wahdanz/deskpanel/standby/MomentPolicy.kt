package io.github.wahdanz.deskpanel.standby

/**
 * Track 03 & 04 — Priority-based Moment queue (replaces newest-wins-only rule).
 *
 * Supports stable event IDs, priority ordering (1..5), deduplication, expiry,
 * DND/quiet-hours filtering (only priority >= 5 breaks through), dismissal,
 * and exact restoration of the previous page/variation when the queue drains.
 */
enum class MomentSeverity(val priority: Int) {
    INFO(1),
    SUCCESS(2),
    ATTENTION(3),
    ERROR(4),
    URGENT(5),
}

data class MomentEvent(
    val id: String,
    val severity: MomentSeverity,
    val title: String,
    val subtitle: String = "",
    val createdAtMs: Long,
    val expiresAtMs: Long,
)

data class RestorePoint(
    val pageIndex: Int,
    val variationIndex: Int = 0,
)

data class MomentQueueState(
    val items: List<MomentEvent> = emptyList(),
    val dismissedIds: Set<String> = emptySet(),
    val restorePoint: RestorePoint? = null,
) {
    val active: MomentEvent? get() = items.firstOrNull()
}

object MomentPolicy {
    fun enqueue(
        state: MomentQueueState,
        event: MomentEvent,
        nowMs: Long,
        dndOrQuiet: Boolean = false,
        currentPage: RestorePoint? = null,
    ): MomentQueueState {
        if (event.id in state.dismissedIds) return prune(state, nowMs)
        if (event.expiresAtMs <= nowMs) return prune(state, nowMs)
        if (dndOrQuiet && event.severity.priority < MomentSeverity.URGENT.priority) {
            return prune(state, nowMs)
        }
        val alive = state.items.filter { it.expiresAtMs > nowMs && it.id != event.id }
        val sorted = (alive + event).sortedWith(
            compareByDescending<MomentEvent> { it.severity.priority }
                .thenByDescending { it.createdAtMs },
        )
        val restore = state.restorePoint ?: currentPage
        return state.copy(items = sorted, restorePoint = restore)
    }

    fun dismissActive(state: MomentQueueState, nowMs: Long): Pair<MomentQueueState, RestorePoint?> {
        val cur = state.active ?: return state to null
        val nextDismissed = state.dismissedIds + cur.id
        val remaining = state.items.drop(1).filter { it.expiresAtMs > nowMs && it.id !in nextDismissed }
        val restore = if (remaining.isEmpty()) state.restorePoint else null
        val nextState = state.copy(
            items = remaining,
            dismissedIds = nextDismissed,
            restorePoint = if (remaining.isEmpty()) null else state.restorePoint,
        )
        return nextState to restore
    }

    fun prune(state: MomentQueueState, nowMs: Long): MomentQueueState {
        val remaining = state.items.filter { it.expiresAtMs > nowMs && it.id !in state.dismissedIds }
        return state.copy(
            items = remaining,
            restorePoint = if (remaining.isEmpty()) null else state.restorePoint,
        )
    }
}
