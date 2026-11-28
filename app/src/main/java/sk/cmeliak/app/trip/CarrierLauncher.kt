package sk.cmeliak.app.trip

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import sk.cmeliak.app.gtfs.RouteInfo

enum class Carrier(
    val id: String,
    val shortLabel: String,
    val fullName: String,
    val packages: List<String>,
    val webUrl: String,
    val usesBuiltInWebShop: Boolean = false
) {
    ZSSK(
        id = "zssk",
        shortLabel = "ZSSK",
        fullName = "ZSSK (IDeme vlakom)",
        packages = listOf("sk.zssk.mobapp.android"),
        webUrl = "https://predaj.zssk.sk/search",
        usesBuiltInWebShop = true
    ),
    REGIOJET(
        id = "regiojet",
        shortLabel = "RegioJet",
        fullName = "RegioJet",
        packages = listOf("cz.studentagency.regiojet"),
        webUrl = "https://regiojet.sk"
    ),
    LEO_EXPRESS(
        id = "leoexpress",
        shortLabel = "Leo Express",
        fullName = "Leo Express",
        packages = listOf("cz.leoexpress.mobile", "com.leoexpress.leoexpress"),
        webUrl = "https://www.leoexpress.com/sk"
    ),
    CD(
        id = "cd",
        shortLabel = "ČD",
        fullName = "České dráhy (Můj vlak)",
        packages = listOf("cz.cd.mujvlak"),
        webUrl = "https://www.cd.cz/spojeni-a-jizdenka/"
    ),
    OEBB(
        id = "oebb",
        shortLabel = "ÖBB",
        fullName = "ÖBB Tickets",
        packages = listOf("at.oebb.ts", "de.hafas.android.oebb"),
        webUrl = "https://shop.oebbtickets.at/en/ticket"
    ),
    TREZ(
        id = "trez",
        shortLabel = "TREŽ",
        fullName = "Trenčianska elektrická železnica",
        packages = emptyList(),
        webUrl = "https://www.trezka.sk"
    );

    companion object {
        fun fromId(id: String?): Carrier =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ZSSK

        fun detect(route: RouteInfo?, trainCode: String = "", headsign: String = ""): Carrier {
            return detect(
                agencyId = route?.agencyId.orEmpty(),
                agencyName = route?.agencyName.orEmpty(),
                trainCode = trainCode.ifBlank { route?.shortName.orEmpty() },
                headsign = headsign
            )
        }

        fun detect(
            agencyId: String = "",
            agencyName: String = "",
            trainCode: String = "",
            headsign: String = ""
        ): Carrier {
            val aid = agencyId.trim()
            val aname = agencyName.lowercase()
            val code = trainCode.trim().uppercase()
            val dest = headsign.lowercase()

            // 1. Exact GTFS agency_id / agency_name matching (ŽSR GTFS standard)
            if (aid == "1" || aname.contains("regiojet")) return REGIOJET
            if (aid == "2" || aid == "4" || aname.contains("leo express") || aname.contains("leoexpress")) return LEO_EXPRESS
            if (aid == "3" || aname.contains("trenčianska elektrická") || aname.contains("trež") || aname.contains("trezka")) return TREZ
            if (aname.contains("české dráhy") || aname.contains("ceske drahy") || aname.contains("čd")) return CD
            if (aname.contains("öbb") || aname.contains("oebb") || aname.contains("österreich")) return OEBB

            // 2. Train-code & cross-border heuristics when ŽSR lists partner trains under agency 0
            if (code.startsWith("RJ ") || code == "RJ") return REGIOJET
            if (code.startsWith("LE ") || code == "LE") return LEO_EXPRESS
            if (code.startsWith("RJX") || code.startsWith("NJ ")) return OEBB
            if ((code.startsWith("REX") || code.startsWith("EC ")) &&
                (dest.contains("wien") || dest.contains("viedeň") || dest.contains("marchegg") || dest.contains("kittsee"))
            ) {
                return OEBB
            }
            if (code.startsWith("SC ") || code.contains("PENDOLINO")) return CD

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
                    "Nepodarilo sa otvoriť ${carrier.fullName}.",
                    Toast.LENGTH_SHORT
                ).show()
            }
    }
}
