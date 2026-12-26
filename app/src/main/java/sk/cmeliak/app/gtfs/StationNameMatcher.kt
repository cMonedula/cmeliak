package sk.cmeliak.app.gtfs

import sk.cmeliak.app.trip.Carrier

/**
 * Pure JVM helper for canonicalizing railway station names across Slovak/Czech/carrier conventions
 * (e.g. RegioJet "Bratislava, MS" -> "Bratislava hl.st.", "Pardubice, MS" -> "Pardubice hl.n."),
 * inferring neighboring countries for foreign stations, and identifying Slovak border crossings.
 */
object StationNameMatcher {

    enum class NeighborCountry(val uicPrefix: String) {
        CZ("54"),
        AT("81"),
        HU("55"),
        PL("51"),
        UA("22")
    }

    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val HL_ST_REGEX = Regex("""\bhl\.\s*st\.?""")
    private val HL_N_REGEX = Regex("""\bhl\.\s*n\.?""")
    private val OS_ST_REGEX = Regex("""\b(?:osob|os)\.\s*st\.?""")
    private val NAKL_ST_REGEX = Regex("""\b(?:nakl\.?\s*st\.?|nakladna\s+stanica)""")
    private val ZAST_REGEX = Regex("""\bzastavka\b""")
    private val PREDM_REGEX = Regex("""\bpredmestie\b""")
    private val NAD_REGEX = Regex("""\bnad\s+""")
    private val POD_REGEX = Regex("""\bpod\s+""")
    private val NOVA_VES_REGEX = Regex("""\bnova\s+ves\b""")
    private val DASH_NOVE_MESTO_REGEX = Regex("""-nove\s+mesto\b""")
    private val DOT_SPACE_REGEX = Regex("""\.\s+""")
    private val PAREN_REGEX = Regex("""\s*\([^)]*\)""")

    private val BORDER_MARKER_SUFFIXES = listOf(
        " st. hr.", " st.hr.", " gr.", " gr", " (gr)", " border", " hranica", " hr."
    )

    private val EXONYM_PREFIXES = listOf(
        "vieden" to "wien",
        "vienna" to "wien",
        "prague" to "praha",
        "varsava" to "warszawa",
        "warsaw" to "warszawa",
        "krakov" to "krakow",
        "drazdany" to "dresden",
        "mnichov" to "munchen",
        "munich" to "munchen"
    )

    private val MAIN_STATION_SUFFIXES = listOf(
        " hlavna stanica",
        " hlavni nadrazi",
        " centralna",
        " osob.st.",
        " osob.st",
        " osob.",
        " osob",
        " hl.st.",
        " hl.st",
        " hl.s.",
        " hl.s",
        " hl.n.",
        " hl.n",
        " os.st.",
        " os.st",
        " os.s.",
        " os.s",
        " hl.",
        " hl",
        " os.",
        " os",
        " glowny",
        " mesto",
        " hbf",
        " ms",
        " pu"
    )

    private val BORDER_STATIONS_BY_COUNTRY: Map<NeighborCountry, List<String>> = mapOf(
        NeighborCountry.CZ to listOf(
            "Kúty",
            "Čadca",
            "Púchov",
            "Horné Srnie",
            "Vrbovce",
            "Holíč n.Moravou",
            "Svrčinovec zast."
        ),
        NeighborCountry.AT to listOf(
            "Bratislava-Petržalka",
            "Devínska N.Ves"
        ),
        NeighborCountry.HU to listOf(
            "Štúrovo",
            "Rusovce",
            "Čaňa",
            "Komárno",
            "Slovenské N.Mesto"
        ),
        NeighborCountry.PL to listOf(
            "Skalité-Serafínov",
            "Plaveč",
            "Medzilaborce"
        ),
        NeighborCountry.UA to listOf(
            "Čierna n.Tisou"
        )
    )

    private val PRIMARY_BORDER_STATIONS = listOf(
        "Kúty",
        "Čadca",
        "Púchov",
        "Bratislava-Petržalka",
        "Devínska N.Ves",
        "Štúrovo",
        "Rusovce",
        "Skalité-Serafínov",
        "Plaveč",
        "Čierna n.Tisou"
    )

    private val ALL_BORDER_STATION_NORMS: Set<String> =
        BORDER_STATIONS_BY_COUNTRY.values.flatten().map { canonicalize(it) }.toSet()

    private val CZ_TOKENS = listOf(
        "hl.n.", "hl. n.", "nadrazi", "praha", "prague", "brno", "ostrava", "pardubice",
        "olomouc", "breclav", "plzen", "liberec", "hronov", "vsetin", "zlin", "opava",
        "havirov", "trinec", "tesin", "bohum", "karvina", "hodonin", "jihlava", "hradec",
        "budejovice", "decin", "usti", "kolin", "morav", "cesk", "tabor", "znojmo",
        "navsi", "lidec"
    )

    private val AT_TOKENS = listOf(
        "hbf", "wien", "vieden", "vienna", "graz", "linz", "salzburg", "innsbruck",
        "polten", "marchegg", "kittsee", "bruck", "villach", "klagenfurt", "schwechat",
        "sargans", "zurich", "munchen", "munich", "berlin", "dresden", "hamburg"
    )

    private val HU_TOKENS = listOf(
        "budapest", "nyugati", "keleti", "kelenfold", "gyor", "miskolc", "debrecen",
        "szeged", "sopron", "rajka", "hegyeshalom", "szob", "vac", "hatvan",
        "hidasnemeti", "komarom"
    )

    private val PL_TOKENS = listOf(
        "warszawa", "varsava", "warsaw", "krakow", "krakov", "katowice", "wroclaw",
        "gdansk", "poznan", "zwardon", "muszyna", "zakopane", "glowny", "centralna",
        "wschodnia", "zachodnia"
    )

    private val UA_TOKENS = listOf(
        "chop", "cop", "mukacevo", "mukatschewo", "uzhorod", "lviv", "kyiv", "kyjev"
    )

    fun isSlovakStop(stop: Stop): Boolean = stop.id.startsWith("56")

    fun stationNamesMatch(rawA: String, rawB: String): Boolean {
        val a = stripParenthetical(canonicalize(rawA))
        val b = stripParenthetical(canonicalize(rawB))
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true

        val baseA = extractCityBaseFromNoParen(a)
        val baseB = extractCityBaseFromNoParen(b)
        val isMainA = wantsMainStation(a) || (baseA.isNotEmpty() && a == baseA)
        val isMainB = wantsMainStation(b) || (baseB.isNotEmpty() && b == baseB)
        if (isMainA && isMainB && baseA.length >= 3 && baseA == baseB) return true

        return (a.endsWith('.') && isBoundaryPrefixMatch(b, a)) ||
            (b.endsWith('.') && isBoundaryPrefixMatch(a, b))
    }

    fun isSlovakBorderStationName(name: String): Boolean {
        val canon = stripParenthetical(canonicalize(name))
        return canon in ALL_BORDER_STATION_NORMS
    }

    fun isSlovakBorderStation(stop: Stop): Boolean {
        if (!isSlovakStop(stop)) return false
        return isSlovakBorderStationName(stop.name)
    }

    fun slovakBorderStationsFor(country: NeighborCountry?, graph: GtfsGraph): List<Stop> {
        val names = if (country != null) {
            BORDER_STATIONS_BY_COUNTRY[country].orEmpty()
        } else {
            PRIMARY_BORDER_STATIONS
        }
        val out = ArrayList<Stop>(names.size)
        for (name in names) {
            val match = findBestStop(graph.stops, name) ?: continue
            if (isSlovakStop(match) && out.none { it.index == match.index }) {
                out.add(match)
            }
        }
        return out
    }

    internal fun sanitizeStationInput(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var prevSpace = true
        for (ch in raw) {
            val isInvisible = ch == '\u200B' || ch == '\u200C' || ch == '\u200D' ||
                ch == '\uFEFF' || ch == '\u00AD' || (ch < ' ' && !Character.isWhitespace(ch))
            if (isInvisible) continue
            val isSpace = Character.isWhitespace(ch) ||
                ch == '\u00A0' || ch == '\u1680' ||
                ch in '\u2000'..'\u200A' ||
                ch == '\u202F' || ch == '\u205F' || ch == '\u3000'
            if (isSpace) {
                if (!prevSpace) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else {
                sb.append(ch)
                prevSpace = false
            }
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
            sb.setLength(sb.length - 1)
        }
        return sb.toString()
    }

    fun canonicalize(raw: String): String {
        var s = normalizeSk(sanitizeStationInput(raw)).trim()
        if (s.isEmpty()) return ""
        s = s.replace(',', ' ').replace('/', ' ')
        s = MULTI_SPACE_REGEX.replace(s, " ").trim()
        s = HL_ST_REGEX.replace(s, "hl.st.")
        s = HL_N_REGEX.replace(s, "hl.n.")
        s = OS_ST_REGEX.replace(s, "os.st.")
        s = NAKL_ST_REGEX.replace(s, "nakl.st.")
        s = ZAST_REGEX.replace(s, "zast.")
        s = PREDM_REGEX.replace(s, "predm.")
        s = NAD_REGEX.replace(s, "n.")
        s = POD_REGEX.replace(s, "p.")
        s = NOVA_VES_REGEX.replace(s, "n.ves")
        s = DASH_NOVE_MESTO_REGEX.replace(s, "-n.mesto")
        s = DOT_SPACE_REGEX.replace(s, ".")
        for (suffix in BORDER_MARKER_SUFFIXES) {
            val trimmedSuffix = suffix.trim()
            if (s.endsWith(" $trimmedSuffix")) {
                s = s.removeSuffix(" $trimmedSuffix").trim()
            } else if (s.endsWith(trimmedSuffix) && s.length > trimmedSuffix.length) {
                s = s.removeSuffix(trimmedSuffix).trim()
            }
        }
        for ((from, to) in EXONYM_PREFIXES) {
            if (s == from) {
                s = to
                break
            } else if (s.startsWith("$from ")) {
                s = to + s.substring(from.length)
                break
            } else if (s.startsWith("$from-")) {
                s = to + s.substring(from.length)
                break
            }
        }
        return MULTI_SPACE_REGEX.replace(s, " ").trim()
    }

    fun stripParenthetical(norm: String): String {
        return PAREN_REGEX.replace(norm, "").trim()
    }

    fun wantsMainStation(canonical: String): Boolean {
        return canonical.endsWith(" ms") ||
            canonical.endsWith(" hl.st.") ||
            canonical.endsWith(" hl.st") ||
            canonical.endsWith(" hl.s.") ||
            canonical.endsWith(" hl.s") ||
            canonical.endsWith(" hl.n.") ||
            canonical.endsWith(" hl.n") ||
            canonical.endsWith(" osob.st.") ||
            canonical.endsWith(" osob.st") ||
            canonical.endsWith(" osob.") ||
            canonical.endsWith(" osob") ||
            canonical.endsWith(" os.st.") ||
            canonical.endsWith(" os.st") ||
            canonical.endsWith(" os.s.") ||
            canonical.endsWith(" os.s") ||
            canonical.endsWith(" hl.") ||
            canonical.endsWith(" hl") ||
            canonical.endsWith(" os.") ||
            canonical.endsWith(" os") ||
            canonical.endsWith(" hbf") ||
            canonical.endsWith(" hlavna stanica") ||
            canonical.endsWith(" hlavni nadrazi") ||
            canonical.endsWith(" glowny") ||
            canonical.endsWith(" centralna")
    }

    fun extractCityBase(canonical: String): String {
        return extractCityBaseFromNoParen(stripParenthetical(canonical).trim())
    }

    private fun extractCityBaseFromNoParen(noParen: String): String {
        var s = noParen.trim()
        var changed = true
        while (changed) {
            changed = false
            for (suffix in MAIN_STATION_SUFFIXES) {
                if (s.endsWith(suffix) && s.length > suffix.length) {
                    s = s.removeSuffix(suffix).trim()
                    changed = true
                }
            }
        }
        return s.trimEnd('.', '-', ' ').trim()
    }

    private fun isMainStationParsed(noParen: String, base: String): Boolean {
        if (noParen.contains("hl.st.") ||
            noParen.contains("hl.n.") ||
            noParen.contains("hlavni nadrazi") ||
            noParen.contains("hlavna stanica") ||
            noParen.contains("os.st.") ||
            noParen.contains("hbf") ||
            noParen.contains("glowny") ||
            noParen.contains("centralna")
        ) {
            return true
        }
        return base.isNotEmpty() && noParen == base
    }

    fun isMainStationStop(stop: Stop): Boolean {
        val noParen = stripParenthetical(canonicalize(stop.name))
        val base = extractCityBaseFromNoParen(noParen)
        return isMainStationParsed(noParen, base)
    }

    internal class IndexedStopMeta(
        val stop: Stop,
        val canon: String,
        val noParen: String,
        val cityBase: String,
        val isMain: Boolean
    )

    class StopLookupIndex internal constructor(
        private val entries: Array<IndexedStopMeta>,
        private val exactByKey: HashMap<String, IndexedStopMeta>,
        private val mainByCityBase: HashMap<String, IndexedStopMeta>
    ) {
        fun findBestStop(rawName: String): Stop? {
            if (entries.isEmpty() || rawName.isBlank()) return null
            val canonicalQuery = stripParenthetical(canonicalize(rawName))
            if (canonicalQuery.isEmpty()) return null

            exactByKey[canonicalQuery]?.let { return it.stop }

            val queryWantsMain = wantsMainStation(canonicalQuery)
            val cityBase = extractCityBaseFromNoParen(canonicalQuery)
            if (queryWantsMain && cityBase.length >= 3) {
                mainByCityBase[cityBase]?.let { return it.stop }
            }

            var best: IndexedStopMeta? = null
            var bestTier = Int.MAX_VALUE
            var bestMainFlag = false
            var bestNameLen = Int.MAX_VALUE

            for (meta in entries) {
                val tier = when {
                    isBoundaryPrefixMatch(meta.canon, canonicalQuery) ||
                        isBoundaryPrefixMatch(meta.noParen, canonicalQuery) -> 2
                    cityBase.length >= 4 && (
                        meta.noParen == cityBase ||
                            meta.noParen.startsWith("$cityBase ") ||
                            meta.noParen.startsWith("$cityBase-")
                        ) -> 3
                    else -> continue
                }
                val better = when {
                    tier != bestTier -> tier < bestTier
                    meta.isMain != bestMainFlag -> meta.isMain
                    meta.stop.name.length != bestNameLen -> meta.stop.name.length < bestNameLen
                    else -> false
                }
                if (better) {
                    best = meta
                    bestTier = tier
                    bestMainFlag = meta.isMain
                    bestNameLen = meta.stop.name.length
                }
            }
            return best?.stop
        }
    }

    fun buildLookupIndex(stops: List<Stop>): StopLookupIndex {
        val entries = Array(stops.size) { i ->
            val stop = stops[i]
            val canon = canonicalize(stop.name)
            val noParen = stripParenthetical(canon)
            val cityBase = extractCityBaseFromNoParen(noParen)
            val isMain = isMainStationParsed(noParen, cityBase)
            IndexedStopMeta(stop, canon, noParen, cityBase, isMain)
        }
        val exactByKey = HashMap<String, IndexedStopMeta>(stops.size * 2)
        val mainByCityBase = HashMap<String, IndexedStopMeta>(stops.size)

        fun isPreferredExact(cand: IndexedStopMeta, cur: IndexedStopMeta): Boolean {
            if (cand.isMain != cur.isMain) return cand.isMain
            return cand.stop.name.length < cur.stop.name.length
        }

        for (meta in entries) {
            if (meta.canon.isNotEmpty()) {
                val cur = exactByKey[meta.canon]
                if (cur == null || isPreferredExact(meta, cur)) {
                    exactByKey[meta.canon] = meta
                }
            }
            if (meta.noParen.isNotEmpty() && meta.noParen != meta.canon) {
                val cur = exactByKey[meta.noParen]
                if (cur == null || isPreferredExact(meta, cur)) {
                    exactByKey[meta.noParen] = meta
                }
            }
            if (meta.isMain && meta.cityBase.length >= 3) {
                val cur = mainByCityBase[meta.cityBase]
                if (cur == null || meta.stop.name.length < cur.stop.name.length) {
                    mainByCityBase[meta.cityBase] = meta
                }
            }
        }
        return StopLookupIndex(entries, exactByKey, mainByCityBase)
    }

    fun findStopIndexOnTrip(
        stops: List<IntermediateStop>,
        rawName: String,
        preferLast: Boolean = false
    ): Int {
        if (stops.isEmpty() || rawName.isBlank()) return -1
        return findBestStopIndexByAccessor(
            count = stops.size,
            stopAt = { stops[it].stop },
            rawName = rawName,
            preferLast = preferLast
        )
    }

    fun findStopIndexInStopTimes(
        entries: List<StopTimeEntry>,
        allStops: List<Stop>,
        rawName: String,
        preferLast: Boolean = false
    ): Int {
        if (entries.isEmpty() || rawName.isBlank()) return -1
        return findBestStopIndexByAccessor(
            count = entries.size,
            stopAt = { allStops[entries[it].stopIndex] },
            rawName = rawName,
            preferLast = preferLast
        )
    }

    fun findBestStop(stops: List<Stop>, rawName: String): Stop? {
        if (stops.isEmpty() || rawName.isBlank()) return null
        val idx = findBestStopIndexByAccessor(
            count = stops.size,
            stopAt = { stops[it] },
            rawName = rawName,
            preferLast = false
        )
        return if (idx >= 0) stops[idx] else null
    }

    private inline fun findBestStopIndexByAccessor(
        count: Int,
        stopAt: (Int) -> Stop,
        rawName: String,
        preferLast: Boolean
    ): Int {
        val canonicalQuery = stripParenthetical(canonicalize(rawName))
        if (canonicalQuery.isEmpty()) return -1
        val queryWantsMain = wantsMainStation(canonicalQuery)
        val cityBase = extractCityBaseFromNoParen(canonicalQuery)

        var bestIdx = -1
        var bestTier = Int.MAX_VALUE
        var bestMainFlag = false
        var bestNameLen = Int.MAX_VALUE

        for (i in 0 until count) {
            val stop = stopAt(i)
            val stopCanon = canonicalize(stop.name)
            val stopNoParen = stripParenthetical(stopCanon)
            val stopBase = extractCityBaseFromNoParen(stopNoParen)
            val stopIsMain = isMainStationParsed(stopNoParen, stopBase)

            val tier: Int = when {
                stopCanon == canonicalQuery || stopNoParen == canonicalQuery -> 0
                queryWantsMain && cityBase.length >= 3 && stopBase == cityBase && stopIsMain -> 1
                isBoundaryPrefixMatch(stopCanon, canonicalQuery) ||
                    isBoundaryPrefixMatch(stopNoParen, canonicalQuery) -> 2
                cityBase.length >= 4 && (
                    stopNoParen == cityBase ||
                        stopNoParen.startsWith("$cityBase ") ||
                        stopNoParen.startsWith("$cityBase-")
                    ) -> 3
                else -> continue
            }

            val better = when {
                tier != bestTier -> tier < bestTier
                stopIsMain != bestMainFlag -> stopIsMain
                stop.name.length != bestNameLen -> stop.name.length < bestNameLen
                else -> preferLast
            }
            if (better) {
                bestIdx = i
                bestTier = tier
                bestMainFlag = stopIsMain
                bestNameLen = stop.name.length
            }
        }
        return bestIdx
    }

    private fun isBoundaryPrefixMatch(text: String, prefix: String): Boolean {
        if (!text.startsWith(prefix)) return false
        if (text.length == prefix.length) return true
        if (prefix.endsWith('.') && prefix.length >= 6 && prefix.contains(' ')) return true
        val next = text[prefix.length]
        return next == ' ' || next == '-' || next == '(' || next == '.'
    }

    fun isLikelySlovakStationName(rawName: String, graph: GtfsGraph?): Boolean {
        val cleaned = sanitizeStationInput(rawName)
        if (cleaned.isEmpty()) return false
        val canon = stripParenthetical(canonicalize(cleaned))
        if (canon.isEmpty()) return false
        if (inferForeignCountry(cleaned, Carrier.ZSSK) != null) return false
        if (graph != null) {
            if (graph.findBestStop(cleaned)?.let(::isSlovakStop) == true) return true
            val cityBase = extractCityBaseFromNoParen(canon)
            val firstToken = canon.substringBefore(' ').substringBefore('-')
            if (cityBase.length >= 4 || firstToken.length >= 4) {
                return graph.stops.any { s ->
                    if (!isSlovakStop(s)) return@any false
                    if (cityBase.length >= 4 && extractCityBase(canonicalize(s.name)) == cityBase) {
                        return@any true
                    }
                    firstToken.length >= 4 && (
                        s.normalizedName.startsWith("$firstToken ") ||
                            s.normalizedName.startsWith("$firstToken-")
                        )
                }
            }
        }
        return false
    }

    fun inferForeignCountry(stationName: String, carrier: Carrier): NeighborCountry? {
        val norm = canonicalize(stationName)
        if (norm.isNotEmpty()) {
            if (CZ_TOKENS.any { tokenMatches(norm, it) }) return NeighborCountry.CZ
            if (AT_TOKENS.any { tokenMatches(norm, it) }) return NeighborCountry.AT
            if (HU_TOKENS.any { tokenMatches(norm, it) }) return NeighborCountry.HU
            if (PL_TOKENS.any { tokenMatches(norm, it) }) return NeighborCountry.PL
            if (UA_TOKENS.any { tokenMatches(norm, it) }) return NeighborCountry.UA
        }
        return when (carrier) {
            Carrier.CD,
            Carrier.REGIOJET,
            Carrier.LEO_EXPRESS,
            Carrier.ARRIVA,
            Carrier.GW_TRAIN,
            Carrier.TRILEX,
            Carrier.KZC,
            Carrier.AZD,
            Carrier.JHMD,
            Carrier.SZD,
            Carrier.ZUBACKA,
            Carrier.RAILWAY_CAPITAL,
            Carrier.VYTOPNA_ZDICE,
            Carrier.MBM_RAIL,
            Carrier.CITY_RAIL,
            Carrier.RAIL_SYSTEM,
            Carrier.GEPARD_EXPRESS -> NeighborCountry.CZ
            Carrier.PKP_IC, Carrier.KOLEJE_SLASKIE -> NeighborCountry.PL
            Carrier.OEBB -> NeighborCountry.AT
            Carrier.MAV -> NeighborCountry.HU
            else -> null
        }
    }

    private fun tokenMatches(normText: String, token: String): Boolean {
        if (token == "hl.n." || token == "hl. n." || token == "hbf") {
            return normText.contains(token)
        }
        return normText.contains(token)
    }
}
