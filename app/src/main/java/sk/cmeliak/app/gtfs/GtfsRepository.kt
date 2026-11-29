package sk.cmeliak.app.gtfs

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class GtfsRepository(private val appContext: Context) {
    private val mutex = Mutex()
    @Volatile
    private var cachedGraph: GtfsGraph? = null
    @Volatile
    private var cachedRouter: CsaRouter? = null

    private val downloadedGtfsFile: File
        get() = File(appContext.filesDir, "gtfs_zsr_latest.zip")

    suspend fun ensureLoaded(): Pair<GtfsGraph, CsaRouter> {
        cachedGraph?.let { g ->
            cachedRouter?.let { r -> return g to r }
        }
        return mutex.withLock {
            cachedGraph?.let { g ->
                cachedRouter?.let { r -> return@withLock g to r }
            }
            withContext(Dispatchers.IO) {
                val graph = loadPreferredGraph()
                val router = CsaRouter(graph)
                cachedGraph = graph
                cachedRouter = router
                graph to router
            }
        }
    }

    /**
     * Resolves the current official ŽSR GTFS download URL from Slovakia's National Open Data Catalog
     * (data.slovensko.sk SPARQL API), downloads & validates the ZIP archive, and hot-reloads in memory.
     */
    suspend fun updateFromZsrOfficial(): Result<Pair<GtfsGraph, CsaRouter>> = withContext(Dispatchers.IO) {
        runCatching {
            val resolvedUrl = resolveLatestZsrGtfsUrl() ?: FALLBACK_DATA_SLOVENSKO_ZIP_URL
            val bytes = downloadBytes(resolvedUrl)

            if (bytes.size < 50_000 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
                error("Server nevrátil platný ZIP archív grafikonu ŽSR.")
            }
            val temp = File.createTempFile("gtfs_new_", ".zip", appContext.cacheDir)
            try {
                temp.writeBytes(bytes)
                val parsed = temp.inputStream().use { GtfsLoader.loadFromZipStream(it) }
                if (parsed.stops.size < 400 || parsed.trips.size < 500) {
                    error("Stiahnutý archív neobsahuje platný grafikon ŽSR.")
                }
                temp.copyTo(downloadedGtfsFile, overwrite = true)
                val newRouter = CsaRouter(parsed)
                mutex.withLock {
                    cachedGraph = parsed
                    cachedRouter = newRouter
                }
                parsed to newRouter
            } finally {
                runCatching { temp.delete() }
            }
        }
    }

    private fun resolveLatestZsrGtfsUrl(): String? = runCatching {
        val sparql = """
            PREFIX dcat: <http://www.w3.org/ns/dcat#>
            PREFIX dct: <http://purl.org/dc/terms/>
            SELECT ?url ?modified WHERE {
              { <$ZSR_DATASET_URI> dcat:distribution ?dist . }
              UNION
              { <$ZSR_DATASET_URI> dct:hasPart ?ds . ?ds dcat:distribution ?dist . }
              ?dist dcat:downloadURL ?url .
              OPTIONAL { ?dist dct:modified ?modified . }
            }
            ORDER BY DESC(?modified)
            LIMIT 5
        """.trimIndent()
        val encoded = URLEncoder.encode(sparql, "UTF-8")
        val conn = (URL("$DATA_SLOVENSKO_SPARQL?query=$encoded").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 12_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/sparql-results+json")
            setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        val body = try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
        val bindings = JSONObject(body).optJSONObject("results")?.optJSONArray("bindings") ?: return@runCatching null
        for (i in 0 until bindings.length()) {
            val url = bindings.optJSONObject(i)?.optJSONObject("url")?.optString("value").orEmpty()
            if (url.startsWith("https://")) return@runCatching url
        }
        null
    }.getOrNull()

    private fun downloadBytes(urlStr: String): ByteArray {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                error("Server data.slovensko.sk vrátil HTTP ${conn.responseCode}")
            }
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    private fun loadPreferredGraph(): GtfsGraph {
        if (downloadedGtfsFile.exists() && downloadedGtfsFile.length() > 50_000L) {
            val custom = runCatching {
                downloadedGtfsFile.inputStream().use { GtfsLoader.loadFromZipStream(it) }
            }.getOrNull()
            if (custom != null && custom.stops.size > 400) return custom
        }
        return appContext.assets.open("gtfs.zip").use { stream ->
            GtfsLoader.loadFromZipStream(stream)
        }
    }

    companion object {
        private const val DATA_SLOVENSKO_SPARQL = "https://data.slovensko.sk/api/sparql"
        private const val ZSR_DATASET_URI = "https://data.gov.sk/set/ebeeedf1-aca2-451a-bdc0-35d536714888"
        private const val FALLBACK_DATA_SLOVENSKO_ZIP_URL =
            "https://data.slovensko.sk/download?id=556da5af-9e8a-4674-95f8-d0005299fe90"
    }
}
