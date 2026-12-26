package sk.cmeliak.app.trip

import android.content.Context
import androidx.annotation.StringRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.AlightingConnectionsResolver
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.JourneyLeg
import sk.cmeliak.app.gtfs.normalizeSk
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.tickets.StoredTicket
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class DisruptionSourceSlot(
    val id: String,
    val label: String,
    val defaultEnabled: Boolean,
    val defaultUrl: String,
    val isAlwaysSlovakia: Boolean = false,
    val isAlwaysCzechia: Boolean = false,
    @StringRes val labelRes: Int? = null
) {
    ZSSK(
        id = "zssk",
        label = "ZSSK",
        defaultEnabled = true,
        defaultUrl = "https://mastodon.social/@zssk_mimoriadne.rss",
        isAlwaysSlovakia = true
    ),
    ZSR_PLANNED(
        id = "zsr_planned",
        label = "ŽSR / ZSSK plán výluk",
        defaultEnabled = true,
        defaultUrl = "https://raw.githubusercontent.com/cMonedula/cmeliak/planned-closures/planned_closures.json",
        isAlwaysSlovakia = true,
        labelRes = R.string.disruption_src_zsr_planned
    ),
    CD(
        id = "cd",
        label = "České dráhy (ČD)",
        defaultEnabled = true,
        defaultUrl = "https://www.cd.cz/rss/omezeni.rss",
        isAlwaysCzechia = true,
        labelRes = R.string.disruption_src_cd
    ),
    REGIOJET(
        id = "regiojet",
        label = "RegioJet",
        defaultEnabled = false,
        defaultUrl = ""
    ),
    LEO_EXPRESS(
        id = "leoexpress",
        label = "Leo Express",
        defaultEnabled = false,
        defaultUrl = ""
    ),
    OEBB(
        id = "oebb",
        label = "ÖBB",
        defaultEnabled = false,
        defaultUrl = ""
    ),
    CUSTOM(
        id = "custom",
        label = "Vlastný zdroj (hook)",
        defaultEnabled = false,
        defaultUrl = "",
        labelRes = R.string.disruption_src_custom
    );

    fun localizedLabel(context: Context): String = labelRes?.let { context.getString(it) } ?: label

    companion object {
        fun fromId(id: String?): DisruptionSourceSlot? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

data class DisruptionSourceConfig(
    val slot: DisruptionSourceSlot,
    val enabled: Boolean = slot.defaultEnabled,
    val url: String = slot.defaultUrl
) {
    fun validUrlOrNull(): String? {
        if (!enabled) return null
        val trimmed = url.trim()
        return trimmed.takeIf { SecurityValidators.isValidPublicHttpsUrl(it) }
    }
}

data class DisruptionSettings(
    val includeSlovakia: Boolean = true,
    val includeCzechia: Boolean = false,
    val showMinorTrackClosures: Boolean = false,
    val sources: List<DisruptionSourceConfig> = DisruptionSourceSlot.entries.map { DisruptionSourceConfig(it) }
) {
    val slovakiaOnly: Boolean
        get() = includeSlovakia && !includeCzechia

    val czechiaOnly: Boolean
        get() = includeCzechia && !includeSlovakia

    fun activeSources(): List<DisruptionSourceConfig> = sources.filter { it.validUrlOrNull() != null }
}

data class PlannedClosureWindow(
    val dateYmd: String,
    val startMin: Int,
    val endMin: Int
)

enum class DisruptionSeverity {
    CANCELLED,
    NAD,
    COACH_ORDER,
    DELAY,
    RESOLVED,
    INFO
}

data class TrainDisruption(
    val id: String,
    val text: String,
    val publishedEpochMs: Long,
    val trainNumbers: Set<String>,
    val trainLabels: List<String>,
    val delayMinutes: Int?,
    val severity: DisruptionSeverity,
    val link: String = "",
    val sourceId: String = DisruptionSourceSlot.ZSSK.id,
    val sourceLabel: String = DisruptionSourceSlot.ZSSK.label,
    val isPlannedClosure: Boolean = false,
    val isMinorTrackWork: Boolean = false,
    val affectedEndpoints: List<String> = emptyList(),
    val activeWindows: List<PlannedClosureWindow> = emptyList(),
    val validFromEpochMs: Long? = null,
    val validUntilEpochMs: Long? = null
) {
    fun shortBadge(): String = when {
        isPlannedClosure && isMinorTrackWork -> "Práce na jednej koľaji"
        isPlannedClosure && severity == DisruptionSeverity.CANCELLED -> "Plánovaná výluka (neprejazdné)"
        isPlannedClosure && severity == DisruptionSeverity.NAD -> "Plánovaná výluka (NAD)"
        isPlannedClosure && severity == DisruptionSeverity.INFO -> "Plánovaná výluka"
        severity == DisruptionSeverity.CANCELLED -> "Odrieknutý / prerušené"
        severity == DisruptionSeverity.NAD -> "Náhradná doprava (NAD)"
        severity == DisruptionSeverity.COACH_ORDER -> "Zmena radenia"
        severity == DisruptionSeverity.DELAY -> if (delayMinutes != null) "Meškanie ~$delayMinutes min" else "Meškanie"
        severity == DisruptionSeverity.RESOLVED -> "Podľa CP / obnovené"
        else -> "Mimoriadnosť"
    }

    fun shortBadge(context: Context): String = when {
        isPlannedClosure && isMinorTrackWork -> context.getString(R.string.disruption_badge_single_track)
        isPlannedClosure && severity == DisruptionSeverity.CANCELLED -> context.getString(R.string.disruption_badge_planned_cancelled)
        isPlannedClosure && severity == DisruptionSeverity.NAD -> context.getString(R.string.disruption_badge_planned_nad)
        isPlannedClosure && severity == DisruptionSeverity.INFO -> context.getString(R.string.disruption_badge_planned_info)
        severity == DisruptionSeverity.CANCELLED -> context.getString(R.string.disruption_badge_cancelled)
        severity == DisruptionSeverity.NAD -> context.getString(R.string.disruption_badge_nad)
        severity == DisruptionSeverity.COACH_ORDER -> context.getString(R.string.disruption_badge_coach_order)
        severity == DisruptionSeverity.DELAY -> if (delayMinutes != null) {
            context.getString(R.string.disruption_badge_delay_min, delayMinutes)
        } else {
            context.getString(R.string.disruption_badge_delay)
        }
        severity == DisruptionSeverity.RESOLVED -> context.getString(R.string.disruption_badge_resolved)
        else -> context.getString(R.string.disruption_badge_info)
    }

    fun localizedSourceLabel(context: Context): String =
        DisruptionSourceSlot.fromId(sourceId)?.localizedLabel(context) ?: sourceLabel
}

object DisruptionParser {
    private val ITEM_REGEX = Regex("""<item>(.*?)</item>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TAG_REGEX = Regex("""<[^>]+>""")
    private val TRAIN_REGEX = Regex("""\b(Os|R|REX|Ex|EC|IC|EN|SC|RR|Zr|RJ|LE|RJX|NJ)\s*(\d{2,5})\b""", RegexOption.IGNORE_CASE)
    private val DELAY_REGEX = Regex("""(?:mešk\w*|zpožd\w*|cca|asi|o)\s*(?:zo\s+stanice\s+[^0-9]{1,35})?(\d{1,3})\s*min""", RegexOption.IGNORE_CASE)
    private val DELAY_FALLBACK_REGEX = Regex("""(\d{1,3})\s*min[úu]t""", RegexOption.IGNORE_CASE)

    fun parsePayload(
        raw: String,
        sourceSlot: DisruptionSourceSlot = DisruptionSourceSlot.ZSSK
    ): List<TrainDisruption> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            parseJson(trimmed, sourceSlot)
        } else {
            parseRss(trimmed, sourceSlot)
        }
    }

    fun parseRss(xml: String, sourceSlot: DisruptionSourceSlot = DisruptionSourceSlot.ZSSK): List<TrainDisruption> {
        val out = ArrayList<TrainDisruption>()
        for (match in ITEM_REGEX.findAll(xml)) {
            val block = match.groupValues[1]
            val guid = extractXmlTag(block, "guid").ifBlank { extractXmlTag(block, "link") }
            val link = extractXmlTag(block, "link")
            val pubDate = extractXmlTag(block, "pubDate")
            val titleRaw = extractXmlTag(block, "title")
            val descRaw = extractXmlTag(block, "description")
            val cleanDesc = cleanHtml(descRaw)
            val cleanTitle = cleanHtml(titleRaw)
            val combined = when {
                cleanDesc.isNotBlank() && cleanTitle.isNotBlank() && !cleanDesc.startsWith(cleanTitle, ignoreCase = true) ->
                    "$cleanTitle – $cleanDesc"
                cleanDesc.isNotBlank() -> cleanDesc
                else -> cleanTitle
            }
            if (combined.isBlank()) continue
            val epochMs = parseRfc1123(pubDate)
            out.add(
                buildDisruption(
                    id = "${sourceSlot.id}:${guid.ifBlank { combined.hashCode().toString() }}",
                    text = combined,
                    publishedEpochMs = epochMs,
                    link = link,
                    sourceSlot = sourceSlot
                )
            )
        }
        return out
    }

    fun parseJson(jsonText: String, sourceSlot: DisruptionSourceSlot = DisruptionSourceSlot.CUSTOM): List<TrainDisruption> {
        val arr = runCatching {
            if (jsonText.startsWith("[")) JSONArray(jsonText)
            else JSONObject(jsonText).optJSONArray("items")
                ?: JSONObject(jsonText).optJSONArray("disruptions")
                ?: JSONArray()
        }.getOrNull() ?: return emptyList()

        val out = ArrayList<TrainDisruption>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawText = obj.optString("text").ifBlank { obj.optString("description") }
            val cleanText = cleanHtml(rawText)
            if (cleanText.isBlank()) continue

            val rawId = obj.optString("id").ifBlank { obj.optString("guid") }.ifBlank { cleanText.hashCode().toString() }
            val link = obj.optString("link")
            val epochMs = when {
                obj.has("epochMs") -> obj.optLong("epochMs", System.currentTimeMillis())
                obj.has("publishedEpochMs") -> obj.optLong("publishedEpochMs", System.currentTimeMillis())
                obj.has("publishedAt") -> runCatching { Instant.parse(obj.getString("publishedAt")).toEpochMilli() }
                    .getOrElse { parseRfc1123(obj.optString("publishedAt")) }
                else -> System.currentTimeMillis()
            }

            val auto = buildDisruption("${sourceSlot.id}:$rawId", cleanText, epochMs, link, sourceSlot)
            val preTrains = obj.optJSONArray("trains")?.let { ta ->
                (0 until ta.length()).mapNotNull { idx -> ta.optString(idx).takeIf { it.isNotBlank() } }
            }.orEmpty()
            val preNumbers = preTrains.mapNotNull { Regex("""\d{2,5}""").find(it)?.value }.toSet()
            val preDelay = if (obj.has("delayMinutes") && !obj.isNull("delayMinutes")) obj.optInt("delayMinutes") else auto.delayMinutes
            val preSeverity = obj.optString("severity").takeIf { it.isNotBlank() }?.let { s ->
                runCatching { DisruptionSeverity.valueOf(s.uppercase(Locale.ROOT)) }.getOrNull()
            } ?: auto.severity
            val customLabel = obj.optString("carrier").ifBlank { obj.optString("source") }
            val endpoints = obj.optJSONArray("endpoints")?.let { ea ->
                (0 until ea.length()).mapNotNull { idx -> ea.optString(idx).trim().takeIf { it.isNotEmpty() } }
            }.orEmpty()
            val windows = obj.optJSONArray("windows")?.let { wa ->
                (0 until wa.length()).mapNotNull { idx ->
                    val wo = wa.optJSONObject(idx) ?: return@mapNotNull null
                    val dYmd = wo.optString("date", "").trim()
                    if (dYmd.length != 10) return@mapNotNull null
                    val sMin = wo.optInt("startMin", 0).coerceIn(0, 1440)
                    val eMin = wo.optInt("endMin", 1440).coerceIn(sMin, 1440)
                    PlannedClosureWindow(dateYmd = dYmd, startMin = sMin, endMin = eMin)
                }
            }.orEmpty()
            val validFromMs = if (obj.has("validFromMs") && !obj.isNull("validFromMs")) obj.optLong("validFromMs") else null
            val validUntilMs = if (obj.has("validUntilMs") && !obj.isNull("validUntilMs")) obj.optLong("validUntilMs") else null
            val plannedFlag = obj.optBoolean("planned", false) ||
                (sourceSlot == DisruptionSourceSlot.ZSR_PLANNED && (windows.isNotEmpty() || validFromMs != null))
            val minorTrackWork = obj.optBoolean("minorTrackWork", false)

            out.add(
                auto.copy(
                    trainLabels = preTrains.ifEmpty { auto.trainLabels },
                    trainNumbers = preNumbers.ifEmpty { auto.trainNumbers },
                    delayMinutes = preDelay,
                    severity = preSeverity,
                    sourceLabel = customLabel.ifBlank { auto.sourceLabel },
                    isPlannedClosure = plannedFlag,
                    isMinorTrackWork = minorTrackWork,
                    affectedEndpoints = endpoints,
                    activeWindows = windows,
                    validFromEpochMs = validFromMs,
                    validUntilEpochMs = validUntilMs
                )
            )
        }
        return out
    }

    private fun buildDisruption(
        id: String,
        text: String,
        publishedEpochMs: Long,
        link: String,
        sourceSlot: DisruptionSourceSlot
    ): TrainDisruption {
        val labels = ArrayList<String>()
        val numbers = LinkedHashSet<String>()
        for (m in TRAIN_REGEX.findAll(text)) {
            val cat = m.groupValues[1]
            val num = m.groupValues[2]
            labels.add("$cat $num")
            numbers.add(num)
        }
        val lower = text.lowercase(Locale.ROOT)
        val delayMin = (DELAY_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?: DELAY_FALLBACK_REGEX.find(text)?.groupValues?.getOrNull(1))?.toIntOrNull()

        val severity = when {
            lower.contains("pôjde ako vlak podľa cp") || lower.contains("obnovená") || lower.contains("obnovena") || lower.contains("provoz obnoven") -> DisruptionSeverity.RESOLVED
            lower.contains("odrieknut") || lower.contains("odřeknut") || lower.contains("prerušen") || lower.contains("prerusen") || lower.contains("přerušen") -> DisruptionSeverity.CANCELLED
            lower.contains("náhradnou autobusovou") || lower.contains("nahradnou autobusovou") || lower.contains("náhradní autobus") || lower.contains("výluka") || lower.contains("vyluka") || Regex("""\bnad\b""").containsMatchIn(lower) -> DisruptionSeverity.NAD
            lower.contains("zmena radenia") || lower.contains("zmenenom raden") || lower.contains("obrátenom raden") || lower.contains("obratenom raden") ||
                lower.contains("chýba vozeň") || lower.contains("chyba vozen") || lower.contains("bez vozňa") || lower.contains("bez vozna") ||
                lower.contains("bez reštauračného") || lower.contains("bez restauracneho") || lower.contains("bez 1. triedy") ||
                lower.contains("změna řazení") || lower.contains("řazení vlaku") -> DisruptionSeverity.COACH_ORDER
            lower.contains("mešk") || lower.contains("mesk") || lower.contains("zpožd") || delayMin != null -> DisruptionSeverity.DELAY
            else -> DisruptionSeverity.INFO
        }
        return TrainDisruption(
            id = id,
            text = text,
            publishedEpochMs = publishedEpochMs,
            trainNumbers = numbers,
            trainLabels = labels.distinct(),
            delayMinutes = delayMin,
            severity = severity,
            link = link,
            sourceId = sourceSlot.id,
            sourceLabel = sourceSlot.label
        )
    }

    private fun extractXmlTag(block: String, tag: String): String {
        val m = Regex("""<$tag[^>]*>(.*?)</$tag>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(block)
        return m?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private fun cleanHtml(raw: String): String {
        val unescaped = raw
            .replace("<![CDATA[", "")
            .replace("]]>", "")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""</p>""", RegexOption.IGNORE_CASE), " ")
        return TAG_REGEX.replace(unescaped, "")
            .replace(Regex("""\bVíce\s*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private val CZ_DATE_FMT = DateTimeFormatter.ofPattern("d.M.yyyy H:mm")

    private fun parseRfc1123(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return System.currentTimeMillis()
        runCatching {
            return ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }
        runCatching {
            return LocalDateTime.parse(trimmed, CZ_DATE_FMT)
                .atZone(ZoneId.of("Europe/Prague"))
                .toInstant()
                .toEpochMilli()
        }
        return System.currentTimeMillis()
    }
}

object DisruptionMatcher {
    private val NUM_REGEX = Regex("""\d{2,5}""")
    private val TRAIN_CODE_REGEX = Regex("""\b(Os|R|REX|Ex|EC|IC|EN|SC|RR|Zr|RJ|LE|RJX|NJ)\s*(\d{2,5})\b""", RegexOption.IGNORE_CASE)
    private val INTERNATIONAL_TRAIN_CATEGORIES = setOf("EC", "EX", "IC", "EN", "SC", "RJ", "RJX", "NJ", "R", "REX")

    data class AffectedSection(
        val rawNormalized: String,
        val endpoints: List<String>
    )

    private data class BorderCorridor(
        val skHub: String,
        val branchAndForeignStations: Set<String>
    )

    /**
     * Unambiguous Slovak railway stations and SK-CZ/AT/HU/PL border stations (normalized, no diacritics).
     * Pure country/carrier keywords are intentionally separated from station-level matching.
     */
    private val SLOVAK_STATION_TOKENS = listOf(
        "bratislava", "kuty", "brodske", "cadca", "svrcinovec", "cierne pri cadci", "skalite",
        "zilina", "puchov", "dohnany", "luky pod makytou", "lazy pod makytou", "lysa pod makytou", "strelenka",
        "trencianska tepla", "nemsova", "horne srnie", "nove mesto nad vahom", "myjava", "vrbovce",
        "skalica", "holic", "trnava", "trencin", "piestany", "malacky", "pezinok", "senec", "galanta",
        "devinska nova ves", "petrzalka", "rusovce", "nove zamky", "sturovo", "chlaba", "komarno",
        "nitra", "levice", "zvolen", "banska bystrica", "vrutky", "martin", "ruzomberok",
        "liptovsky mikulas", "poprad", "tatry", "spisska nova ves", "kosice", "cana", "presov",
        "plavec", "humenne", "medzilaborce", "lucenec", "lenartovce", "michalovce", "cierna nad tisou",
        "slovenske nove mesto", "sahy", "kysucke nove mesto", "turzovka", "makov"
    )

    private val SLOVAK_FALLBACK_KEYWORDS = SLOVAK_STATION_TOKENS + listOf(
        "slovensko", "slovensk", "zssk", "zsr",
        "lanzhot - kuty", "breclav - kuty", "hodonin - holic", "horni lidec - puchov",
        "mosty u jablunkova - cadca", "velka nad velickou - vrbovce", "vlarsky prusmyk - horne srnie"
    )

    private val SLOVAK_STATION_REGEXES = SLOVAK_STATION_TOKENS.map { tok ->
        Regex("""(?<![a-z0-9])${Regex.escape(tok)}(?![a-z0-9])""")
    }

    private val SLOVAK_FALLBACK_REGEXES = SLOVAK_FALLBACK_KEYWORDS.map { tok ->
        Regex("""(?<![a-z0-9])${Regex.escape(tok)}(?![a-z0-9])""")
    }

    private val CZECH_STATION_TOKENS = listOf(
        "praha", "brno", "ostrava", "olomouc", "pardubice", "breclav", "bohumin", "plzen",
        "hradec kralove", "ceske budejovice", "liberec", "usti nad labem", "karlovy vary",
        "jihlava", "zlin", "prerov", "opava", "vsetin", "horni lidec", "mosty u jablunkova",
        "cesky tesin", "hodonin", "velka nad velickou", "vlarsky prusmyk", "hranice na morave",
        "valasske mezirici", "kolin", "beroun", "tabor", "cheb", "decin", "kralupy", "benesov",
        "kutna hora", "havlickuv brod", "zabreh", "sumperk", "krnov", "karvina", "trinec",
        "havirov", "frydek-mistek", "frydek mistek", "nachod", "hronov", "broumov", "trutnov",
        "bylnice", "brumov", "uhersky brod", "veseli nad moravou", "sudomerice", "rohatec",
        "lanzhot", "kuty", "cadca", "puchov", "skalica", "holic"
    )

    private val CZECH_FALLBACK_KEYWORDS = CZECH_STATION_TOKENS + listOf(
        "cesko", "cesk", "cd", "sprava zeleznic", "szdc"
    )

    private val CZECH_STATION_REGEXES = CZECH_STATION_TOKENS.map { tok ->
        Regex("""(?<![a-z0-9])${Regex.escape(tok)}(?![a-z0-9])""")
    }

    private val CZECH_FALLBACK_REGEXES = CZECH_FALLBACK_KEYWORDS.map { tok ->
        Regex("""(?<![a-z0-9])${Regex.escape(tok)}(?![a-z0-9])""")
    }

    /** Cross-border corridors connecting a Slovak hub/border junction with its border branch & foreign stations. */
    private val CROSS_BORDER_CORRIDORS = listOf(
        BorderCorridor(
            skHub = "puchov",
            branchAndForeignStations = setOf(
                "dohnany", "mestecko", "zariecie", "luky pod makytou", "lazy pod makytou", "lysa pod makytou",
                "strelenka", "horni lidec", "vsetin", "valasske mezirici", "hranice na morave", "prerov", "olomouc", "praha"
            )
        ),
        BorderCorridor(
            skHub = "cadca",
            branchAndForeignStations = setOf(
                "svrcinovec", "cierne pri cadci", "skalite", "mosty u jablunkova", "jablunkov",
                "navsi", "trinec", "cesky tesin", "karvina", "bohumin", "ostrava", "zwardon"
            )
        ),
        BorderCorridor(
            skHub = "kuty",
            branchAndForeignStations = setOf(
                "brodske", "lanzhot", "breclav", "brno", "hodonin", "wien", "vieden", "praha"
            )
        ),
        BorderCorridor(
            skHub = "trencianska tepla",
            branchAndForeignStations = setOf(
                "nemsova", "horne srnie", "vlarsky prusmyk", "bylnice", "brumov", "uhersky brod"
            )
        ),
        BorderCorridor(
            skHub = "vrbovce",
            branchAndForeignStations = setOf(
                "myjava", "brestovec", "velka nad velickou", "veseli nad moravou"
            )
        ),
        BorderCorridor(
            skHub = "holic",
            branchAndForeignStations = setOf(
                "holic nad moravou", "skalica", "skalica na slovensku", "hodonin", "sudomerice", "rohatec"
            )
        ),
        BorderCorridor(
            skHub = "bratislava",
            branchAndForeignStations = setOf(
                "devinska nova ves", "marchegg", "wien", "vieden", "petrzalka", "kittsee", "rusovce", "rajka", "hegyeshalom", "gyor", "budapest"
            )
        ),
        BorderCorridor(
            skHub = "sturovo",
            branchAndForeignStations = setOf(
                "chlaba", "szob", "vac", "budapest"
            )
        )
    )

    private val SECTION_CLAUSE_REGEXES = listOf(
        Regex("""\busek\s*:\s*(.+?)(?=\s+(?:od\s*:|do\s*:|dne\b|v\s+dobe\b|duvod\s*:|popis\s*:|trat(?:\s+cislo)?\s*:|zaveden|nahradn|vlaky\b|provoz\b|doprava\b|do\s+odvolan|a\s+spat\b|a\s+zpet\b|je\s+prerusen|bude\b|jsou\b|su\b)|[.;,\n]|$)"""),
        Regex("""\bv\s+useku\s+(.+?)(?=\s+(?:od\s*:|do\s*:|dne\b|v\s+dobe\b|duvod\s*:|popis\s*:|trat(?:\s+cislo)?\s*:|zaveden|nahradn|vlaky\b|provoz\b|doprava\b|do\s+odvolan|a\s+spat\b|a\s+zpet\b|je\s+prerusen|bude\b|jsou\b|su\b)|[.;,\n]|$)"""),
        Regex("""\bme(?:dz|z)i\s+stanic(?:ami|emi)\s+(.+?)(?=\s+(?:od\s*:|do\s*:|dne\b|v\s+dobe\b|duvod\s*:|popis\s*:|trat(?:\s+cislo)?\s*:|zaveden|nahradn|vlaky\b|provoz\b|doprava\b|do\s+odvolan|a\s+spat\b|a\s+zpet\b|je\s+prerusen|bude\b|jsou\b|su\b)|[.;,\n]|$)""")
    )

    private val LINE_HEADER_REGEX = Regex(
        """(?:na\s+trati|trat(?:\s+cislo)?)\s*:?\s*\d{2,4}(?:\s*\([^)]*\))?(?:\s+[a-z0-9.]+(?:\s+[a-z0-9.]+){0,2}(?:\s*[-–—]\s*[a-z0-9.]+(?:\s+[a-z0-9.]+){0,3})*)?(?=\s+(?:v\s+useku\b|usek\s*:|duvod\s*:|popis\s*:|od\s*:|do\s*:|dne\b|v\s+dobe\b|ve?\s+stanic|zaveden|nahradn|provoz\b|doprava\b|vlaky\b)|[.;,\n]|$)"""
    )

    internal fun extractAffectedSections(text: String): List<AffectedSection> {
        val normText = normalizeSk(text)
        val seen = HashSet<List<String>>()
        val sections = ArrayList<AffectedSection>()
        for (rx in SECTION_CLAUSE_REGEXES) {
            for (match in rx.findAll(normText)) {
                val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (raw.length < 3) continue
                val parts = if (raw.contains('-')) {
                    raw.split(Regex("""\s*-\s*"""))
                } else {
                    raw.split(Regex("""\s+a\s+"""))
                }
                val endpoints = parts.map { part ->
                    part.replace(Regex("""\([^)]*\)"""), " ")
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                }.filter { it.length >= 3 }
                if (endpoints.isNotEmpty() && seen.add(endpoints)) {
                    sections.add(AffectedSection(rawNormalized = raw, endpoints = endpoints))
                }
            }
        }
        return sections
    }

    internal fun stripLineHeaders(normText: String): String {
        return LINE_HEADER_REGEX.replace(normText, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun containsWordToken(haystack: String, token: String): Boolean {
        if (token.isBlank()) return false
        return Regex("""(?<![a-z0-9])${Regex.escape(token)}(?![a-z0-9])""").containsMatchIn(haystack)
    }

    internal fun endpointMatchesAnyStation(endpoint: String, routeTokens: Set<String>): Boolean {
        if (endpoint.length < 3) return false
        return routeTokens.any { st ->
            st == endpoint ||
                (endpoint.length >= 4 && st.startsWith("$endpoint ")) ||
                (st.length >= 4 && endpoint.startsWith("$st "))
        }
    }

    private fun sectionMatchesRoute(
        section: AffectedSection,
        routeStopsAndHeadsigns: Set<String>
    ): Boolean {
        val endpoints = section.endpoints
        if (endpoints.isEmpty()) return false
        if (endpoints.size == 1) {
            return endpointMatchesAnyStation(endpoints[0], routeStopsAndHeadsigns)
        }

        // Standard section match: train traverses BOTH endpoints of the affected section (e.g. Jablonica + Smolenice).
        // When there are 3+ endpoints listed inside a section, matching any consecutive pair or both ends indicates overlap.
        val directEndpointMatchCount = endpoints.count { ep -> endpointMatchesAnyStation(ep, routeStopsAndHeadsigns) }
        if (directEndpointMatchCount >= 2) return true

        // Cross-border corridor match (e.g. ČD "Vsetín - Púchov"):
        // Match when route reaches the Slovak border hub AND at least one border-branch / foreign station on that corridor.
        for (corridor in CROSS_BORDER_CORRIDORS) {
            val sectionMentionsSkHub = endpoints.any { ep -> containsWordToken(ep, corridor.skHub) }
            val sectionMentionsCorridor = endpoints.any { ep ->
                corridor.branchAndForeignStations.any { foreign -> containsWordToken(ep, foreign) }
            }
            if (sectionMentionsSkHub && sectionMentionsCorridor) {
                val routeHasSkHub = endpointMatchesAnyStation(corridor.skHub, routeStopsAndHeadsigns)
                val routeHasCorridorStation = routeStopsAndHeadsigns.any { st ->
                    corridor.branchAndForeignStations.any { foreign ->
                        st == foreign || containsWordToken(st, foreign)
                    }
                }
                if (routeHasSkHub && routeHasCorridorStation) return true
            }
        }
        return false
    }

    /**
     * Strictly filters foreign/custom disruptions to those genuinely affecting Slovakia:
     * - ZSSK items are always kept.
     * - Foreign/custom items (e.g. ČD omezeni.rss):
     *   1. International/express train matching an exact (category + number) in ŽSR GTFS -> keep.
     *   2. If explicit "Úsek:" / "v úseku" clause exists, evaluate ONLY its endpoints against Slovak stations
     *      (line headers like "Trať 280 Přerov - Horní Lideč - Žilina" are ignored).
     *   3. Otherwise strip "Trať ..." line headers and check body text against unambiguous Slovak stations/corridors.
     */
    fun filterToSlovakia(items: List<TrainDisruption>, graph: GtfsGraph?): List<TrainDisruption> {
        if (items.isEmpty()) return items
        val skFullTrainCodes: Set<String> = graph?.trips?.asSequence()
            ?.flatMap { t ->
                val combined = "${t.route.shortName} ${t.shortName}"
                TRAIN_CODE_REGEX.findAll(combined).map { m ->
                    "${m.groupValues[1].uppercase(Locale.ROOT)} ${m.groupValues[2]}"
                }
            }
            ?.toSet()
            .orEmpty()

        return items.filter { d ->
            val slot = DisruptionSourceSlot.fromId(d.sourceId)
            if (slot?.isAlwaysSlovakia == true) return@filter true

            val normalizedLabels = d.trainLabels.map { it.uppercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim() }
            if (skFullTrainCodes.isNotEmpty() && normalizedLabels.any { label ->
                    val cat = label.substringBefore(' ')
                    cat in INTERNATIONAL_TRAIN_CATEGORIES && label in skFullTrainCodes
                }
            ) {
                return@filter true
            }

            val sections = extractAffectedSections(d.text)
            if (sections.isNotEmpty()) {
                return@filter sections.any { section ->
                    section.endpoints.any { ep ->
                        SLOVAK_STATION_REGEXES.any { rx -> rx.containsMatchIn(ep) }
                    }
                }
            }

            val bodyWithoutLineHeader = stripLineHeaders(normalizeSk(d.text))
            SLOVAK_FALLBACK_REGEXES.any { rx -> rx.containsMatchIn(bodyWithoutLineHeader) }
        }
    }

    /**
     * Filters disruptions to those affecting Czechia (used in CZ-only mode or when only Česko is enabled):
     * - ČD items (`isAlwaysCzechia = true`) are always kept.
     * - Foreign/custom items (e.g. ZSSK/ŽSR):
     *   1. International/express train matching an exact (category + number) in Czech trips -> keep.
     *   2. If explicit section endpoints exist, check against unambiguous Czech/cross-border stations.
     *   3. Otherwise check body text (without line header) against Czech keywords/stations.
     */
    fun filterToCzechia(items: List<TrainDisruption>, graph: GtfsGraph?): List<TrainDisruption> {
        if (items.isEmpty()) return items
        val czFullTrainCodes: Set<String> = graph?.trips?.asSequence()
            ?.filter { it.route.agencyId.startsWith("cz:") }
            ?.flatMap { t ->
                val combined = "${t.route.shortName} ${t.shortName}"
                TRAIN_CODE_REGEX.findAll(combined).map { m ->
                    "${m.groupValues[1].uppercase(Locale.ROOT)} ${m.groupValues[2]}"
                }
            }
            ?.toSet()
            .orEmpty()

        return items.filter { d ->
            val slot = DisruptionSourceSlot.fromId(d.sourceId)
            if (slot?.isAlwaysCzechia == true) return@filter true

            val normalizedLabels = d.trainLabels.map { it.uppercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim() }
            if (czFullTrainCodes.isNotEmpty() && normalizedLabels.any { label ->
                    val cat = label.substringBefore(' ')
                    cat in INTERNATIONAL_TRAIN_CATEGORIES && label in czFullTrainCodes
                }
            ) {
                return@filter true
            }

            val sections = extractAffectedSections(d.text)
            if (sections.isNotEmpty()) {
                return@filter sections.any { section ->
                    section.endpoints.any { ep ->
                        CZECH_STATION_REGEXES.any { rx -> rx.containsMatchIn(ep) }
                    }
                }
            }

            val bodyWithoutLineHeader = stripLineHeaders(normalizeSk(d.text))
            CZECH_FALLBACK_REGEXES.any { rx -> rx.containsMatchIn(bodyWithoutLineHeader) }
        }
    }

    fun filterByCountries(
        items: List<TrainDisruption>,
        includeSlovakia: Boolean,
        includeCzechia: Boolean,
        graph: GtfsGraph?
    ): List<TrainDisruption> = when {
        includeSlovakia && !includeCzechia -> filterToSlovakia(items, graph)
        includeCzechia && !includeSlovakia -> filterToCzechia(items, graph)
        else -> items
    }

    private val SK_ZONE: ZoneId = ZoneId.of("Europe/Bratislava")

    fun matchForJourney(journey: Journey, disruptions: List<TrainDisruption>, nowMs: Long = System.currentTimeMillis()): List<TrainDisruption> {
        if (disruptions.isEmpty()) return emptyList()
        val trainLegs = journey.legs.filterIsInstance<JourneyLeg.TrainLeg>()
        val numbers = trainLegs.flatMap { leg -> NUM_REGEX.findAll(leg.trainLabel).map { it.value }.toList() }.toSet()
        val labels = trainLegs.flatMap { leg ->
            TRAIN_CODE_REGEX.findAll(leg.trainLabel).map { m ->
                "${m.groupValues[1].uppercase(Locale.ROOT)} ${m.groupValues[2]}"
            }.toList()
        }.toSet()
        val stopAndHeadsignTokens = (trainLegs.flatMap { leg ->
            listOf(leg.fromStop.name, leg.toStop.name) + leg.intermediateStops.map { it.stop.name } + listOf(leg.trip.headsign)
        }).map { normalizeSk(it) }.filter { it.length >= 4 }.toSet()
        val dayStartZdt = journey.date.atStartOfDay(SK_ZONE)
        val tripStartMs = dayStartZdt.plusSeconds(journey.depSec.toLong()).toInstant().toEpochMilli()
        val tripEndMs = dayStartZdt.plusSeconds(journey.arrSec.toLong()).toInstant().toEpochMilli()
        return match(
            trainNumbers = numbers,
            trainLabels = labels,
            normalizedStops = stopAndHeadsignTokens,
            disruptions = disruptions,
            nowMs = nowMs,
            tripDate = journey.date,
            tripStartMin = journey.depSec / 60,
            tripEndMin = journey.arrSec / 60,
            tripStartMs = tripStartMs,
            tripEndMs = tripEndMs
        )
    }

    fun matchForTicket(ticket: StoredTicket, disruptions: List<TrainDisruption>, nowMs: Long = System.currentTimeMillis()): List<TrainDisruption> {
        if (disruptions.isEmpty() || ticket.isExpired(nowMs)) return emptyList()
        val rawTrainStrings = listOf(ticket.trainsSummary) + ticket.legs.map { it.train }
        val numbers = rawTrainStrings.flatMap { s -> NUM_REGEX.findAll(s).map { it.value }.toList() }.toSet()
        val labels = rawTrainStrings.flatMap { s ->
            TRAIN_CODE_REGEX.findAll(s).map { m ->
                "${m.groupValues[1].uppercase(Locale.ROOT)} ${m.groupValues[2]}"
            }.toList()
        }.toSet()
        val frozenStopNames = ticket.frozenRoute?.legs?.flatMap { leg -> leg.stops.map { it.name } }.orEmpty()
        val stopNames = (listOf(ticket.origin, ticket.destination) +
            ticket.legs.flatMap { listOf(it.from, it.to) } +
            frozenStopNames)
            .map { normalizeSk(it) }.filter { it.length >= 4 }.toSet()

        var tripDate: LocalDate? = null
        var tripStartMin: Int? = null
        var tripEndMin: Int? = null
        var tripStartMs: Long? = null
        var tripEndMs: Long? = null
        if (ticket.departureEpochMillis > 0L) {
            val startZdt = Instant.ofEpochMilli(ticket.departureEpochMillis).atZone(SK_ZONE)
            val d = startZdt.toLocalDate()
            tripDate = d
            tripStartMin = startZdt.hour * 60 + startZdt.minute
            tripStartMs = ticket.departureEpochMillis
            if (ticket.arrivalEpochMillis > ticket.departureEpochMillis) {
                val dayStartMs = d.atStartOfDay(SK_ZONE).toInstant().toEpochMilli()
                tripEndMin = ((ticket.arrivalEpochMillis - dayStartMs) / 60_000L).toInt()
                tripEndMs = ticket.arrivalEpochMillis
            }
        }
        return match(
            trainNumbers = numbers,
            trainLabels = labels,
            normalizedStops = stopNames,
            disruptions = disruptions,
            nowMs = nowMs,
            tripDate = tripDate,
            tripStartMin = tripStartMin,
            tripEndMin = tripEndMin,
            tripStartMs = tripStartMs,
            tripEndMs = tripEndMs
        )
    }

    /**
     * Finds the newest active pre-announced DELAY disruption matching any train segment of a live trip.
     * Enforces a same-day window around nowMs so today's disruption does not prompt for future days.
     */
    fun matchPreAnnouncedDelayForSegments(
        segments: List<LiveSegment>,
        disruptions: List<TrainDisruption>,
        nowMs: Long = System.currentTimeMillis()
    ): PreAnnouncedDelayMatch? {
        if (segments.isEmpty() || disruptions.isEmpty()) return null
        val cutoffMs = nowMs - 6 * 60 * 60_000L
        val candidateDelays = disruptions
            .filter { d ->
                d.severity == DisruptionSeverity.DELAY &&
                    (d.delayMinutes ?: 0) > 0 &&
                    d.publishedEpochMs >= cutoffMs &&
                    (d.trainNumbers.isNotEmpty() || d.trainLabels.isNotEmpty())
            }
            .sortedByDescending { it.publishedEpochMs }
        if (candidateDelays.isEmpty()) return null

        for ((idx, seg) in segments.withIndex()) {
            if (seg.isTransfer) continue
            if (seg.endEpochMs < nowMs - 30 * 60_000L || seg.startEpochMs > nowMs + 12 * 60 * 60_000L) {
                continue
            }
            val segNumbers = NUM_REGEX.findAll(seg.trainLabel).map { it.value }.toSet()
            val segLabels = TRAIN_CODE_REGEX.findAll(seg.trainLabel).map { m ->
                "${m.groupValues[1].uppercase(Locale.ROOT)} ${m.groupValues[2]}"
            }.toSet()
            if (segNumbers.isEmpty() && segLabels.isEmpty()) continue

            val matched = candidateDelays.firstOrNull { d ->
                val dLabels = d.trainLabels
                    .map { it.uppercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim() }
                    .toSet()
                if (dLabels.isNotEmpty() && segLabels.isNotEmpty()) {
                    dLabels.any { it in segLabels }
                } else {
                    d.trainNumbers.any { it in segNumbers }
                }
            }
            if (matched != null) {
                val clampedMins = matched.delayMinutes!!.coerceIn(1, LiveTripTimeline.MAX_DELAY_MINUTES)
                return PreAnnouncedDelayMatch(
                    segmentIndex = idx,
                    trainLabel = seg.trainLabel,
                    delayMinutes = clampedMins,
                    disruption = matched
                )
            }
        }
        return null
    }

    internal fun extractTrainNumbers(trainLabel: String): Set<String> =
        NUM_REGEX.findAll(trainLabel).map { it.value }.toSet()

    internal fun extractTrainCodes(trainLabel: String): Set<String> =
        TRAIN_CODE_REGEX.findAll(trainLabel).map { m ->
            "${m.groupValues[1].uppercase(Locale.ROOT)} ${m.groupValues[2]}"
        }.toSet()

    internal fun overlapsPlannedWindow(
        d: TrainDisruption,
        tripDate: LocalDate?,
        tripStartMin: Int?,
        tripEndMin: Int?,
        tripStartMs: Long?,
        tripEndMs: Long?,
        nowMs: Long
    ): Boolean {
        if (!d.isPlannedClosure) return true
        if (d.activeWindows.isNotEmpty()) {
            if (tripDate != null) {
                val dateStr = tripDate.toString()
                val nextDateStr = tripDate.plusDays(1).toString()
                return d.activeWindows.any { w ->
                    when {
                        w.dateYmd == dateStr -> {
                            if (tripStartMin != null && tripEndMin != null) {
                                tripStartMin <= w.endMin && tripEndMin.coerceAtMost(1440) >= w.startMin
                            } else {
                                true
                            }
                        }
                        tripEndMin != null && tripEndMin > 1440 && w.dateYmd == nextDateStr -> {
                            0 <= w.endMin && (tripEndMin - 1440) >= w.startMin
                        }
                        else -> false
                    }
                }
            }
            val todayStr = Instant.ofEpochMilli(nowMs).atZone(SK_ZONE).toLocalDate().toString()
            return d.activeWindows.any { it.dateYmd >= todayStr }
        }
        val fromMs = d.validFromEpochMs
        val untilMs = d.validUntilEpochMs
        if (fromMs != null && untilMs != null) {
            if (tripStartMs != null && tripStartMs > 0L) {
                val effectiveEndMs = maxOf(tripStartMs, tripEndMs ?: tripStartMs)
                return tripStartMs <= untilMs && effectiveEndMs >= fromMs
            }
            return untilMs >= nowMs
        }
        return true
    }

    internal fun match(
        trainNumbers: Set<String>,
        trainLabels: Set<String>,
        normalizedStops: Set<String>,
        disruptions: List<TrainDisruption>,
        nowMs: Long,
        tripDate: LocalDate? = null,
        tripStartMin: Int? = null,
        tripEndMin: Int? = null,
        tripStartMs: Long? = null,
        tripEndMs: Long? = null
    ): List<TrainDisruption> {
        val cutoffMs = nowMs - 6 * 60 * 60_000L
        return disruptions.filter { d ->
            if (d.isPlannedClosure) {
                if (!overlapsPlannedWindow(d, tripDate, tripStartMin, tripEndMin, tripStartMs, tripEndMs, nowMs)) {
                    return@filter false
                }
            } else if (d.publishedEpochMs < cutoffMs) {
                return@filter false
            }

            if (d.trainNumbers.isNotEmpty()) {
                val dLabels = d.trainLabels.map { it.uppercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim() }.toSet()
                return@filter if (dLabels.isNotEmpty() && trainLabels.isNotEmpty()) {
                    dLabels.any { it in trainLabels }
                } else {
                    d.trainNumbers.any { it in trainNumbers }
                }
            }

            val allowSectionMatch = d.severity in setOf(DisruptionSeverity.NAD, DisruptionSeverity.CANCELLED) ||
                (d.isPlannedClosure && d.severity == DisruptionSeverity.INFO)
            if (allowSectionMatch) {
                val explicitSections = if (d.affectedEndpoints.isNotEmpty()) {
                    val normEps = d.affectedEndpoints.map(::normalizeSk).filter { it.length >= 3 }
                    if (normEps.isNotEmpty()) {
                        listOf(AffectedSection(normEps.joinToString(" - "), normEps))
                    } else emptyList()
                } else emptyList()
                val sections = explicitSections.ifEmpty { extractAffectedSections(d.text) }
                if (sections.isNotEmpty()) {
                    return@filter sections.any { section -> sectionMatchesRoute(section, normalizedStops) }
                }
                val body = stripLineHeaders(normalizeSk(d.text))
                if (normalizedStops.any { stop -> containsWordToken(body, stop) }) {
                    return@filter true
                }
            }
            false
        }
    }
}

data class PreAnnouncedDelayMatch(
    val segmentIndex: Int,
    val trainLabel: String,
    val delayMinutes: Int,
    val disruption: TrainDisruption
)

enum class StopSegmentDisruptionKind {
    NONE,
    NAD,
    CANCELLED,
    COACH_ORDER,
    DELAY,
    PLANNED_INFO
}

data class LegDisruptionOverlay(
    val disruptions: List<TrainDisruption>,
    val primaryKind: StopSegmentDisruptionKind,
    val affectedStopIndices: Set<Int>,
    val delayMinutes: Int?,
    val summaryBadge: String
)

object DisruptionTimelineAnalyzer {

    fun analyzeLeg(
        legTrainCode: String,
        stopNames: List<String>,
        activeStopIndices: Set<Int>,
        allDisruptions: List<TrainDisruption>,
        nowMs: Long = System.currentTimeMillis(),
        tripDate: LocalDate? = null,
        depTime: String = "",
        arrTime: String = "",
        context: Context? = null
    ): LegDisruptionOverlay? {
        if (allDisruptions.isEmpty()) return null
        val numbers = DisruptionMatcher.extractTrainNumbers(legTrainCode)
        val codes = DisruptionMatcher.extractTrainCodes(legTrainCode)
        val normStops = stopNames.map(::normalizeSk).filter { it.length >= 4 }.toSet()

        val depSec = AlightingConnectionsResolver.parseTimeToSeconds(depTime)
        val arrSec = AlightingConnectionsResolver.parseTimeToSeconds(arrTime)
        val tripStartMin = depSec?.div(60)
        val tripEndMin = if (depSec != null && arrSec != null) {
            val adjArrSec = if (arrSec < depSec) arrSec + 86_400 else arrSec
            adjArrSec / 60
        } else {
            arrSec?.div(60)
        }

        val matched = DisruptionMatcher.match(
            trainNumbers = numbers,
            trainLabels = codes,
            normalizedStops = normStops,
            disruptions = allDisruptions,
            nowMs = nowMs,
            tripDate = tripDate,
            tripStartMin = tripStartMin,
            tripEndMin = tripEndMin
        ).filter {
            it.severity != DisruptionSeverity.RESOLVED &&
                (it.severity != DisruptionSeverity.INFO || it.isPlannedClosure)
        }

        if (matched.isEmpty()) return null

        val primary = when {
            matched.any { it.severity == DisruptionSeverity.CANCELLED } -> StopSegmentDisruptionKind.CANCELLED
            matched.any { it.severity == DisruptionSeverity.NAD } -> StopSegmentDisruptionKind.NAD
            matched.any { it.severity == DisruptionSeverity.COACH_ORDER } -> StopSegmentDisruptionKind.COACH_ORDER
            matched.any { it.severity == DisruptionSeverity.DELAY } -> StopSegmentDisruptionKind.DELAY
            else -> StopSegmentDisruptionKind.PLANNED_INFO
        }

        val normStopList = stopNames.map(::normalizeSk)
        val affected = LinkedHashSet<Int>()
        for (d in matched) {
            if (d.severity != DisruptionSeverity.NAD &&
                d.severity != DisruptionSeverity.CANCELLED &&
                !(d.isPlannedClosure && d.severity == DisruptionSeverity.INFO)
            ) {
                continue
            }
            val explicitSections = if (d.affectedEndpoints.isNotEmpty()) {
                val normEps = d.affectedEndpoints.map(::normalizeSk).filter { it.length >= 3 }
                if (normEps.isNotEmpty()) {
                    listOf(DisruptionMatcher.AffectedSection(normEps.joinToString(" - "), normEps))
                } else emptyList()
            } else emptyList()
            val sections = explicitSections.ifEmpty { DisruptionMatcher.extractAffectedSections(d.text) }
            for (sec in sections) {
                val matchedIndices = sec.endpoints.mapNotNull { ep ->
                    val idx = normStopList.indexOfFirst { st ->
                        DisruptionMatcher.endpointMatchesAnyStation(ep, setOf(st))
                    }
                    idx.takeIf { it >= 0 }
                }
                if (matchedIndices.size >= 2) {
                    val start = matchedIndices.min()
                    val end = matchedIndices.max()
                    for (k in start..end) affected.add(k)
                } else if (matchedIndices.size == 1) {
                    affected.add(matchedIndices[0])
                }
            }
        }
        val finalAffected = if (affected.isNotEmpty()) affected else activeStopIndices
        val topDelay = matched.mapNotNull { it.delayMinutes }.maxOrNull()
        val topMatch = when (primary) {
            StopSegmentDisruptionKind.CANCELLED -> matched.first { it.severity == DisruptionSeverity.CANCELLED }
            StopSegmentDisruptionKind.NAD -> matched.first { it.severity == DisruptionSeverity.NAD }
            StopSegmentDisruptionKind.COACH_ORDER -> matched.first { it.severity == DisruptionSeverity.COACH_ORDER }
            StopSegmentDisruptionKind.DELAY -> matched.first { it.severity == DisruptionSeverity.DELAY }
            else -> matched.first()
        }

        return LegDisruptionOverlay(
            disruptions = matched,
            primaryKind = primary,
            affectedStopIndices = finalAffected,
            delayMinutes = topDelay,
            summaryBadge = context?.let { topMatch.shortBadge(it) } ?: topMatch.shortBadge()
        )
    }
}

fun formatTrainLabelForDisplay(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return trimmed
    val match = TRAIN_DISPLAY_REGEX.matchEntire(trimmed) ?: return trimmed
    val catUpper = match.groupValues[1].uppercase(Locale.ROOT)
    val rest = match.groupValues[2]
    val cat = when (catUpper) {
        "OS" -> "Os"
        "EX" -> "Ex"
        "ZR" -> "Zr"
        else -> catUpper
    }
    return "$cat $rest"
}

private val TRAIN_DISPLAY_REGEX =
    Regex("""^\s*(Os|R|REX|Ex|EC|IC|EN|SC|RR|Zr|RJ|LE|RJX|NJ)\s+(\d+.*)\s*$""", RegexOption.IGNORE_CASE)

fun formatDisruptionSectionTitle(disruption: TrainDisruption): String? =
    disruption.affectedEndpoints
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .takeIf { it.isNotEmpty() }
        ?.joinToString(" – ")

private val PLANNED_PREFIX_REGEX =
    Regex("""^Plánovaná výluka\s+.+?\(\d{1,2}\.\s*\d{1,2}\.\s*\d{4}[^)]*\)\.\s*""", RegexOption.IGNORE_CASE)
private val ZSSK_BANNER_HEAD_REGEX =
    Regex(
        """^(?:NÁSTUP A VÝSTUP NA OPAČNEJ STRANE|NÁHRADNÁ AUTOBUSOVÁ DOPRAVA|ZMENA ORGANIZÁCIE (?:\s*OSOBNEJ )?DOPRAVY)\s+.+?(?=(?:Pre spoľahlivejšiu|V dôsledku|Z prevádzkových|V čase|Dňa\b|$))""",
        RegexOption.IGNORE_CASE
    )
private val ZSSK_PR_BOILERPLATE_REGEX =
    Regex(
        """Pre spoľahlivejšiu a bezpečnejšiu (?:železničnú )?dopravu bude na trati .*?(?:prebiehať|pokračovať) úprava infraštruktúry\.\s*""",
        RegexOption.IGNORE_CASE
    )
private val ZSSK_DANGLING_TABLES_REGEX =
    Regex(
        """\b(?:Vlaky,\s*ktoré budú (?:nahradené(?:\s+NAD)?|odrieknuté)|Zastávky NAD|Cestovný poriadok NAD)\s*:.*$""",
        RegexOption.IGNORE_CASE
    )
private val ZSSK_APOLOGY_REGEX =
    Regex("""\s*Za zníženie komfortu pri cestovaní[^.]*\.?\s*$""", RegexOption.IGNORE_CASE)
private val COLON_BULLET_REGEX = Regex(""":\s*[·•]\s*""")
private val INLINE_BULLET_REGEX = Regex("""\s*[·•]\s*""")
private val HOD_TIME_REGEX = Regex("""\b(\d{1,2}:\d{2})\s*hod\.?""", RegexOption.IGNORE_CASE)

private fun expandLegacyZsrJargon(text: String): String {
    var out = text
    out = Regex("""\bKRV\b""").replace(out, "Komplexná rekonštrukcia výhybiek")
    out = Regex("""\bKRŽZ\b""").replace(out, "Komplexná rekonštrukcia železničného zvršku")
    out = Regex("""\bKRTV\b""").replace(out, "Komplexná rekonštrukcia trakčného vedenia")
    out = Regex("""\bÚ TV\b""").replace(out, "Údržba trakčného vedenia")
    out = Regex("""\bopatr\.?\s*v\s+OsD\b""", RegexOption.IGNORE_CASE).replace(out, "opatrenia v osobnej doprave")
    return out
}

fun formatDisruptionBodyForDisplay(
    disruption: TrainDisruption,
    includeSectionPrefix: Boolean = false
): String {
    val raw = disruption.text.trim()
    if (!disruption.isPlannedClosure || raw.isEmpty()) return raw

    var cleaned = raw
    if (disruption.affectedEndpoints.isNotEmpty()) {
        cleaned = PLANNED_PREFIX_REGEX.replace(cleaned, "").trim()
    }
    cleaned = ZSSK_DANGLING_TABLES_REGEX.replace(cleaned, "").trim()
    cleaned = ZSSK_APOLOGY_REGEX.replace(cleaned, "").trim()
    val withoutBanner = ZSSK_BANNER_HEAD_REGEX.replace(cleaned, "").trim()
    if (withoutBanner.isNotEmpty()) {
        cleaned = withoutBanner
    }
    val withoutPr = ZSSK_PR_BOILERPLATE_REGEX.replace(cleaned, "").trim()
    if (withoutPr.isNotEmpty()) {
        cleaned = withoutPr
    }
    cleaned = COLON_BULLET_REGEX.replace(cleaned, " ")
    cleaned = INLINE_BULLET_REGEX.replace(cleaned, ", ")
    cleaned = HOD_TIME_REGEX.replace(cleaned, "$1")
    cleaned = expandLegacyZsrJargon(cleaned)
    cleaned = Regex("""\s+""").replace(cleaned, " ").replace(Regex("""\s+([,.;:])"""), "$1").trim()
    if (cleaned.isEmpty()) {
        cleaned = raw
    }

    if (includeSectionPrefix) {
        val section = formatDisruptionSectionTitle(disruption)
        if (!section.isNullOrBlank()) {
            val normClean = normalizeSk(cleaned)
            val normSection = normalizeSk(section)
            if (!normClean.startsWith(normSection)) {
                return "$section: $cleaned"
            }
        }
    }
    return cleaned
}

private fun formatPlannedClosureWindowInternal(
    disruption: TrainDisruption,
    allDayLabel: String,
    nowMs: Long,
    zoneId: ZoneId
): String {
    if (!disruption.isPlannedClosure) {
        return formatDisruptionTimestampSk(disruption.publishedEpochMs, nowMs, zoneId)
    }

    val sortedWindows = disruption.activeWindows.sortedBy { it.dateYmd }
    val fromMs = disruption.validFromEpochMs
    val untilMs = disruption.validUntilEpochMs

    var d1: LocalDate? = null
    var d2: LocalDate? = null
    var sMin = 0
    var eMin = 1440

    if (fromMs != null && fromMs > 0L && untilMs != null && untilMs >= fromMs) {
        val z1 = Instant.ofEpochMilli(fromMs).atZone(zoneId)
        val z2Raw = Instant.ofEpochMilli(untilMs).atZone(zoneId)
        val z2Adj = if (untilMs > fromMs && z2Raw.hour == 0 && z2Raw.minute == 0 && z2Raw.second == 0) {
            z2Raw.minusSeconds(1)
        } else {
            z2Raw
        }
        d1 = z1.toLocalDate()
        d2 = z2Adj.toLocalDate()
        sMin = z1.hour * 60 + z1.minute
        eMin = if (untilMs > fromMs && z2Raw.hour == 0 && z2Raw.minute == 0 && z2Raw.second == 0) {
            1440
        } else {
            z2Raw.hour * 60 + z2Raw.minute
        }
    }

    if (sortedWindows.isNotEmpty()) {
        val first = sortedWindows.first()
        val last = sortedWindows.last()
        if (d1 == null || d2 == null) {
            d1 = runCatching { LocalDate.parse(first.dateYmd) }.getOrNull()
            d2 = runCatching { LocalDate.parse(last.dateYmd) }.getOrNull()
        }
        sMin = first.startMin
        eMin = if (sortedWindows.size == 1) first.endMin else last.endMin
    }

    if (d1 != null && d2 != null) {
        val datePart = when {
            d1 == d2 -> "${d1.dayOfMonth}. ${d1.monthValue}. ${d1.year}"
            d1.year == d2.year -> "${d1.dayOfMonth}. ${d1.monthValue}. – ${d2.dayOfMonth}. ${d2.monthValue}. ${d2.year}"
            else -> "${d1.dayOfMonth}. ${d1.monthValue}. ${d1.year} – ${d2.dayOfMonth}. ${d2.monthValue}. ${d2.year}"
        }
        val isAllDay = sMin == 0 && eMin >= 1439
        return when {
            !isAllDay -> {
                val sStr = String.format(Locale.US, "%02d:%02d", sMin / 60, sMin % 60)
                val eStr = if (eMin >= 1440) "24:00" else String.format(Locale.US, "%02d:%02d", eMin / 60, eMin % 60)
                "$datePart • $sStr – $eStr"
            }
            d1 == d2 -> "$datePart • $allDayLabel"
            else -> datePart
        }
    }

    if (fromMs != null && fromMs > 0L) {
        val zdt = Instant.ofEpochMilli(fromMs).atZone(zoneId)
        val timeStr = zdt.format(DateTimeFormatter.ofPattern("HH:mm"))
        return "${zdt.dayOfMonth}. ${zdt.monthValue}. ${zdt.year} • $timeStr"
    }
    return formatDisruptionTimestampSk(disruption.publishedEpochMs, nowMs, zoneId)
}

fun formatDisruptionScheduleOrTimestampSk(
    disruption: TrainDisruption,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.of("Europe/Bratislava")
): String = formatPlannedClosureWindowInternal(
    disruption = disruption,
    allDayLabel = "celodenne",
    nowMs = nowMs,
    zoneId = zoneId
)

fun formatPlannedClosureWindow(
    context: Context,
    disruption: TrainDisruption,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.of("Europe/Bratislava")
): String {
    if (!disruption.isPlannedClosure) {
        return formatDisruptionTimestamp(context, disruption.publishedEpochMs, nowMs, zoneId)
    }
    return formatPlannedClosureWindowInternal(
        disruption = disruption,
        allDayLabel = context.getString(R.string.disruption_all_day),
        nowMs = nowMs,
        zoneId = zoneId
    )
}

fun formatDisruptionTimestampSk(
    epochMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.of("Europe/Bratislava")
): String {
    if (epochMs <= 0L) return ""
    val zdt = Instant.ofEpochMilli(epochMs).atZone(zoneId)
    val timeStr = zdt.format(DateTimeFormatter.ofPattern("HH:mm"))
    val diffMin = ((nowMs - epochMs) / 60_000L).coerceAtLeast(0L)
    return when {
        diffMin < 1L -> "práve teraz ($timeStr)"
        diffMin < 60L -> "pred $diffMin min ($timeStr)"
        diffMin < 24L * 60L -> "pred ${diffMin / 60L} h ($timeStr)"
        else -> "${zdt.dayOfMonth}. ${zdt.monthValue}. $timeStr"
    }
}

fun formatDisruptionTimestamp(
    context: Context,
    epochMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.of("Europe/Bratislava")
): String {
    if (epochMs <= 0L) return ""
    val zdt = Instant.ofEpochMilli(epochMs).atZone(zoneId)
    val timeStr = zdt.format(DateTimeFormatter.ofPattern("HH:mm"))
    val diffMin = ((nowMs - epochMs) / 60_000L).coerceAtLeast(0L)
    return when {
        diffMin < 1L -> context.getString(R.string.disruption_time_now, timeStr)
        diffMin < 60L -> context.getString(R.string.disruption_time_min_ago, diffMin.toInt(), timeStr)
        diffMin < 24L * 60L -> context.getString(R.string.disruption_time_hours_ago, (diffMin / 60L).toInt(), timeStr)
        else -> "${zdt.dayOfMonth}. ${zdt.monthValue}. $timeStr"
    }
}

class DisruptionRepository(private val appContext: Context) {

    fun loadSettings(): DisruptionSettings {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val includeSk: Boolean
        val includeCz: Boolean
        if (prefs.contains(KEY_INCLUDE_SK) || prefs.contains(KEY_INCLUDE_CZ)) {
            includeSk = prefs.getBoolean(KEY_INCLUDE_SK, true)
            includeCz = prefs.getBoolean(KEY_INCLUDE_CZ, false)
        } else {
            val legacySkOnly = prefs.getBoolean(KEY_SK_ONLY, true)
            includeSk = true
            includeCz = !legacySkOnly
        }
        val showMinor = prefs.getBoolean(KEY_SHOW_MINOR_TRACK_CLOSURES, false)
        val sources = DisruptionSourceSlot.entries.map { slot ->
            val enabled = prefs.getBoolean("src_${slot.id}_enabled", slot.defaultEnabled)
            val savedUrl = prefs.getString("src_${slot.id}_url", null)
            val url = if (savedUrl.isNullOrBlank() && slot.defaultUrl.isNotBlank()) slot.defaultUrl else savedUrl.orEmpty()
            DisruptionSourceConfig(slot = slot, enabled = enabled, url = url)
        }
        return DisruptionSettings(
            includeSlovakia = includeSk,
            includeCzechia = includeCz,
            showMinorTrackClosures = showMinor,
            sources = sources
        )
    }

    fun saveSettings(settings: DisruptionSettings) {
        val ed = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        ed.putBoolean(KEY_INCLUDE_SK, settings.includeSlovakia)
        ed.putBoolean(KEY_INCLUDE_CZ, settings.includeCzechia)
        ed.putBoolean(KEY_SK_ONLY, settings.slovakiaOnly)
        ed.putBoolean(KEY_SHOW_MINOR_TRACK_CLOSURES, settings.showMinorTrackClosures)
        for (src in settings.sources) {
            ed.putBoolean("src_${src.slot.id}_enabled", src.enabled)
            ed.putString("src_${src.slot.id}_url", src.url.trim())
        }
        ed.apply()
        lastFetchMs = 0L
        if (settings.activeSources().isEmpty()) {
            cachedList = emptyList()
        }
    }

    suspend fun fetchLatest(graph: GtfsGraph? = null, force: Boolean = false): List<TrainDisruption> =
        withContext(Dispatchers.IO) {
            val settings = loadSettings()
            val active = settings.activeSources()
            if (active.isEmpty()) {
                cachedList = emptyList()
                return@withContext emptyList()
            }
            val now = System.currentTimeMillis()
            if (!force && now - lastFetchMs < CACHE_TTL_MS && cachedList.isNotEmpty()) {
                return@withContext cachedList
            }

            val merged = coroutineScope {
                active.map { cfg ->
                    async {
                        val url = cfg.validUrlOrNull() ?: return@async emptyList()
                        fetchSingle(url, cfg.slot)
                    }
                }.awaitAll().flatten()
            }
                .distinctBy { it.id }
                .filter { d ->
                    (!d.isMinorTrackWork || settings.showMinorTrackClosures) &&
                        !isPlannedClosureExpired(d, now)
                }
                .sortedByDescending { it.publishedEpochMs }

            val finalItems = DisruptionMatcher.filterByCountries(
                items = merged,
                includeSlovakia = settings.includeSlovakia,
                includeCzechia = settings.includeCzechia,
                graph = graph
            )

            cachedList = finalItems
            lastFetchMs = now
            finalItems
        }

    private fun isPlannedClosureExpired(d: TrainDisruption, nowMs: Long): Boolean {
        if (!d.isPlannedClosure) return false
        val until = d.validUntilEpochMs
        if (until != null && until > 0L) {
            return until < nowMs - 60 * 60_000L
        }
        if (d.activeWindows.isNotEmpty()) {
            val todayStr = Instant.ofEpochMilli(nowMs).atZone(ZoneId.of("Europe/Bratislava")).toLocalDate().toString()
            return d.activeWindows.none { it.dateYmd >= todayStr }
        }
        return false
    }

    private fun fetchSingle(url: String, slot: DisruptionSourceSlot): List<TrainDisruption> = runCatching {
        val conn = BoundedIo.openValidatedHttpsConnection(
            initialUrl = url,
            connectTimeoutMs = 10_000,
            readTimeoutMs = 12_000,
            urlValidator = SecurityValidators::isValidPublicHttpsUrl
        ) { c, _ ->
            c.setRequestProperty("User-Agent", "Cmeliak-Android/1.0")
            c.setRequestProperty("Accept", "application/rss+xml, application/json, application/xml, text/xml")
        }
        val raw = try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            BoundedIo.readTextLimited(conn.inputStream, MAX_FEED_BYTES)
        } finally {
            conn.disconnect()
        }
        DisruptionParser.parsePayload(raw, slot)
    }.getOrDefault(emptyList())

    companion object {
        private const val PREFS = "cmeliak_disruption_prefs_v2"
        private const val KEY_SK_ONLY = "slovakia_only"
        private const val KEY_INCLUDE_SK = "include_slovakia"
        private const val KEY_INCLUDE_CZ = "include_czechia"
        private const val KEY_SHOW_MINOR_TRACK_CLOSURES = "show_minor_track_closures"
        private const val CACHE_TTL_MS = 3 * 60_000L
        private const val MAX_FEED_BYTES = 5 * 1024 * 1024
        @Volatile
        private var cachedList: List<TrainDisruption> = emptyList()
        @Volatile
        private var lastFetchMs: Long = 0L
    }
}
