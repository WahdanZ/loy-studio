package io.github.wahdanz.deskpanel.data

import io.github.wahdanz.deskpanel.logic.DashLogic
import io.github.wahdanz.deskpanel.logic.WeatherKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

data class Weather(val city: String, val tempC: Int, val kind: WeatherKind)

/**
 * Current weather from the keyless Open-Meteo API: the same two calls as LOY Studio's
 * weather.js. Opt-in: no city, no request. Only the city name leaves the phone.
 */
class WeatherRepo {
    private var cache: Triple<String, Long, Weather>? = null

    suspend fun current(city: String, now: Long = System.currentTimeMillis()): Weather? {
        val name = city.trim()
        if (name.isEmpty()) return null
        cache?.let { (c, at, w) -> if (c == name && now - at < TTL_MS) return w }

        return withContext(Dispatchers.IO) {
            val q = URLEncoder.encode(name, "UTF-8")
            val geo = getJson("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1&language=en&format=json")
            val loc = geo.optJSONArray("results")?.optJSONObject(0) ?: throw IllegalStateException("City not found: $name")
            val lat = loc.getDouble("latitude")
            val lon = loc.getDouble("longitude")
            val wx = getJson("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,is_day")
            val cur = wx.optJSONObject("current") ?: JSONObject()
            val code = cur.optInt("weather_code", 0)
            val w = Weather(
                city = loc.optString("name", name).ifBlank { name },
                tempC = cur.optDouble("temperature_2m", 20.0).roundToInt(),
                kind = DashLogic.wmoKind(code, cur.optInt("is_day", 1) == 1),
            )
            cache = Triple(name, now, w)
            w
        }
    }

    fun clear() {
        cache = null
    }

    private fun getJson(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000
        c.readTimeout = 8_000
        c.setRequestProperty("User-Agent", "DeskPanel")
        try {
            if (c.responseCode !in 200..299) throw IllegalStateException("Weather service error ${c.responseCode}")
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private companion object {
        const val TTL_MS = 30 * 60 * 1000L
    }
}
