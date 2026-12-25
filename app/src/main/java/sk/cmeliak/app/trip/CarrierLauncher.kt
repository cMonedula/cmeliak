package sk.cmeliak.app.trip

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.RouteInfo

enum class Carrier(
    val id: String,
    val shortLabel: String,
    val fullName: String,
    val packages: List<String>,
    val webUrl: String,
    val brandBgArgb: Long,
    val brandFgArgb: Long,
    val brandBorderArgb: Long? = null,
    val usesBuiltInWebShop: Boolean = false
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
        brandFgArgb = 0xFFFFF4DC
    ),
    HISTORIC(
        id = "historic",
        shortLabel = "VVUŽ-ŽMSR",
        fullName = "VVUŽ-ŽMSR (Železničné múzeum SR)",
        packages = emptyList(),
        webUrl = "https://www.zeleznicnemuzeum.sk",
        brandBgArgb = 0xFF1B6B46,
        brandFgArgb = 0xFFFFF4DC
    );

    val brandBgColorInt: Int
        get() = brandBgArgb.toInt()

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
            val aname = agencyName.lowercase()
            val rawCode = trainCode.trim()
            val code = rawCode.uppercase()
            val contextText = "$headsign $routeDesc $routeLongName".lowercase()

            // 1. Exact GTFS agency_name matching (numeric agency_id values shift across GVD editions)
            if (aname.contains("regiojet")) return REGIOJET
            if (aname.contains("leo express") || aname.contains("leoexpress")) return LEO_EXPRESS
            if (aname.contains("arriva")) return ARRIVA
            if (aname.contains("trenčianska elektrická") || aname.contains("trež") || aname.contains("trezka")) return TREZ
            if (aname.contains("vvuž") || aname.contains("vvuz") || aname.contains("žmsr") || aname.contains("zmsr") || aname.contains("železničné múzeum")) return HISTORIC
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
}
