package com.oneshelf.reader.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.oneshelf.reader.core.Book
import com.oneshelf.reader.core.sources.archiveDetailsUrl
import com.oneshelf.reader.core.sources.archiveReaderUrl
import kotlinx.coroutines.delay

/**
 * In-app online reader for a borrowed Internet Archive loan (A55).
 *
 * A presentation wrapper around Archive.org's own reader only:
 * single-page fit-width phone view, display filters (sepia / dark /
 * contrast), margin-crop zoom scaling, keep-screen-awake,
 * orientation choice, auto-hide chrome, edge tap zones and volume
 * keys that send the reader's own next/previous-page keys, resume
 * at the same BookReader page (only the page URL is stored), and
 * Archive.org's own read-aloud left reachable in their controls.
 * The owner signs in there with their own account; an ended loan
 * shows Archive.org's own loan state.
 *
 * Hard boundary: no text extraction, no page-image downloading or
 * caching beyond normal WebView rendering, no harvesting automation,
 * no fake reflow. One Shelf handles no credentials and scrapes no
 * session, pages, or text.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BorrowedReaderScreen(book: Book, onBack: () -> Unit,
                         startAtDetails: Boolean = false) {
    val context = LocalContext.current
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf("") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageFilter by remember { mutableStateOf("Normal") }
    var hideBars by remember { mutableStateOf(false) }
    var cropZoom by remember { mutableStateOf(1.0f) }
    var orientation by remember { mutableStateOf("Auto") }
    var chromeVisible by remember { mutableStateOf(true) }

    fun applyWrapper(view: WebView?) {
        // Presentation only: CSS filter/zoom and bar visibility on
        // the page Archive.org already rendered. Nothing is read out.
        val filter = when (pageFilter) {
            "Sepia" -> "html{filter:sepia(0.55) contrast(1.02);" +
                "background:#f4ecd8}"
            "Dark pages" -> "html{filter:invert(1) hue-rotate(180deg);" +
                "background:#111}"
            "Contrast" -> "html{filter:contrast(1.35) brightness(1.03)}"
            else -> ""
        }
        val bars = if (hideBars)
            "header,nav,footer,#topnav,.navbar{display:none!important}"
        else ""
        val zoom = if (cropZoom > 1.0f)
            "body{transform:scale($cropZoom);transform-origin:top center}"
        else ""
        view?.evaluateJavascript(
            "(function(){var id='oneshelf-wrapper';" +
                "var el=document.getElementById(id);" +
                "if(!el){el=document.createElement('style');el.id=id;" +
                "document.head.appendChild(el);}" +
                "el.textContent=" + jsString(filter + bars + zoom) + ";})()",
            null)
    }

    fun turnPage(forward: Boolean) {
        // The reader's own keyboard navigation, nothing harvested.
        val key = if (forward) "ArrowRight" else "ArrowLeft"
        webView?.evaluateJavascript(
            "document.dispatchEvent(new KeyboardEvent('keydown'," +
                "{key:'$key',bubbles:true}))", null)
    }

    // Keep the screen awake while reading a loan.
    DisposableEffect(Unit) {
        val activity = context as? Activity
        activity?.window?.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            activity?.window?.clearFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // Volume keys turn the reader's own pages.
    DisposableEffect(Unit) {
        val activity = context as? Activity
        val window = activity?.window
        val original = window?.callback
        if (window != null && original != null) {
            window.callback = object : android.view.Window.Callback by original {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (!startAtDetails &&
                        event.action == KeyEvent.ACTION_DOWN &&
                        (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
                            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
                    ) {
                        turnPage(
                            forward = event.keyCode ==
                                KeyEvent.KEYCODE_VOLUME_DOWN)
                        return true
                    }
                    return original.dispatchKeyEvent(event)
                }
            }
        }
        onDispose { if (window != null) window.callback = original }
    }

    // Auto-hide our chrome; a small Controls button brings it back.
    LaunchedEffect(chromeVisible, loading) {
        if (chromeVisible && !loading && !startAtDetails) {
            delay(15_000)
            chromeVisible = false
        }
    }

    BackHandler {
        val view = webView
        if (view != null && view.canGoBack()) view.goBack() else onBack()
    }

    Scaffold(
        topBar = {
            if (chromeVisible) {
                TopAppBar(
                    title = {
                        Column {
                            Text(book.title, fontWeight = FontWeight.Bold,
                                maxLines = 1, fontSize = 17.sp)
                            Text(if (startAtDetails) "Borrowed · loan page"
                                     else "Borrowed · page pictures, reads online",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    navigationIcon = {
                        TextButton(onClick = onBack) { Text("Back") }
                    }
                )
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (!startAtDetails && chromeVisible) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("Normal", "Sepia", "Dark pages", "Contrast")
                        .forEach { label ->
                            FilterChip(
                                selected = pageFilter == label,
                                onClick = {
                                    pageFilter = label
                                    applyWrapper(webView)
                                },
                                label = { Text(label) })
                        }
                    FilterChip(
                        selected = cropZoom > 1.0f,
                        onClick = {
                            cropZoom = when (cropZoom) {
                                1.0f -> 1.15f
                                1.15f -> 1.3f
                                else -> 1.0f
                            }
                            applyWrapper(webView)
                        },
                        label = {
                            Text("Crop margins " +
                                "${(cropZoom * 100).toInt()}%")
                        })
                    FilterChip(
                        selected = hideBars,
                        onClick = {
                            hideBars = !hideBars; applyWrapper(webView)
                        },
                        label = { Text("Hide site bars") })
                    FilterChip(
                        selected = orientation != "Auto",
                        onClick = {
                            orientation = when (orientation) {
                                "Auto" -> "Portrait"
                                "Portrait" -> "Landscape"
                                else -> "Auto"
                            }
                            (context as? Activity)?.requestedOrientation =
                                when (orientation) {
                                    "Portrait" ->
                                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                    "Landscape" ->
                                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                    else ->
                                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                }
                        },
                        label = { Text("Orientation: $orientation") })
                }
                Text(
                    "Tap page edges or use volume keys to turn pages. " +
                        "Archive.org's own read-aloud button is in their " +
                        "reader controls.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (loadError.isNotBlank()) {
                Text(
                    loadError,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp)
                )
            }
            Box(Modifier.fillMaxSize()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webView = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadsImagesAutomatically = true
                            settings.loadWithOverviewMode = true
                            settings.useWideViewPort = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance()
                                .setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(
                                    view: WebView?, url: String?
                                ) {
                                    loading = false
                                    applyWrapper(view)
                                    // Resume place: store only the
                                    // BookReader page URL, no content.
                                    if (!startAtDetails && url != null &&
                                        url.startsWith(
                                            "https://archive.org/details/")
                                    ) {
                                        ctx.getSharedPreferences(
                                            "oneshelf-loans", 0).edit()
                                            .putString(book.id, url).apply()
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        loading = false
                                        loadError = "The borrowed-book page " +
                                            "could not load. Check the " +
                                            "connection, then go back and " +
                                            "open it again."
                                    }
                                }
                            }
                            val resumeUrl = if (startAtDetails) null
                            else ctx.getSharedPreferences(
                                "oneshelf-loans", Context.MODE_PRIVATE)
                                .getString(book.id, null)
                                ?.takeIf {
                                    it.startsWith(
                                        "https://archive.org/details/")
                                }
                            loadUrl(
                                resumeUrl ?: if (startAtDetails)
                                    archiveDetailsUrl(book.sourceUri)
                                else archiveReaderUrl(book.sourceUri))
                        }
                    }
                )
                if (!startAtDetails) {
                    // Edge tap zones turn the reader's own pages.
                    Box(
                        Modifier.align(Alignment.CenterStart)
                            .fillMaxHeight(0.6f).width(44.dp)
                            .clickable { turnPage(forward = false) })
                    Box(
                        Modifier.align(Alignment.CenterEnd)
                            .fillMaxHeight(0.6f).width(44.dp)
                            .clickable { turnPage(forward = true) })
                    if (!chromeVisible) {
                        TextButton(
                            onClick = { chromeVisible = true },
                            modifier = Modifier.align(Alignment.TopEnd)
                        ) { Text("Controls") }
                    }
                }
            }
        }
    }
}

private fun jsString(value: String): String =
    "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"
