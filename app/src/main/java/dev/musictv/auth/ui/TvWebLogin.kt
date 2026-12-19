package dev.musictv.auth.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.viewinterop.AndroidView
import dev.musictv.auth.LoginParser
import dev.musictv.auth.ParsedLogin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Passed to onFailed when no WebView can be created. */
const val WEBVIEW_UNAVAILABLE = "webview_unavailable"

private const val MUSIC_ORIGIN = "https://music.youtube.com"
private const val SIGN_IN_URL = "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"

/** Removes all WebView cookies (login data must not linger in the WebView after extraction / sign-out). */
fun clearWebViewCookies() {
    runCatching {
        CookieManager.getInstance().apply {
            removeAllCookies(null)
            flush()
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun WebSettings.configureForLogin() {
    javaScriptEnabled = true
    domStorageEnabled = true
    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    allowFileAccess = false
    allowContentAccess = false
    useWideViewPort = true
    loadWithOverviewMode = true
    setSupportZoom(false)
    setSupportMultipleWindows(false)
    javaScriptCanOpenWindowsAutomatically = false
    // Slightly larger text: the TV is viewed from the couch.
    textZoom = 125
}

/** Only https navigations are allowed inside the sign-in WebView (Workspace accounts may use their own IdP). */
private fun allowedNavigation(uri: Uri): Boolean = uri.scheme == "https" && !uri.host.isNullOrEmpty()

/**
 * Full-screen Google sign-in WebView, operable with a D-pad. Once music.youtube.com is reached with an auth cookie,
 * reads cookies (CookieManager) and VISITOR_DATA / DATASYNC_ID / SESSION_INDEX from `ytcfg`, then clears the
 * WebView cookies and calls [onExtracted]. Approach adapted from Metrolist's LoginScreen (GPL-3.0).
 */
@Composable
fun TvWebLogin(
    onExtracted: (ParsedLogin) -> Unit,
    onFailed: (String?) -> Unit,
    onLoading: (Boolean) -> Unit,
    onExit: () -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var cookiesCleared by remember { mutableStateOf(false) }
    var extracting by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        val cleared = CompletableDeferred<Unit>()
        runCatching { CookieManager.getInstance().removeAllCookies { cleared.complete(Unit) } }
            .onFailure { cleared.complete(Unit) }
        withTimeoutOrNull(3_000) { cleared.await() }
        cookiesCleared = true
    }

    BackHandler {
        val wv = webView
        if (wv != null && wv.canGoBack()) wv.goBack() else onExit()
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.apply {
                stopLoading()
                clearHistory()
                clearCache(true)
                clearFormData()
                destroy()
            }
            webView = null
            if (!done) clearWebViewCookies()
        }
    }

    suspend fun readConfig(view: WebView, key: String): String? {
        val result = CompletableDeferred<String?>()
        view.evaluateJavascript(
            "(function(){try{return window.location.origin==='$MUSIC_ORIGIN'&&window.yt&&window.yt.config_?" +
                "String(window.yt.config_.$key||''):null}catch(e){return null}})()",
        ) { value ->
            result.complete(runCatching { (Json.parseToJsonElement(value) as? JsonPrimitive)?.contentOrNull }.getOrNull())
        }
        return withTimeoutOrNull(5_000) { result.await() }?.ifBlank { null }
    }

    fun tryExtract(view: WebView, url: String?) {
        val uri = url?.let(Uri::parse) ?: return
        if (uri.scheme != "https" || uri.host != "music.youtube.com" || extracting || done) return
        extracting = true
        scope.launch {
            var parsed: ParsedLogin? = null
            // ytcfg / cookies may appear a moment after onPageFinished.
            repeat(6) {
                val cookie = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
                if (cookie != null && LoginParser.hasAuthCookie(cookie)) {
                    parsed = ParsedLogin(
                        cookie = LoginParser.sanitizeCookie(cookie),
                        visitorData = readConfig(view, "VISITOR_DATA")?.let(LoginParser::sanitizeVisitorData),
                        dataSyncId = readConfig(view, "DATASYNC_ID")?.let(LoginParser::sanitizeDataSyncId)?.ifBlank { null },
                        authUser = readConfig(view, "SESSION_INDEX")?.let(LoginParser::sanitizeAuthUser),
                    )
                    return@repeat
                }
                delay(700)
            }
            val result = parsed
            if (result == null) {
                // Not signed in yet (e.g. landed on music.youtube.com as guest) – send the user to Google sign-in again.
                extracting = false
                onFailed(null)
                return@launch
            }
            done = true
            view.stopLoading()
            clearWebViewCookies()
            onExtracted(result)
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (cookiesCleared) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRequester(focus)
                    .onFocusChanged { if (it.hasFocus) webView?.requestFocus(View.FOCUS_DOWN) }
                    .focusable(),
                factory = { ctx ->
                    val created = runCatching { WebView(ctx) }.getOrNull()
                    if (created == null) {
                        // Some devices ship without a working WebView provider.
                        onFailed(WEBVIEW_UNAVAILABLE)
                        return@AndroidView View(ctx)
                    }
                    created.apply {
                        isFocusable = true
                        isFocusableInTouchMode = true
                        descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                        settings.configureForLogin()
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                                onLoading(true)
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                onLoading(false)
                                tryExtract(view, url)
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (!request.isForMainFrame) return
                                onLoading(false)
                                onFailed(error.description?.toString())
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                return !allowedNavigation(request.url)
                            }
                        }
                        webView = this
                        post { requestFocus(View.FOCUS_DOWN) }
                        loadUrl(SIGN_IN_URL)
                    }
                },
            )
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        }
    }
}
