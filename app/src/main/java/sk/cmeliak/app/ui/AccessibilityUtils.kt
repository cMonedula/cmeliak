package sk.cmeliak.app.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.BackEventCompat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.Flow

/**
 * Returns true if the user disabled system animations ("Odstrániť animácie" /
 * ANIMATOR_DURATION_SCALE == 0) in Android Accessibility / Developer settings.
 */
@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale == 0f
        }.getOrDefault(false)
    }
}

/** True on tablets and unfolded foldables (width >= 720dp) for adaptive two-pane layouts. */
@Composable
fun isExpandedWidthScreen(): Boolean {
    return LocalConfiguration.current.screenWidthDp >= 720
}

/** True when system font scale is >= 130% so rows should adaptively wrap/stack without clipping. */
@Composable
fun isLargeFontScale(): Boolean {
    return LocalDensity.current.fontScale >= 1.3f
}

/**
 * Uses PredictiveBackHandler on Android 14+ (API 34+) and falls back to classic BackHandler
 * on Android 10–13 (API 29–33) so system back navigation is 100% reliable across all OEMs.
 */
@Composable
fun CompatPredictiveBackHandler(
    enabled: Boolean = true,
    onSimpleBack: () -> Unit,
    onPredictiveBack: suspend (Flow<BackEventCompat>) -> Unit
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        PredictiveBackHandler(enabled = enabled, onBack = onPredictiveBack)
    } else {
        BackHandler(enabled = enabled, onBack = onSimpleBack)
    }
}

/** Direct browser shortcuts for official ŽSR live electronic departure boards & train radar map. */
object ZsrLiveBoardLauncher {
    const val LIVE_BOARDS_URL = "https://www.zsr.sk/pre-cestujucich/informacne-tabule/"
    const val LIVE_MAP_URL = "https://mapa.zsr.sk/"

    fun openLiveBoard(context: Context) {
        openExternalUrl(context, LIVE_BOARDS_URL)
    }

    fun openLiveTrainMap(context: Context) {
        openExternalUrl(context, LIVE_MAP_URL)
    }

    private fun openExternalUrl(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
