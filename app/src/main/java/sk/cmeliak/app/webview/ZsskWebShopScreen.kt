package sk.cmeliak.app.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import sk.cmeliak.app.gtfs.Journey
import sk.cmeliak.app.gtfs.formatGtfsTime
import java.net.HttpURLConnection
import java.net.URL
import java.time.format.DateTimeFormatter

private const val ZSSK_SHOP_HOME = "https://predaj.zssk.sk"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ZsskWebShopScreen(
    credentials: ZsskCredentials,
    prefillJourney: Journey?,
    onOpenAccountSettings: () -> Unit,
    onTicketBytesDownloaded: suspend (ByteArray) -> Unit
) {
    val scope = rememberCoroutineScope()
    val isDarkTheme = isSystemInDarkTheme()
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var pageTitle by remember { mutableStateOf("predaj.zssk.sk") }
    var progress by remember { mutableFloatStateOf(0f) }
    var isSavingTicket by remember { mutableStateOf(false) }
    var showPrefillBanner by remember(prefillJourney) { mutableStateOf(prefillJourney != null) }
    val currentCredentials by rememberUpdatedState(credentials)
    val currentPrefill by rememberUpdatedState(prefillJourney)
    var autoLoginAttemptedForUrl by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = canGoBack) {
        webViewRef?.goBack()
    }

    LaunchedEffect(prefillJourney) {
        val wv = webViewRef
        if (wv != null && prefillJourney != null) {
            injectRoutePrefill(wv, prefillJourney)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(tonalElevation = 2.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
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
                if (credentials.isConfigured) {
                    FilledTonalIconButton(
                        onClick = {
                            webViewRef?.let { wv ->
                                injectLoginAutofill(wv, currentCredentials, submitForm = true)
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

        if (prefillJourney != null && showPrefillBanner) {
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

        if (progress in 0.01f..0.99f || isSavingTicket) {
            LinearProgressIndicator(
                progress = { if (isSavingTicket) 0.5f else progress },
                modifier = Modifier.fillMaxWidth()
            )
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        builtInZoomControls = true
                        displayZoomControls = false
                        setSupportMultipleWindows(false)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            isAlgorithmicDarkeningAllowed = isDarkTheme
                        }
                    }

                    // Bridge to capture blob:/data: ticket downloads triggered via JS
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onBase64Download(dataUrl: String) {
                                val base64 = dataUrl.substringAfter("base64,", "")
                                if (base64.isBlank()) return
                                val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
                                    ?: return
                                scope.launch {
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
                            // Hook JSF POST ticket download buttons ("Uložiť lístok" / PDF / PNG) so binary POST responses are captured directly!
                            if (currentUrl.contains("zssk.sk", ignoreCase = true)) {
                                injectPostDownloadInterceptor(view)
                            }
                            val creds = currentCredentials
                            if (creds.isConfigured && creds.autoLogin &&
                                currentUrl.contains("zssk.sk", ignoreCase = true) &&
                                autoLoginAttemptedForUrl != currentUrl
                            ) {
                                autoLoginAttemptedForUrl = currentUrl
                                view.postDelayed({
                                    injectLoginAutofill(view, creds, submitForm = true)
                                }, 700L)
                            }

                            val journey = currentPrefill
                            if (journey != null && currentUrl.contains("predaj.zssk.sk", ignoreCase = true)) {
                                view.postDelayed({
                                    injectRoutePrefill(view, journey)
                                }, 900L)
                            }
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val uri = request?.url ?: return false
                            val scheme = uri.scheme?.lowercase() ?: return false
                            return scheme != "http" && scheme != "https"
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
                                val quoted = JSONObject.quote(url)
                                evaluateJavascript(
                                    """(function(){
                                        fetch($quoted).then(function(r){ return r.blob(); }).then(function(b){
                                            var fr = new FileReader();
                                            fr.onloadend = function(){ CmeliakDownloadBridge.onBase64Download(fr.result); };
                                            fr.readAsDataURL(b);
                                        });
                                    })();""".trimIndent(),
                                    null
                                )
                            }
                            url.startsWith("data:", ignoreCase = true) -> {
                                val base64 = url.substringAfter("base64,", "")
                                if (base64.isNotBlank()) {
                                    val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
                                    if (bytes != null) {
                                        scope.launch {
                                            isSavingTicket = true
                                            runCatching { onTicketBytesDownloaded(bytes) }
                                            isSavingTicket = false
                                        }
                                    }
                                }
                            }
                            url.startsWith("http", ignoreCase = true) -> {
                                val referer = this.url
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
            update = { webViewRef = it }
        )
    }
}

private fun injectRoutePrefill(webView: WebView, journey: Journey) {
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

private suspend fun downloadHttpsWithCookies(
    url: String,
    userAgent: String?,
    referer: String?
): ByteArray? = withContext(Dispatchers.IO) {
    if (!url.startsWith("http", ignoreCase = true)) return@withContext null
    val cookies = CookieManager.getInstance().getCookie(url)
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 15_000
        readTimeout = 20_000
        setRequestProperty("Accept", "application/pdf,image/*,application/zip,*/*")
        if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
        if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
        if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
    }
    try {
        if (conn.responseCode in 200..299) {
            conn.inputStream.use { it.readBytes() }
        } else null
    } finally {
        conn.disconnect()
    }
}
