package sk.cmeliak.app.system

import android.content.Context
import android.widget.RemoteViews
import sk.cmeliak.app.R
import sk.cmeliak.app.ui.theme.AppUiStyle

object WidgetThemeApplier {
    fun apply(
        context: Context,
        views: RemoteViews,
        rootId: Int,
        pillIds: IntArray
    ) {
        val isOneUi = AppUiStyle.load(context) == AppUiStyle.ONE_UI
        val bgRes = if (isOneUi) R.drawable.widget_bg_oneui else R.drawable.widget_bg
        val pillRes = if (isOneUi) R.drawable.widget_pill_bg_oneui else R.drawable.widget_pill_bg

        views.setInt(rootId, "setBackgroundResource", bgRes)
        for (pillId in pillIds) {
            views.setInt(pillId, "setBackgroundResource", pillRes)
        }
    }
}
