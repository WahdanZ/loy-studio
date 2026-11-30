package io.github.wahdanz.deskpanel.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MacListTest {
    private val work = FoundHub("Work Mac", "192.0.2.24:18420")
    private val home = FoundHub("Home Mac", "192.0.2.70:18420")

    @Test
    fun `addresses compare with or without scheme and default port`() {
        assertEquals("192.0.2.24:18420", MacList.hostPort("http://192.0.2.24:18420/"))
        assertEquals("192.0.2.24:18420", MacList.hostPort("192.0.2.24"))
        assertEquals("127.0.0.1:18421", MacList.hostPort("127.0.0.1:18421"))
        assertNull(MacList.hostPort("  "))
        assertNull(MacList.hostPort(null))
    }

    @Test
    fun `not paired lists every Mac found, by name`() {
        val rows = MacList.rows(listOf(work, home), pairedUrl = null, pairedName = null)
        assertEquals(listOf("Home Mac", "Work Mac"), rows.map { it.name })
        assertEquals(listOf(false, false), rows.map { it.current })
    }

    @Test
    fun `the paired Mac comes first and is marked current`() {
        val rows = MacList.rows(listOf(home, work), pairedUrl = "http://192.0.2.24:18420", pairedName = "Work Mac")
        assertEquals(listOf("Work Mac", "Home Mac"), rows.map { it.name })
        assertEquals(listOf(true, false), rows.map { it.current })
    }

    @Test
    fun `a paired Mac Bonjour can't see still shows, by its address`() {
        val rows = MacList.rows(listOf(home), pairedUrl = "http://127.0.0.1:18421", pairedName = null)
        assertEquals(MacList.Row("127.0.0.1", "127.0.0.1:18421", true), rows.first())
        assertEquals(2, rows.size)
    }

    @Test
    fun `the same Mac on one address shows once`() {
        val rows = MacList.rows(listOf(work, FoundHub("Work Mac (2)", "192.0.2.24")), null, null)
        assertEquals(1, rows.size)
    }
}
