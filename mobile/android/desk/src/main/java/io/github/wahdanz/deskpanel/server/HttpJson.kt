package io.github.wahdanz.deskpanel.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A tiny JSON-over-HTTP client for the Wi-Fi Display API. code 0 = could not connect. */
object HttpJson {
    data class Result(val code: Int, val json: JSONObject?)

    suspend fun request(method: String, url: String, token: String? = null, body: JSONObject? = null): Result =
        withContext(Dispatchers.IO) {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.requestMethod = method
                c.connectTimeout = 4_000
                c.readTimeout = 4_000
                c.setRequestProperty("Accept", "application/json")
                if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
                if (body != null) {
                    c.doOutput = true
                    c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                try {
                    val code = c.responseCode
                    val stream = if (code in 200..299) c.inputStream else c.errorStream
                    val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    Result(code, runCatching { JSONObject(text) }.getOrNull())
                } finally {
                    c.disconnect()
                }
            } catch (_: Exception) {
                Result(0, null)
            }
        }
}
