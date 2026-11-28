package sk.cmeliak.app.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Stop

data class FavoriteRoute(
    val fromStopId: String,
    val toStopId: String
)

class FavoriteRoutesStore(context: Context) {
    private val prefs = context.getSharedPreferences("cmeliak_favorites", Context.MODE_PRIVATE)

    fun load(graph: GtfsGraph): List<Pair<Stop, Stop>> {
        val raw = prefs.getString(KEY_ROUTES, null)
        if (raw == null) {
            // Sensible initial defaults on first launch
            val defaults = listOf(
                "Zvolen mesto" to "Kalinovo",
                "Lučenec" to "Zvolen mesto",
                "Zvolen mesto" to "Žilina",
                "Bratislava hl.st." to "Košice"
            ).mapNotNull { (a, b) ->
                val sa = graph.stops.firstOrNull { it.name.equals(a, ignoreCase = true) }
                val sb = graph.stops.firstOrNull { it.name.equals(b, ignoreCase = true) }
                if (sa != null && sb != null) sa to sb else null
            }
            save(defaults)
            return defaults
        }

        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val fromIdx = graph.stopIdToIndex[o.getString("from")] ?: continue
                    val toIdx = graph.stopIdToIndex[o.getString("to")] ?: continue
                    add(graph.stops[fromIdx] to graph.stops[toIdx])
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(routes: List<Pair<Stop, Stop>>) {
        val arr = JSONArray()
        for ((from, to) in routes) {
            arr.put(
                JSONObject().apply {
                    put("from", from.id)
                    put("to", to.id)
                }
            )
        }
        prefs.edit().putString(KEY_ROUTES, arr.toString()).apply()
    }

    companion object {
        private const val KEY_ROUTES = "favorite_routes_json"
    }
}
