package sk.cmeliak.app.ui

import android.content.Context
import org.json.JSONObject
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.HistoricCarrierScope

data class MapGeoBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)

enum class MapFocusMode {
    SK_ONLY,
    CS_BOTH,
    CZ_ONLY;

    val includeSlovakia: Boolean
        get() = this != CZ_ONLY

    val includeCzechia: Boolean
        get() = this != SK_ONLY

    fun overviewBounds(): MapGeoBounds = when (this) {
        SK_ONLY -> MapGeoBounds(47.65, 49.68, 16.75, 22.65)
        CS_BOTH -> MapGeoBounds(47.65, 51.12, 12.02, 22.65)
        CZ_ONLY -> MapGeoBounds(48.50, 51.12, 12.02, 18.92)
    }

    fun isOutsideFocusArea(lat: Double, lon: Double): Boolean = when (this) {
        SK_ONLY -> lat < 47.72 || lat > 49.62 || lon < 16.83 || lon > 22.57
        CS_BOTH -> lat < 47.72 || lat > 51.08 || lon < 12.08 || lon > 22.57
        CZ_ONLY -> lat < 48.52 || lat > 51.08 || lon < 12.08 || lon > 18.88
    }

    companion object {
        fun fromEnabledFeeds(
            slovakEnabled: Boolean,
            czechEnabled: Boolean,
            historicEnabled: Boolean = false,
            historicScope: HistoricCarrierScope = HistoricCarrierScope.BOTH
        ): MapFocusMode {
            val effectiveSk = slovakEnabled || (historicEnabled && historicScope.includesSlovak)
            val effectiveCz = czechEnabled || (historicEnabled && historicScope.includesCzech)
            return when {
                effectiveSk && effectiveCz -> CS_BOTH
                effectiveCz -> CZ_ONLY
                else -> SK_ONLY
            }
        }
    }
}

data class BasemapLayerData(
    val primaryRegions: List<RegionPolygon>,
    val neighborCountries: List<CountryPolygon>,
    val primaryCountryOutlines: List<CountryPolygon>
)

data class RegionPolygon(
    val name: String,
    val rings: List<List<Pair<Double, Double>>> // (lon, lat)
)

data class CountryPolygon(
    val code: String,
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

    @Volatile
    private var cachedCzechRegions: List<RegionPolygon>? = null

    @Volatile
    private var cachedNeighbors: List<CountryPolygon>? = null

    @Volatile
    private var cachedSkOutline: CountryPolygon? = null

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

    val majorCzechCities: List<CityMarker> = listOf(
        CityMarker("Praha", 50.0833, 14.4352),
        CityMarker("Brno", 49.1906, 16.6129),
        CityMarker("Ostrava", 49.8511, 18.2673),
        CityMarker("Olomouc", 49.5919, 17.2783),
        CityMarker("Pardubice", 50.0320, 15.7565),
        CityMarker("Hradec Králové", 50.2144, 15.8104),
        CityMarker("Břeclav", 48.7536, 16.8936),
        CityMarker("České Budějovice", 48.9745, 14.4883),
        CityMarker("Plzeň", 49.7435, 13.3881),
        CityMarker("Liberec", 50.7647, 15.0562),
        CityMarker("Ústí n.Labem", 50.6594, 14.0419),
        CityMarker("Jihlava", 49.3961, 15.5912)
    )

    val nonCsEuropeanCities: List<CityMarker> = listOf(
        // Rakúsko
        CityMarker("Wien", 48.1852, 16.3765),
        CityMarker("Graz", 47.0722, 15.4167),
        CityMarker("Linz", 48.2903, 14.2906),
        CityMarker("Salzburg", 47.8130, 13.0458),
        // Maďarsko
        CityMarker("Budapest", 47.5004, 19.0839),
        CityMarker("Győr", 47.6824, 17.6345),
        CityMarker("Miskolc", 48.0987, 20.8096),
        CityMarker("Debrecen", 47.5205, 21.6279),
        // Poľsko
        CityMarker("Kraków", 50.0684, 19.9479),
        CityMarker("Katowice", 50.2576, 19.0172),
        CityMarker("Wrocław", 51.0989, 17.0366),
        CityMarker("Warszawa", 52.2288, 21.0033),
        // Nemecko a Švajčiarsko
        CityMarker("Berlin", 52.5251, 13.3694),
        CityMarker("Dresden", 51.0406, 13.7320),
        CityMarker("München", 48.1402, 11.5583),
        CityMarker("Zürich", 47.3779, 8.5402),
        // Ukrajina
        CityMarker("Užhorod", 48.6108, 22.2994),
        CityMarker("Ľvov", 49.8397, 24.0297)
    )

    val europeanCities: List<CityMarker> = majorCzechCities.take(9) + nonCsEuropeanCities

    fun isOutsideSlovakia(lat: Double, lon: Double): Boolean =
        lat < 47.72 || lat > 49.62 || lon < 16.83 || lon > 22.57

    internal fun parseRegionsJson(jsonText: String): List<RegionPolygon> {
        val root = JSONObject(jsonText)
        val arr = root.getJSONArray("regions")
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val reg = arr.getJSONObject(i)
                val name = reg.optString("name")
                val polysArr = reg.getJSONArray("polygons")
                val rings = parsePolygonRings(polysArr)
                add(RegionPolygon(name = name, rings = rings))
            }
        }
    }

    fun loadCzechRegions(context: Context): List<RegionPolygon> {
        cachedCzechRegions?.let { return it }
        val loaded = runCatching {
            val text = context.assets.open("cz_regions.json").bufferedReader().use { it.readText() }
            parseRegionsJson(text)
        }.getOrDefault(emptyList())
        cachedCzechRegions = loaded
        return loaded
    }

    internal fun parseSingleCountryJson(jsonText: String): CountryPolygon? {
        val item = JSONObject(jsonText)
        val rings = parsePolygonRings(item.getJSONArray("polygons"))
        if (rings.isEmpty()) return null
        return CountryPolygon(
            code = item.optString("code"),
            name = item.optString("name"),
            rings = rings
        )
    }

    fun loadSlovakiaCountryOutline(context: Context): CountryPolygon? {
        cachedSkOutline?.let { return it }
        val loaded = runCatching {
            val text = context.assets.open("sk_country_outline.json").bufferedReader().use { it.readText() }
            parseSingleCountryJson(text)
        }.getOrNull()
        if (loaded != null) {
            cachedSkOutline = loaded
        }
        return loaded
    }

    fun activeMapFocusMode(context: Context): MapFocusMode {
        val repo = GtfsRepository(context.applicationContext)
        return MapFocusMode.fromEnabledFeeds(
            slovakEnabled = repo.isSlovakRailEnabled(),
            czechEnabled = repo.isCzechRailEnabled(),
            historicEnabled = repo.isHistoricRailEnabled(),
            historicScope = repo.getHistoricCarrierScope()
        )
    }

    fun loadBasemapForMode(context: Context, mode: MapFocusMode): BasemapLayerData {
        val skRegions = if (mode.includeSlovakia) loadRegions(context) else emptyList()
        val czRegions = if (mode.includeCzechia) loadCzechRegions(context) else emptyList()
        val ceNeighbors = loadNeighborCountries(context)
        val czOutline = ceNeighbors.firstOrNull { it.code == "CZ" }
        val skOutline = loadSlovakiaCountryOutline(context)

        return when (mode) {
            MapFocusMode.SK_ONLY -> BasemapLayerData(
                primaryRegions = skRegions,
                neighborCountries = ceNeighbors,
                primaryCountryOutlines = listOfNotNull(skOutline)
            )
            MapFocusMode.CS_BOTH -> BasemapLayerData(
                primaryRegions = czRegions + skRegions,
                neighborCountries = ceNeighbors.filterNot { it.code == "CZ" },
                primaryCountryOutlines = listOfNotNull(czOutline, skOutline)
            )
            MapFocusMode.CZ_ONLY -> BasemapLayerData(
                primaryRegions = czRegions,
                neighborCountries = ceNeighbors.filterNot { it.code == "CZ" } + listOfNotNull(skOutline),
                primaryCountryOutlines = listOfNotNull(czOutline)
            )
        }
    }

    fun loadRegions(context: Context): List<RegionPolygon> {
        cachedRegions?.let { return it }
        val loaded = runCatching {
            val text = context.assets.open("sk_regions.json").bufferedReader().use { it.readText() }
            parseRegionsJson(text)
        }.getOrDefault(emptyList())
        cachedRegions = loaded
        return loaded
    }

    internal fun parseNeighborCountriesJson(jsonText: String): List<CountryPolygon> {
        val root = JSONObject(jsonText)
        val arr = root.getJSONArray("countries")
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val code = item.optString("code")
                val name = item.optString("name")
                val polysArr = item.getJSONArray("polygons")
                val rings = parsePolygonRings(polysArr)
                if (rings.isNotEmpty()) {
                    add(CountryPolygon(code = code, name = name, rings = rings))
                }
            }
        }
    }

    fun loadNeighborCountries(context: Context): List<CountryPolygon> {
        cachedNeighbors?.let { return it }
        val loaded = runCatching {
            val text = context.assets.open("ce_neighbors.json").bufferedReader().use { it.readText() }
            parseNeighborCountriesJson(text)
        }.getOrDefault(emptyList())
        cachedNeighbors = loaded
        return loaded
    }

    private fun parsePolygonRings(polysArr: org.json.JSONArray): List<List<Pair<Double, Double>>> {
        return buildList(polysArr.length()) {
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
    }
}
