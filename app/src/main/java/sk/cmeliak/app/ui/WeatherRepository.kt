package sk.cmeliak.app.ui

import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.SecurityValidators
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

enum class WeatherCondition(@StringRes val descriptionRes: Int) {
    CLEAR(R.string.weather_clear),
    PARTLY_CLOUDY(R.string.weather_partly_cloudy),
    CLOUDY(R.string.weather_cloudy),
    FOG(R.string.weather_fog),
    DRIZZLE(R.string.weather_drizzle),
    RAIN(R.string.weather_rain),
    SNOW(R.string.weather_snow),
    THUNDERSTORM(R.string.weather_thunderstorm),
    VARIABLE(R.string.weather_variable)
}

data class ArrivalWeather(
    val temperatureC: Int,
    val precipProbability: Int,
    val condition: WeatherCondition,
    val descriptionSk: String,
    @StringRes val descriptionRes: Int = condition.descriptionRes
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
            val conn = BoundedIo.openValidatedHttpsConnection(
                initialUrl = urlStr,
                connectTimeoutMs = 5_000,
                readTimeoutMs = 5_000,
                urlValidator = SecurityValidators::isValidPublicHttpsUrl
            ) { c, _ ->
                c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
            }
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                val body = BoundedIo.readTextLimited(conn.inputStream, MAX_WEATHER_BYTES)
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
                val (condition, desc) = wmoCodeToSlovak(code)
                val result = ArrivalWeather(temp, prob, condition, desc)
                cache[key] = result
                result
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun wmoCodeToSlovak(code: Int): Pair<WeatherCondition, String> = when (code) {
        0 -> WeatherCondition.CLEAR to "Jasno"
        1, 2 -> WeatherCondition.PARTLY_CLOUDY to "Polooblačno"
        3 -> WeatherCondition.CLOUDY to "Zamračené"
        45, 48 -> WeatherCondition.FOG to "Hmla"
        51, 53, 55, 56, 57 -> WeatherCondition.DRIZZLE to "Mrholenie"
        61, 63, 65, 66, 67, 80, 81, 82 -> WeatherCondition.RAIN to "Dážď"
        71, 73, 75, 77, 85, 86 -> WeatherCondition.SNOW to "Sneženie"
        95, 96, 99 -> WeatherCondition.THUNDERSTORM to "Búrka"
        else -> WeatherCondition.VARIABLE to "Premenlivo"
    }

    private const val MAX_WEATHER_BYTES = 1 * 1024 * 1024
}
