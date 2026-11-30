package io.github.wahdanz.deskpanel.hub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MacListTest {
    private val work = FoundHub("MB0101", "192.168.178.24:18420")
    private val home = FoundHub("Ahmed’s MacBook Pro", "192.168.178.70:18420")

    @Test
    fun `addresses compare with or without scheme and default port`() {
        assertEquals("192.168.178.24:18420", MacList.hostPort("http://192.168.178.24:18420/"))
        assertEquals("192.168.178.24:18420", MacList.hostPort("192.168.178.24"))
        assertEquals("127.0.0.1:18421", MacList.hostPort("127.0.0.1:18421"))
        assertNull(MacList.hostPort("  "))
        assertNull(MacList.hostPort(null))
    }

    @Test
    fun `not paired lists every Mac found, by name`() {
        val rows = MacList.rows(listOf(work, home), pairedUrl = null, pairedName = null)
        assertEquals(listOf("Ahmed’s MacBook Pro", "MB0101"), rows.map { it.name })
        assertEquals(listOf(false, false), rows.map { it.current })
    }

    @Test
    fun `the paired Mac comes first and is marked current`() {
        val rows = MacList.rows(listOf(home, work), pairedUrl = "http://192.168.178.24:18420", pairedName = "MB0101")
        assertEquals(listOf("MB0101", "Ahmed’s MacBook Pro"), rows.map { it.name })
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
        val rows = MacList.rows(listOf(work, FoundHub("MB0101 (2)", "192.168.178.24")), null, null)
        assertEquals(1, rows.size)
    }
}
