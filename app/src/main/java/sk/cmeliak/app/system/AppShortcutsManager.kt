package sk.cmeliak.app.system

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.tickets.StoredTicket

enum class ShortcutKind {
    NEXT_TICKET,
    FAVORITE_ROUTE
}

data class AppShortcutSpec(
    val id: String,
    val shortLabel: String,
    val longLabel: String,
    val kind: ShortcutKind,
    val originId: String = "",
    val destId: String = ""
)

object AppShortcutsManager {
    const val ACTION_OPEN_FAVORITE_ROUTE = "sk.cmeliak.app.OPEN_FAVORITE_ROUTE"
    const val EXTRA_ORIGIN_ID = "extra_origin_id"
    const val EXTRA_DEST_ID = "extra_dest_id"
    const val EXTRA_ORIGIN_NAME = "extra_origin_name"
    const val EXTRA_DEST_NAME = "extra_dest_name"

    fun buildShortcutSpecs(
        tickets: List<StoredTicket>,
        quickRoutes: List<Pair<Stop, Stop>>,
        nowMs: Long = System.currentTimeMillis(),
        nextTicketLabel: String = "Najbližší lístok"
    ): List<AppShortcutSpec> {
        val out = ArrayList<AppShortcutSpec>(3)
        val nextTicket = tickets
            .filter { !it.isExpired(nowMs) }
            .sortedBy { if (it.departureEpochMillis > 0L) it.departureEpochMillis else Long.MAX_VALUE }
            .firstOrNull()
        if (nextTicket != null) {
            out.add(
                AppShortcutSpec(
                    id = "cmeliak_next_ticket",
                    shortLabel = nextTicketLabel,
                    longLabel = nextTicket.title.take(40).ifBlank { nextTicketLabel },
                    kind = ShortcutKind.NEXT_TICKET
                )
            )
        }

        val maxFavs = 3 - out.size
        quickRoutes.take(maxFavs).forEachIndexed { idx, (origin, dest) ->
            val shortOrig = origin.name.take(10).trim()
            val shortDest = dest.name.take(10).trim()
            out.add(
                AppShortcutSpec(
                    id = "cmeliak_fav_$idx",
                    shortLabel = "$shortOrig → $shortDest".take(25),
                    longLabel = "${origin.name} → ${dest.name}".take(48),
                    kind = ShortcutKind.FAVORITE_ROUTE,
                    originId = origin.id,
                    destId = dest.id
                )
            )
        }
        return out
    }

    fun refresh(
        context: Context,
        tickets: List<StoredTicket>,
        quickRoutes: List<Pair<Stop, Stop>>,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val mgr = context.getSystemService(ShortcutManager::class.java) ?: return
        val specs = buildShortcutSpecs(
            tickets = tickets,
            quickRoutes = quickRoutes,
            nowMs = nowMs,
            nextTicketLabel = context.getString(R.string.shortcut_next_ticket)
        )
        val shortcuts = specs.map { spec ->
            val launchIntent = when (spec.kind) {
                ShortcutKind.NEXT_TICKET -> Intent(context, MainActivity::class.java).apply {
                    action = CmeliakTicketWidget.ACTION_OPEN_NEXT_TICKET
                }
                ShortcutKind.FAVORITE_ROUTE -> Intent(context, MainActivity::class.java).apply {
                    action = ACTION_OPEN_FAVORITE_ROUTE
                    putExtra(EXTRA_ORIGIN_ID, spec.originId)
                    putExtra(EXTRA_DEST_ID, spec.destId)
                }
            }
            ShortcutInfo.Builder(context, spec.id)
                .setShortLabel(spec.shortLabel)
                .setLongLabel(spec.longLabel)
                .setIcon(Icon.createWithResource(context, R.drawable.ic_stat_cmeliak))
                .setIntent(launchIntent)
                .build()
        }
        runCatching {
            mgr.dynamicShortcuts = shortcuts
        }
    }
}
