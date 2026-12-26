package sk.cmeliak.app.system

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.MainActivity
import sk.cmeliak.app.R
import sk.cmeliak.app.tickets.TicketRepository
import sk.cmeliak.app.trip.LiveNotificationPrefs

/**
 * One UI 9 / Android 17 Quick Settings Tile ("Čmeliak Lístok").
 * Single tap from the notification shade or lock screen immediately launches
 * the nearest valid vector Aztec ticket at 100% brightness.
 */
class CmeliakTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onStartListening() {
        super.onStartListening()
        if (qsTile == null) return
        val appCtx = applicationContext
        serviceScope.launch {
            val now = System.currentTimeMillis()
            val (tickets, lockscreenPublic) = withContext(Dispatchers.IO) {
                val repo = TicketRepository(appCtx)
                repo.listTickets() to LiveNotificationPrefs.isLockscreenPublic(appCtx)
            }
            val tile = qsTile ?: return@launch
            val active = tickets.filterNot { it.isExpired(now) }
                .sortedBy { if (it.departureEpochMillis > 0L) it.departureEpochMillis else Long.MAX_VALUE }
                .firstOrNull()

            val hideOnLockscreen = isLocked && !lockscreenPublic
            tile.label = getString(R.string.tile_ticket_label)
            if (active != null) {
                tile.state = Tile.STATE_ACTIVE
                tile.subtitle = if (hideOnLockscreen) getString(R.string.tile_active_ticket) else active.title
            } else {
                tile.state = Tile.STATE_INACTIVE
                tile.subtitle = if (hideOnLockscreen) {
                    getString(R.string.tile_open_vault)
                } else if (tickets.isNotEmpty()) {
                    getString(R.string.tile_archive_count, tickets.size)
                } else {
                    getString(R.string.tile_open_vault)
                }
            }
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            action = CmeliakTicketWidget.ACTION_OPEN_NEXT_TICKET
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                301,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
