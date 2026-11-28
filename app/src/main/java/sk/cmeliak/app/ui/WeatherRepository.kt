package sk.cmeliak.app.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

data class ArrivalWeather(
    val temperatureC: Int,
    val precipProbability: Int,
    val emoji: String,
    val descriptionSk: String
)

/**
 * Lightweight, privacy-friendly Open-Meteo weather fetcher for destination arrival hour.
 * Zero API keys, zero tracking, cached in memory.
 */
object WeatherRepository {

    private val cache = ConcurrentHashMap<String, ArrivalWeather>()

    suspend fun getArrivalWeather(
        lat: Double,
        lon: Double,
        date: LocalDate,
        arrivalHour: Int
    ): ArrivalWeather? = withContext(Dispatchers.IO) {
        if (lat == 0.0 || lon == 0.0) return@withContext null
        val hour = arrivalHour.coerceIn(0, 23)
        val key = String.format(Locale.US, "%.2f_%.2f_%s_%02d", lat, lon, date.toString(), hour)
        cache[key]?.let { return@withContext it }

        val targetIsoPrefix = String.format(Locale.US, "%sT%02d:00", date.toString(), hour)
        val urlStr = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&hourly=temperature_2m,weather_code,precipitation_probability&timezone=Europe%%2FBratislava&forecast_days=7",
            lat,
            lon
        )

        runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val hourly = JSONObject(body).getJSONObject("hourly")
                val times = hourly.getJSONArray("time")
                val temps = hourly.getJSONArray("temperature_2m")
                val codes = hourly.getJSONArray("weather_code")
                val probs = hourly.optJSONArray("precipitation_probability")

                var idx = -1
                for (i in 0 until times.length()) {
                    if (times.getString(i) == targetIsoPrefix) {
                        idx = i
                        break
                    }
                }
                if (idx < 0) return@withContext null

                val temp = temps.getDouble(idx).roundToInt()
                val code = codes.getInt(idx)
                val prob = probs?.optInt(idx, 0) ?: 0
                val (emoji, desc) = wmoCodeToSlovak(code)
                val result = ArrivalWeather(temp, prob, emoji, desc)
                cache[key] = result
                result
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun wmoCodeToSlovak(code: Int): Pair<String, String> = when (code) {
        0 -> "☀️" to "Jasno"
        1, 2 -> "⛅" to "Polooblačno"
        3 -> "☁️" to "Zamračené"
        45, 48 -> "🌫️" to "Hmla"
        51, 53, 55, 56, 57 -> "🌦️" to "Mrholenie"
        61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️" to "Dážď"
        71, 73, 75, 77, 85, 86 -> "❄️" to "Sneženie"
        95, 96, 99 -> "⛈️" to "Búrka"
        else -> "🌤️" to "Premenlivo"
    }
}
