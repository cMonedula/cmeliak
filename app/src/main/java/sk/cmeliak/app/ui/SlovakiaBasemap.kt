package sk.cmeliak.app.ui

import android.content.Context
import org.json.JSONObject

data class RegionPolygon(
    val name: String,
    val rings: List<List<Pair<Double, Double>>> // (lon, lat)
)

data class CityMarker(
    val name: String,
    val lat: Double,
    val lon: Double
)

object SlovakiaBasemap {

    @Volatile
    private var cachedRegions: List<RegionPolygon>? = null

    val majorCities: List<CityMarker> = listOf(
        CityMarker("Bratislava", 48.1486, 17.1077),
        CityMarker("Trnava", 48.3774, 17.5872),
        CityMarker("Nitra", 48.3061, 18.0764),
        CityMarker("Trenčín", 48.8945, 18.0444),
        CityMarker("Žilina", 49.2231, 18.7394),
        CityMarker("B. Bystrica", 48.7363, 19.1462),
        CityMarker("Zvolen", 48.5762, 19.1371),
        CityMarker("Lučenec", 48.3325, 19.6671),
        CityMarker("Poprad", 49.0614, 20.2979),
        CityMarker("Prešov", 48.9984, 21.2339),
        CityMarker("Košice", 48.7164, 21.2611),
        CityMarker("Humenné", 48.9371, 21.9163)
    )

    fun loadRegions(context: Context): List<RegionPolygon> {
        cachedRegions?.let { return it }
        val loaded = runCatching {
            val text = context.assets.open("sk_regions.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val arr = root.getJSONArray("regions")
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val reg = arr.getJSONObject(i)
                    val name = reg.optString("name")
                    val polysArr = reg.getJSONArray("polygons")
                    val rings = buildList(polysArr.length()) {
                        for (p in 0 until polysArr.length()) {
                            val ringArr = polysArr.getJSONArray(p)
                            val pts = ArrayList<Pair<Double, Double>>(ringArr.length())
                            for (k in 0 until ringArr.length()) {
                                val pt = ringArr.getJSONArray(k)
                                pts.add(pt.getDouble(0) to pt.getDouble(1))
                            }
                            if (pts.size >= 3) add(pts)
                        }
                    }
                    add(RegionPolygon(name = name, rings = rings))
                }
            }
        }.getOrDefault(emptyList())
        cachedRegions = loaded
        return loaded
    }
}
