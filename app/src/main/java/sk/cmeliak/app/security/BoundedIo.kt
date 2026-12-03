package sk.cmeliak.app.security

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.Charset

/**
 * Memory-safe stream readers and redirect-validated HTTPS connection helpers.
 */
object BoundedIo {

    /**
     * Reads all bytes from [input] up to [maxBytes] without closing [input].
     * Throws [IOException] immediately if the limit is exceeded.
     */
    fun readBytesLimited(input: InputStream, maxBytes: Int): ByteArray {
        require(maxBytes >= 0) { "maxBytes must be non-negative" }
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream(minOf(maxBytes, 32 * 1024))
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IOException("Stream exceeded maximum allowed size of $maxBytes bytes")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * Reads text from [input] up to [maxBytes] without closing [input].
     */
    fun readTextLimited(
        input: InputStream,
        maxBytes: Int,
        charset: Charset = Charsets.UTF_8
    ): String {
        return String(readBytesLimited(input, maxBytes), charset)
    }

    /**
     * Opens an HTTPS [HttpURLConnection], disables automatic cross-origin redirects,
     * and manually validates every redirect target against [urlValidator].
     */
    fun openValidatedHttpsConnection(
        initialUrl: String,
        maxRedirects: Int = 5,
        connectTimeoutMs: Int = 10_000,
        readTimeoutMs: Int = 15_000,
        urlValidator: (String) -> Boolean = SecurityValidators::isValidPublicHttpsUrl,
        configureRequest: (HttpURLConnection, String) -> Unit = { _, _ -> }
    ): HttpURLConnection {
        var currentUrl = initialUrl.trim()
        var redirects = 0
        while (true) {
            if (!urlValidator(currentUrl)) {
                throw SecurityException("Blocked untrusted or non-HTTPS URL")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                configureRequest(this, currentUrl)
            }
            val status = try {
                conn.responseCode
            } catch (t: Throwable) {
                conn.disconnect()
                throw t
            }
            if (status in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                conn.disconnect()
                if (location.isBlank() || redirects >= maxRedirects) {
                    throw IOException("Invalid or excessive HTTP redirects ($status)")
                }
                val resolved = runCatching {
                    URI(currentUrl).resolve(location).toString()
                }.getOrNull() ?: throw IOException("Malformed redirect location")
                currentUrl = resolved
                redirects++
                continue
            }
            return conn
        }
    }
}

/**
 * InputStream wrapper enforcing an upper bound [maxTotalBytes] across a stream or ZIP archive.
 */
class BoundedInputStream(
    private val delegate: InputStream,
    private val maxTotalBytes: Long,
    private val closeDelegate: Boolean = false
) : InputStream() {

    var totalRead: Long = 0L
        private set

    override fun read(): Int {
        val b = delegate.read()
        if (b != -1) {
            advance(1L)
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = delegate.read(b, off, len)
        if (n > 0) {
            advance(n.toLong())
        }
        return n
    }

    override fun close() {
        if (closeDelegate) {
            delegate.close()
        }
    }

    private fun advance(bytes: Long) {
        totalRead += bytes
        if (totalRead > maxTotalBytes) {
            throw IOException("Input exceeded maximum allowed size of $maxTotalBytes bytes")
        }
    }
}
