package io.github.wahdanz.deskpanel.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelTextTest {
    @Test
    fun allClockWeekdayAndModeCharactersHave5x7Glyphs() {
        val samples = listOf(
            "23:59",
            "01:48",
            "MONDAY",
            "TUESDAY",
            "WEDNESDAY",
            "THURSDAY",
            "FRIDAY",
            "SATURDAY",
            "SUNDAY",
            "BE RIGHT BACK",
            "21°C · 85% - OK",
        )
        for (sample in samples) {
            for (ch in sample) {
                assertTrue("Missing glyph for '$ch' in \"$sample\"", ch in PixelFont.glyphs)
            }
        }
        for ((ch, rows) in PixelFont.glyphs) {
            assertEquals("Glyph '$ch' must have 7 rows", PixelFont.HEIGHT, rows.size)
            for (row in rows) {
                assertEquals("Glyph '$ch' row must be 5 columns", PixelFont.WIDTH, row.length)
                assertTrue("Glyph '$ch' row contains invalid char: $row", row.all { it == '#' || it == '.' })
            }
        }
    }
}
