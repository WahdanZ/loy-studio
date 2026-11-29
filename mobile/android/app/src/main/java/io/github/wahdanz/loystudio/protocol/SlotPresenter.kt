package io.github.wahdanz.loystudio.protocol

/** The slot map (CLAUDE.md #3/#4; same values as app/server.py and localapi/server.js). */
object Slots {
    val LIVE = listOf(1, 2)
    const val ALERT = 3
}

/** What the presenter needs to know and keeps up to date. */
data class PanelState(
    var activeSlot: Int = 1,
    var tempAlertActive: Boolean = false,
    var inModalMode: Boolean = false,
    var powerOn: Boolean = true,
    var width: Int = 64,
    var height: Int = 64,
)

/**
 * Native twin of present() in localapi/server.js (the one path for live content, CLAUDE.md #3):
 * upload silently to the hidden slot, then switch with dispatch + pgm_play(model=1, index=slot-1)
 * (pgm_play selects by list position, CLAUDE.md #6). Live slots are always Flash (dataSave=0);
 * a RAM alert in Slot 3 is ended after the switch, so the panel never flashes.
 *
 * Call while holding the display session (DisplayHub.runNative).
 */
object SlotPresenter {
    fun presentGif(t: StopAndWaitTransport, s: PanelState, gif: ByteArray): Int =
        present(t, s) { slot, startSno ->
            Commands.gifProgramFrames(gif, s.width, s.height, programId = slot, startSno = startSno, showNow = false, dataSave = 0)
        }

    fun present(t: StopAndWaitTransport, s: PanelState, build: (slot: Int, startSno: Int) -> List<ByteArray>): Int {
        exitModalMode(t, s)
        val alertWasActive = s.tempAlertActive
        val slot = if (s.activeSlot == Slots.LIVE[0]) Slots.LIVE[1] else Slots.LIVE[0]
        try {
            val frames = build(slot, t.nextSno())
            t.reserveSnos(frames)
            t.sendFrames(frames)
            t.command(Commands.dispatchProgram(slot, sno = t.nextSno()))
            t.command(Commands.pgmPlay(1, (slot - 1) and 0xFF, sno = t.nextSno()))
        } catch (e: Exception) {
            if (alertWasActive) endTempAlert(t, s, restorePrevious = true)
            throw e
        }
        s.activeSlot = slot
        if (alertWasActive) endTempAlert(t, s, restorePrevious = false)
        return slot
    }

    /**
     * Show a temporary alert from RAM Slot 3 (port of _flash_temporary_gif in app/server.py). The live
     * slots are never touched, so ending it is a switch back + deleting Slot 3 ([endTempAlert]).
     * CLAUDE.md #6: never write RAM over a Flash program, so Slot 3 is cleared first unless it already
     * holds our RAM alert.
     */
    fun flashGif(t: StopAndWaitTransport, s: PanelState, gif: ByteArray) {
        exitModalMode(t, s)
        if (!s.powerOn) {
            t.command(Commands.setPower(true, t.nextSno()))
            s.powerOn = true
        }
        if (!s.tempAlertActive) t.command(Commands.deletePrograms(listOf(Slots.ALERT), t.nextSno()))
        val frames = Commands.gifProgramFrames(gif, s.width, s.height, programId = Slots.ALERT, startSno = t.nextSno(), showNow = false, dataSave = 1)
        t.reserveSnos(frames)
        t.sendFrames(frames)
        t.command(Commands.dispatchProgram(Slots.ALERT, sno = t.nextSno()))
        t.command(Commands.pgmPlay(1, (Slots.ALERT - 1) and 0xFF, sno = t.nextSno()))
        s.tempAlertActive = true
    }

    /** Leave a built-in game/modal mode before showing a program (best effort). */
    fun exitModalMode(t: StopAndWaitTransport, s: PanelState) {
        if (!s.inModalMode) return
        runCatching { t.command(Commands.gameAction(Commands.GAME_EXIT, t.nextSno())) }
        s.inModalMode = false
    }

    /** End a RAM Slot 3 alert: switch back first (if asked), then delete Slot 3: no flicker. */
    fun endTempAlert(t: StopAndWaitTransport, s: PanelState, restorePrevious: Boolean) {
        if (!s.tempAlertActive) return
        runCatching {
            if (restorePrevious) {
                t.command(Commands.dispatchProgram(s.activeSlot, sno = t.nextSno()))
                t.command(Commands.pgmPlay(1, (s.activeSlot - 1) and 0xFF, sno = t.nextSno()))
            }
            t.command(Commands.deletePrograms(listOf(Slots.ALERT), t.nextSno()))
        }
        s.tempAlertActive = false
    }
}
