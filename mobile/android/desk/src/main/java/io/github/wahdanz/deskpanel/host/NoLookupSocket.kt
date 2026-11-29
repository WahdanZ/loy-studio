package io.github.wahdanz.deskpanel.host

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket

/**
 * Hands NanoHTTPD a client address that already has its "host name" set to the IP.
 *
 * NanoHTTPD's HTTPSession calls `InetAddress.getHostName()` for every non-loopback client, which
 * does a reverse-DNS lookup. On a home Wi-Fi with no reverse DNS that blocks each request for
 * about 6 s. An address built with `InetAddress.getByAddress(host, bytes)` returns `host`
 * without a lookup. Only the calls NanoHTTPD's ClientHandler makes are delegated: the input
 * stream is passed to it separately.
 */
internal class NoLookupSocket(private val socket: Socket) : Socket() {
    private val address: InetAddress? = socket.inetAddress?.let { InetAddress.getByAddress(it.hostAddress, it.address) }

    override fun getInetAddress(): InetAddress? = address
    override fun getPort(): Int = socket.port
    override fun getInputStream(): InputStream = socket.getInputStream()
    override fun getOutputStream(): OutputStream = socket.getOutputStream()
    override fun isClosed(): Boolean = socket.isClosed
    override fun isConnected(): Boolean = socket.isConnected
    override fun close() = socket.close()
}
