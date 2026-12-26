package sk.cmeliak.app.ui

import android.content.Context
import org.json.JSONArray
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Stop

object StationHistoryHelper {
    const val DEFAULT_MAX_RECENT = 8

    fun bareStopId(rawId: String): String =
        rawId.trim().removePrefix("hist:").removePrefix("cz:")

    fun recordStopId(
        existing: List<String>,
        stopId: String,
        maxSize: Int = DEFAULT_MAX_RECENT
    ): List<String> {
        val clean = stopId.trim()
        if (clean.isBlank()) return existing
        val cleanBare = bareStopId(clean)
        val updated = ArrayList<String>(maxSize.coerceAtLeast(1))
        updated.add(clean)
        for (id in existing) {
            if (bareStopId(id) != cleanBare && updated.size < maxSize.coerceAtLeast(1)) {
                updated.add(id)
            }
        }
        return updated
    }
}

class StationHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(graph: GtfsGraph): List<Stop> {
        return readIds()
            .mapNotNull { id -> graph.findStopByIdFlexible(id) }
            .distinctBy { it.id }
    }

    fun record(stop: Stop, graph: GtfsGraph): List<Stop> {
        val updatedIds = StationHistoryHelper.recordStopId(readIds(), stop.id)
        writeIds(updatedIds)
        return updatedIds
            .mapNotNull { id -> graph.findStopByIdFlexible(id) }
            .distinctBy { it.id }
    }

    fun clear() {
        prefs.edit().remove(KEY_IDS).apply()
    }

    private fun readIds(): List<String> {
        val raw = prefs.getString(KEY_IDS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeIds(ids: List<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        prefs.edit().putString(KEY_IDS, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "cmeliak_station_history_v1"
        private const val KEY_IDS = "recent_stop_ids"
    }
}
