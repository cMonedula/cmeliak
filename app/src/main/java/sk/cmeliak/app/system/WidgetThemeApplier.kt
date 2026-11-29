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
        val style = AppUiStyle.load(context)
        val bgRes = when (style) {
            AppUiStyle.ONE_UI -> R.drawable.widget_bg_oneui
            AppUiStyle.MATERIAL_AMOLED -> R.drawable.widget_bg_amoled
            AppUiStyle.MATERIAL_YOU -> R.drawable.widget_bg
        }
        val pillRes = if (style == AppUiStyle.ONE_UI) R.drawable.widget_pill_bg_oneui else R.drawable.widget_pill_bg

        views.setInt(rootId, "setBackgroundResource", bgRes)
        for (pillId in pillIds) {
            views.setInt(pillId, "setBackgroundResource", pillRes)
        }
    }
}
