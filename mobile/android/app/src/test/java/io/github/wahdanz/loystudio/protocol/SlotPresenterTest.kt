package io.github.wahdanz.loystudio.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Native present(): the same slot rules as localapi/server.js and app/server.py (CLAUDE.md #3, #6). */
class SlotPresenterTest {
    private val gif = concat("GIF89a".toByteArray(), ByteArray(2500) { (it * 7).toByte() })

    private fun setup(): Pair<FakeLink, StopAndWaitTransport> {
        val link = FakeLink()
        val t = StopAndWaitTransport(link, writeDelayMs = 0, retryBackoffMs = 1)
        link.transport = t
        return link to t
    }

    /** First TLV tag and value of a frame's payload. */
    private fun firstTlv(p: Packet): Pair<Int, ByteArray> {
        val (len, used) = decodeTlvLength(p.payload, 1)
        return p.payload.u8(0) to p.payload.copyOfRange(1 + used, 1 + used + len)
    }

    private fun tags(link: FakeLink) = link.frames.map { firstTlv(it).first }

    @Test
    fun uploadsSilentlyToTheHiddenSlotThenSwitches() {
        val (link, t) = setup()
        val s = PanelState(activeSlot = 1)
        assertEquals(2, SlotPresenter.presentGif(t, s, gif))
        assertEquals(2, s.activeSlot)

        // The upload is exactly the golden-tested GIF program for Slot 2, Flash, not shown yet.
        val upload = Commands.gifProgramFrames(gif, 64, 64, programId = 2, startSno = 30000, showNow = false, dataSave = 0)
        assertEquals(concat(upload).toHex(), concat(link.frames.take(upload.size).map { it.raw }).toHex())

        // Then dispatch(2) + pgm_play(model=1, index=1): list position, not slot id.
        val (dTag, dVal) = firstTlv(link.frames[upload.size])
        assertEquals(Tlv.DISPATCH, dTag)
        assertEquals(1, dVal.u8(1)) // 0-based program id of Slot 2
        val (pTag, pVal) = firstTlv(link.frames[upload.size + 1])
        assertEquals(Tlv.PGM_PLAY, pTag)
        assertEquals(listOf(1, 1), listOf(pVal.u8(0), pVal.u8(1)))
        assertEquals(upload.size + 2, link.frames.size)
        // No sno is reused across the upload and the switch.
        assertEquals(link.frames.size, link.frames.map { it.sno }.toSet().size)
    }

    @Test
    fun pingPongsBetweenTheLiveSlots() {
        val (_, t) = setup()
        val s = PanelState(activeSlot = 2)
        val slots = (1..3).map { SlotPresenter.presentGif(t, s, gif) }
        assertEquals(listOf(1, 2, 1), slots)
    }

    @Test
    fun endsARamAlertAfterTheSwitchAndDeletesSlot3() {
        val (link, t) = setup()
        val s = PanelState(activeSlot = 1, tempAlertActive = true)
        SlotPresenter.presentGif(t, s, gif)
        assertFalse(s.tempAlertActive)
        val last = firstTlv(link.frames.last())
        assertEquals(Tlv.DELETE, last.first)
        assertEquals(listOf(0, Slots.ALERT - 1), listOf(last.second.u8(0), last.second.u8(1)))
        // The switch to the new slot comes before the delete (no flash of the factory screen).
        assertEquals(listOf(Tlv.DISPATCH, Tlv.PGM_PLAY, Tlv.DELETE), tags(link).takeLast(3))
    }

    @Test
    fun leavesAGameFirst() {
        val (link, t) = setup()
        val s = PanelState(activeSlot = 1, inModalMode = true)
        SlotPresenter.presentGif(t, s, gif)
        assertEquals(Tlv.GAME, tags(link).first())
        assertEquals(Commands.GAME_EXIT, firstTlv(link.frames.first()).second.u8(0))
        assertFalse(s.inModalMode)
    }

    @Test
    fun aFailedUploadKeepsTheLiveSlotAndRestoresAnAlertedPanel() {
        val link = FakeLink(ackStatus = 3)
        val t = StopAndWaitTransport(link, writeDelayMs = 0, retryBackoffMs = 1).also { link.transport = it }
        val s = PanelState(activeSlot = 1, tempAlertActive = true)
        runCatching { SlotPresenter.presentGif(t, s, gif) }
        assertEquals(1, s.activeSlot)
        assertFalse(s.tempAlertActive)
    }

    @Test
    fun gameActionMatchesPython() {
        val golden = org.json.JSONObject(java.io.File("../../test/fixtures/protocol_golden.json").readText()).getJSONObject("commands")
        assertEquals(golden.getJSONObject("game_left").getString("hex"), Commands.gameAction(Commands.GAME_LEFT).toHex())
        assertEquals(golden.getJSONObject("game_start_unack").getString("hex"), Commands.gameAction(Commands.GAME_START, unack = true).toHex())
    }

    @Test
    fun alertGoesToRamSlot3AndEndsWithoutTouchingTheLiveSlots() {
        val (link, t) = setup()
        val s = PanelState(activeSlot = 2, powerOn = false)
        SlotPresenter.flashGif(t, s, gif)
        assertEquals(true, s.tempAlertActive)
        assertEquals(true, s.powerOn)
        val tagsShown = tags(link)
        // Screen on, clear Slot 3 (never RAM over Flash), upload, then switch to Slot 3 (list position 2).
        assertEquals(Tlv.POWER, tagsShown[0])
        assertEquals(Tlv.DELETE, tagsShown[1])
        val upload = Commands.gifProgramFrames(gif, 64, 64, programId = Slots.ALERT, startSno = link.frames[2].sno, showNow = false, dataSave = 1)
        assertEquals(concat(upload).toHex(), concat(link.frames.subList(2, 2 + upload.size).map { it.raw }).toHex())
        val (pTag, pVal) = firstTlv(link.frames.last())
        assertEquals(Tlv.PGM_PLAY, pTag)
        assertEquals(listOf(1, 2), listOf(pVal.u8(0), pVal.u8(1)))
        assertEquals(2, s.activeSlot)

        // A second alert while the first shows: RAM over RAM, no delete in front.
        val before = link.frames.size
        SlotPresenter.flashGif(t, s, gif)
        assertEquals(Tlv.COVER_PRO, firstTlv(link.frames[before]).first)

        // Ending it: back to live Slot 2 first, then delete Slot 3.
        val mark = link.frames.size
        SlotPresenter.endTempAlert(t, s, restorePrevious = true)
        assertEquals(listOf(Tlv.DISPATCH, Tlv.PGM_PLAY, Tlv.DELETE), tags(link).drop(mark))
        assertEquals(1, firstTlv(link.frames[mark]).second.u8(1)) // Slot 2 (0-based id 1)
        assertFalse(s.tempAlertActive)
    }
}
