package io.github.wahdanz.deskpanel.hub

import io.github.wahdanz.deskpanel.logic.CalEvent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class HubDeskAgendaTest {
    @Test
    fun agendaIsParsedAndBadItemsDropped() {
        val j = JSONObject(
            """{"hub":"Mac","scene":"coding","agenda":[
                {"title":"Standup","startsAt":1000,"endsAt":2000},
                {"title":"","startsAt":1000,"endsAt":2000},
                {"title":"Backwards","startsAt":3000,"endsAt":2000},
                {"title":null,"startsAt":1,"endsAt":2}
            ]}""",
        )
        assertEquals(listOf(CalEvent("Standup", 1000, 2000)), HubDesk.parse(j).agenda)
    }

    @Test
    fun olderHubWithoutAgendaGivesAnEmptyList() {
        assertEquals(emptyList<CalEvent>(), HubDesk.parse(JSONObject("""{"hub":"Mac"}""")).agenda)
    }
}
