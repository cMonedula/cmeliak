package sk.cmeliak.app.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.formatGtfsTime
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
import java.time.format.DateTimeFormatter

private const val ZSSK_SHOP_HOME = "https://predaj.zssk.sk"
private const val MAX_TICKET_DOWNLOAD_BYTES = 15 * 1024 * 1024
private const val MAX_BASE64_DATA_URL_CHARS = 21_000_000

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ZsskWebShopScreen(
    accountStatus: ZsskAccountStatus,
    onLoadCredentials: suspend () -> ZsskCredentials,
    prefillJourney: Journey?,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onOpenAccountSettings: () -> Unit,
    onTicketBytesDownloaded: suspend (ByteArray) -> Unit
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val isOneUi = LocalAppUiStyle.current == AppUiStyle.ONE_UI
    val isDarkTheme = isSystemInDarkTheme()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var pageTitle by remember { mutableStateOf("predaj.zssk.sk") }
    var progress by remember { mutableFloatStateOf(0f) }
    var isSavingTicket by remember { mutableStateOf(false) }
    var showPrefillBanner by remember(prefillJourney) { mutableStateOf(prefillJourney != null) }
    val currentAccountStatus by rememberUpdatedState(accountStatus)
    val currentLoadCredentials by rememberUpdatedState(onLoadCredentials)
    val currentPrefill by rememberUpdatedState(prefillJourney)
    val bottomOverlayDp = contentPadding.calculateBottomPadding().value.toInt().coerceAtLeast(0)
    val currentBottomOverlayDp by rememberUpdatedState(bottomOverlayDp)
    var autoLoginAttemptedForUrl by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    LaunchedEffect(prefillJourney) {
        val wv = webViewRef
        if (wv != null && prefillJourney != null && SecurityValidators.isTrustedZsskShopUrl(wv.url)) {
            injectRoutePrefill(wv, prefillJourney)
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
                            contentDescription = "Späť",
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
                            text = if (isSavingTicket) "Parsujem lístok…" else pageTitle,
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
                        if (prefillJourney != null) {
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
                                        webViewRef?.let { wv -> injectRoutePrefill(wv, prefillJourney) }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.EditLocationAlt,
                                    contentDescription = "Predvyplniť trasu",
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
                                            if (!SecurityValidators.isTrustedZsskUrl(wv.url)) {
                                                autoLoginAttemptedForUrl = null
                                                wv.loadUrl(ZSSK_SHOP_HOME)
                                            } else {
                                                scope.launch {
                                                    val creds = currentLoadCredentials()
                                                    if (SecurityValidators.isTrustedZsskUrl(wv.url)) {
                                                        injectLoginAutofill(wv, creds, submitForm = true)
                                                    }
                                                }
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Login,
                                    contentDescription = "Prihlásiť ZSSK účtom",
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
                                    contentDescription = "Nastaviť ZSSK účet",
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
                                    autoLoginAttemptedForUrl = null
                                    webViewRef?.loadUrl(ZSSK_SHOP_HOME)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.Home,
                                contentDescription = "Domov e-shopu",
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
                                contentDescription = "Obnoviť",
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
                                onClick = { webViewRef?.let { injectRoutePrefill(it, prefillJourney) } },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) {
                                Text("Vyplniť")
                            }
                            IconButton(
                                onClick = { showPrefillBanner = false },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Skryť", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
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
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Späť")
                    }
                    Text(
                        text = if (isSavingTicket) "Parsujem stiahnutý lístok…" else pageTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp)
                    )
                    if (prefillJourney != null) {
                        IconButton(
                            onClick = {
                                webViewRef?.let { wv -> injectRoutePrefill(wv, prefillJourney) }
                            }
                        ) {
                            Icon(
                                Icons.Default.EditLocationAlt,
                                contentDescription = "Predvyplniť trasu",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    if (accountStatus.isConfigured) {
                        FilledTonalIconButton(
                            onClick = {
                                webViewRef?.let { wv ->
                                    if (!SecurityValidators.isTrustedZsskUrl(wv.url)) {
                                        autoLoginAttemptedForUrl = null
                                        wv.loadUrl(ZSSK_SHOP_HOME)
                                    } else {
                                        scope.launch {
                                            val creds = currentLoadCredentials()
                                            if (SecurityValidators.isTrustedZsskUrl(wv.url)) {
                                                injectLoginAutofill(wv, creds, submitForm = true)
                                            }
                                        }
                                    }
                                }
                            }
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Login, contentDescription = "Prihlásiť ZSSK účtom")
                        }
                    } else {
                        IconButton(onClick = onOpenAccountSettings) {
                            Icon(Icons.Default.Key, contentDescription = "Nastaviť ZSSK účet")
                        }
                    }
                    IconButton(onClick = {
                        autoLoginAttemptedForUrl = null
                        webViewRef?.loadUrl(ZSSK_SHOP_HOME)
                    }) {
                        Icon(Icons.Default.Home, contentDescription = "Domov e-shopu")
                    }
                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Obnoviť")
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
                        onClick = { webViewRef?.let { injectRoutePrefill(it, prefillJourney) } },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("Vyplniť")
                    }
                    IconButton(
                        onClick = { showPrefillBanner = false },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Skryť", modifier = Modifier.size(16.dp))
                    }
                }
            }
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
                        setSupportMultipleWindows(false)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            isAlgorithmicDarkeningAllowed = isDarkTheme
                        }
                    }

                    // Bridge to capture blob:/data: ticket downloads triggered via trusted ZSSK JS
                    val bridgeWebView = this
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onBase64Download(dataUrl: String) {
                                if (dataUrl.length > MAX_BASE64_DATA_URL_CHARS) return
                                val base64 = dataUrl.substringAfter("base64,", "")
                                if (base64.isBlank()) return
                                scope.launch(Dispatchers.Main) {
                                    if (!SecurityValidators.isTrustedZsskUrl(bridgeWebView.url)) return@launch
                                    val bytes = withContext(Dispatchers.Default) {
                                        runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
                                    } ?: return@launch
                                    if (bytes.size > MAX_TICKET_DOWNLOAD_BYTES) return@launch
                                    isSavingTicket = true
                                    runCatching { onTicketBytesDownloaded(bytes) }
                                    isSavingTicket = false
                                }
                            }
                        },
                        "CmeliakDownloadBridge"
                    )

                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            canGoBack = view?.canGoBack() == true
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            canGoBack = view?.canGoBack() == true
                            pageTitle = view?.title?.takeIf { it.isNotBlank() } ?: "predaj.zssk.sk"
                            if (view == null) return

                            val currentUrl = url.orEmpty()
                            val isTrustedZssk = SecurityValidators.isTrustedZsskUrl(currentUrl)
                            val isTrustedZsskShop = SecurityValidators.isTrustedZsskShopUrl(currentUrl)

                            // Hook JSF POST ticket download buttons ("Uložiť lístok" / PDF / PNG) only on trusted ZSSK pages
                            if (isTrustedZssk) {
                                injectPostDownloadInterceptor(view)
                            }
                            if (currentBottomOverlayDp > 0) {
                                injectBottomOverlayPadding(view, currentBottomOverlayDp)
                            }
                            val status = currentAccountStatus
                            if (status.isConfigured && status.autoLogin &&
                                isTrustedZssk &&
                                autoLoginAttemptedForUrl != currentUrl
                            ) {
                                autoLoginAttemptedForUrl = currentUrl
                                scope.launch(Dispatchers.Main) {
                                    delay(700L)
                                    if (!SecurityValidators.isTrustedZsskUrl(view.url)) return@launch
                                    val creds = currentLoadCredentials()
                                    if (creds.isConfigured && SecurityValidators.isTrustedZsskUrl(view.url)) {
                                        injectLoginAutofill(view, creds, submitForm = true)
                                    }
                                }
                            }

                            val journey = currentPrefill
                            if (journey != null && isTrustedZsskShop) {
                                view.postDelayed({
                                    if (SecurityValidators.isTrustedZsskShopUrl(view.url)) {
                                        injectRoutePrefill(view, journey)
                                    }
                                }, 900L)
                            }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val uri = request?.url ?: return true
                            val scheme = uri.scheme?.lowercase() ?: return true
                            return scheme != "https"
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress / 100f
                        }
                    }

                    // Capture EVERY download (PDF, PNG, octet-stream, blob:) directly into Čmeliak's parser!
                    setDownloadListener { url, userAgent, _, _, _ ->
                        when {
                            url.startsWith("blob:", ignoreCase = true) -> {
                                if (!SecurityValidators.isTrustedZsskUrl(this.url)) return@setDownloadListener
                                val quoted = JSONObject.quote(url)
                                evaluateJavascript(
                                    """(function(){
                                        fetch($quoted).then(function(r){ return r.blob(); }).then(function(b){
                                            if (b.size > $MAX_TICKET_DOWNLOAD_BYTES) return;
                                            var fr = new FileReader();
                                            fr.onloadend = function(){ CmeliakDownloadBridge.onBase64Download(fr.result); };
                                            fr.readAsDataURL(b);
                                        });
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
                                            runCatching { onTicketBytesDownloaded(bytes) }
                                            isSavingTicket = false
                                        }
                                    }
                                }
                            }
                            SecurityValidators.isValidPublicHttpsUrl(url) -> {
                                val referer = this.url?.takeIf { SecurityValidators.isTrustedZsskUrl(it) }
                                scope.launch {
                                    isSavingTicket = true
                                    runCatching {
                                        val bytes = downloadHttpsWithCookies(url, userAgent, referer)
                                        if (bytes != null) onTicketBytesDownloaded(bytes)
                                    }
                                    isSavingTicket = false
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
        }
    }
}

private fun injectRoutePrefill(webView: WebView, journey: Journey) {
    if (!SecurityValidators.isTrustedZsskShopUrl(webView.url)) return
    val fromJs = JSONObject.quote(journey.origin.name)
    val toJs = JSONObject.quote(journey.destination.name)
    // ZSSK e-shop strictly requires spaces after dots: "dd. MM. yyyy" (e.g. "28. 11. 2026")
    val dateJs = JSONObject.quote(journey.date.format(DateTimeFormatter.ofPattern("dd. MM. yyyy")))
    val timeJs = JSONObject.quote(formatGtfsTime(journey.depSec))

    val script = """
        (function() {
            function setVal(el, val) {
                if (!el) return false;
                el.focus();
                var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                setter.call(el, val);
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
                el.blur();
                return true;
            }
            var inputs = Array.from(document.querySelectorAll('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"])'));
            function findInput(patterns) {
                return inputs.find(function(el) {
                    var hay = ((el.placeholder || '') + ' ' + (el.name || '') + ' ' + (el.id || '') + ' ' + (el.getAttribute('aria-label') || '')).toLowerCase();
                    return patterns.some(function(p) { return hay.indexOf(p) !== -1; });
                });
            }
            var fromEl = findInput(['odkiaľ', 'odkial', 'from', 'origin', 'odchodová', 'start']);
            var toEl = findInput(['kam', 'to', 'dest', 'cieľ', 'ciel']);
            var dateEl = findInput(['dátum', 'datum', 'date', 'departdate']);
            var timeEl = findInput(['čas', 'cas', 'time', 'departtime']);

            if (fromEl) setVal(fromEl, $fromJs);
            setTimeout(function() {
                if (toEl) setVal(toEl, $toJs);
                if (dateEl && dateEl.type !== 'date') setVal(dateEl, $dateJs);
                if (timeEl) setVal(timeEl, $timeJs);
            }, 300);
        })();
    """.trimIndent()
    webView.evaluateJavascript(script, null)
}

private fun injectLoginAutofill(
    webView: WebView,
    creds: ZsskCredentials,
    submitForm: Boolean
) {
    if (!creds.isConfigured) return
    if (!SecurityValidators.isTrustedZsskUrl(webView.url)) return
    val emailJs = JSONObject.quote(creds.email)
    val passJs = JSONObject.quote(creds.password)
    val submitFlag = if (submitForm) "true" else "false"

    val script = """
        (function() {
            function setNativeValue(el, val) {
                if (!el) return;
                var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                setter.call(el, val);
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
            }
            var passInput = document.querySelector('input[type="password"]');
            if (!passInput) {
                var loginTrigger = Array.from(document.querySelectorAll('a, button')).find(function(el) {
                    var t = (el.textContent || '').trim().toLowerCase();
                    return t === 'prihlásiť sa' || t === 'prihlásiť' || t === 'prihlásenie';
                });
                if (loginTrigger && !window.__cmeliakClickedLogin) {
                    window.__cmeliakClickedLogin = true;
                    loginTrigger.click();
                }
                return;
            }
            var form = passInput.closest('form') || document;
            var userInput = form.querySelector('input[type="email"], input[name*="user" i], input[name*="email" i], input[name*="login" i], input[id*="user" i], input[id*="email" i], input[type="text"]');
            if (userInput) setNativeValue(userInput, $emailJs);
            setNativeValue(passInput, $passJs);
            if ($submitFlag && !window.__cmeliakSubmitted) {
                window.__cmeliakSubmitted = true;
                setTimeout(function() {
                    var submitBtn = form.querySelector('button[type="submit"], input[type="submit"]');
                    if (submitBtn) {
                        submitBtn.click();
                    } else if (form.tagName === 'FORM') {
                        form.submit();
                    }
                }, 250);
            }
        })();
    """.trimIndent()

    webView.evaluateJavascript(script, null)
}

private fun injectPostDownloadInterceptor(webView: WebView) {
    val script = """
        (function() {
            if (window.__cmeliakPostHooked) return;
            window.__cmeliakPostHooked = true;
            document.addEventListener('click', function(ev) {
                var btn = ev.target && ev.target.closest ? ev.target.closest('button, a, input[type="submit"]') : null;
                if (!btn) return;
                var label = ((btn.textContent || btn.value || '')).trim().toLowerCase();
                var isTicketDl = label.indexOf('uložiť lístok') !== -1 ||
                    label.indexOf('ulozit listok') !== -1 ||
                    label.indexOf('stiahnuť') !== -1 ||
                    label.indexOf('vytlačiť') !== -1 ||
                    label.indexOf('pdf') !== -1;
                if (!isTicketDl) return;
                var form = btn.closest('form');
                if (!form) return;
                ev.preventDefault();
                ev.stopPropagation();
                var fd = new FormData(form);
                if (btn.name) fd.append(btn.name, btn.value || '');
                var actionUrl = form.getAttribute('action') || window.location.href;
                fetch(actionUrl, {
                    method: (form.method || 'POST').toUpperCase(),
                    body: fd,
                    credentials: 'include'
                }).then(function(resp) {
                    var ct = (resp.headers.get('content-type') || '').toLowerCase();
                    var cd = (resp.headers.get('content-disposition') || '').toLowerCase();
                    var isBinary = ct.indexOf('pdf') !== -1 || ct.indexOf('image/') !== -1 ||
                        ct.indexOf('zip') !== -1 || ct.indexOf('octet-stream') !== -1 ||
                        cd.indexOf('attachment') !== -1;
                    if (!isBinary) {
                        // Not a direct file download (e.g. step navigation) -> submit normally
                        form.submit();
                        return null;
                    }
                    return resp.blob();
                }).then(function(blob) {
                    if (!blob) return;
                    var fr = new FileReader();
                    fr.onloadend = function() {
                        if (window.CmeliakDownloadBridge && fr.result) {
                            window.CmeliakDownloadBridge.onBase64Download(fr.result);
                        }
                    };
                    fr.readAsDataURL(blob);
                }).catch(function() {
                    form.submit();
                });
            }, true);
        })();
    """.trimIndent()
    webView.evaluateJavascript(script, null)
}

private fun injectBottomOverlayPadding(webView: WebView, bottomOverlayDp: Int) {
    val totalPadPx = bottomOverlayDp + 16
    val script = """
        (function(){
            var st = document.getElementById('cmeliak-bottom-pad');
            if (!st) {
                st = document.createElement('style');
                st.id = 'cmeliak-bottom-pad';
                document.head.appendChild(st);
            }
            st.textContent = 'body { padding-bottom: ${totalPadPx}px !important; }';
        })();
    """.trimIndent()
    webView.evaluateJavascript(script, null)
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
