package io.github.wahdanz.deskpanel.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AppBackupTest {
    private val desk = mapOf<String, Any?>(
        "role" to "display", "hour12" to true, "focusMinutes" to 25, "eventsCursor" to 9_000_000_000L,
        "fontScale" to 1.25f, "standbyPages" to setOf("clock", "deck"),
        "hubToken" to "SECRET", "savedHubs" to "[{\"token\":\"x\"}]", "meetingAiApiKey" to "sk-x", "hubUrl" to "https://10.0.0.2:18420",
        "nothing" to null,
    )
    private val meetings = """[{"id":"m2","title":"B","startedAt":2000,"transcript":[]},{"id":"m1","title":"A","startedAt":1000,"transcript":[{"ts":1001,"text":"Hallo"}]}]"""

    private fun backup() = AppBackup.encode("io.github.wahdanz.loystudio.dev", "5.1.0-dev", 1_800_000_000_000L,
        mapOf(AppBackup.DESK to desk, "alerts" to mapOf("settings" to "{}"), "unknown" to mapOf("x" to "y")), meetings)

    @Test
    fun roundTripKeepsValuesAndTypes() {
        val b = AppBackup.decode(backup())
        val d = b.prefs.getValue(AppBackup.DESK)
        assertEquals("display", d["role"])
        assertEquals(true, d["hour12"])
        assertEquals(25, d["focusMinutes"])
        assertEquals(9_000_000_000L, d["eventsCursor"])
        assertEquals(1.25f, d["fontScale"])
        assertEquals(setOf("clock", "deck"), d["standbyPages"])
        assertEquals("{}", b.prefs.getValue("alerts")["settings"])
        assertFalse("unknown" in b.prefs)
        assertEquals(2, b.meetingCount)
        assertEquals("Hallo", b.meetings.getJSONObject(1).getJSONArray("transcript").getJSONObject(0).getString("text"))
        assertEquals("5.1.0-dev", b.appVersion)
    }

    @Test
    fun secretsAndTheMacAddressNeverLeaveThePhone() {
        val text = backup()
        for (s in listOf("SECRET", "sk-x", "token", "10.0.0.2", "hubToken", "savedHubs", "meetingAiApiKey", "hubUrl")) {
            assertFalse("backup contains $s", text.contains(s))
        }
        // A hand-edited backup can't plant them either.
        val o = JSONObject(text)
        o.getJSONObject("prefs").getJSONObject("desk").put("hubToken", JSONObject().put("t", "s").put("v", "planted"))
        assertFalse("hubToken" in AppBackup.decode(o.toString()).prefs.getValue("desk"))
    }

    @Test
    fun restoreReplacesSettingsButKeepsThePhonesSecrets() {
        val current = mapOf("hubToken" to "mine", "hubUrl" to "https://mac", "role" to "remote", "old" to 1)
        val out = AppBackup.restoredStore(current, mapOf("role" to "display", "hubToken" to "theirs"))
        assertEquals(mapOf("hubToken" to "mine", "hubUrl" to "https://mac", "role" to "display"), out)
    }

    @Test
    fun meetingsAreAddedAndThePhonesCopyWins() {
        val phone = """[{"id":"m1","title":"edited on phone","startedAt":1000},{"id":"m3","title":"C","startedAt":3000}]"""
        val merged = JSONArray(AppBackup.mergeMeetings(phone, AppBackup.decode(backup()).meetings))
        assertEquals(listOf("m3", "m2", "m1"), (0 until merged.length()).map { merged.getJSONObject(it).getString("id") })
        assertEquals("edited on phone", merged.getJSONObject(2).getString("title"))
        assertEquals(2, JSONArray(AppBackup.mergeMeetings(null, AppBackup.decode(backup()).meetings)).length())
        assertEquals(1, JSONArray(AppBackup.mergeMeetings("not json", JSONArray("""[{"id":"x","startedAt":1}]"""))).length())
    }

    @Test
    fun rejectsFilesThatAreNotABackup() {
        for (bad in listOf("", "[]", "{}", """{"format":"other","version":1}""", """{"format":"loy-backup"}""")) {
            expectInvalid("This is not a LOY backup file") { AppBackup.decode(bad) }
        }
        expectInvalid("This backup was made by a newer LOY. Update the app first.") {
            AppBackup.decode("""{"format":"loy-backup","version":99}""")
        }
        val noId = JSONObject(backup()).apply { getJSONArray("meetings").put(JSONObject().put("title", "no id")) }
        assertEquals(2, AppBackup.decode(noId.toString()).meetingCount)
    }

    @Test
    fun devAndMainAppUseTheirOwnStores() {
        assertEquals("desk_panel", AppChannel.prefsName(AppBackup.DESK, "io.github.wahdanz.loystudio"))
        assertEquals("desk_panel_dev", AppChannel.prefsName(AppBackup.DESK, "io.github.wahdanz.loystudio.dev"))
        assertTrue(AppChannel.isDev("io.github.wahdanz.loystudio.dev"))
        assertFalse(AppChannel.isDev("io.github.wahdanz.loystudio"))
        assertEquals("loy_alerts", AppChannel.prefsName("alerts", "io.github.wahdanz.loystudio.dev"))
    }

    private fun expectInvalid(message: String, block: () -> Unit) {
        try {
            block(); fail("expected Invalid")
        } catch (e: AppBackup.Invalid) {
            assertEquals(message, e.message)
        }
    }
}
