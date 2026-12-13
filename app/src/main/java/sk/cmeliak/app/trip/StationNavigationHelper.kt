package sk.cmeliak.app.trip

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import sk.cmeliak.app.R
import java.util.Locale
import kotlin.math.abs

object StationNavigationHelper {

    fun hasValidCoordinates(lat: Double, lon: Double): Boolean {
        if (!lat.isFinite() || !lon.isFinite()) return false
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return false
        return abs(lat) > 0.0001 || abs(lon) > 0.0001
    }

    fun buildGeoUriString(stationName: String, lat: Double, lon: Double): String {
        val latStr = String.format(Locale.US, "%.6f", lat)
        val lonStr = String.format(Locale.US, "%.6f", lon)
        val cleanName = stationName.trim().ifBlank { "Železničná stanica" }
        val encodedLabel = Uri.encode(cleanName)
        return "geo:$latStr,$lonStr?q=$latStr,$lonStr($encodedLabel)"
    }

    fun buildOsmFallbackUrl(lat: Double, lon: Double): String {
        val latStr = String.format(Locale.US, "%.6f", lat)
        val lonStr = String.format(Locale.US, "%.6f", lon)
        return "https://www.openstreetmap.org/?mlat=$latStr&mlon=$lonStr#map=16/$latStr/$lonStr"
    }

    fun openStationNavigation(
        context: Context,
        stationName: String,
        lat: Double,
        lon: Double
    ): Boolean {
        if (!hasValidCoordinates(lat, lon)) {
            Toast.makeText(context, context.getString(R.string.nav_no_coordinates), Toast.LENGTH_SHORT).show()
            return false
        }
        val cleanName = stationName.trim().ifBlank { context.getString(R.string.nav_station_fallback_name) }
        val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse(buildGeoUriString(cleanName, lat, lon)))
        return try {
            context.startActivity(Intent.createChooser(geoIntent, context.getString(R.string.nav_chooser_title, cleanName)))
            true
        } catch (_: ActivityNotFoundException) {
            runCatching {
                val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(buildOsmFallbackUrl(lat, lon)))
                context.startActivity(webIntent)
                true
            }.getOrElse {
                Toast.makeText(context, context.getString(R.string.nav_no_map_app), Toast.LENGTH_SHORT).show()
                false
            }
        }
    }
}
