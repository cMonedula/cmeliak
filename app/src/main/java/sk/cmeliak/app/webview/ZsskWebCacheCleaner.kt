package sk.cmeliak.app.webview

import android.content.Context
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Clears Android WebView HTTP/GPU disk caches while leaving ZSSK cookies, local storage,
 * session storage, and saved credentials untouched.
 */
object ZsskWebCacheCleaner {

    fun safeWebViewCacheDirs(context: Context): List<File> {
        val dataRoot = context.dataDir
        return listOf(
            File(context.cacheDir, "WebView"),
            File(context.cacheDir, "org.chromium.android_webview"),
            File(dataRoot, "app_webview/Default/Cache"),
            File(dataRoot, "app_webview/Default/Code Cache"),
            File(dataRoot, "app_webview/Default/GPUCache")
        )
    }

    suspend fun clearWebViewHttpCache(context: Context): Long {
        val dirs = safeWebViewCacheDirs(context)
        val before = withContext(Dispatchers.IO) { measureDirsBytes(dirs) }

        withContext(Dispatchers.Main) {
            runCatching {
                val webView = WebView(context)
                try {
                    webView.clearCache(true)
                } finally {
                    webView.destroy()
                }
            }
        }

        val after = withContext(Dispatchers.IO) {
            for (dir in dirs) {
                if (dir.isDirectory) {
                    dir.listFiles()?.forEach { child ->
                        runCatching { child.deleteRecursively() }
                    }
                }
            }
            measureDirsBytes(dirs)
        }
        return (before - after).coerceAtLeast(0L)
    }

    fun formatBytesSk(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val locale = Locale.forLanguageTag("sk-SK")
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(locale, "%.0f KB", safe / 1024.0)
            else -> String.format(locale, "%.1f MB", safe / (1024.0 * 1024.0))
        }
    }

    private fun measureDirsBytes(dirs: List<File>): Long {
        var total = 0L
        for (dir in dirs) {
            if (!dir.exists()) continue
            total += dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }
        }
        return total
    }
}
