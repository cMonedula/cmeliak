package sk.cmeliak.app.system

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sk.cmeliak.app.R
import sk.cmeliak.app.gtfs.GtfsGraph
import sk.cmeliak.app.gtfs.GtfsRepository
import sk.cmeliak.app.gtfs.Stop
import sk.cmeliak.app.ui.FavoriteRoutesStore
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.CmeliakTheme

private enum class WidgetConfigKind { TICKET, ROUTE, BOARD }

class CmeliakWidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setResult(RESULT_CANCELED)

        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val mgr = AppWidgetManager.getInstance(this)
        val providerClass = mgr.getAppWidgetInfo(appWidgetId)?.provider?.className.orEmpty()
        val kind = when {
            providerClass.endsWith(CmeliakFavoriteRouteWidget::class.java.simpleName) -> WidgetConfigKind.ROUTE
            providerClass.endsWith(CmeliakDepartureBoardWidget::class.java.simpleName) -> WidgetConfigKind.BOARD
            else -> WidgetConfigKind.TICKET
        }

        val initialConfig = WidgetConfigStore.load(this, appWidgetId)
        val uiStyle = AppUiStyle.load(this)

        setContent {
            CmeliakTheme(uiStyle = uiStyle) {
                var graph by remember { mutableStateOf<GtfsGraph?>(null) }
                var favoriteRoutes by remember { mutableStateOf<List<Pair<Stop, Stop>>>(emptyList()) }
                var saving by remember { mutableStateOf(false) }

                LaunchedEffect(kind) {
                    if (kind != WidgetConfigKind.TICKET) {
                        val loaded = withContext(Dispatchers.IO) {
                            runCatching {
                                val (g, _) = GtfsRepository(applicationContext).ensureLoaded()
                                val favs = FavoriteRoutesStore(applicationContext).load(g)
                                g to favs
                            }.getOrNull()
                        }
                        if (loaded != null) {
                            graph = loaded.first
                            favoriteRoutes = loaded.second
                        }
                    }
                }

                WidgetConfigScreen(
                    kind = kind,
                    uiStyle = uiStyle,
                    initialConfig = initialConfig,
                    graph = graph,
                    favoriteRoutes = favoriteRoutes,
                    saving = saving,
                    onSave = { updated ->
                        if (saving) return@WidgetConfigScreen
                        saving = true
                        lifecycleScope.launch {
                            withContext(Dispatchers.IO) {
                                WidgetConfigStore.save(applicationContext, appWidgetId, updated)
                                when (kind) {
                                    WidgetConfigKind.TICKET ->
                                        CmeliakTicketWidget.updateSingleWidgetNow(applicationContext, mgr, appWidgetId)
                                    WidgetConfigKind.ROUTE ->
                                        CmeliakFavoriteRouteWidget.updateWidgetNow(applicationContext, mgr, appWidgetId)
                                    WidgetConfigKind.BOARD ->
                                        CmeliakDepartureBoardWidget.updateWidgetNow(applicationContext, mgr, appWidgetId)
                                }
                            }
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                            )
                            finish()
                        }
                    },
                    onCancel = { finish() }
                )
            }
        }
    }
}

@Composable
private fun WidgetConfigScreen(
    kind: WidgetConfigKind,
    uiStyle: AppUiStyle,
    initialConfig: WidgetInstanceConfig,
    graph: GtfsGraph?,
    favoriteRoutes: List<Pair<Stop, Stop>>,
    saving: Boolean,
    onSave: (WidgetInstanceConfig) -> Unit,
    onCancel: () -> Unit
) {
    var opacityPercent by remember { mutableIntStateOf(initialConfig.opacityPercent) }
    var bgTheme by remember { mutableStateOf(initialConfig.backgroundTheme) }
    var hideCarrierButton by remember { mutableStateOf(initialConfig.hideCarrierButton) }
    var largeCodeButton by remember { mutableStateOf(initialConfig.largeCodeButton) }
    var iconOnlyBottomButtons by remember { mutableStateOf(initialConfig.iconOnlyBottomButtons) }

    var useCustomRoute by remember {
        mutableStateOf(initialConfig.customOriginStopName.isNotBlank() && initialConfig.customDestStopName.isNotBlank())
    }
    var originQuery by remember { mutableStateOf(initialConfig.customOriginStopName) }
    var destQuery by remember { mutableStateOf(initialConfig.customDestStopName) }
    var originLocked by remember { mutableStateOf(initialConfig.customOriginStopName.isNotBlank()) }
    var destLocked by remember { mutableStateOf(initialConfig.customDestStopName.isNotBlank()) }

    var useCustomStation by remember { mutableStateOf(initialConfig.customStationName.isNotBlank()) }
    var stationQuery by remember { mutableStateOf(initialConfig.customStationName) }
    var stationLocked by remember { mutableStateOf(initialConfig.customStationName.isNotBlank()) }

    val isSystemDark = isSystemInDarkTheme()
    val previewConfig = WidgetInstanceConfig(
        opacityPercent = opacityPercent,
        backgroundTheme = bgTheme,
        customOriginStopName = if (useCustomRoute) originQuery.trim() else "",
        customDestStopName = if (useCustomRoute) destQuery.trim() else "",
        customStationName = if (useCustomStation) stationQuery.trim() else "",
        hideCarrierButton = hideCarrierButton,
        largeCodeButton = largeCodeButton,
        iconOnlyBottomButtons = iconOnlyBottomButtons
    )
    val previewColors = WidgetAppearanceResolver.resolveColors(previewConfig, uiStyle = uiStyle)
    val previewBg = Color(if (isSystemDark) previewColors.darkBgArgb else previewColors.lightBgArgb)
    val previewPrimary = Color(if (isSystemDark) previewColors.darkTextPrimary else previewColors.lightTextPrimary)
    val previewSecondary = Color(if (isSystemDark) previewColors.darkTextSecondary else previewColors.lightTextSecondary)
    val previewAccent = Color(if (isSystemDark) previewColors.darkAccent else previewColors.lightAccent)
    val previewAccentMuted = Color(if (isSystemDark) previewColors.darkAccentMuted else previewColors.lightAccentMuted)
    val previewDivider = Color(if (isSystemDark) previewColors.darkDivider else previewColors.lightDivider)
    val previewPillBg = when (WidgetAppearanceResolver.resolvePillStyle(previewConfig)) {
        WidgetPillStyle.LIGHT -> Color(0xB8EEF3FA)
        WidgetPillStyle.DARK -> Color(0x26FCFCFF)
        WidgetPillStyle.TRANSLUCENT_DARK -> Color(0x380D121C)
        WidgetPillStyle.AUTO_SYSTEM -> if (isSystemDark) Color(0x26FCFCFF) else Color(0xB8EEF3FA)
    }

    val widgetLabel = when (kind) {
        WidgetConfigKind.TICKET -> stringResource(R.string.widget_ticket_label)
        WidgetConfigKind.ROUTE -> stringResource(R.string.widget_route_label)
        WidgetConfigKind.BOARD -> stringResource(R.string.widget_board_label)
    }

    val canSave = when (kind) {
        WidgetConfigKind.TICKET -> true
        WidgetConfigKind.ROUTE -> !useCustomRoute || (originQuery.trim().isNotEmpty() && destQuery.trim().isNotEmpty())
        WidgetConfigKind.BOARD -> !useCustomStation || stationQuery.trim().isNotEmpty()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.widget_config_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = widgetLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onCancel) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.common_cancel)
                    )
                }
            }
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        enabled = canSave && !saving,
                        onClick = { onSave(previewConfig) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.common_save))
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Live appearance preview over a simulated railway wallpaper gradient
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(Color(0xFF1E3A5F), Color(0xFF3E6C9A), Color(0xFFD69E2E))
                        )
                    )
                    .padding(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(previewBg)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    when (kind) {
                        WidgetConfigKind.TICKET -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "13:24",
                                            color = previewPrimary,
                                            fontSize = 22.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = Color(0xFFFF671F)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.widget_preview_countdown),
                                                color = Color.White,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                        if (!largeCodeButton) {
                                            Spacer(Modifier.weight(1f))
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .background(previewPillBg),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Default.QrCode2,
                                                    contentDescription = null,
                                                    tint = previewAccent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = "Zvolen → Žilina",
                                        color = previewPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = stringResource(R.string.widget_preview_ticket_meta),
                                        color = previewAccentMuted,
                                        fontSize = 12.sp
                                    )
                                }
                                if (largeCodeButton) {
                                    Spacer(Modifier.width(10.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(CircleShape)
                                            .background(previewPillBg),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.QrCode2,
                                            contentDescription = null,
                                            tint = previewAccent,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val actions = buildList {
                                    add(Icons.Default.Notifications to stringResource(R.string.widget_btn_nowbar))
                                    if (!hideCarrierButton) {
                                        add(Icons.AutoMirrored.Filled.OpenInNew to stringResource(R.string.carrier_zssk_short))
                                    }
                                    add(Icons.Default.Search to stringResource(R.string.widget_btn_search))
                                }
                                actions.forEach { (icon, label) ->
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(30.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(previewPillBg)
                                            .padding(horizontal = 8.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = null,
                                            tint = previewAccent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        if (!iconOnlyBottomButtons) {
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = label,
                                                color = previewAccent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        WidgetConfigKind.ROUTE -> {
                            val title = if (useCustomRoute && originQuery.isNotBlank() && destQuery.isNotBlank()) {
                                "${originQuery.trim()} → ${destQuery.trim()}"
                            } else {
                                favoriteRoutes.firstOrNull()?.let { "${it.first.name} → ${it.second.name}" }
                                    ?: "Bratislava hl.st. → Žilina"
                            }
                            Text(
                                text = title,
                                color = previewPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(previewDivider)
                            )
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text("15:42 → 17:25", color = previewPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(8.dp))
                                Text("Ex 525", color = previewSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text("1 h 43 min", color = previewAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        WidgetConfigKind.BOARD -> {
                            val stName = if (useCustomStation && stationQuery.isNotBlank()) {
                                stationQuery.trim()
                            } else {
                                favoriteRoutes.firstOrNull()?.first?.name ?: "Žilina"
                            }
                            Text(
                                text = stringResource(R.string.widget_board_title_station, stName),
                                color = previewPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(previewDivider)
                            )
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Text("Ex 624 → Bratislava hl.st.", color = previewPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Text("14:35", color = previewAccent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Background theme
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.widget_config_bg_theme),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        WidgetBackgroundTheme.SYSTEM to R.string.widget_config_theme_system,
                        WidgetBackgroundTheme.LIGHT to R.string.widget_config_theme_light,
                        WidgetBackgroundTheme.DARK to R.string.widget_config_theme_dark
                    ).forEach { (theme, labelRes) ->
                        FilterChip(
                            selected = bgTheme == theme,
                            onClick = { bgTheme = theme },
                            label = { Text(stringResource(labelRes), maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }

            // Opacity in 25% steps
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.widget_config_opacity),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(WidgetAppearanceResolver.OPACITY_STEPS) { step ->
                        FilterChip(
                            selected = opacityPercent == step,
                            onClick = { opacityPercent = step },
                            label = { Text("$step %", maxLines = 1, softWrap = false) }
                        )
                    }
                }
                Text(
                    text = stringResource(
                        if (uiStyle == AppUiStyle.ONE_UI) {
                            R.string.widget_config_opacity_hint
                        } else {
                            R.string.widget_config_opacity_hint_material
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Boarding Pass button & layout options
            if (kind == WidgetConfigKind.TICKET) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.widget_config_ticket_buttons_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.widget_config_hide_carrier),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = hideCarrierButton,
                            onCheckedChange = { hideCarrierButton = it }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.widget_config_large_code),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = largeCodeButton,
                            onCheckedChange = { largeCodeButton = it }
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.widget_config_icon_only_buttons),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = iconOnlyBottomButtons,
                            onCheckedChange = { iconOnlyBottomButtons = it }
                        )
                    }
                }
            }

            // Route picker for Favorite Route widget
            if (kind == WidgetConfigKind.ROUTE) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.widget_config_route_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.widget_config_route_auto),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = !useCustomRoute,
                            onCheckedChange = { auto -> useCustomRoute = !auto }
                        )
                    }
                    if (useCustomRoute) {
                        if (favoriteRoutes.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.widget_config_favorites_quick),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(favoriteRoutes) { (from, to) ->
                                    FilterChip(
                                        selected = originQuery.equals(from.name, ignoreCase = true) &&
                                            destQuery.equals(to.name, ignoreCase = true),
                                        onClick = {
                                            originQuery = from.name
                                            destQuery = to.name
                                            originLocked = true
                                            destLocked = true
                                        },
                                        label = { Text("${from.name} → ${to.name}", maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                        }
                        StopAutocompleteField(
                            label = stringResource(R.string.alarms_commuter_from_label),
                            query = originQuery,
                            locked = originLocked,
                            graph = graph,
                            onQueryChange = {
                                originQuery = it
                                originLocked = false
                            },
                            onSelect = { stop ->
                                originQuery = stop.name
                                originLocked = true
                            }
                        )
                        StopAutocompleteField(
                            label = stringResource(R.string.alarms_commuter_to_label),
                            query = destQuery,
                            locked = destLocked,
                            graph = graph,
                            onQueryChange = {
                                destQuery = it
                                destLocked = false
                            },
                            onSelect = { stop ->
                                destQuery = stop.name
                                destLocked = true
                            }
                        )
                    }
                }
            }

            // Station picker for Departure Board widget
            if (kind == WidgetConfigKind.BOARD) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.widget_config_station_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.widget_config_station_auto),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = !useCustomStation,
                            onCheckedChange = { auto -> useCustomStation = !auto }
                        )
                    }
                    if (useCustomStation) {
                        val quickStops = remember(favoriteRoutes) {
                            favoriteRoutes.flatMap { listOf(it.first, it.second) }.distinctBy { it.id }
                        }
                        if (quickStops.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.widget_config_favorites_quick),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(quickStops, key = { it.id }) { stop ->
                                    FilterChip(
                                        selected = stationQuery.equals(stop.name, ignoreCase = true),
                                        onClick = {
                                            stationQuery = stop.name
                                            stationLocked = true
                                        },
                                        label = { Text(stop.name, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                        }
                        StopAutocompleteField(
                            label = stringResource(R.string.widget_config_station_label),
                            query = stationQuery,
                            locked = stationLocked,
                            graph = graph,
                            onQueryChange = {
                                stationQuery = it
                                stationLocked = false
                            },
                            onSelect = { stop ->
                                stationQuery = stop.name
                                stationLocked = true
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StopAutocompleteField(
    label: String,
    query: String,
    locked: Boolean,
    graph: GtfsGraph?,
    onQueryChange: (String) -> Unit,
    onSelect: (Stop) -> Unit
) {
    val suggestions = remember(graph, query, locked) {
        if (graph == null || locked || query.trim().length < 2) {
            emptyList()
        } else {
            graph.searchStops(query, limit = 5)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text(label) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (suggestions.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    suggestions.forEach { stop ->
                        Text(
                            text = stop.name,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(stop) }
                                .padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }
}
