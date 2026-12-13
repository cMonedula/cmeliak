package sk.cmeliak.app.webview

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import sk.cmeliak.app.R
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import sk.cmeliak.app.gtfs.formatGtfsTime
import sk.cmeliak.app.tickets.RailCardExpiryEvaluator
import sk.cmeliak.app.tickets.RailCardExpiryInfo
import sk.cmeliak.app.tickets.RailCardExpiryState
import sk.cmeliak.app.tickets.StoredRailCard
import sk.cmeliak.app.security.BoundedIo
import sk.cmeliak.app.security.SecurityValidators
import sk.cmeliak.app.ui.theme.AppUiStyle
import sk.cmeliak.app.ui.theme.LocalAppUiStyle
import sk.cmeliak.app.ui.theme.OneUiBlurTier
import sk.cmeliak.app.ui.theme.OneUiColorTokens
import sk.cmeliak.app.ui.theme.OneUiGlassTokens
import sk.cmeliak.app.ui.theme.OneUiRecoilPreset
import sk.cmeliak.app.ui.theme.oneUiGlass
import sk.cmeliak.app.ui.theme.oneUiRecoilScale

private const val ZSSK_SHOP_HOME = "https://predaj.zssk.sk"
private const val MAX_TICKET_DOWNLOAD_BYTES = 15 * 1024 * 1024
private const val MAX_BASE64_DATA_URL_CHARS = 21_000_000

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ZsskWebShopScreen(
    accountStatus: ZsskAccountStatus,
    onLoadCredentials: suspend () -> ZsskCredentials,
    prefillPayload: ZsskShopPrefillPayload?,
    ticketPreferences: ZsskTicketPreferences,
    railCards: List<StoredRailCard> = emptyList(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onOpenAccountSettings: () -> Unit,
    onTicketBytesDownloaded: suspend (ByteArray) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val isDarkTheme = isSystemInDarkTheme()
    val prefillJourney = prefillPayload?.journey
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var pageTitle by remember { mutableStateOf("predaj.zssk.sk") }
    var currentPageUrl by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var isSavingTicket by remember { mutableStateOf(false) }
    var isLoginOverlayVisible by remember { mutableStateOf(false) }
    var showPrefillBanner by remember(prefillPayload) { mutableStateOf(prefillPayload != null) }
    val expiringCards = remember(railCards) { RailCardExpiryEvaluator.findExpiringOrExpiredCards(railCards) }
    var showExpiryBanner by remember(expiringCards) { mutableStateOf(expiringCards.isNotEmpty()) }
    var webErrorMessage by remember { mutableStateOf<String?>(null) }
    var showBlankPageHelp by remember { mutableStateOf(false) }
    var webReloadKey by remember { mutableIntStateOf(0) }
    val currentAccountStatus by rememberUpdatedState(accountStatus)
    val currentLoadCredentials by rememberUpdatedState(onLoadCredentials)
    val currentPrefill by rememberUpdatedState(prefillPayload)
    val currentTicketPrefs by rememberUpdatedState(ticketPreferences)
    val bottomOverlayDp = contentPadding.calculateBottomPadding().value.toInt().coerceAtLeast(0)
    val currentBottomOverlayDp by rememberUpdatedState(bottomOverlayDp)
    // Strictly session-scoped flags so login runs at most once per session and never interrupts ticket entry
    var sessionAutoLoginTriggered by remember { mutableStateOf(false) }
    var sessionLoginSubmitted by remember { mutableStateOf(false) }

    val currentPage = ZsskShopPrefillEngine.classifyZsskPage(currentPageUrl)
    val canManualPrefill = prefillPayload != null ||
        currentPage == ZsskShopPage.PASSENGER ||
        currentPage == ZsskShopPage.OFFER

    fun dispatchPrefill(wv: WebView, force: Boolean) {
        val page = ZsskShopPrefillEngine.classifyZsskPage(wv.url)
        val script = when (page) {
            ZsskShopPage.SEARCH -> currentPrefill?.let {
                ZsskShopPrefillEngine.buildSearchPrefillScript(it, force = force)
            }
            ZsskShopPage.PASSENGER -> if (force || currentTicketPrefs.autoPrefillPassengerAndOffer) {
                ZsskShopPrefillEngine.buildPassengerPrefillScript(currentTicketPrefs, force = force)
            } else null
            ZsskShopPage.OFFER -> if (force || currentTicketPrefs.autoPrefillPassengerAndOffer) {
                ZsskShopPrefillEngine.buildOfferPrefillScript(currentTicketPrefs, force = force)
            } else null
            else -> null
        }
        if (!script.isNullOrBlank()) {
            wv.evaluateJavascript(script, null)
        }
    }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    LaunchedEffect(isSavingTicket) {
        if (isSavingTicket) {
            delay(25_000L)
            isSavingTicket = false
        }
    }

    LaunchedEffect(isLoginOverlayVisible) {
        if (isLoginOverlayVisible) {
            delay(12_000L)
            isLoginOverlayVisible = false
        }
    }

    LaunchedEffect(prefillPayload) {
        val wv = webViewRef
        if (wv != null && prefillPayload != null &&
            ZsskShopPrefillEngine.classifyZsskPage(wv.url) == ZsskShopPage.SEARCH
        ) {
            wv.evaluateJavascript(
                ZsskShopPrefillEngine.buildSearchPrefillScript(prefillPayload, force = true),
                null
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
        val webSurfaceColor = if (isDarkSurface) Color(0xFF121212) else Color(0xFFFFFFFF)

        if (isOneUi) {
            val pillTint = OneUiColorTokens.floatingChrome(isDarkSurface)
            val dividerColor = MaterialTheme.colorScheme.onSurface.copy(
                alpha = OneUiGlassTokens.DIVIDER_BUTTON_ALPHA
            )
            val headerBlendMid = if (isDarkSurface) Color(0xFF0A0A0C) else Color(0xFFF8F8FA)
            val headerGradient = Brush.verticalGradient(
                listOf(
                    MaterialTheme.colorScheme.background,
                    headerBlendMid,
                    webSurfaceColor
                )
            )
            val backInteraction = remember { MutableInteractionSource() }
            val prefillInteraction = remember { MutableInteractionSource() }
            val accountInteraction = remember { MutableInteractionSource() }
            val homeInteraction = remember { MutableInteractionSource() }
            val refreshInteraction = remember { MutableInteractionSource() }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerGradient)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            top = contentPadding.calculateTopPadding() + 4.dp,
                            start = 14.dp,
                            end = 14.dp,
                            bottom = 10.dp
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .oneUiRecoilScale(backInteraction, OneUiRecoilPreset.ICON_BUTTON, enabled = canGoBack)
                            .oneUiGlass(
                                hazeState = null,
                                shape = CircleShape,
                                blurTier = OneUiBlurTier.MD,
                                shadowElevation = 4.dp,
                                tintColorOverride = pillTint
                            )
                            .clickable(
                                interactionSource = backInteraction,
                                indication = LocalIndication.current,
                                enabled = canGoBack,
                                role = Role.Button
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                webViewRef?.goBack()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.shop_cd_back),
                            tint = if (canGoBack) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .oneUiGlass(
                                hazeState = null,
                                shape = CircleShape,
                                blurTier = OneUiBlurTier.MD,
                                shadowElevation = 4.dp,
                                tintColorOverride = pillTint
                            )
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = when {
                                isSavingTicket -> stringResource(R.string.shop_status_parsing)
                                isLoginOverlayVisible -> stringResource(R.string.shop_status_logging_in)
                                else -> pageTitle
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .oneUiGlass(
                                hazeState = null,
                                shape = CircleShape,
                                blurTier = OneUiBlurTier.MD,
                                shadowElevation = 4.dp,
                                tintColorOverride = pillTint
                            )
                            .padding(horizontal = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (canManualPrefill) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .oneUiRecoilScale(prefillInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = prefillInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        webViewRef?.let { wv -> dispatchPrefill(wv, force = true) }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.EditLocationAlt,
                                    contentDescription = stringResource(R.string.shop_cd_prefill),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(16.dp)
                                    .background(dividerColor)
                            )
                        }
                        if (accountStatus.isConfigured) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .oneUiRecoilScale(accountInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = accountInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        webViewRef?.let { wv ->
                                            val page = ZsskShopPrefillEngine.classifyZsskPage(wv.url)
                                            if (page == ZsskShopPage.UNTRUSTED) {
                                                wv.loadUrl(ZSSK_SHOP_HOME)
                                            } else {
                                                scope.launch {
                                                    val creds = currentLoadCredentials()
                                                    val livePage = ZsskShopPrefillEngine.classifyZsskPage(wv.url)
                                                    if (creds.isConfigured && livePage != ZsskShopPage.UNTRUSTED) {
                                                        isLoginOverlayVisible = true
                                                        wv.evaluateJavascript(
                                                            ZsskShopPrefillEngine.buildCalmLoginScript(
                                                                creds = creds,
                                                                page = livePage,
                                                                isAutoAttempt = false,
                                                                submitForm = true
                                                            ),
                                                            null
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Login,
                                    contentDescription = stringResource(R.string.shop_cd_login),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .oneUiRecoilScale(accountInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = accountInteraction,
                                        indication = LocalIndication.current,
                                        role = Role.Button
                                    ) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenAccountSettings()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Key,
                                    contentDescription = stringResource(R.string.shop_cd_account_setup),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(16.dp)
                                .background(dividerColor)
                        )
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .oneUiRecoilScale(homeInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = homeInteraction,
                                    indication = LocalIndication.current,
                                    role = Role.Button
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    webViewRef?.loadUrl(ZSSK_SHOP_HOME)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Home,
                                contentDescription = stringResource(R.string.shop_cd_home),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(16.dp)
                                .background(dividerColor)
                        )
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .oneUiRecoilScale(refreshInteraction, OneUiRecoilPreset.ICON_BUTTON)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = refreshInteraction,
                                    indication = LocalIndication.current,
                                    role = Role.Button
                                ) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    webViewRef?.reload()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.shop_cd_refresh),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                if (prefillJourney != null && showPrefillBanner) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${prefillJourney.origin.name} → ${prefillJourney.destination.name} (${formatGtfsTime(prefillJourney.depSec)})",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { webViewRef?.let { dispatchPrefill(it, force = true) } },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Text(stringResource(R.string.shop_btn_fill))
                            }
                            IconButton(
                                onClick = { showPrefillBanner = false },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.shop_cd_hide), modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                if (showExpiryBanner && expiringCards.isNotEmpty()) {
                    val (leadCard, leadExpiry) = expiringCards.first()
                    ZsskShopExpiryBanner(
                        leadCard = leadCard,
                        leadExpiry = leadExpiry,
                        extraCount = expiringCards.size - 1,
                        shape = RoundedCornerShape(20.dp),
                        onDismiss = { showExpiryBanner = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, bottom = 8.dp)
                    )
                }
            }
        } else {
            Surface(tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = contentPadding.calculateTopPadding())
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { webViewRef?.goBack() },
                        enabled = canGoBack
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.shop_cd_back))
                    }
                    Text(
                        text = if (isSavingTicket) stringResource(R.string.shop_status_parsing) else pageTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp)
                    )
                    if (canManualPrefill) {
                        IconButton(
                            onClick = {
                                webViewRef?.let { wv -> dispatchPrefill(wv, force = true) }
                            }
                        ) {
                            Icon(
                                Icons.Default.EditLocationAlt,
                                contentDescription = stringResource(R.string.shop_cd_prefill),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (accountStatus.isConfigured) {
                        FilledTonalIconButton(
                            onClick = {
                                webViewRef?.let { wv ->
                                    val page = ZsskShopPrefillEngine.classifyZsskPage(wv.url)
                                    if (page == ZsskShopPage.UNTRUSTED) {
                                        wv.loadUrl(ZSSK_SHOP_HOME)
                                    } else {
                                        scope.launch {
                                            val creds = currentLoadCredentials()
                                            val livePage = ZsskShopPrefillEngine.classifyZsskPage(wv.url)
                                            if (creds.isConfigured && livePage != ZsskShopPage.UNTRUSTED) {
                                                isLoginOverlayVisible = true
                                                wv.evaluateJavascript(
                                                    ZsskShopPrefillEngine.buildCalmLoginScript(
                                                        creds = creds,
                                                        page = livePage,
                                                        isAutoAttempt = false,
                                                        submitForm = true
                                                    ),
                                                    null
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = stringResource(R.string.shop_cd_login))
                        }
                    } else {
                        IconButton(onClick = onOpenAccountSettings) {
                            Icon(Icons.Default.Key, contentDescription = stringResource(R.string.shop_cd_account_setup))
                        }
                    }
                    IconButton(onClick = {
                        webViewRef?.loadUrl(ZSSK_SHOP_HOME)
                    }) {
                        Icon(Icons.Default.Home, contentDescription = stringResource(R.string.shop_cd_home))
                    }
                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.shop_cd_refresh))
                    }
                }
            }
        }

        if (!isOneUi && prefillJourney != null && showPrefillBanner) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${prefillJourney.origin.name} → ${prefillJourney.destination.name} (${formatGtfsTime(prefillJourney.depSec)})",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { webViewRef?.let { dispatchPrefill(it, force = true) } },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text(stringResource(R.string.shop_btn_fill))
                    }
                    IconButton(
                        onClick = { showPrefillBanner = false },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.shop_cd_hide), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (!isOneUi && showExpiryBanner && expiringCards.isNotEmpty()) {
            val (leadCard, leadExpiry) = expiringCards.first()
            ZsskShopExpiryBanner(
                leadCard = leadCard,
                leadExpiry = leadExpiry,
                extraCount = expiringCards.size - 1,
                shape = RoundedCornerShape(0.dp),
                onDismiss = { showExpiryBanner = false },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (!isOneUi && (progress in 0.01f..0.99f || isSavingTicket)) {
            LinearProgressIndicator(
                progress = { if (isSavingTicket) 0.5f else progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .then(if (isOneUi) Modifier.background(webSurfaceColor) else Modifier)
        ) {
            key(webReloadKey) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            if (isOneUi) {
                                setBackgroundColor(webSurfaceColor.toArgb())
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                @Suppress("DEPRECATION")
                                databaseEnabled = true
                                allowFileAccess = false
                                allowContentAccess = false
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                setGeolocationEnabled(false)
                                @Suppress("DEPRECATION")
                                saveFormData = false
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                builtInZoomControls = true
                                displayZoomControls = false
                                javaScriptCanOpenWindowsAutomatically = true
                                setSupportMultipleWindows(false)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    isAlgorithmicDarkeningAllowed = isDarkTheme
                                }
                            }

                            // Bridge to capture blob:/data:/POST ticket downloads triggered via trusted ZSSK JS
                            val bridgeWebView = this
                            addJavascriptInterface(
                                object {
                                    @JavascriptInterface
                                    fun onDownloadStarted() {
                                        scope.launch(Dispatchers.Main) {
                                            if (!SecurityValidators.isTrustedZsskUrl(bridgeWebView.url)) return@launch
                                            isSavingTicket = true
                                            webErrorMessage = null
                                        }
                                    }

                                    @JavascriptInterface
                                    fun onDownloadCancelled() {
                                        scope.launch(Dispatchers.Main) {
                                            if (!SecurityValidators.isTrustedZsskUrl(bridgeWebView.url)) return@launch
                                            isSavingTicket = false
                                        }
                                    }

                                    @JavascriptInterface
                                    fun onDownloadError(reason: String) {
                                        val cleanReason = reason.trim().take(60)
                                        scope.launch(Dispatchers.Main) {
                                            if (!SecurityValidators.isTrustedZsskUrl(bridgeWebView.url)) return@launch
                                            isSavingTicket = false
                                            webErrorMessage = if (cleanReason.isNotBlank()) {
                                                context.getString(R.string.shop_err_download_reason, cleanReason)
                                            } else {
                                                context.getString(R.string.shop_err_download)
                                            }
                                        }
                                    }

                                    @JavascriptInterface
                                    fun onBase64Download(dataUrl: String) {
                                        if (dataUrl.length > MAX_BASE64_DATA_URL_CHARS) {
                                            scope.launch(Dispatchers.Main) { isSavingTicket = false }
                                            return
                                        }
                                        val base64 = dataUrl.substringAfter("base64,", "")
                                        if (base64.isBlank()) {
                                            scope.launch(Dispatchers.Main) { isSavingTicket = false }
                                            return
                                        }
                                        scope.launch(Dispatchers.Main) {
                                            if (!SecurityValidators.isTrustedZsskUrl(bridgeWebView.url)) {
                                                isSavingTicket = false
                                                return@launch
                                            }
                                            val bytes = withContext(Dispatchers.Default) {
                                                runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
                                            }
                                            if (bytes == null || bytes.size > MAX_TICKET_DOWNLOAD_BYTES) {
                                                isSavingTicket = false
                                                webErrorMessage = context.getString(R.string.shop_err_decode)
                                                return@launch
                                            }
                                            isSavingTicket = true
                                            try {
                                                onTicketBytesDownloaded(bytes)
                                            } finally {
                                                isSavingTicket = false
                                            }
                                        }
                                    }
                                },
                                "CmeliakDownloadBridge"
                            )

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    canGoBack = view?.canGoBack() == true
                                    webErrorMessage = null
                                    showBlankPageHelp = false
                                    if (!url.isNullOrBlank()) {
                                        currentPageUrl = url
                                        if (ZsskShopPrefillEngine.isLoginTransitionUrl(url)) {
                                            isLoginOverlayVisible = true
                                        }
                                    }
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    canGoBack = view?.canGoBack() == true
                                    if (!url.isNullOrBlank()) currentPageUrl = url
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    canGoBack = view?.canGoBack() == true
                                    pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: "predaj.zssk.sk"
                                    if (view == null) return
                                    runCatching { CookieManager.getInstance().flush() }

                                    val currentUrl = url.orEmpty()
                                    currentPageUrl = currentUrl
                                    val page = ZsskShopPrefillEngine.classifyZsskPage(currentUrl)
                                    val isTrustedZsskShop = SecurityValidators.isTrustedZsskShopUrl(currentUrl)
                                    val isSilentCallback = ZsskShopPrefillEngine.isSilentLoginCallbackUrl(currentUrl)
                                    val isLoginTransition = ZsskShopPrefillEngine.isLoginTransitionUrl(currentUrl)
                                    if (!isLoginTransition) {
                                        isLoginOverlayVisible = false
                                    } else if (isSilentCallback) {
                                        isLoginOverlayVisible = true
                                    }

                                    // Hook JSF POST ticket download buttons ("Uložiť lístok" / PDF / PNG) only on predaj.zssk.sk
                                    if (isTrustedZsskShop) {
                                        injectPostDownloadInterceptor(view)
                                        if (currentBottomOverlayDp > 0) {
                                            injectBottomOverlayPadding(view, currentBottomOverlayDp)
                                        }
                                    }

                                    if (page == ZsskShopPage.AUTH_LOGIN) {
                                        val checkUrl = currentUrl
                                        scope.launch(Dispatchers.Main) {
                                            delay(3500L)
                                            if (view.url == checkUrl && webErrorMessage == null) {
                                                view.evaluateJavascript(
                                                    "(function(){ var b=document.body; if(!b) return 'blank'; var txt=(b.innerText||'').trim(); var hasUi=!!document.querySelector('input,form,button'); return (txt.length===0 && !hasUi) ? 'blank' : 'ok'; })();"
                                                ) { result ->
                                                    if (result == "\"blank\"" && webErrorMessage == null) {
                                                        isLoginOverlayVisible = false
                                                        showBlankPageHelp = true
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    val status = currentAccountStatus
                                    val shouldAutoLogin = ZsskShopPrefillEngine.shouldAttemptAutoLoginOnPage(
                                        page = page,
                                        isConfigured = status.isConfigured,
                                        autoLoginEnabled = status.autoLogin,
                                        sessionLoginTriggered = sessionAutoLoginTriggered,
                                        sessionCredentialsSubmitted = sessionLoginSubmitted
                                    )
                                    if (page == ZsskShopPage.AUTH_LOGIN && !shouldAutoLogin) {
                                        val formCheckUrl = currentUrl
                                        val domCheckJs = "(function(){ var b=document.body; if(!b) return 'blank'; var txt=(b.innerText||'').trim(); var hasUi=!!document.querySelector('input,form,button'); return (txt.length===0 && !hasUi) ? 'blank' : 'ok'; })();"
                                        scope.launch(Dispatchers.Main) {
                                            delay(250L)
                                            if (view.url == formCheckUrl && webErrorMessage == null) {
                                                view.evaluateJavascript(domCheckJs) { result ->
                                                    if (result == "\"ok\"") {
                                                        isLoginOverlayVisible = false
                                                    } else if (view.url == formCheckUrl) {
                                                        scope.launch(Dispatchers.Main) {
                                                            delay(950L)
                                                            if (view.url == formCheckUrl && webErrorMessage == null) {
                                                                view.evaluateJavascript(domCheckJs) { retryRes ->
                                                                    if (retryRes == "\"ok\"") {
                                                                        isLoginOverlayVisible = false
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (shouldAutoLogin) {
                                        if (page == ZsskShopPage.SEARCH) {
                                            sessionAutoLoginTriggered = true
                                        } else if (page == ZsskShopPage.AUTH_LOGIN) {
                                            sessionLoginSubmitted = true
                                            isLoginOverlayVisible = true
                                        }
                                        scope.launch(Dispatchers.Main) {
                                            delay(if (page == ZsskShopPage.SEARCH) 1050L else 900L)
                                            if (!SecurityValidators.isTrustedZsskUrl(view.url)) {
                                                isLoginOverlayVisible = false
                                                return@launch
                                            }
                                            val livePage = ZsskShopPrefillEngine.classifyZsskPage(view.url)
                                            if (livePage != page) {
                                                if (!ZsskShopPrefillEngine.isLoginTransitionUrl(view.url)) {
                                                    isLoginOverlayVisible = false
                                                }
                                                return@launch
                                            }
                                            val creds = currentLoadCredentials()
                                            if (!creds.isConfigured) {
                                                isLoginOverlayVisible = false
                                                return@launch
                                            }
                                            view.evaluateJavascript(
                                                ZsskShopPrefillEngine.buildCalmLoginScript(
                                                    creds = creds,
                                                    page = livePage,
                                                    isAutoAttempt = true,
                                                    submitForm = (livePage == ZsskShopPage.AUTH_LOGIN)
                                                ),
                                                null
                                            )
                                            if (livePage == ZsskShopPage.SEARCH && currentPrefill != null) {
                                                delay(350L)
                                                if (SecurityValidators.isTrustedZsskShopUrl(view.url) &&
                                                    ZsskShopPrefillEngine.classifyZsskPage(view.url) == ZsskShopPage.SEARCH
                                                ) {
                                                    currentPrefill?.let { payload ->
                                                        view.evaluateJavascript(
                                                            ZsskShopPrefillEngine.buildSearchPrefillScript(payload, force = false),
                                                            null
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else if (isTrustedZsskShop) {
                                        val delayMs = when (page) {
                                            ZsskShopPage.SEARCH -> if (currentPrefill != null) 950L else 0L
                                            ZsskShopPage.PASSENGER, ZsskShopPage.OFFER ->
                                                if (currentTicketPrefs.autoPrefillPassengerAndOffer) 850L else 0L
                                            else -> 0L
                                        }
                                        if (delayMs > 0L) {
                                            scope.launch(Dispatchers.Main) {
                                                delay(delayMs)
                                                if (!SecurityValidators.isTrustedZsskShopUrl(view.url)) return@launch
                                                if (ZsskShopPrefillEngine.classifyZsskPage(view.url) != page) return@launch
                                                dispatchPrefill(view, force = false)
                                            }
                                        }
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val urlStr = request?.url?.toString()
                                    return when (
                                        val decision = ZsskShopPrefillEngine.decideWebViewNavigation(
                                            url = urlStr,
                                            isForMainFrame = request?.isForMainFrame == true
                                        )
                                    ) {
                                        WebNavDecision.AllowInWebView -> false
                                        is WebNavDecision.UpgradeToHttps -> {
                                            view?.loadUrl(decision.httpsUrl)
                                            true
                                        }
                                        WebNavDecision.Block -> true
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        isLoginOverlayVisible = false
                                        val code = error?.errorCode ?: -1
                                        val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                            ?: context.getString(R.string.shop_err_network)
                                        webErrorMessage = context.getString(R.string.shop_err_load, desc, code)
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    errorResponse: WebResourceResponse?
                                ) {
                                    val statusCode = errorResponse?.statusCode ?: 0
                                    if (request?.isForMainFrame == true && statusCode >= 400) {
                                        isLoginOverlayVisible = false
                                        val host = request.url?.host.orEmpty()
                                        webErrorMessage = context.getString(R.string.shop_err_http, statusCode, host)
                                    }
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    isLoginOverlayVisible = false
                                    webErrorMessage = context.getString(R.string.shop_err_tls, error?.primaryError ?: -1)
                                }

                                override fun onRenderProcessGone(
                                    view: WebView?,
                                    detail: RenderProcessGoneDetail?
                                ): Boolean {
                                    isLoginOverlayVisible = false
                                    webErrorMessage = context.getString(R.string.shop_err_renderer)
                                    webReloadKey++
                                    return true
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress / 100f
                                }
                            }

                            // Capture EVERY download (PDF, PNG, octet-stream, blob:) directly into Čmeliak's parser
                            setDownloadListener { url, userAgent, _, _, _ ->
                                val normalizedUrl = ZsskShopPrefillEngine.normalizeDownloadUrl(url)
                                when {
                                    url.startsWith("blob:", ignoreCase = true) -> {
                                        if (!SecurityValidators.isTrustedZsskUrl(this.url)) return@setDownloadListener
                                        val quoted = JSONObject.quote(url)
                                        isSavingTicket = true
                                        val invalidFileErr = JSONObject.quote(context.getString(R.string.shop_err_blob_invalid))
                                        val readErr = JSONObject.quote(context.getString(R.string.shop_err_blob_read))
                                        val fetchErr = JSONObject.quote(context.getString(R.string.shop_err_blob_fetch))
                                        evaluateJavascript(
                                            """(function(){
                                                var cached = window.__cmeliakBlobs && window.__cmeliakBlobs[$quoted];
                                                var send = function(b){
                                                    if (!b || b.size > $MAX_TICKET_DOWNLOAD_BYTES) {
                                                        if (window.CmeliakDownloadBridge && window.CmeliakDownloadBridge.onDownloadError) {
                                                            window.CmeliakDownloadBridge.onDownloadError($invalidFileErr);
                                                        }
                                                        return;
                                                    }
                                                    var fr = new FileReader();
                                                    fr.onloadend = function(){ CmeliakDownloadBridge.onBase64Download(fr.result); };
                                                    fr.onerror = function(){
                                                        if (window.CmeliakDownloadBridge && window.CmeliakDownloadBridge.onDownloadError) {
                                                            window.CmeliakDownloadBridge.onDownloadError($readErr);
                                                        }
                                                    };
                                                    fr.readAsDataURL(b);
                                                };
                                                if (cached) {
                                                    send(cached);
                                                } else {
                                                    fetch($quoted).then(function(r){ return r.blob(); }).then(send).catch(function(){
                                                        if (window.CmeliakDownloadBridge && window.CmeliakDownloadBridge.onDownloadError) {
                                                            window.CmeliakDownloadBridge.onDownloadError($fetchErr);
                                                        }
                                                    });
                                                }
                                            })();""".trimIndent(),
                                            null
                                        )
                                    }
                                    url.startsWith("data:", ignoreCase = true) -> {
                                        if (!SecurityValidators.isTrustedZsskUrl(this.url)) return@setDownloadListener
                                        if (url.length > MAX_BASE64_DATA_URL_CHARS) return@setDownloadListener
                                        val base64 = url.substringAfter("base64,", "")
                                        if (base64.isNotBlank()) {
                                            val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
                                            if (bytes != null && bytes.size <= MAX_TICKET_DOWNLOAD_BYTES) {
                                                scope.launch {
                                                    isSavingTicket = true
                                                    try {
                                                        onTicketBytesDownloaded(bytes)
                                                    } finally {
                                                        isSavingTicket = false
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    normalizedUrl != null -> {
                                        val referer = this.url?.takeIf { SecurityValidators.isTrustedZsskUrl(it) }
                                        scope.launch {
                                            isSavingTicket = true
                                            webErrorMessage = null
                                            try {
                                                val bytes = runCatching {
                                                    downloadHttpsWithCookies(normalizedUrl, userAgent, referer)
                                                }.getOrNull()
                                                if (bytes != null) {
                                                    onTicketBytesDownloaded(bytes)
                                                } else {
                                                    webErrorMessage = context.getString(R.string.shop_err_server_download)
                                                }
                                            } finally {
                                                isSavingTicket = false
                                            }
                                        }
                                    }
                                }
                            }

                            loadUrl(ZSSK_SHOP_HOME)
                            webViewRef = this
                        }
                    },
                    update = { wv ->
                        if (isOneUi) {
                            wv.setBackgroundColor(webSurfaceColor.toArgb())
                        }
                        webViewRef = wv
                    }
                )
            }
            if (isOneUi) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(14.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    webSurfaceColor,
                                    webSurfaceColor.copy(alpha = 0.45f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                if (progress in 0.01f..0.99f || isSavingTicket) {
                    LinearProgressIndicator(
                        progress = { if (isSavingTicket) 0.5f else progress },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .height(2.dp),
                        trackColor = Color.Transparent
                    )
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = isLoginOverlayVisible && webErrorMessage == null && !showBlankPageHelp,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.matchParentSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(webSurfaceColor.copy(alpha = 0.96f)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 32.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(36.dp),
                            strokeWidth = 3.dp
                        )
                        Text(
                            text = stringResource(R.string.shop_status_logging_in),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.shop_login_overlay_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (webErrorMessage != null || showBlankPageHelp) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    tonalElevation = 4.dp,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(
                            start = 14.dp,
                            end = 14.dp,
                            bottom = contentPadding.calculateBottomPadding() + 14.dp
                        )
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = webErrorMessage
                                ?: stringResource(R.string.shop_err_blank_login),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TextButton(
                                onClick = {
                                    webErrorMessage = null
                                    showBlankPageHelp = false
                                    webViewRef?.reload()
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(stringResource(R.string.shop_btn_retry))
                            }
                            TextButton(
                                onClick = {
                                    webErrorMessage = null
                                    showBlankPageHelp = false
                                    sessionAutoLoginTriggered = false
                                    sessionLoginSubmitted = false
                                    val cm = CookieManager.getInstance()
                                    cm.removeAllCookies {
                                        cm.flush()
                                        webViewRef?.apply {
                                            clearCache(true)
                                            loadUrl(ZSSK_SHOP_HOME)
                                        }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(stringResource(R.string.shop_btn_reset_session))
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = {
                                    val target = currentPageUrl?.takeIf {
                                        SecurityValidators.isValidPublicHttpsUrl(it)
                                    } ?: ZSSK_SHOP_HOME
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(target))
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(stringResource(R.string.shop_btn_browser))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun injectPostDownloadInterceptor(webView: WebView) {
    webView.evaluateJavascript(
        ZsskShopPrefillEngine.buildTicketDownloadInterceptorScript(MAX_TICKET_DOWNLOAD_BYTES),
        null
    )
}

private fun injectBottomOverlayPadding(webView: WebView, bottomOverlayDp: Int) {
    webView.evaluateJavascript(
        ZsskShopPrefillEngine.buildBottomOverlayCssScript(bottomOverlayDp),
        null
    )
}

private suspend fun downloadHttpsWithCookies(
    url: String,
    userAgent: String?,
    referer: String?
): ByteArray? = withContext(Dispatchers.IO) {
    if (!SecurityValidators.isValidPublicHttpsUrl(url)) return@withContext null
    val conn = BoundedIo.openValidatedHttpsConnection(
        initialUrl = url,
        connectTimeoutMs = 15_000,
        readTimeoutMs = 20_000,
        urlValidator = SecurityValidators::isValidPublicHttpsUrl
    ) { c, hopUrl ->
        c.setRequestProperty("Accept", "application/pdf,image/*,application/zip,*/*")
        if (!userAgent.isNullOrBlank()) c.setRequestProperty("User-Agent", userAgent)
        if (SecurityValidators.isTrustedZsskUrl(hopUrl)) {
            val cookies = CookieManager.getInstance().getCookie(hopUrl)
            if (!cookies.isNullOrBlank()) c.setRequestProperty("Cookie", cookies)
            if (!referer.isNullOrBlank() && SecurityValidators.isTrustedZsskUrl(referer)) {
                c.setRequestProperty("Referer", referer)
            }
        }
    }
    try {
        if (conn.responseCode in 200..299) {
            BoundedIo.readBytesLimited(conn.inputStream, MAX_TICKET_DOWNLOAD_BYTES)
        } else null
    } finally {
        conn.disconnect()
    }
}

@Composable
private fun ZsskShopExpiryBanner(
    leadCard: StoredRailCard,
    leadExpiry: RailCardExpiryInfo,
    extraCount: Int,
    shape: RoundedCornerShape,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isExpired = leadExpiry.state == RailCardExpiryState.EXPIRED
    val bgColor = if (isExpired) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer
    val fgColor = if (isExpired) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer
    val msg = buildString {
        append(leadExpiry.bannerLabel(context, leadCard.displayTitle(context)))
        if (extraCount > 0) append(" (+$extraCount)")
    }
    Surface(
        color = bgColor,
        shape = shape,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = fgColor,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = msg,
                style = MaterialTheme.typography.labelMedium,
                color = fgColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.shop_cd_hide),
                    tint = fgColor,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
