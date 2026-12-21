package sk.cmeliak.app.ui.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import java.util.function.Consumer
import kotlin.math.roundToInt

enum class OneUiBlurTier {
    SM,
    MD,
    LG,
    XL
}

enum class OneUiRecoilPreset(val pressedScale: Float) {
    LIST(0.98f),
    CARD(0.98f),
    BUTTON(0.96f),
    ICON_BUTTON(0.96f)
}

/**
 * Pure design tokens and snapping math for One UI 9 frosted glass surfaces, recoil, and sliders.
 */
object OneUiGlassTokens {
    const val BLUR_SM_DP = 14f
    const val BLUR_MD_DP = 16f
    const val BLUR_LG_DP = 20f
    const val BLUR_XL_DP = 24f

    const val CHROME_BLUR_DP = BLUR_MD_DP
    const val POD_BLUR_DP = BLUR_SM_DP
    const val EDGE_BLUR_DP = BLUR_SM_DP

    const val DARK_CHROME_FILL_ALPHA = 0.24f
    const val LIGHT_CHROME_FILL_ALPHA = 0.36f
    const val DARK_POD_FILL_ALPHA = 0.26f
    const val LIGHT_POD_FILL_ALPHA = 0.40f
    const val SHEET_BLUR_DARK_ALPHA = 0.44f
    const val SHEET_BLUR_LIGHT_ALPHA = 0.58f
    const val WINDOW_BLUR_SHEET_DARK_ALPHA = 0.64f
    const val WINDOW_BLUR_SHEET_LIGHT_ALPHA = 0.72f

    const val NON_BLUR_ALPHA_SM = 0.88f
    const val NON_BLUR_ALPHA_MD = 0.92f
    const val NON_BLUR_ALPHA_LG = 0.96f
    const val NON_BLUR_ALPHA_XL = 0.98f
    const val SOLID_FALLBACK_ALPHA = NON_BLUR_ALPHA_XL

    const val ELEVATION_SM_DP = 2f
    const val ELEVATION_MD_DP = 4f
    const val ELEVATION_LG_DP = 8f
    const val ELEVATION_XL_DP = 16f

    const val DIVIDER_BUTTON_ALPHA = 0.23f
    const val RECOIL_PRESS_MS = 100
    const val RECOIL_RELEASE_MS = 350
    const val NOISE_FACTOR = 0.03f

    fun resolveBlurDp(tier: OneUiBlurTier): Float = when (tier) {
        OneUiBlurTier.SM -> BLUR_SM_DP
        OneUiBlurTier.MD -> BLUR_MD_DP
        OneUiBlurTier.LG -> BLUR_LG_DP
        OneUiBlurTier.XL -> BLUR_XL_DP
    }

    fun resolveNonBlurFallbackAlpha(tier: OneUiBlurTier): Float = when (tier) {
        OneUiBlurTier.SM -> NON_BLUR_ALPHA_SM
        OneUiBlurTier.MD -> NON_BLUR_ALPHA_MD
        OneUiBlurTier.LG -> NON_BLUR_ALPHA_LG
        OneUiBlurTier.XL -> NON_BLUR_ALPHA_XL
    }

    fun resolveElevationDp(tier: OneUiBlurTier): Float = when (tier) {
        OneUiBlurTier.SM -> ELEVATION_SM_DP
        OneUiBlurTier.MD -> ELEVATION_MD_DP
        OneUiBlurTier.LG -> ELEVATION_LG_DP
        OneUiBlurTier.XL -> ELEVATION_XL_DP
    }

    fun isBackdropBlurActive(
        inAppBlurEnabled: Boolean,
        hasHazeSource: Boolean,
        useWindowBlurBackdrop: Boolean = false,
        windowBlurEnabled: Boolean = false
    ): Boolean = inAppBlurEnabled && (hasHazeSource || (useWindowBlurBackdrop && windowBlurEnabled))

    fun resolveGlassFillAlpha(
        isDark: Boolean,
        blurEnabled: Boolean,
        isCompactPod: Boolean = false,
        tier: OneUiBlurTier? = null
    ): Float {
        if (!blurEnabled) {
            return resolveNonBlurFallbackAlpha(
                tier ?: if (isCompactPod) OneUiBlurTier.SM else OneUiBlurTier.MD
            )
        }
        return if (isDark) {
            if (isCompactPod) DARK_POD_FILL_ALPHA else DARK_CHROME_FILL_ALPHA
        } else {
            if (isCompactPod) LIGHT_POD_FILL_ALPHA else LIGHT_CHROME_FILL_ALPHA
        }
    }

    fun resolveRimBorderAlphas(isDark: Boolean, blurEnabled: Boolean): Pair<Float, Float> {
        return when {
            isDark && blurEnabled -> 0.28f to 0.06f
            !isDark && blurEnabled -> 0.88f to 0.18f
            isDark && !blurEnabled -> 0.14f to 0.06f
            else -> 0.22f to 0.14f
        }
    }

    fun isInAppBlurPolicyAllowed(
        sdkInt: Int,
        reduceTransparencyEnabled: Boolean,
        powerSaveModeEnabled: Boolean
    ): Boolean = sdkInt >= 31 && !reduceTransparencyEnabled && !powerSaveModeEnabled

    fun snapOneUiSliderValue(
        fraction: Float,
        rangeStart: Float,
        rangeEnd: Float,
        steps: Int
    ): Float {
        val clamped = fraction.coerceIn(0f, 1f)
        val effectiveFraction = if (steps > 0) {
            val intervals = steps + 1
            (clamped * intervals).roundToInt().toFloat() / intervals.toFloat()
        } else {
            clamped
        }
        return (rangeStart + effectiveFraction * (rangeEnd - rangeStart)).coerceIn(
            minOf(rangeStart, rangeEnd),
            maxOf(rangeStart, rangeEnd)
        )
    }
}

private fun isSystemReduceTransparencyEnabled(context: Context): Boolean {
    return runCatching {
        Settings.System.getInt(context.contentResolver, "accessibility_reduce_transparency", 0) == 1
    }.getOrDefault(false)
}

private fun isSystemPowerSaveEnabled(context: Context): Boolean {
    return runCatching {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    }.getOrDefault(false)
}

private fun isInAppBlurAllowed(context: Context): Boolean {
    return OneUiGlassTokens.isInAppBlurPolicyAllowed(
        sdkInt = Build.VERSION.SDK_INT,
        reduceTransparencyEnabled = isSystemReduceTransparencyEnabled(context),
        powerSaveModeEnabled = isSystemPowerSaveEnabled(context)
    )
}

private fun isWindowBlurAllowed(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val wm = context.getSystemService(WindowManager::class.java) ?: return false
    return wm.isCrossWindowBlurEnabled &&
        !isSystemReduceTransparencyEnabled(context) &&
        !isSystemPowerSaveEnabled(context)
}

val LocalOneUiRootHazeState = compositionLocalOf<HazeState?> { null }

/**
 * Tracks whether in-app Compose RenderEffect blur (Haze) is allowed: active on API 31+ unless
 * Accessibility "Reduce transparency and blur" or system Battery Saver is enabled.
 */
@Composable
fun rememberOneUiBlurEnabled(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val context = LocalContext.current
    var blurEnabled by remember(context) { mutableStateOf(isInAppBlurAllowed(context)) }

    DisposableEffect(context) {
        blurEnabled = isInAppBlurAllowed(context)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                blurEnabled = isInAppBlurAllowed(context)
            }
        }
        val powerSaveReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                blurEnabled = isInAppBlurAllowed(context)
            }
        }
        runCatching {
            val uri = Settings.System.getUriFor("accessibility_reduce_transparency")
            if (uri != null) {
                context.contentResolver.registerContentObserver(uri, false, observer)
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                powerSaveReceiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        onDispose {
            runCatching {
                context.contentResolver.unregisterContentObserver(observer)
            }
            runCatching {
                context.unregisterReceiver(powerSaveReceiver)
            }
        }
    }
    return blurEnabled
}

/**
 * Tracks whether cross-window SurfaceFlinger blur-behind is enabled for dialogs/sheets.
 */
@Composable
fun rememberOneUiWindowBlurEnabled(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val context = LocalContext.current
    var blurEnabled by remember(context) { mutableStateOf(isWindowBlurAllowed(context)) }

    DisposableEffect(context) {
        blurEnabled = isWindowBlurAllowed(context)
        val wm = context.getSystemService(WindowManager::class.java)
        val listener = Consumer<Boolean> { crossWindowEnabled ->
            blurEnabled = crossWindowEnabled &&
                !isSystemReduceTransparencyEnabled(context) &&
                !isSystemPowerSaveEnabled(context)
        }
        val powerSaveReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                blurEnabled = isWindowBlurAllowed(context)
            }
        }
        wm?.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
        runCatching {
            ContextCompat.registerReceiver(
                context,
                powerSaveReceiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        }
        onDispose {
            wm?.removeCrossWindowBlurEnabledListener(listener)
            runCatching {
                context.unregisterReceiver(powerSaveReceiver)
            }
        }
    }
    return blurEnabled
}

/**
 * SESL-style press compression recoil (`100 ms` linear press, `350 ms` eased release).
 */
fun Modifier.oneUiRecoilScale(
    interactionSource: InteractionSource,
    preset: OneUiRecoilPreset = OneUiRecoilPreset.BUTTON,
    enabled: Boolean = true
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) preset.pressedScale else 1f,
        animationSpec = if (pressed) {
            tween(durationMillis = OneUiGlassTokens.RECOIL_PRESS_MS, easing = LinearEasing)
        } else {
            tween(
                durationMillis = OneUiGlassTokens.RECOIL_RELEASE_MS,
                easing = OneUiMotionTokens.EASING_RECOIL_RELEASE
            )
        },
        label = "oneui_recoil_scale"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * 4-layer One UI 9 frosted glass modifier:
 * ambient drop shadow -> clipped live backdrop blur & palette tint -> specular rim border,
 * with solid/high-opacity Samsung fallback when blur is disabled.
 */
fun Modifier.oneUiGlass(
    hazeState: HazeState?,
    shape: Shape = CircleShape,
    blurEnabled: Boolean? = null,
    blurRadius: Dp? = null,
    blurTier: OneUiBlurTier? = null,
    shadowElevation: Dp = 6.dp,
    isCompactPod: Boolean = false,
    useWindowBlurBackdrop: Boolean = false,
    fillAlphaOverride: Float? = null,
    tintColorOverride: Color? = null,
    fallbackColorOverride: Color? = null
): Modifier = composed {
    val resolvedBlurEnabled = blurEnabled ?: rememberOneUiBlurEnabled()
    val windowBlurEnabled = if (useWindowBlurBackdrop) rememberOneUiWindowBlurEnabled() else false
    val resolvedBlurRadius = blurRadius
        ?: blurTier?.let { OneUiGlassTokens.resolveBlurDp(it).dp }
        ?: OneUiGlassTokens.CHROME_BLUR_DP.dp
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val baseColor = tintColorOverride
        ?: OneUiColorTokens.floatingChrome(isDark).takeIf { !isCompactPod || isDark }
        ?: Color.White
    val effectiveBlurActive = OneUiGlassTokens.isBackdropBlurActive(
        inAppBlurEnabled = resolvedBlurEnabled,
        hasHazeSource = hazeState != null,
        useWindowBlurBackdrop = useWindowBlurBackdrop,
        windowBlurEnabled = windowBlurEnabled
    )
    val fillAlpha = OneUiGlassTokens.resolveGlassFillAlpha(
        isDark = isDark,
        blurEnabled = effectiveBlurActive,
        isCompactPod = isCompactPod,
        tier = blurTier
    )
    val (topAlpha, bottomAlpha) = OneUiGlassTokens.resolveRimBorderAlphas(
        isDark = isDark,
        blurEnabled = effectiveBlurActive
    )

    val rimBrush = if (effectiveBlurActive) {
        val rimBottomColor = if (isDark) Color.White else scheme.outlineVariant
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = topAlpha),
                rimBottomColor.copy(alpha = bottomAlpha)
            )
        )
    } else {
        val solidOutline = scheme.outlineVariant.copy(alpha = if (isDark) 0.55f else 0.75f)
        Brush.verticalGradient(listOf(solidOutline, solidOutline))
    }

    val shadowColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.14f)

    this
        .shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = shadowColor,
            spotColor = shadowColor
        )
        .clip(shape)
        .then(
            if (resolvedBlurEnabled && hazeState != null) {
                val effectiveFillAlpha = fillAlphaOverride ?: fillAlpha
                val blurStyle = remember(scheme.background, baseColor, effectiveFillAlpha, resolvedBlurRadius) {
                    HazeBlurStyle {
                        blurEnabled(true)
                        backgroundColor(scheme.background)
                        colorEffects(listOf(HazeColorEffect.tint(baseColor.copy(alpha = effectiveFillAlpha))))
                        blurRadius(resolvedBlurRadius)
                        noiseFactor(OneUiGlassTokens.NOISE_FACTOR)
                    }
                }
                Modifier
                    .hazeBlur(
                        input = HazeInput.Sources(state = hazeState),
                        style = blurStyle
                    )
                    .then(
                        if (isDark) {
                            Modifier.background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.White.copy(alpha = 0.13f),
                                        Color.White.copy(alpha = 0.06f)
                                    )
                                ),
                                shape
                            )
                        } else {
                            Modifier
                        }
                    )
            } else if (useWindowBlurBackdrop && windowBlurEnabled) {
                val windowSheetAlpha = if (isDark) {
                    OneUiGlassTokens.WINDOW_BLUR_SHEET_DARK_ALPHA
                } else {
                    OneUiGlassTokens.WINDOW_BLUR_SHEET_LIGHT_ALPHA
                }
                Modifier.background(baseColor.copy(alpha = windowSheetAlpha), shape)
            } else {
                val fallbackBg = fallbackColorOverride ?: baseColor.copy(alpha = fillAlpha)
                Modifier.background(fallbackBg, shape)
            }
        )
        .border(width = 0.8.dp, brush = rimBrush, shape = shape)
}

/**
 * Progressive vertical scroll-edge fade + subtle directional blur placed behind
 * floating top headers and bottom navigation pills so scrolling blocks soften smoothly.
 */
@Composable
fun OneUiProgressiveEdgeBlur(
    hazeState: HazeState?,
    isTop: Boolean,
    modifier: Modifier = Modifier
) {
    val blurEnabled = rememberOneUiBlurEnabled()
    val effectiveBlur = blurEnabled && hazeState != null
    val canvasColor = MaterialTheme.colorScheme.background
    val isDark = canvasColor.luminance() < 0.5f

    val strongEdgeAlpha = when {
        isTop && effectiveBlur -> if (isDark) 0.42f else 0.48f
        isTop && !effectiveBlur -> 0.94f
        !isTop && effectiveBlur -> if (isDark) 0.24f else 0.28f
        else -> 0.90f
    }
    val edgeScrim = if (isTop) {
        Brush.verticalGradient(
            listOf(
                canvasColor.copy(alpha = strongEdgeAlpha),
                canvasColor.copy(alpha = strongEdgeAlpha * 0.45f),
                Color.Transparent
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.Transparent,
                canvasColor.copy(alpha = strongEdgeAlpha * 0.25f),
                canvasColor.copy(alpha = strongEdgeAlpha)
            )
        )
    }

    val edgeTintAlpha = when {
        isTop -> if (isDark) 0.14f else 0.18f
        else -> if (isDark) 0.08f else 0.10f
    }
    val edgeBlurRadius = if (isTop) OneUiGlassTokens.EDGE_BLUR_DP.dp else 12.dp

    Box(
        modifier = modifier
            .then(
                if (blurEnabled && hazeState != null) {
                    val edgeBlurStyle = remember(canvasColor, edgeTintAlpha, edgeBlurRadius, isTop) {
                        HazeBlurStyle {
                            blurEnabled(true)
                            backgroundColor(canvasColor)
                            colorEffects(listOf(HazeColorEffect.tint(canvasColor.copy(alpha = edgeTintAlpha))))
                            blurRadius(edgeBlurRadius)
                            noiseFactor(0f)
                            progressive(
                                HazeProgressive.verticalGradient(
                                    startIntensity = if (isTop) 1f else 0f,
                                    endIntensity = if (isTop) 0f else 1f
                                )
                            )
                        }
                    }
                    Modifier.hazeBlur(
                        input = HazeInput.Sources(state = hazeState),
                        style = edgeBlurStyle
                    )
                } else {
                    Modifier
                }
            )
            .background(edgeScrim)
    )
}

/**
 * Detached 44.dp circular frosted glass action pod used in One UI 9 headers and hero overlays.
 */
@Composable
fun OneUiGlassIconButton(
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    blurRadius: Dp = OneUiGlassTokens.POD_BLUR_DP.dp,
    shadowElevation: Dp = 6.dp,
    isCompactPod: Boolean = true,
    tintColorOverride: Color? = null,
    fallbackColorOverride: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(44.dp)
            .oneUiRecoilScale(interactionSource, OneUiRecoilPreset.ICON_BUTTON)
            .oneUiGlass(
                hazeState = hazeState,
                shape = CircleShape,
                blurRadius = blurRadius,
                blurTier = OneUiBlurTier.SM,
                shadowElevation = shadowElevation,
                isCompactPod = isCompactPod,
                tintColorOverride = tintColorOverride,
                fallbackColorOverride = fallbackColorOverride
            )
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            content()
        }
    }
}

/**
 * Detached 44.dp-tall pill frosted glass capsule button (e.g. ZSSK shortcut or hero Doklad action).
 */
@Composable
fun OneUiGlassCapsuleButton(
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    blurRadius: Dp = OneUiGlassTokens.BLUR_MD_DP.dp,
    shadowElevation: Dp = 6.dp,
    isCompactPod: Boolean = true,
    tintColorOverride: Color? = null,
    fallbackColorOverride: Color? = null,
    content: @Composable RowScope.() -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .heightIn(min = 44.dp)
            .oneUiRecoilScale(interactionSource, OneUiRecoilPreset.BUTTON)
            .oneUiGlass(
                hazeState = hazeState,
                shape = CircleShape,
                blurRadius = blurRadius,
                blurTier = OneUiBlurTier.MD,
                shadowElevation = shadowElevation,
                isCompactPod = isCompactPod,
                tintColorOverride = tintColorOverride,
                fallbackColorOverride = fallbackColorOverride
            )
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            content()
        }
    }
}

/**
 * Applies native API 31+ window blur-behind to Dialog / ModalBottomSheet windows in One UI 9 mode,
 * respecting system cross-window blur availability and Reduce transparency.
 */
@Composable
fun OneUiDialogWindowBlur(
    enabled: Boolean = true,
    blurRadiusPx: Int = 44
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val blurAllowed = rememberOneUiWindowBlurEnabled()
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window

    DisposableEffect(window, enabled, blurAllowed, blurRadiusPx) {
        if (window != null && enabled && blurAllowed) {
            runCatching {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = blurRadiusPx
                }
            }
        }
        onDispose {
            if (window != null) {
                runCatching {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply {
                        blurBehindRadius = 0
                    }
                }
            }
        }
    }
}
