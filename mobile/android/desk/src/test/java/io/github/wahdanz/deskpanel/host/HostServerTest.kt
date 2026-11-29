package io.github.wahdanz.deskpanel.host

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class HostServerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun joinApproveWebSocketAndSceneTap() {
        val desk = HostDesk(File(tmp.root, "desk_host.json"), "Test Phone")
        val server = HostServer(
            desk = desk,
            assetLoader = { name ->
                when (name) {
                    "display.html" -> "<html><body>Desk Display</body></html>".toByteArray()
                    "display.js" -> "console.log('ok');".toByteArray()
                    "display.css" -> "body {}".toByteArray()
                    else -> null
                }
            },
            port = 0,
        )
        server.startServer()
        val port = server.listeningPort
        val http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        try {
            // 1. GET /display serves HTML
            http.newCall(Request.Builder().url("http://127.0.0.1:$port/display").build()).execute().use { res ->
                assertEquals(200, res.code)
                assertTrue(res.body!!.string().contains("Desk Display"))
            }

            // 2. POST /api/desk/join
            val joinBody = JSONObject().put("name", "Browser").put("kind", "browser").toString()
                .toRequestBody("application/json".toMediaType())
            val joinJson = http.newCall(Request.Builder().url("http://127.0.0.1:$port/api/desk/join").post(joinBody).build())
                .execute().use { res ->
                    assertEquals(200, res.code)
                    JSONObject(res.body!!.string())
                }
            val jid = joinJson.getString("id")
            assertEquals(6, joinJson.getString("code").length)

            // 3. Approve on host, poll GET /api/desk/join/{id}
            server.onHub { desk.answerJoin(jid, true) }
            val token = http.newCall(Request.Builder().url("http://127.0.0.1:$port/api/desk/join/$jid").build())
                .execute().use { res ->
                    assertEquals(200, res.code)
                    val j = JSONObject(res.body!!.string())
                    assertEquals("allowed", j.getString("status"))
                    j.getString("token")
                }

            // 4. Connect WebSocket, send hello, receive state + layout, tap scene -> meeting
            val msgs = LinkedBlockingQueue<JSONObject>()
            val ws = http.newWebSocket(
                Request.Builder().url("ws://127.0.0.1:$port/api/desk/ws").build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(JSONObject().put("type", "hello").put("token", token).toString())
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        msgs.put(JSONObject(text))
                    }
                },
            )

            val seenTypes = mutableSetOf<String>()
            repeat(4) {
                val m = msgs.poll(5, TimeUnit.SECONDS) ?: return@repeat
                seenTypes.add(m.optString("type"))
                if ("state" in seenTypes && "layout" in seenTypes) return@repeat
            }
            assertTrue("Expected state and layout, got $seenTypes", "state" in seenTypes && "layout" in seenTypes)

            ws.send(JSONObject().put("type", "tap").put("kind", "scene").put("scene", "meeting").toString())
            var gotMeeting = false
            repeat(6) {
                val m = msgs.poll(5, TimeUnit.SECONDS) ?: return@repeat
                if (m.optString("type") == "state" && m.optString("scene") == "meeting") {
                    gotMeeting = true
                    return@repeat
                }
            }
            assertTrue("Expected state with scene=meeting", gotMeeting)
            ws.close(1000, "done")
        } finally {
            server.stopServer()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    @Test
    fun oversizedMessageBeforeHelloClosesOnlyThatConnection() {
        val desk = HostDesk(File(tmp.root, "desk_host2.json"), "Test Phone")
        val server = HostServer(desk = desk, assetLoader = { null }, port = 0)
        server.startServer()
        val port = server.listeningPort
        val http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        try {
            val ended = LinkedBlockingQueue<String>()
            http.newWebSocket(
                Request.Builder().url("ws://127.0.0.1:$port/api/desk/ws").build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send("a".repeat(200_000)) // over the 64 KB limit, no hello
                    }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { ended.put("closed") }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { ended.put("closing") }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { ended.put("failure") }
                },
            )
            assertTrue("the server should drop the connection", ended.poll(5, TimeUnit.SECONDS) != null)

            // The server still works for everyone else.
            val joinBody = JSONObject().put("name", "Tablet").put("kind", "browser").toString()
                .toRequestBody("application/json".toMediaType())
            http.newCall(Request.Builder().url("http://127.0.0.1:$port/api/desk/join").post(joinBody).build())
                .execute().use { res -> assertEquals(200, res.code) }
        } finally {
            server.stopServer()
        }
    }

    @Test
    fun servesBuiltInGifsAndRejectsBadNames() {
        val gifBytes = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)
        val desk = HostDesk(
            File(tmp.root, "desk_host3.json"),
            "Test Phone",
            ledStatus = {
                io.github.wahdanz.deskpanel.displays.LedStatus(
                    connected = true,
                    powerOn = true,
                    brightness = 12,
                    name = "LOY",
                    nowPlaying = "Be Right Back",
                    nowPlayingGif = "17_mode_away_brb.gif",
                    preview = "/gifs/17_mode_away_brb.gif",
                )
            },
        )
        val ledObj = desk.stateMsg().getJSONObject("led")
        assertEquals(true, ledObj.getBoolean("connected"))
        assertEquals("/gifs/17_mode_away_brb.gif", ledObj.getString("preview"))
        assertEquals("Be Right Back", ledObj.getString("nowPlaying"))

        val server = HostServer(
            desk = desk,
            assetLoader = { name -> if (name == "public/gifs/17_mode_away_brb.gif") gifBytes else null },
            port = 0,
        )
        server.startServer()
        val port = server.listeningPort
        val http = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        try {
            http.newCall(Request.Builder().url("http://127.0.0.1:$port/gifs/17_mode_away_brb.gif").build())
                .execute().use { res ->
                    assertEquals(200, res.code)
                    assertEquals("image/gif", res.header("Content-Type"))
                    assertTrue(gifBytes.contentEquals(res.body!!.bytes()))
                }
            for (badPath in listOf("/gifs/../x.gif", "/gifs/..gif", "/gifs/sub/x.gif", "/gifs/not_gif.png", "/gifs/missing.gif")) {
                http.newCall(Request.Builder().url("http://127.0.0.1:$port$badPath").build())
                    .execute().use { res -> assertEquals("Expected 404 for $badPath", 404, res.code) }
            }
            // Send literal unnormalized path ../x.gif over raw socket to verify server-side rejection.
            java.net.Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                sock.getOutputStream().write("GET /gifs/../x.gif HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
                val statusLine = sock.getInputStream().bufferedReader().readLine() ?: ""
                assertTrue("Expected 404 status line, got $statusLine", statusLine.contains("404"))
            }
        } finally {
            server.stopServer()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }
}
