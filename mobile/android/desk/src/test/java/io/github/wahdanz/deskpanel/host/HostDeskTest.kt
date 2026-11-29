package io.github.wahdanz.deskpanel.host

import io.github.wahdanz.deskpanel.hub.LayoutItem
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HostDeskTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeConn : HostConn {
        val sent = mutableListOf<JSONObject>()
        var closed = false
        override fun sendJson(msg: JSONObject) { sent.add(msg) }
        override fun close() { closed = true }
        fun last(type: String): JSONObject = sent.last { it.optString("type") == type }
        fun of(type: String): List<JSONObject> = sent.filter { it.optString("type") == type }
    }

    private fun makeDesk(nowRef: LongArray = longArrayOf(1_000_000_000L), ledLog: MutableList<Pair<String?, String?>> = mutableListOf()): HostDesk =
        HostDesk(File(tmp.root, "desk_host.json"), "Host Phone", led = { s, p -> ledLog.add(s to p) }, clock = { nowRef[0] })

    private fun joinDisplay(desk: HostDesk, name: String = "Phone", kind: String = "android"): Pair<HostDesk.DisplayRecord, String> {
        val j = desk.requestJoin(name, kind)
        val rec = desk.answerJoin(j.getString("id"), true)!!
        val st = desk.joinStatus(j.getString("id"))
        assertEquals("allowed", st.getString("status"))
        return rec to st.getString("token")
    }

    @Test
    fun joinOnceAndStoresOnlyTokenHash() {
        val desk = makeDesk()
        val j = desk.requestJoin("Galaxy A17", "android")
        assertEquals(6, j.getString("code").length)
        assertEquals("pending", desk.joinStatus(j.getString("id")).getString("status"))

        desk.answerJoin(j.getString("id"), true)
        val st = desk.joinStatus(j.getString("id"))
        assertEquals("allowed", st.getString("status"))
        val token = st.getString("token")
        assertEquals("expired", desk.joinStatus(j.getString("id")).getString("status")) // handed out once
        assertEquals("Galaxy A17", desk.displayForToken(token)?.name)
        assertNull(desk.displayForToken("wrong"))

        val saved = File(tmp.root, "desk_host.json").readText()
        assertFalse("raw token must never be stored", token in saved)
        assertTrue(HostDesk.sha256Hex(token) in saved)

        val denied = desk.requestJoin("Stranger", "browser")
        desk.answerJoin(denied.getString("id"), false)
        assertEquals("denied", desk.joinStatus(denied.getString("id")).getString("status"))
        assertEquals(1, desk.displays.size)
    }

    @Test
    fun joinExpiryAndMaxPendingLimit() {
        val now = longArrayOf(1_000_000L)
        val desk = makeDesk(now)
        val ids = (1..HostDesk.MAX_PENDING_JOINS).map { desk.requestJoin("d$it", "browser").getString("id") }
        try {
            desk.requestJoin("overflow", "browser")
            fail("Expected limit error")
        } catch (_: IllegalArgumentException) {
        }
        now[0] += HostDesk.JOIN_TTL_MS + 1
        assertEquals("expired", desk.joinStatus(ids[0]).getString("status"))
        try {
            desk.answerJoin(ids[1], true)
            fail("Expected expired join error")
        } catch (_: NoSuchElementException) {
        }
    }

    @Test
    fun sceneGoesToAllDisplaysAndLed() {
        val led = mutableListOf<Pair<String?, String?>>()
        val desk = makeDesk(ledLog = led)
        val (a, _) = joinDisplay(desk, "A", "android")
        val (b, _) = joinDisplay(desk, "B", "browser")
        val wa = FakeConn()
        val wb = FakeConn()
        desk.connect(a, wa)
        desk.connect(b, wb)

        desk.handleTap(a, JSONObject().put("type", "tap").put("kind", "scene").put("scene", "meeting"))
        assertEquals("meeting", wa.last("state").getString("scene"))
        assertEquals("on_air", wa.last("state").getString("mode"))
        assertEquals("meeting", wb.last("state").getString("scene"))
        assertEquals(listOf("meeting" to null), led)

        desk.handleTap(b, JSONObject().put("type", "tap").put("kind", "mode").put("mode", "focus"))
        assertEquals("focus", wa.last("state").getString("scene"))
        assertEquals("focus", wa.last("layout").getString("page"))
    }

    @Test
    fun timerRunsFocusThenBreakThenReturns() {
        val now = longArrayOf(1_000_000L)
        val desk = makeDesk(now)
        desk.setScene("coding")
        desk.startTimer(focusMin = 2, breakMin = 1)
        assertEquals("focus", desk.scene)
        assertEquals("focus", desk.timer.phase)

        now[0] += 2 * 60_000L
        desk.tickTimer()
        assertEquals("break", desk.scene)
        assertEquals("break", desk.timer.phase)

        now[0] += 60_000L
        desk.tickTimer()
        assertEquals("coding", desk.scene)
        assertEquals("idle", desk.timer.phase)
    }

    @Test
    fun rulesStartHandOverManualStickAndTimerPriority() {
        val now = longArrayOf(1_000_000_000L)
        val desk = makeDesk(now)
        desk.rulesSettings = HostRules.Settings(enabled = true)
        val (p, _) = joinDisplay(desk, "Galaxy A17", "android")
        val quiet = HostRules.Signals(minuteOfDay = 12 * 60)
        val night = HostRules.Signals(minuteOfDay = 23 * 60)

        // Start & return
        desk.setScene("coding")
        desk.handleSignal(p, JSONObject().put("kind", "meeting").put("active", true).put("endsAt", now[0] + 15 * 60_000L))
        assertEquals("meeting", desk.scene)
        assertTrue(desk.stateMsg().getJSONObject("auto").getString("reason").contains("Galaxy A17"))
        now[0] += 16 * 60_000L
        desk.evaluate(quiet)
        assertEquals("coding", desk.scene)

        // Hand-over: meeting during night -> meeting ends -> night takes over -> morning returns to coding
        desk.handleSignal(p, JSONObject().put("kind", "meeting").put("active", true).put("endsAt", now[0] + 10 * 60_000L))
        desk.evaluate(night)
        assertEquals("meeting", desk.scene)
        now[0] += 11 * 60_000L
        desk.evaluate(night)
        assertEquals("night", desk.scene)
        desk.evaluate(quiet)
        assertEquals("coding", desk.scene)

        // Manual pick sticks until next rule start
        desk.evaluate(night)
        assertEquals("night", desk.scene)
        desk.setScene("focus")
        desk.evaluate(night)
        assertEquals("focus", desk.scene)
        desk.evaluate(quiet)
        assertEquals("focus", desk.scene)

        // Timer outranks Night, but Meeting outranks Timer
        desk.setScene("coding")
        desk.startTimer(focusMin = 25, breakMin = 5)
        desk.evaluate(night)
        assertEquals("focus", desk.scene)
        assertEquals("focus", desk.timer.phase)
        desk.handleSignal(p, JSONObject().put("kind", "meeting").put("active", true).put("endsAt", now[0] + 10 * 60_000L))
        assertEquals("meeting", desk.scene)
        assertEquals("idle", desk.timer.phase)
    }

    @Test
    fun alertsRoutingAndDismiss() {
        val now = longArrayOf(1_000_000_000L)
        val desk = makeDesk(now)
        val (phone, _) = joinDisplay(desk, "Phone", "android")
        val (tablet, _) = joinDisplay(desk, "Tablet", "browser")
        val pw = FakeConn()
        val tw = FakeConn()
        desk.connect(phone, pw)
        desk.connect(tablet, tw)

        desk.handleSignal(phone, JSONObject().put("kind", "meeting_next").put("startsAt", now[0] + 3 * 60_000L))
        assertEquals(1, pw.last("state").getJSONArray("alerts").length())
        assertEquals(0, tw.last("state").getJSONArray("alerts").length()) // browsers off by default

        desk.setDisplayAlerts(tablet.id, true)
        assertEquals(1, tw.last("state").getJSONArray("alerts").length())
        val alertId = pw.last("state").getJSONArray("alerts").getJSONObject(0).getString("id")

        desk.handleTap(tablet, JSONObject().put("kind", "alert").put("action", "dismiss").put("id", alertId))
        assertEquals(0, pw.last("state").getJSONArray("alerts").length())
        assertEquals(0, tw.last("state").getJSONArray("alerts").length())
    }

    @Test
    fun remoteAdminPermissionsAndBoundaries() {
        val desk = makeDesk()
        val (r1, _) = joinDisplay(desk, "Remote 1", "android")
        val (r2, _) = joinDisplay(desk, "Remote 2", "android")
        val (d1, _) = joinDisplay(desk, "Viewer", "browser")
        val w1 = FakeConn()
        val wd = FakeConn()
        desk.connect(r1, w1)
        desk.connect(d1, wd)

        // Regular display is refused
        desk.handleAdmin(d1, JSONObject().put("type", "admin").put("action", "rules").put("patch", JSONObject().put("enabled", false)))
        assertEquals("Remote rights needed", wd.last("admin_error").getString("error"))
        assertTrue(desk.rulesSettings.enabled)

        desk.setDisplayRole(r1.id, "remote")
        desk.setDisplayRole(r2.id, "remote")
        assertNotNull(w1.last("admin_state"))

        // Remote cannot remove another remote or grant roles
        desk.handleAdmin(r1, JSONObject().put("type", "admin").put("action", "remove").put("display", r2.id))
        assertTrue(w1.last("admin_error").getString("error").contains("remote", ignoreCase = true))
        desk.handleAdmin(r1, JSONObject().put("type", "admin").put("action", "role").put("display", d1.id).put("role", "remote"))
        assertEquals("Unknown admin action", w1.last("admin_error").getString("error"))

        // Remote can remove non-remote display
        desk.handleAdmin(r1, JSONObject().put("type", "admin").put("action", "remove").put("display", d1.id))
        assertFalse(desk.displays.any { it.id == d1.id })
    }

    @Test
    fun layoutValidationAndDensePacking() {
        val cleaned = HostLayout.cleanItems(JSONArray().put(JSONObject().put("card", "clock").put("w", 9).put("h", 0)), "android")
        assertEquals(listOf(LayoutItem("clock", 4, 1)), cleaned)

        // Mac-only cards hidden from phone host catalog
        assertFalse("mac_stats" in HostLayout.CARDS)
        assertFalse("deck" in HostLayout.CARDS)

        // Invalid inputs rejected
        val badCases = listOf(
            JSONArray().put(JSONObject().put("card", "nope")) to "android",
            JSONArray().put(JSONObject().put("card", "notes")) to "browser",
            JSONArray().put(JSONObject().put("card", "clock")).put(JSONObject().put("card", "clock")) to "android",
        )
        for ((arr, kind) in badCases) {
            try {
                HostLayout.cleanItems(arr, kind)
                fail("Expected validation error for $arr on $kind")
            } catch (_: IllegalArgumentException) {
            }
        }

        val placed = HostLayout.place(
            listOf(
                LayoutItem("clock", 2, 2),
                LayoutItem("controls", 4, 1),
                LayoutItem("mode", 2, 1),
                LayoutItem("meeting", 1, 1),
            ),
        )
        assertEquals(0, placed[0].x); assertEquals(0, placed[0].y)
        assertEquals(0, placed[1].x); assertEquals(2, placed[1].y)
        assertEquals(2, placed[2].x); assertEquals(0, placed[2].y)
        assertEquals(2, placed[3].x); assertEquals(1, placed[3].y)
    }
}
