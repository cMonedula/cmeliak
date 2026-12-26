package sk.cmeliak.app.trip

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.RouteInfo
import sk.cmeliak.app.security.SecurityValidators

enum class Carrier(
    val id: String,
    val shortLabel: String,
    val fullName: String,
    val packages: List<String>,
    val webUrl: String,
        val brandBgArgb: Long,
        val brandFgArgb: Long,
        val brandBorderArgb: Long? = null,
        val usesBuiltInWebShop: Boolean = false,
        val excludesFromCo2: Boolean = false,
        val isHistoric: Boolean = false
    ) {
    ZSSK(
        id = "zssk",
        shortLabel = "ZSSK",
        fullName = "ZSSK (IDeme vlakom)",
        packages = listOf("sk.zssk.mobapp.android"),
        webUrl = "https://predaj.zssk.sk/search",
        brandBgArgb = 0xFFE8540D, // Authentic ZSSK Orange with strong white-text contrast
        brandFgArgb = 0xFFFFFFFF,
        usesBuiltInWebShop = true
    ),
    REGIOJET(
        id = "regiojet",
        shortLabel = "RegioJet",
        fullName = "RegioJet",
        packages = listOf("cz.studio9.sa", "cz.studentagency.regiojet"),
        webUrl = "https://regiojet.sk",
        brandBgArgb = 0xFFFFCC00, // Iconic RegioJet Yellow
        brandFgArgb = 0xFF1A1A1A
    ),
    LEO_EXPRESS(
        id = "leoexpress",
        shortLabel = "Leo Express",
        fullName = "Leo Express",
        packages = listOf("cz.leoexpress.mobile", "com.leoexpress.leoexpress"),
        webUrl = "https://www.leoexpress.com/sk",
        brandBgArgb = 0xFF1C1C20, // Iconic Leo Express Black & Gold
        brandFgArgb = 0xFFF7B500,
        brandBorderArgb = 0xFFF7B500
    ),
    CD(
        id = "cd",
        shortLabel = "ČD",
        fullName = "České dráhy (Můj vlak)",
        packages = listOf("cz.cd.mujvlak.an", "cz.cd.mujvlak"),
        webUrl = "https://www.cd.cz/spojeni-a-jizdenka/",
        brandBgArgb = 0xFF0077C8, // Iconic České dráhy Blue
        brandFgArgb = 0xFFFFFFFF
    ),
    ARRIVA(
        id = "arriva",
        shortLabel = "Arriva",
        fullName = "ARRIVA vlaky",
        packages = emptyList(),
        webUrl = "https://www.arriva.cz",
        brandBgArgb = 0xFF008278, // Iconic Arriva Turquoise-Teal (distinct from ČD Blue #0077C8)
        brandFgArgb = 0xFFFFFFFF
    ),
    OEBB(
        id = "oebb",
        shortLabel = "ÖBB",
        fullName = "ÖBB Tickets",
        packages = listOf("at.oebb.ts", "de.hafas.android.oebb"),
        webUrl = "https://shop.oebbtickets.at/en/ticket",
        brandBgArgb = 0xFFD50027, // Iconic ÖBB Crimson Red
        brandFgArgb = 0xFFFFFFFF
    ),
    MAV(
        id = "mav",
        shortLabel = "MÁV / GYSEV",
        fullName = "MÁV-START / GYSEV",
        packages = listOf("hu.mavszk.mavapp"),
        webUrl = "https://jegy.mav.hu",
        brandBgArgb = 0xFF004B93, // Iconic MÁV Deep Blue
        brandFgArgb = 0xFFFFFFFF
    ),
    TREZ(
        id = "trez",
        shortLabel = "TREŽ",
        fullName = "Trenčianska elektrická železnica",
        packages = emptyList(),
        webUrl = "https://www.trezka.sk",
        brandBgArgb = 0xFF8B1E24, // Heritage TREŽ Maroon & Cream
        brandFgArgb = 0xFFFFF4DC,
        isHistoric = true
    ),
    HISTORIC(
        id = "historic",
        shortLabel = "VVUŽ-ŽMSR",
        fullName = "VVUŽ-ŽMSR (Železničné múzeum SR)",
        packages = emptyList(),
        webUrl = "https://www.zeleznicnemuzeum.sk",
        brandBgArgb = 0xFF1B6B46,
        brandFgArgb = 0xFFFFF4DC,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    GW_TRAIN(
        id = "gwtrain",
        shortLabel = "GW Train",
        fullName = "GW Train Regio",
        packages = emptyList(),
        webUrl = "https://www.gwtr.cz",
        brandBgArgb = 0xFF3B7A1E,
        brandFgArgb = 0xFFFFFFFF
    ),
    TRILEX(
        id = "trilex",
        shortLabel = "Trilex",
        fullName = "Die Länderbahn (Trilex)",
        packages = emptyList(),
        webUrl = "https://www.trilex.cz",
        brandBgArgb = 0xFF78BE20,
        brandFgArgb = 0xFF151B10
    ),
    KZC(
        id = "kzc",
        shortLabel = "KŽC",
        fullName = "KŽC Doprava",
        packages = emptyList(),
        webUrl = "https://www.kzc.cz",
        brandBgArgb = 0xFFA61C28,
        brandFgArgb = 0xFFFFF8EB,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    AZD(
        id = "azd",
        shortLabel = "AŽD",
        fullName = "AŽD Praha",
        packages = emptyList(),
        webUrl = "https://www.azd.cz",
        brandBgArgb = 0xFF6A2C70,
        brandFgArgb = 0xFFFFFFFF
    ),
    JHMD(
        id = "jhmd",
        shortLabel = "JHMD",
        fullName = "Jindřichohradecké místní dráhy",
        packages = emptyList(),
        webUrl = "https://www.jhmd.cz",
        brandBgArgb = 0xFF6D2E46,
        brandFgArgb = 0xFFFFF5E6,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    SZD(
        id = "szd",
        shortLabel = "SZD",
        fullName = "Slezské zemské dráhy",
        packages = emptyList(),
        webUrl = "https://www.osoblazsko.com",
        brandBgArgb = 0xFF2D5A27,
        brandFgArgb = 0xFFFFF4DC,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    ZUBACKA(
        id = "zubacka",
        shortLabel = "Zubačka",
        fullName = "Zubačka (Tanvald – Harrachov)",
        packages = emptyList(),
        webUrl = "https://www.zubacka.cz",
        brandBgArgb = 0xFFB53D1E,
        brandFgArgb = 0xFFFFF6E8,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    RAILWAY_CAPITAL(
        id = "railwaycapital",
        shortLabel = "Railway Capital",
        fullName = "Railway Capital",
        packages = emptyList(),
        webUrl = "https://www.railwaycapital.cz",
        brandBgArgb = 0xFF335C67,
        brandFgArgb = 0xFFFFFFFF,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    VYTOPNA_ZDICE(
        id = "vytopnazdice",
        shortLabel = "Výtopna Zdice",
        fullName = "Výtopna Zdice",
        packages = emptyList(),
        webUrl = "https://www.vytopnazdice.cz",
        brandBgArgb = 0xFF5C4033,
        brandFgArgb = 0xFFFFF4DC,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    MBM_RAIL(
        id = "mbmrail",
        shortLabel = "MBM rail",
        fullName = "MBM rail",
        packages = emptyList(),
        webUrl = "https://www.mbmrail.cz",
        brandBgArgb = 0xFF7A283B,
        brandFgArgb = 0xFFFFFFFF,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    CITY_RAIL(
        id = "cityrail",
        shortLabel = "CityRail",
        fullName = "CityRail (Kroměřížská dráha)",
        packages = emptyList(),
        webUrl = "https://www.cityrail.cz",
        brandBgArgb = 0xFF1F4E5F,
        brandFgArgb = 0xFFFFF4DC,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    RAIL_SYSTEM(
        id = "railsystem",
        shortLabel = "Rail system",
        fullName = "Rail system",
        packages = emptyList(),
        webUrl = "https://www.railsystem.cz",
        brandBgArgb = 0xFF8C4A1C,
        brandFgArgb = 0xFFFFF6E8,
        excludesFromCo2 = true,
        isHistoric = true
    ),
    GEPARD_EXPRESS(
        id = "gepard",
        shortLabel = "Gepard Express",
        fullName = "Gepard Express",
        packages = emptyList(),
        webUrl = "https://www.gepard.com",
        brandBgArgb = 0xFFD97706,
        brandFgArgb = 0xFF1A1205
    ),
    DB(
        id = "db",
        shortLabel = "DB",
        fullName = "Deutsche Bahn",
        packages = listOf("de.hafas.android.db"),
        webUrl = "https://www.bahn.de",
        brandBgArgb = 0xFFD40014,
        brandFgArgb = 0xFFFFFFFF
    ),
    AGILIS(
        id = "agilis",
        shortLabel = "agilis",
        fullName = "agilis",
        packages = emptyList(),
        webUrl = "https://www.agilis.de",
        brandBgArgb = 0xFF008A4B,
        brandFgArgb = 0xFFFFFFFF
    ),
    PKP_IC(
        id = "pkpic",
        shortLabel = "PKP IC",
        fullName = "PKP Intercity",
        packages = emptyList(),
        webUrl = "https://www.intercity.pl",
        brandBgArgb = 0xFF003B71,
        brandFgArgb = 0xFFFFFFFF,
        brandBorderArgb = 0xFFF26522
    ),
    KOLEJE_SLASKIE(
        id = "ks",
        shortLabel = "KŚ",
        fullName = "Koleje Śląskie",
        packages = emptyList(),
        webUrl = "https://www.kolejeslaskie.pl",
        brandBgArgb = 0xFF005A9C,
        brandFgArgb = 0xFFFFD200,
        brandBorderArgb = 0xFFFFD200
    ),
    EUROPEAN_SLEEPER(
        id = "europeansleeper",
        shortLabel = "European Sleeper",
        fullName = "European Sleeper",
        packages = emptyList(),
        webUrl = "https://www.europeansleeper.eu",
        brandBgArgb = 0xFF1E2252,
        brandFgArgb = 0xFFF7D774,
        brandBorderArgb = 0xFFF7D774
    );

    val brandBgColorInt: Int
        get() = brandBgArgb.toInt()

    val isSlovakHistoric: Boolean
        get() = this == HISTORIC || this == TREZ

    val isCzechHistoric: Boolean
        get() = isHistoric && !isSlovakHistoric

    val appButtonLabel: String
        get() = when (this) {
            ZSSK -> "ZSSK"
            CD -> "Můj vlak"
            REGIOJET -> "RegioJet"
            else -> shortLabel
        }

    companion object {
        fun fromId(id: String?): Carrier {
            val cleaned = id?.trim().orEmpty()
            if (cleaned.isEmpty()) return ZSSK
            entries.firstOrNull { it.id.equals(cleaned, ignoreCase = true) }?.let { return it }
            return when (cleaned.lowercase()) {
                "vvuz-zmsr", "vvuž-žmsr", "zmsr", "žmsr" -> HISTORIC
                "gw train", "gw train regio", "gwtr" -> GW_TRAIN
                "die länderbahn", "die landerbahn", "länderbahn", "landerbahn" -> TRILEX
                "kžc", "kžc doprava" -> KZC
                "ažd", "ažd praha" -> AZD
                "jindřichohradecké místní dráhy" -> JHMD
                "slezské zemské dráhy" -> SZD
                "zubačka" -> ZUBACKA
                "railway capital" -> RAILWAY_CAPITAL
                "výtopna zdice", "vytopna zdice" -> VYTOPNA_ZDICE
                "mbm rail" -> MBM_RAIL
                "city rail", "cityrail", "kroměřížská dráha", "kromerizska draha" -> CITY_RAIL
                "rail system", "railsystem" -> RAIL_SYSTEM
                "gepard express" -> GEPARD_EXPRESS
                "deutsche bahn" -> DB
                "pkp ic", "pkp intercity" -> PKP_IC
                "kś", "koleje śląskie", "koleje slaskie" -> KOLEJE_SLASKIE
                "european sleeper" -> EUROPEAN_SLEEPER
                else -> ZSSK
            }
        }

        fun detect(route: RouteInfo?, trainCode: String = "", headsign: String = ""): Carrier {
            return detect(
                agencyId = route?.agencyId.orEmpty(),
                agencyName = route?.agencyName.orEmpty(),
                trainCode = trainCode.ifBlank { route?.shortName.orEmpty() },
                headsign = headsign,
                routeDesc = route?.desc.orEmpty(),
                routeLongName = route?.longName.orEmpty()
            )
        }

        fun detect(
            agencyId: String = "",
            agencyName: String = "",
            trainCode: String = "",
            headsign: String = "",
            routeDesc: String = "",
            routeLongName: String = ""
        ): Carrier {
            val aid = agencyId.trim()
            val aname = agencyName.trim().lowercase()
            val rawCode = trainCode.trim()
            val code = rawCode.uppercase()
            val contextText = "$headsign $routeDesc $routeLongName".lowercase()

            // 1. Exact GTFS agency_name matching (numeric agency_id values shift across GVD editions)
            if (aname.contains("regiojet")) return REGIOJET
            if (aname.contains("leo express") || aname.contains("leoexpress")) return LEO_EXPRESS
            if (aname.contains("arriva")) return ARRIVA
            if (aname.contains("trenčianska elektrická") || aname.contains("trež") || aname.contains("trezka")) return TREZ
            if (aname.contains("vvuž") || aname.contains("vvuz") || aname.contains("žmsr") || aname.contains("zmsr") || aname.contains("železničné múzeum")) return HISTORIC
            if (aname.contains("gw train") || aname.contains("gwtr")) return GW_TRAIN
            if (aname.contains("trilex") || aname.contains("länderbahn") || aname.contains("landerbahn")) return TRILEX
            if (aname.contains("kžc") || aname.contains("kzc")) return KZC
            if (aname.contains("ažd") || aname.contains("azd")) return AZD
            if (aname.contains("jhmd") || aname.contains("jindřichohradecké") || aname.contains("jindrichohradecke")) return JHMD
            if (aname == "szd" || aname.contains("slezské zemské dráhy") || aname.contains("slezske zemske drahy")) return SZD
            if (aname.contains("zubačka") || aname.contains("zubacka")) return ZUBACKA
            if (aname.contains("railway capital")) return RAILWAY_CAPITAL
            if (aname.contains("výtopna zdice") || aname.contains("vytopna zdice")) return VYTOPNA_ZDICE
            if (aname.contains("mbm rail") || aname.contains("mbmrail")) return MBM_RAIL
            if (aname.contains("cityrail") || aname.contains("city rail") || aname.contains("kroměřížská dráha")) return CITY_RAIL
            if (aname.contains("rail system") || aname.contains("railsystem")) return RAIL_SYSTEM
            if (aname.contains("gepard")) return GEPARD_EXPRESS
            // Match agilis before DB so "Agilis / DB Regio" resolves to AGILIS
            if (aname.contains("agilis")) return AGILIS
            if (aname == "db" || aname.contains("deutsche bahn") || aname.contains("db regio") || aname.contains("db fernverkehr")) return DB
            if (aname.contains("pkp")) return PKP_IC
            if (aname == "kś" || aname == "ks" || aname.contains("koleje śląskie") || aname.contains("koleje slaskie")) return KOLEJE_SLASKIE
            if (aname.contains("european sleeper")) return EUROPEAN_SLEEPER
            if (aname.contains("české dráhy") || aname.contains("ceske drahy") || aname.contains("čd")) return CD
            if (aname.contains("öbb") || aname.contains("oebb") || aname.contains("österreich")) return OEBB
            if (aname.contains("máv") || aname.contains("mav-start") || aname.contains("gysev")) return MAV

            // 2. Train-code & cross-border heuristics when ŽSR lists partner trains under agency 0
            // Lowercase "rj " in ŽSR GTFS denotes Railjet (ČD/ÖBB Metropolitan/Hungaria), NOT uppercase "RJ " RegioJet!
            if (rawCode.startsWith("rj ") || rawCode == "rj") {
                return if (contextText.contains("wien") || contextText.contains("viedeň") || contextText.contains("sargans") || contextText.contains("graz")) {
                    OEBB
                } else {
                    CD
                }
            }
            if (rawCode.startsWith("RJ ") || rawCode == "RJ") return REGIOJET
            if (code.startsWith("LE ") || code == "LE") return LEO_EXPRESS
            if (code.startsWith("RJX") || code.startsWith("NJ ") || contextText.contains("railjet xpress")) return OEBB
            if (code.startsWith("SC ") || code.contains("PENDOLINO")) return CD

            val isAustriaRoute = contextText.contains("wien") ||
                contextText.contains("viedeň") ||
                contextText.contains("marchegg") ||
                contextText.contains("kittsee") ||
                contextText.contains("bruck an der leitha") ||
                contextText.contains("sargans")
            if (isAustriaRoute && (code.startsWith("REX") || code.startsWith("RRR") || code.startsWith("EC ") || code.startsWith("R "))) {
                return OEBB
            }

            val isHungaryRegional = contextText.contains("hegyeshalom") ||
                contextText.contains("rajka") ||
                contextText.contains("győr") ||
                contextText.contains("gyor")
            if (isHungaryRegional && (code.startsWith("RRR") || code.startsWith("OS"))) {
                return MAV
            }

            if (aid.startsWith("cz:")) return CD

            return ZSSK
        }
    }
}

object CarrierLauncher {

    fun isAppInstalled(context: Context, carrier: Carrier): Boolean {
        return carrier.packages.any { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }
    }

    /**
     * Returns an Intent that launches the carrier's installed Android app if available,
     * otherwise falls back to opening the carrier's official website in the phone's default browser.
     */
    fun createOpenIntent(context: Context, carrier: Carrier): Intent {
        for (pkg in carrier.packages) {
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                return launch.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                }
            }
        }
        return Intent(Intent.ACTION_VIEW, Uri.parse(carrier.webUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openCarrier(context: Context, carrier: Carrier) {
        val intent = createOpenIntent(context, carrier)
        runCatching { context.startActivity(intent) }
            .onFailure {
                Toast.makeText(
                    context,
                    context.getString(R.string.carrier_open_failed, carrier.fullName),
                    Toast.LENGTH_SHORT
                ).show()
            }
    }

    fun openUrlOrCarrier(context: Context, url: String?, fallbackCarrier: Carrier) {
        val cleaned = url?.trim().orEmpty()
        if (cleaned.isNotEmpty() && SecurityValidators.isValidPublicHttpsUrl(cleaned)) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(cleaned)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching { context.startActivity(intent) }.isSuccess
            if (started) return
        }
        openCarrier(context, fallbackCarrier)
    }
}
