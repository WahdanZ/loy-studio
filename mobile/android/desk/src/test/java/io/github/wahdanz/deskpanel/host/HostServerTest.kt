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
}
