package sk.cmeliak.app.security

import java.net.URI
import java.util.Locale

/**
 * Pure-JVM URL, URI, and ticket-parameter validators used across network clients,
 * WebView bridges, and external share-intent ingestion.
 */
object SecurityValidators {

    const val MIN_AZTEC_MATRIX_SIZE = 15
    const val MAX_AZTEC_MATRIX_SIZE = 151
    const val MAX_AZTEC_BASE64_LENGTH = 4096
    const val MIN_QR_MATRIX_SIZE = 21
    const val MAX_QR_MATRIX_SIZE = 177
    const val MAX_QR_BASE64_LENGTH = 6144

    private val LOCAL_TLDS = listOf(".local", ".localhost", ".internal", ".lan", ".home.arpa")
    private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val HEX_OR_SINGLE_NUM_HOST_REGEX = Regex("""^(?:0x[0-9a-f]+|\d+)$""")

    fun isValidAztecMatrixSize(size: Int): Boolean =
        size in MIN_AZTEC_MATRIX_SIZE..MAX_AZTEC_MATRIX_SIZE

    fun isValidQrMatrixSize(size: Int): Boolean =
        size in MIN_QR_MATRIX_SIZE..MAX_QR_MATRIX_SIZE

    fun isValidBarcodeMatrixSize(size: Int): Boolean =
        isValidAztecMatrixSize(size) || isValidQrMatrixSize(size)

    fun isValidPublicHttpsUrl(raw: String?): Boolean {
        val uri = parseHttpsUriWithHost(raw) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        if (host.isBlank()) return false

        val cleanHost = host.removePrefix("[").removeSuffix("]")
        val isIpv6 = cleanHost.contains(':')
        if (isIpv6) {
            return isPublicIpv6Literal(cleanHost)
        }

        if (!cleanHost.contains('.')) return false
        if (LOCAL_TLDS.any { cleanHost.endsWith(it) }) return false
        if (HEX_OR_SINGLE_NUM_HOST_REGEX.matches(cleanHost)) return false

        val ipv4Match = IPV4_REGEX.matchEntire(cleanHost)
        if (ipv4Match != null) {
            val octets = ipv4Match.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
            if (octets.any { it !in 0..255 }) return false
            return isPublicIpv4(octets[0], octets[1], octets[2], octets[3])
        }

        return true
    }

    fun isTrustedZsskUrl(raw: String?): Boolean {
        if (!isValidPublicHttpsUrl(raw)) return false
        val host = extractNormalizedHost(raw) ?: return false
        return host == "zssk.sk" || host.endsWith(".zssk.sk")
    }

    fun isTrustedZsskShopUrl(raw: String?): Boolean {
        if (!isValidPublicHttpsUrl(raw)) return false
        val host = extractNormalizedHost(raw) ?: return false
        return host == "predaj.zssk.sk" || host.endsWith(".predaj.zssk.sk")
    }

    fun isTrustedGtfsDownloadUrl(raw: String?): Boolean {
        if (!isValidPublicHttpsUrl(raw)) return false
        val host = extractNormalizedHost(raw) ?: return false
        return host == "data.slovensko.sk" ||
            host == "slovensko.sk" ||
            host == "zsr.sk" ||
            host.endsWith(".slovensko.sk") ||
            host.endsWith(".zsr.sk")
    }

    fun isTrustedCzechGtfsDownloadUrl(raw: String?): Boolean {
        if (!isValidPublicHttpsUrl(raw)) return false
        val uri = parseHttpsUriWithHost(raw) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        val path = uri.rawPath ?: return false
        if (path.contains("..") || path.contains('\\')) return false
        return when (host) {
            "github.com" ->
                path.startsWith("/cMonedula/cmeliak/releases/download/cz-rail-gtfs-data/")
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com" -> true
            "raw.githubusercontent.com" ->
                path.startsWith("/cMonedula/cmeliak/") ||
                    path.startsWith("/tangero/jizdni-rady-czech-republic/")
            "api.github.com" ->
                path == "/repos/tangero/jizdni-rady-czech-republic" ||
                    path.startsWith("/repos/tangero/jizdni-rady-czech-republic/")
            else -> false
        }
    }

    fun isTrustedHistoricGtfsDownloadUrl(raw: String?): Boolean {
        if (!isValidPublicHttpsUrl(raw)) return false
        val uri = parseHttpsUriWithHost(raw) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        val path = uri.rawPath ?: return false
        if (path.contains("..") || path.contains('\\')) return false
        return when (host) {
            "github.com" ->
                path.startsWith("/cMonedula/cmeliak/releases/download/historic-rail-gtfs-data/")
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com" -> true
            "raw.githubusercontent.com" ->
                path.startsWith("/cMonedula/cmeliak/")
            else -> false
        }
    }

    fun isSafeExternalImportUri(
        scheme: String?,
        authority: String?,
        appPackageName: String
    ): Boolean {
        if (!scheme.equals("content", ignoreCase = true)) return false
        val auth = authority?.trim().orEmpty()
        if (auth.isBlank()) return false
        val pkg = appPackageName.trim()
        if (pkg.isBlank()) return false
        if (auth.equals(pkg, ignoreCase = true)) return false
        if (auth.equals("$pkg.fileprovider", ignoreCase = true)) return false
        if (auth.startsWith("$pkg.", ignoreCase = true)) return false
        return true
    }

    private fun extractNormalizedHost(raw: String?): String? {
        val uri = parseHttpsUriWithHost(raw) ?: return null
        return uri.host?.lowercase(Locale.ROOT)?.trimEnd('.')?.takeIf { it.isNotBlank() }
    }

    private fun parseHttpsUriWithHost(raw: String?): URI? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (uri.rawUserInfo != null) return null
        if (uri.host.isNullOrBlank()) return null
        return uri
    }

    private fun isPublicIpv4(a: Int, b: Int, c: Int, d: Int): Boolean {
        if (a == 0) return false // 0.0.0.0/8 unspecified
        if (a == 10) return false // 10.0.0.0/8 private
        if (a == 127) return false // 127.0.0.0/8 loopback
        if (a == 169 && b == 254) return false // 169.254.0.0/16 link-local
        if (a == 172 && b in 16..31) return false // 172.16.0.0/12 private
        if (a == 192 && b == 168) return false // 192.168.0.0/16 private
        if (a == 100 && b in 64..127) return false // 100.64.0.0/10 CGNAT
        if (a == 192 && b == 0 && (c == 0 || c == 2)) return false // IETF / TEST-NET-1
        if (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100))) return false // benchmark / TEST-NET-2
        if (a == 203 && b == 0 && c == 113) return false // TEST-NET-3
        if (a >= 224) return false // multicast / reserved
        return !(a == 255 && b == 255 && c == 255 && d == 255)
    }

    private fun isPublicIpv6Literal(cleanHost: String): Boolean {
        val lower = cleanHost.lowercase(Locale.ROOT)
        // Reject zone IDs, loopback, unspecified, link-local, ULA, and IPv4-mapped forms
        if (lower.contains('%')) return false
        if (lower == "::" || lower == "::1" || lower == "0:0:0:0:0:0:0:1" || lower == "0:0:0:0:0:0:0:0") return false
        if (lower.startsWith("fe8") || lower.startsWith("fe9") || lower.startsWith("fea") || lower.startsWith("feb")) return false
        if (lower.startsWith("fc") || lower.startsWith("fd")) return false
        if (lower.startsWith("::ffff:")) return false
        if (lower.startsWith("ff")) return false
        return false // Disallow raw IPv6 literals for RSS/web hosts to avoid ambiguous literal bypasses
    }
}
