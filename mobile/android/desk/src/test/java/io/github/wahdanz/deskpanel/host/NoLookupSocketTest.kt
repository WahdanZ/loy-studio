package io.github.wahdanz.deskpanel.host

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class NoLookupSocketTest {
    @Test
    fun hostNameIsTheIpAndCallsAreDelegated() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            Socket("127.0.0.1", server.localPort).use { client ->
                val accepted = server.accept()
                val wrapped = NoLookupSocket(accepted)

                val addr = wrapped.inetAddress!!
                assertEquals(accepted.inetAddress.hostAddress, addr.hostName)
                assertArrayEquals(accepted.inetAddress.address, addr.address)
                assertEquals(accepted.port, wrapped.port)

                wrapped.getOutputStream().apply { write(42); flush() }
                assertEquals(42, client.getInputStream().read())

                assertFalse(wrapped.isClosed)
                wrapped.close()
                assertTrue(accepted.isClosed)
                assertTrue(wrapped.isClosed)
            }
        }
    }
}
