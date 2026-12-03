package io.github.wahdanz.deskpanel.security

import io.github.wahdanz.deskpanel.hub.HubCapabilities
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

class TlsPinningAndLiveWssTest {

    @Test
    fun spkiBoundSasMatchesPythonPr1aVectorAndDetectsMitm() {
        val spki = "sha256/TestHubSpkiFingerprint1234567890abcdef12345="
        val mitmSpki = "sha256/MitmHubSpkiFingerprint0987654321fedcba54321="
        // Exact vector from Python app/security_core/tls.py:compute_spki_sas
        val code = SpkiSas.compute("join-vector-001", spki, "client-nonce-12345678", "server-nonce-abcdefgh")
        assertEquals("203635", code)

        val mitmCode = SpkiSas.compute("join-vector-001", mitmSpki, "client-nonce-12345678", "server-nonce-abcdefgh")
        assertNotEquals(code, mitmCode)
    }

    @Test
    fun pairingQrUriValidatesSchemeFieldsAndExpiry() {
        val spki = "sha256/TestHubSpkiFingerprint1234567890abcdef12345="
        val uri = "loy-pair://v1?host=192.168.1.10&port=18420&spki=$spki&nonce=abcdefghijklmnop&exp=1700000100"
        val parsed = PairingQrUri.parse(uri, nowSec = 1700000050)
        assertEquals("192.168.1.10", parsed.host)
        assertEquals(18420, parsed.port)
        assertEquals(spki, parsed.spkiSha256)
        assertEquals("https://192.168.1.10:18420", parsed.httpsBaseUrl)

        // Expired QR rejected
        try {
            PairingQrUri.parse(uri, nowSec = 1700000200)
            fail("Expected expired QR to throw")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("expired", ignoreCase = true))
        }

        // Plaintext HTTP URI rejected
        try {
            PairingQrUri.parse("http://192.168.1.10:18420/?spki=$spki", nowSec = 1700000050)
            fail("Expected non-loy-pair scheme to throw")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun capabilitiesEnforceLeastPrivilegeAndHandleMalformedPayloads() {
        val tvAck = JSONObject()
            .put("type", "hello.ack")
            .put("v", 1)
            .put("scopes", JSONArray().put("read.room_safe"))
            .put("privacy_class", "room_safe")
            .put("tls", true)
        val tvCaps = HubCapabilities.fromHelloAck(tvAck)
        assertTrue(tvCaps.isRoomSafe)
        assertTrue(tvCaps.secureTls)
        assertFalse(tvCaps.canControlScene)
        assertFalse(tvCaps.canControlDeck)
        assertFalse(tvCaps.canRunDevTasks)
        assertFalse(tvCaps.isRemoteAdmin)

        val flipAck = JSONObject()
            .put("type", "hello.ack")
            .put("v", 1)
            .put("scopes", JSONArray().put("read.personal").put("control.scene").put("control.deck").put("developer.task.run"))
            .put("privacy_class", "personal")
            .put("tls", true)
        val flipCaps = HubCapabilities.fromHelloAck(flipAck)
        assertFalse(flipCaps.isRoomSafe)
        assertTrue(flipCaps.canControlDeck)
        assertTrue(flipCaps.canRunDevTasks)
        assertFalse(flipCaps.isRemoteAdmin)

        // Malformed/empty JSON fails closed to room_safe with zero control scopes
        val emptyCaps = HubCapabilities.fromHelloAck(JSONObject())
        assertTrue(emptyCaps.isRoomSafe)
        assertFalse(emptyCaps.canControlDeck)
        assertFalse(emptyCaps.secureTls)
    }

    /**
     * Real live TLS/WSS handshake integration test against a local ECDSA P-256 TLS server
     * using the exact same curve and SPKI format as PR 1A `app/security_core/tls.py`.
     */
    @Test
    fun realLiveWssHandshakeVerifiesPinRejectsMismatchAndSupportsRenewalDualPin() {
        val tmpDir = Files.createTempDirectory("loy_wss_test").toFile()
        try {
            val keyFile = File(tmpDir, "hub.key")
            val crtFile = File(tmpDir, "hub.crt")
            val p12File = File(tmpDir, "hub.p12")
            val pass = "testpass"

            fun runCmd(vararg cmd: String) {
                val proc = ProcessBuilder(*cmd).redirectErrorStream(true).start()
                val out = proc.inputStream.bufferedReader().readText()
                assertEquals("Command failed: ${cmd.joinToString(" ")}\n$out", 0, proc.waitFor())
            }

            runCmd(
                "openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:prime256v1",
                "-nodes", "-sha256", "-days", "2", "-subj", "/CN=LOY Test Hub",
                "-addext", "subjectAltName=IP:127.0.0.1,DNS:localhost",
                "-keyout", keyFile.absolutePath, "-out", crtFile.absolutePath,
            )
            runCmd(
                "openssl", "pkcs12", "-export", "-in", crtFile.absolutePath, "-inkey", keyFile.absolutePath,
                "-out", p12File.absolutePath, "-passout", "pass:$pass",
            )

            val cert = crtFile.inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
            }
            val realSpki = TlsPinning.spkiSha256(cert)
            assertTrue(realSpki.startsWith("sha256/"))

            val ks = KeyStore.getInstance("PKCS12").apply {
                p12File.inputStream().use { load(it, pass.toCharArray()) }
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
                init(ks, pass.toCharArray())
            }
            val serverSsl = SSLContext.getInstance("TLSv1.2").apply { init(kmf.keyManagers, null, null) }
            val serverSocket = serverSsl.serverSocketFactory.createServerSocket(0, 10, java.net.InetAddress.getByName("127.0.0.1")) as SSLServerSocket
            val port = serverSocket.localPort

            val running = java.util.concurrent.atomic.AtomicBoolean(true)
            val serverThread = thread(isDaemon = true) {
                while (running.get()) {
                    val sock = try { serverSocket.accept() } catch (_: Exception) { break }
                    thread(isDaemon = true) {
                        sock.use { s ->
                            val reader = BufferedReader(InputStreamReader(s.inputStream))
                            var wsKey: String? = null
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                                if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) {
                                    wsKey = line.substringAfter(':').trim()
                                }
                            }
                            if (wsKey != null) {
                                val accept = Base64.getEncoder().encodeToString(
                                    MessageDigest.getInstance("SHA-1")
                                        .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                                )
                                val out = s.outputStream
                                out.write(
                                    ("HTTP/1.1 101 Switching Protocols\r\n" +
                                        "Upgrade: websocket\r\n" +
                                        "Connection: Upgrade\r\n" +
                                        "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(),
                                )
                                // Send RFC 6455 unmasked server text frame: {"type":"hello.ack","v":1,"tls":true}
                                val payload = """{"type":"hello.ack","v":1,"tls":true,"scopes":["read.personal"]}""".toByteArray(Charsets.UTF_8)
                                out.write(0x81)
                                out.write(payload.size)
                                out.write(payload)
                                out.flush()
                                Thread.sleep(150)
                            }
                        }
                    }
                }
            }

            try {
                // 1. probePeerSpkiForSas reads exact realSpki
                assertEquals(realSpki, TlsPinning.probePeerSpkiForSas("127.0.0.1", port))

                // 2. Genuine pin succeeds over live WSS and receives hello.ack
                val okLatch = CountDownLatch(1)
                var receivedMsg: String? = null
                val okClient = TlsPinning.buildPinnedOkHttpClient(setOf(realSpki))
                val ws1 = okClient.newWebSocket(
                    Request.Builder().url("wss://127.0.0.1:$port/api/desk/ws").build(),
                    object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            receivedMsg = text
                            okLatch.countDown()
                        }
                    },
                )
                assertTrue("Expected live WSS hello.ack within 5s", okLatch.await(5, TimeUnit.SECONDS))
                assertNotNull(receivedMsg)
                assertTrue(receivedMsg!!.contains("\"hello.ack\""))
                ws1.close(1000, "done")

                // 3. Mismatched SPKI pin fails closed with PinMismatchException
                val failLatch = CountDownLatch(1)
                var failureCause: Throwable? = null
                val badClient = TlsPinning.buildPinnedOkHttpClient(setOf("sha256/WrongPinAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="))
                badClient.newWebSocket(
                    Request.Builder().url("wss://127.0.0.1:$port/api/desk/ws").build(),
                    object : WebSocketListener() {
                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            failureCause = t
                            failLatch.countDown()
                        }
                    },
                )
                assertTrue("Expected PinMismatch failure within 5s", failLatch.await(5, TimeUnit.SECONDS))
                var cur = failureCause
                var foundPinErr = false
                while (cur != null) {
                    if (cur is PinMismatchException) { foundPinErr = true; break }
                    cur = cur.cause
                }
                assertTrue("Expected PinMismatchException, got $failureCause", foundPinErr)

                // 4. Dual-pin certificate renewal (oldPin + realSpki) succeeds seamlessly
                val dualLatch = CountDownLatch(1)
                val dualClient = TlsPinning.buildPinnedOkHttpClient(
                    setOf("sha256/OldPinAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", realSpki),
                )
                val ws2 = dualClient.newWebSocket(
                    Request.Builder().url("wss://127.0.0.1:$port/api/desk/ws").build(),
                    object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            dualLatch.countDown()
                        }
                    },
                )
                assertTrue("Expected dual-pin renewal WSS handshake to succeed", dualLatch.await(5, TimeUnit.SECONDS))
                ws2.close(1000, "done")
            } finally {
                running.set(false)
                serverSocket.close()
                serverThread.join(1000)
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
