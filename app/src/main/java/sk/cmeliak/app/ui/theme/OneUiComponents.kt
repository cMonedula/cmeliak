package sk.cmeliak.app.ui.theme

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun OneUiFocusBlock(
    modifier: Modifier = Modifier,
    header: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, bottom = 6.dp)
            )
        }
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

@Composable
fun OneUiInsetDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier.padding(horizontal = 18.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    )
}

/**
 * Authentic Samsung One UI 9 compact capsule switch:
 * smooth pill track without thick Material 3 border and crisp solid circular thumb in both states.
 */
@Composable
fun OneUiSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val isDark = scheme.background.luminance() < 0.5f
    val offTrackColor = if (isDark) Color(0xFF5A5A5E) else Color(0xFFB8B8BE)
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled && checked -> scheme.primary.copy(alpha = 0.45f)
            !enabled -> offTrackColor.copy(alpha = 0.45f)
            checked -> scheme.primary
            else -> offTrackColor
        },
        animationSpec = tween(200, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_switch_track"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 20.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 500f),
        label = "oneui_switch_thumb_offset"
    )
    val thumbColor = if (enabled) Color(0xFFFCFCFF) else Color(0xFFFCFCFF).copy(alpha = 0.72f)

    val clickMod = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onValueChange = { next ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(next)
            }
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(clickMod)
            .size(width = 44.dp, height = 24.dp)
            .clip(CircleShape)
            .background(trackColor)
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(20.dp)
                .shadow(elevation = 2.dp, shape = CircleShape, clip = false)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

/**
 * Native Samsung Settings-style grouped 26.dp Focus Block where child rows span edge-to-edge
 * and are separated internally by [OneUiInsetDivider].
 */
@Composable
fun OneUiSettingsGroup(
    modifier: Modifier = Modifier,
    header: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (!header.isNullOrBlank()) {
            Text(
                text = header,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 18.dp, bottom = 6.dp)
            )
        }
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content
            )
        }
    }
}

@Composable
fun OneUiSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                onValueChange = { next ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(next)
                }
            )
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                }
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        OneUiSwitch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled
        )
    }
}

@Composable
fun OneUiSettingsRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    leadingTint: Color = MaterialTheme.colorScheme.primary,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = if (enabled) leadingTint else leadingTint.copy(alpha = 0.45f),
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) titleColor else titleColor.copy(alpha = 0.45f)
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (trailingContent != null) {
            Spacer(Modifier.width(12.dp))
            trailingContent()
        }
    }
}

@Composable
fun OneUiPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    primary: Boolean = false,
    destructive: Boolean = false,
    outlined: Boolean = false,
    compact: Boolean = false,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val scheme = MaterialTheme.colorScheme
    val containerColor = when {
        !enabled -> scheme.surfaceContainerHighest.copy(alpha = 0.5f)
        destructive -> scheme.error.copy(alpha = 0.14f)
        primary -> scheme.primary
        outlined -> scheme.surfaceContainerHigh
        else -> scheme.surfaceContainerHighest
    }
    val contentColor = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.38f)
        destructive -> scheme.error
        primary -> scheme.onPrimary
        else -> scheme.onSurface
    }
    val borderMod = if (outlined && !primary && !destructive) {
        Modifier.border(
            width = 1.dp,
            color = scheme.outlineVariant.copy(alpha = if (enabled) 0.6f else 0.3f),
            shape = CircleShape
        )
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .heightIn(min = if (compact) 36.dp else 42.dp)
            .oneUiRecoilScale(interactionSource, OneUiRecoilPreset.BUTTON, enabled = enabled)
            .clip(CircleShape)
            .background(containerColor)
            .then(borderMod)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(
                horizontal = if (compact) 13.dp else 18.dp,
                vertical = if (compact) 7.dp else 10.dp
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(if (compact) 16.dp else 18.dp)
            )
            Spacer(Modifier.width(if (compact) 6.dp else 8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * One UI 9 capsule filter/action chip replacing Material FilterChip and AssistChip.
 */
@Composable
fun OneUiChipPill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val scheme = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> scheme.surfaceContainerHigh.copy(alpha = 0.45f)
            selected -> scheme.primary.copy(alpha = 0.18f)
            else -> scheme.surfaceContainerHigh
        },
        animationSpec = tween(180, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_chip_bg"
    )
    val fg by animateColorAsState(
        targetValue = when {
            !enabled -> scheme.onSurface.copy(alpha = 0.38f)
            selected -> scheme.primary
            else -> scheme.onSurface.copy(alpha = 0.86f)
        },
        animationSpec = tween(180, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_chip_fg"
    )
    val borderColor = if (selected && enabled) {
        scheme.primary.copy(alpha = 0.45f)
    } else {
        scheme.outlineVariant.copy(alpha = 0.35f)
    }
    val borderWidth = if (selected && enabled) 1.dp else 0.75.dp

    Row(
        modifier = modifier
            .heightIn(min = 34.dp)
            .oneUiRecoilScale(interactionSource, OneUiRecoilPreset.BUTTON, enabled = enabled)
            .clip(CircleShape)
            .background(bg)
            .border(width = borderWidth, color = borderColor, shape = CircleShape)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

/**
 * Samsung One UI 9 circular checkbox (CircleShape) replacing square Material Checkbox.
 */
@Composable
fun OneUiCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    val scheme = MaterialTheme.colorScheme
    val fill by animateColorAsState(
        targetValue = when {
            checked && enabled -> scheme.primary
            checked -> scheme.primary.copy(alpha = 0.45f)
            else -> Color.Transparent
        },
        animationSpec = tween(180),
        label = "oneui_checkbox_fill"
    )
    val borderColor = when {
        checked -> fill
        enabled -> scheme.outlineVariant
        else -> scheme.outlineVariant.copy(alpha = 0.45f)
    }
    val clickMod = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onValueChange = { next ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(next)
            }
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .then(clickMod)
            .size(22.dp)
            .clip(CircleShape)
            .background(fill)
            .border(width = 1.75.dp, color = borderColor, shape = CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = scheme.onPrimary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
fun OneUiMasterSwitchBar(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(220, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_switchbar_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(220, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_switchbar_fg"
    )

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = bg,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .oneUiRecoilScale(interactionSource, OneUiRecoilPreset.CARD)
            .clip(RoundedCornerShape(26.dp))
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            OneUiSwitch(
                checked = checked,
                onCheckedChange = null
            )
        }
    }
}

/**
 * One UI 9 ergonomic thick pill slider (24.dp track height, 36.dp touch target)
 * with inline primary fill, rounded thumb indicator, discrete step snapping, and haptics.
 */
@Composable
fun OneUiThickPillSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentRange by rememberUpdatedState(valueRange)
    val currentSteps by rememberUpdatedState(steps)
    val currentValue by rememberUpdatedState(value)

    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val normalizedFraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    var trackWidthPx by remember { mutableIntStateOf(0) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var isInteracting by remember { mutableStateOf(false) }

    val trackHeight by animateDpAsState(
        targetValue = if (isInteracting) 26.dp else 22.dp,
        animationSpec = tween(180, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_slider_expand"
    )
    val trackHeightPx = with(density) { trackHeight.toPx() }

    fun emitFromX(xPx: Float) {
        if (trackWidthPx <= 0) return
        val usableWidth = (trackWidthPx - trackHeightPx).coerceAtLeast(1f)
        val fraction = ((xPx - trackHeightPx * 0.5f) / usableWidth).coerceIn(0f, 1f)
        val snapped = OneUiGlassTokens.snapOneUiSliderValue(
            fraction = fraction,
            rangeStart = currentRange.start,
            rangeEnd = currentRange.endInclusive,
            steps = currentSteps
        )
        if (abs(snapped - currentValue) > 0.0001f) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        currentOnValueChange(snapped)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { trackWidthPx = it.width }
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, steps)
                setProgress { target ->
                    val targetFraction = ((target - currentRange.start) /
                        ((currentRange.endInclusive - currentRange.start).takeIf { it > 0f } ?: 1f))
                        .coerceIn(0f, 1f)
                    val snapped = OneUiGlassTokens.snapOneUiSliderValue(
                        fraction = targetFraction,
                        rangeStart = currentRange.start,
                        rangeEnd = currentRange.endInclusive,
                        steps = currentSteps
                    )
                    currentOnValueChange(snapped)
                    true
                }
            }
            .pointerInput(currentRange, currentSteps) {
                detectTapGestures(
                    onPress = {
                        isInteracting = true
                        tryAwaitRelease()
                        isInteracting = false
                    },
                    onTap = { offset ->
                        emitFromX(offset.x)
                    }
                )
            }
            .pointerInput(currentRange, currentSteps) {
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        isInteracting = true
                        dragX = startOffset.x
                        emitFromX(dragX)
                    },
                    onDragEnd = { isInteracting = false },
                    onDragCancel = { isInteracting = false },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragX = (dragX + dragAmount).coerceIn(0f, trackWidthPx.toFloat())
                        emitFromX(dragX)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        val scheme = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .clip(CircleShape)
                .background(scheme.surfaceContainerHighest)
                .border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.4f), CircleShape),
            contentAlignment = Alignment.CenterStart
        ) {
            val fillWidthDp = with(density) {
                val usableWidth = (trackWidthPx.toFloat() - trackHeightPx).coerceAtLeast(0f)
                (trackHeightPx + usableWidth * normalizedFraction).toDp()
            }
            Box(
                modifier = Modifier
                    .width(fillWidthDp)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(scheme.primary),
                contentAlignment = Alignment.CenterEnd
            ) {
                Box(
                    modifier = Modifier
                        .padding(end = 5.dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(scheme.onPrimary.copy(alpha = 0.92f))
                )
            }
        }
    }
}

/**
 * One UI 9 subtle dotted section separator matching Samsung Health dotted_divider (1.dp dash, 3.dp gap).
 */
@Composable
fun OneUiDottedDivider(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.outlineVariant
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .height(1.dp)
    ) {
        val y = size.height * 0.5f
        drawLine(
            color = color,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 3.dp.toPx()), 0f)
        )
    }
}

/**
 * Floating translucent frosted-glass ModalBottomSheet with inset margins and 26.dp SESL corners
 * when One UI 9 style is active; delegates to standard ModalBottomSheet in Material / AMOLED themes.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OneUiFloatingModalSheet(
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val rootHazeState = LocalOneUiRootHazeState.current
    if (!isOneUi) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            sheetState = sheetState,
            contentColor = MaterialTheme.colorScheme.onSurface,
            content = content
        )
        return
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val glassTint = OneUiColorTokens.floatingChrome(isDark)
    val sheetFillAlpha = if (isDark) {
        OneUiGlassTokens.SHEET_BLUR_DARK_ALPHA
    } else {
        OneUiGlassTokens.SHEET_BLUR_LIGHT_ALPHA
    }
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { 96.dp.toPx() }
    var visible by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val animatedOffsetPx by animateFloatAsState(
        targetValue = dragOffsetPx,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
        label = "oneui_sheet_drag"
    )
    LaunchedEffect(Unit) { visible = true }

    BackHandler(onBack = onDismissRequest)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (isDark) 0.24f else 0.16f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismissRequest
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)) + slideInVertically(
                animationSpec = tween(240, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
                initialOffsetY = { it / 3 }
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .offset { IntOffset(0, animatedOffsetPx.roundToInt().coerceAtLeast(0)) }
                    .oneUiGlass(
                        hazeState = rootHazeState,
                        shape = RoundedCornerShape(26.dp),
                        blurTier = OneUiBlurTier.LG,
                        shadowElevation = OneUiGlassTokens.ELEVATION_XL_DP.dp,
                        isCompactPod = false,
                        fillAlphaOverride = sheetFillAlpha,
                        tintColorOverride = glassTint
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pointerInput(Unit) {
                                    detectVerticalDragGestures(
                                        onDragEnd = {
                                            if (dragOffsetPx >= dismissThresholdPx) {
                                                onDismissRequest()
                                            } else {
                                                dragOffsetPx = 0f
                                            }
                                        },
                                        onDragCancel = { dragOffsetPx = 0f },
                                        onVerticalDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetPx = (dragOffsetPx + dragAmount).coerceAtLeast(0f)
                                        }
                                    )
                                }
                                .padding(top = 10.dp, bottom = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(36.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f))
                            )
                        }
                        content()
                    }
                }
            }
        }
    }
}

/**
 * Samsung Health–inspired continuous outlined transparent pill container where only active items
 * get a translucent filled indicator.
 */
@Composable
fun OneUiOutlinedPillBar(
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val borderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.16f else 0.14f)
    val scrollModifier = if (scrollable) Modifier.horizontalScroll(rememberScrollState()) else Modifier

    Row(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .border(width = 1.dp, color = borderColor, shape = CircleShape)
            .then(scrollModifier)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        content = content
    )
}

@Composable
fun OneUiOutlinedPillItem(
    selected: Boolean,
    onClick: () -> Unit,
    label: String,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        } else {
            Color.Transparent
        },
        animationSpec = tween(200, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_outlined_pill_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
        },
        animationSpec = tween(200, easing = OneUiMotionTokens.EASING_ELASTIC_POPUP),
        label = "oneui_outlined_pill_fg"
    )

    Row(
        modifier = modifier
            .heightIn(min = 34.dp)
            .oneUiRecoilScale(interactionSource, OneUiRecoilPreset.BUTTON)
            .clip(CircleShape)
            .background(bg)
            .semantics { this.selected = selected }
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Tab
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Samsung Device Care-style rounded metric bar with high-contrast label/value row above a
 * full-width gradient progress track so text never overlaps a partial gradient fill.
 */
@Composable
fun OneUiThickPillMetricBar(
    icon: ImageVector,
    label: String,
    valueText: String,
    fraction: Float,
    accentStart: Color,
    accentEnd: Color,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val cardBg = MaterialTheme.colorScheme.surfaceContainer
    val trackBg = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.14f else 0.10f)
    val clamped = if (fraction <= 0f) 0f else fraction.coerceIn(0.06f, 1.0f)

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(accentStart),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(9.dp)
                    .clip(CircleShape)
                    .background(trackBg)
            ) {
                if (clamped > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clamped)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(accentStart, accentEnd)))
                    )
                }
            }
        }
    }
}
