package io.github.wahdanz.deskpanel.data

data class NoteItem(val id: Long, val text: String, val done: Boolean)

/** Pomodoro: focus, then a break. endsAt in ms; IDLE has no end. */
data class Pomodoro(val phase: Phase = Phase.IDLE, val endsAt: Long = 0L) {
    enum class Phase { IDLE, FOCUS, BREAK }
}
