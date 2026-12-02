package io.github.wahdanz.deskpanel.host

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HostCaptionsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeConn : HostConn {
        val sent = mutableListOf<JSONObject>()
        override fun sendJson(msg: JSONObject) { sent.add(msg) }
        override fun close() {}
    }

    @Test
    fun hostDeskFansOutCaptionsOnlyToAuthorizedDisplaysWithDedup() {
        val desk = HostDesk(File(tmp.root, "desk_host.json"), "Desk Phone")
        val j1 = desk.requestJoin("TV", "browser")
        val tv = desk.answerJoin(j1.getString("id"), true)!!
        val j2 = desk.requestJoin("Tablet", "browser")
        val tablet = desk.answerJoin(j2.getString("id"), true)!!

        val cTv = FakeConn()
        val cTab = FakeConn()
        desk.connect(tv, cTv)
        desk.connect(tablet, cTab)

        desk.setDisplayCaptions(tv.id, true)
        cTv.sent.clear()
        cTab.sent.clear()

        val ev = JSONObject()
            .put("type", "ai.transcription")
            .put("sessionId", "s1")
            .put("sequence", 1)
            .put("text", "Guten Morgen")
            .put("language", "de")
            .put("isFinal", true)
            .put("state", "listening")

        assertTrue(desk.handleTranscription(null, ev))
        assertEquals(1, cTv.sent.size)
        assertEquals("Guten Morgen", cTv.sent[0].getString("text"))
        assertEquals(0, cTab.sent.size)

        // Duplicate sequence rejected
        assertFalse(desk.handleTranscription(null, ev))
        assertEquals(1, cTv.sent.size)
    }
}
