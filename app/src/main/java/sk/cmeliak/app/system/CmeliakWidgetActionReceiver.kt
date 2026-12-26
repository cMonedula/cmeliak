package sk.cmeliak.app.system

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Non-exported internal receiver handling widget action buttons (Now Bar launch, route swap, refresh).
 */
class CmeliakWidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    CmeliakTicketWidget.ACTION_START_NOW_BAR -> {
                        CmeliakTicketWidget.startNowBarFromWidget(appContext)
                    }
                    CmeliakFavoriteRouteWidget.ACTION_SWAP -> {
                        val widgetId = intent.getIntExtra(
                            AppWidgetManager.EXTRA_APPWIDGET_ID,
                            AppWidgetManager.INVALID_APPWIDGET_ID
                        )
                        CmeliakFavoriteRouteWidget.toggleReversedAndRefresh(appContext, widgetId)
                    }
                    CmeliakFavoriteRouteWidget.ACTION_REFRESH -> {
                        CmeliakFavoriteRouteWidget.refreshAllNow(appContext)
                    }
                    CmeliakDepartureBoardWidget.ACTION_REFRESH -> {
                        CmeliakDepartureBoardWidget.refreshAllNow(appContext)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
