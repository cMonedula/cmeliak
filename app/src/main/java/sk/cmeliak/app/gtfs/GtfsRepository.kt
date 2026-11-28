package sk.cmeliak.app.gtfs

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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

    /** Downloads fresh official ŽSR GTFS timetable, validates it, and hot-reloads in memory. */
    suspend fun updateFromZsrOfficial(): Result<Pair<GtfsGraph, CsaRouter>> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(ZSR_GTFS_URL).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
            }
            val bytes = try {
                if (conn.responseCode !in 200..299) {
                    error("Server ŽSR vrátil HTTP ${conn.responseCode}")
                }
                conn.inputStream.use { it.readBytes() }
            } finally {
                conn.disconnect()
            }

            if (bytes.size < 50_000) error("Stiahnutý GTFS súbor je neúplný.")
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
        const val ZSR_GTFS_URL = "https://www.zsr.sk/files/pre-cestujucich/cestovny-poriadok/gtfs/gtfs.zip"
    }
}
