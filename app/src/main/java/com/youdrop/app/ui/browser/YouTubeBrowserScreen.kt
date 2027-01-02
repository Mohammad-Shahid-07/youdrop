package com.youdrop.app.ui.browser

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import com.youdrop.app.core.webview.WebViewSessionManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.youdrop.app.core.database.QueuedTaskMarker
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.extractor.DownloadRequestSpec
import com.youdrop.app.core.extractor.DualEngineMetadataResolver
import com.youdrop.app.core.network.NetworkConstants
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.core.queue.QueueRepository
import com.youdrop.app.core.webview.AdBlockEngine
import com.youdrop.app.core.webview.DownloadTriggerPayload
import com.youdrop.app.core.webview.YouTubeJsBridge
import com.youdrop.app.core.webview.YouTubeJsScripts
import com.youdrop.app.ui.downloads.DownloadsScreen
import com.youdrop.app.ui.modal.ChannelDownloaderSheet
import com.youdrop.app.ui.modal.ChannelDownloaderViewModel
import com.youdrop.app.ui.modal.PendingScrollAction
import com.youdrop.app.ui.modal.QualityPickerBottomSheet
import com.youdrop.app.ui.modal.QualityPickerUiState
import com.youdrop.app.ui.modal.QualityPickerViewModel
import com.youdrop.app.ui.modal.batchRangeNeededCount
import com.youdrop.app.ui.settings.SettingsScreen
import com.youdrop.app.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.net.URLEncoder
import kotlin.coroutines.resume

enum class BrowserNavScreen {
    BROWSER,
    DOWNLOADS,
    SETTINGS
}

/** A download spec waiting on the Android 9 storage permission before it can be enqueued. */
private data class PendingStorageEnqueue(
    val spec: DownloadRequestSpec,
    val onQueued: (() -> Unit)? = null,
    val successMessage: String? = null
)

private suspend fun evaluateJavascriptAwait(view: WebView, script: String): String? =
    withTimeoutOrNull(1500L) {
        suspendCancellableCoroutine { continuation ->
            try {
                view.evaluateJavascript(script) { raw ->
                    if (continuation.isActive) continuation.resume(raw)
                }
            } catch (e: Exception) {
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

private fun unwrapJsString(raw: String?): String =
    runCatching {
        org.json.JSONTokener(raw ?: "\"\"").nextValue()?.toString().orEmpty()
    }.getOrDefault("")

private fun collectedJsonHasItems(json: String): Boolean =
    runCatching {
        val arr = org.json.JSONObject(json).optJSONArray("items")
        arr != null && arr.length() > 0
    }.getOrDefault(false)

/**
 * Custom WebView that intercepts window visibility changes to maintain continuous audio playback
 * when backgrounded or when the device screen turns off.
 */
class BraveMediaWebView(context: android.content.Context) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        if (AdBlockEngine.isBackgroundPlayEnabled.value && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeBrowserScreen(
    initialSharedUrl: String? = null,
    onSharedUrlConsumed: () -> Unit = {},
    browserViewModel: BrowserViewModel = viewModel(),
    qualityPickerViewModel: QualityPickerViewModel = viewModel(),
    channelDownloaderViewModel: ChannelDownloaderViewModel = viewModel()
) {
    val context = LocalContext.current
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    val queueRepository = remember { QueueRepository.getInstance(context) }
    var webViewInstance by remember { mutableStateOf<WebView?>(null) }
    var currentNavScreen by remember { mutableStateOf(BrowserNavScreen.BROWSER) }

    DisposableEffect(Unit) {
        onDispose {
            webViewInstance?.apply {
                stopLoading()
                loadUrl("about:blank")
                removeJavascriptInterface("YouDropBridge")
                destroy()
            }
            webViewInstance = null
        }
    }

    val currentUrl by browserViewModel.currentUrl.collectAsState()
    val pageTitle by browserViewModel.pageTitle.collectAsState()
    val pageProgress by browserViewModel.pageProgress.collectAsState()
    val isLoading by browserViewModel.isLoading.collectAsState()
    val canGoBack by browserViewModel.canGoBack.collectAsState()
    val sessionTokens by browserViewModel.sessionTokens.collectAsState()
    val pendingDownload by browserViewModel.pendingDownload.collectAsState()
    val qualityPickerUiState by qualityPickerViewModel.uiState.collectAsState()
    val channelDownloaderState by channelDownloaderViewModel.state.collectAsState()
    val activeTasks by queueRepository.activeTasks.collectAsState(initial = emptyList())
    val allTasks by queueRepository.allTasks.collectAsState(initial = emptyList())
    val downloadDefaults by DownloadDefaults.defaults.collectAsState()

    // Video ids of queued/completed tasks, pushed into the page so injected card/quick buttons can
    // warn once before downloading a video that is already queued ("Already queued · tap again").
    val queuedVideoIds: Set<String> = remember(allTasks) {
        allTasks.asSequence()
            .filter { it.status != com.youdrop.app.core.database.TaskStatus.FAILED }
            .mapNotNull { task ->
                task.videoId?.takeIf { it.isNotBlank() }
                    ?: DualEngineMetadataResolver.extractVideoId(task.url)
            }
            .toSet()
    }
    val queuedVideoIdsRef = remember { java.util.concurrent.atomic.AtomicReference<Set<String>>(emptySet()) }
    SideEffect { queuedVideoIdsRef.set(queuedVideoIds) }

    // Keep the channel/playlist panel's already-queued markers live while it stays open.
    val channelQueuedMarkers = remember(allTasks) {
        allTasks.asSequence()
            .filter {
                it.status == TaskStatus.PENDING ||
                    it.status == TaskStatus.DOWNLOADING ||
                    it.status == TaskStatus.MERGING ||
                    it.status == TaskStatus.EXPANDING ||
                    it.status == TaskStatus.PAUSED ||
                    it.status == TaskStatus.COMPLETED
            }
            .map { QueuedTaskMarker(it.url, it.videoId, it.title, it.status, it.createdAt) }
            .toList()
    }
    LaunchedEffect(channelQueuedMarkers, channelDownloaderState != null) {
        if (channelDownloaderState != null) {
            channelDownloaderViewModel.updateQueuedMarkers(channelQueuedMarkers)
        }
    }

    // Auto-open shared links directly with download popup
    LaunchedEffect(initialSharedUrl) {
        if (!initialSharedUrl.isNullOrBlank()) {
            val targetUrl = initialSharedUrl
            currentNavScreen = BrowserNavScreen.BROWSER
            webViewInstance?.let { webView ->
                if (webView.url != targetUrl) {
                    webView.loadUrl(targetUrl)
                }
            }
            browserViewModel.onPageStarted(targetUrl)
            val payload = browserViewModel.createFabDownloadPayload(
                overrideUrl = targetUrl,
                overrideTitle = "Resolving..."
            )
            qualityPickerViewModel.load(payload)
            onSharedUrlConsumed()
        }
    }

    // Pause active HTML5 video whenever the quality picker is open or a download is pending
    LaunchedEffect(pendingDownload, qualityPickerUiState) {
        if (pendingDownload != null || qualityPickerUiState != null) {
            webViewInstance?.evaluateJavascript(
                "document.querySelectorAll('video').forEach(function(v) { try { v.pause(); } catch(e){} });",
                null
            )
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val pendingStorageSpecs = remember { mutableListOf<PendingStorageEnqueue>() }
    var isStoragePermissionInFlight by remember { mutableStateOf(false) }

    fun enqueueSpecsWithNotice(
        specs: List<DownloadRequestSpec>,
        warningMessage: String? = null,
        successMessage: String? = null
    ) {
        if (specs.isEmpty()) return
        specs.forEach { queueRepository.enqueue(it) }
        val message = warningMessage ?: successMessage ?: if (specs.size == 1) {
            val spec = specs.first()
            "Queued: ${spec.title.take(28)}... (${spec.outputExtension.uppercase()})"
        } else {
            "Queued ${specs.size} downloads"
        }
        scope.launch {
            snackbarHostState.showSnackbar(message = message)
        }
    }

    // Notification Permission Launcher (Android 13+ / API 33+)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        Timber.i("POST_NOTIFICATIONS permission granted: %b", isGranted)
    }

    // Storage Permission Launcher (Android 9 / API <= 28)
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        isStoragePermissionInFlight = false
        Timber.i("WRITE_EXTERNAL_STORAGE permission granted: %b", isGranted)
        val specsToEnqueue = pendingStorageSpecs.toList()
        pendingStorageSpecs.clear()
        val warningMessage = if (!isGranted) {
            "Storage permission denied — downloads will save to app-private storage unless enabled in Settings."
        } else {
            null
        }
        if (specsToEnqueue.isNotEmpty()) {
            enqueueSpecsWithNotice(
                specsToEnqueue.map { it.spec },
                warningMessage = warningMessage,
                successMessage = specsToEnqueue.firstNotNullOfOrNull { it.successMessage }
            )
            specsToEnqueue.forEach { item -> runCatching { item.onQueued?.invoke() } }
        } else if (warningMessage != null) {
            scope.launch {
                snackbarHostState.showSnackbar(message = warningMessage)
            }
        }
    }

    /** Pushes the one-tap quick-download outcome back into the injected page script. */
    fun notifyQuickResult(videoId: String?, ok: Boolean, message: String) {
        val vidJs = org.json.JSONObject.quote(videoId.orEmpty())
        val msgJs = org.json.JSONObject.quote(message.take(120))
        val js = "if (window.__youdropQuickResult) window.__youdropQuickResult($vidJs, $ok, $msgJs);"
        webViewInstance?.let { view ->
            view.post { runCatching { view.evaluateJavascript(js, null) } }
        }
    }

    /**
     * Shared enqueue path for picker confirmations and one-tap quick downloads: requests the
     * Android 13 notification permission, defers on Android 9 until the storage permission prompt
     * resolves, then queues the spec and invokes [onQueued].
     */
    fun enqueueSpecWithPermissions(
        spec: DownloadRequestSpec,
        onQueued: (() -> Unit)? = null,
        successMessage: String? = null
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStorageSpecs.add(PendingStorageEnqueue(spec, onQueued, successMessage))
            if (!isStoragePermissionInFlight) {
                isStoragePermissionInFlight = true
                try {
                    storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } catch (e: Exception) {
                    isStoragePermissionInFlight = false
                    Timber.w(e, "Could not launch storage permission prompt")
                    val fallbackItems = pendingStorageSpecs.toList()
                    pendingStorageSpecs.clear()
                    enqueueSpecsWithNotice(
                        fallbackItems.map { it.spec },
                        warningMessage = "Storage permission prompt failed — saving to app-private storage.",
                        successMessage = fallbackItems.firstNotNullOfOrNull { it.successMessage }
                    )
                    fallbackItems.forEach { item -> runCatching { item.onQueued?.invoke() } }
                }
            }
        } else {
            enqueueSpecsWithNotice(listOf(spec), successMessage = successMessage)
            onQueued?.invoke()
        }
    }

    /** Opens the channel-style batch sheet using the live DOM order of the current page. */
    fun openChannelDownloader(url: String, title: String, isChannel: Boolean) {
        val view = webViewInstance
        view?.evaluateJavascript(
            "document.querySelectorAll('video').forEach(function(v) { try { v.pause(); } catch(e){} });",
            null
        )
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull()
        val path = uri?.path.orEmpty()
        val listKey = if (!isChannel && (path.contains("/playlist") || uri?.getQueryParameter("list") != null)) {
            path + (uri?.encodedQuery?.let { "?$it" } ?: "")
        } else path
        scope.launch {
            val markers = queueRepository.getQueuedMarkers()
            channelDownloaderViewModel.open(
                url = url,
                title = title,
                isChannel = isChannel,
                listKey = listKey,
                queuedMarkers = markers
            )
            val webView = view ?: return@launch

            // The collector may not have been injected yet on the very first page load.
            val hasCollector = evaluateJavascriptAwait(
                webView,
                "(typeof window.__youdropCollectListItemsJson === 'function')"
            )?.trim()?.trim('"') == "true"
            if (!hasCollector) {
                webView.evaluateJavascript(YouTubeJsScripts.INJECTION_SCRIPT, null)
                delay(150L)
            }

            // First open can run before YouTube has rendered the list; poll briefly instead of
            // leaving the sheet stuck at 0 videos until the user closes and reopens it.
            var lastCollected = ""
            for (attempt in 0 until 20) {
                val current = channelDownloaderViewModel.state.value
                if (current == null || (listKey.isNotBlank() && current.listKey.isNotBlank() && current.listKey != listKey)) {
                    return@launch
                }
                val raw = evaluateJavascriptAwait(
                    webView,
                    "window.__youdropCollectListItemsJson ? window.__youdropCollectListItemsJson() : ''"
                )
                val unwrapped = unwrapJsString(raw)
                if (unwrapped.isNotBlank()) {
                    lastCollected = unwrapped
                    if (collectedJsonHasItems(unwrapped)) {
                        channelDownloaderViewModel.applyCollectedItemsJson(unwrapped)
                        return@launch
                    }
                }
                delay(if (attempt < 6) 150L else 300L)
            }
            if (lastCollected.isNotBlank()) {
                val current = channelDownloaderViewModel.state.value
                if (current != null && (listKey.isBlank() || current.listKey == listKey)) {
                    channelDownloaderViewModel.applyCollectedItemsJson(lastCollected)
                }
            }
        }
    }

    /** Queues the current ChannelDownloader selection; keeps the sheet open if items were skipped. */
    fun enqueueChannelSelection() {
        val spec = channelDownloaderViewModel.buildQueueSpec(onlyVideoIds = null)
        if (spec != null) {
            val confirmation = channelDownloaderViewModel.state.value?.statusMessage
            enqueueSpecWithPermissions(spec, successMessage = confirmation)
            val remainingSkipped = channelDownloaderViewModel.state.value?.lastSkippedIds.orEmpty()
            if (remainingSkipped.isEmpty()) {
                channelDownloaderViewModel.dismiss()
            }
        }
    }

    /** Injects the main script plus the current card/quick configuration after each navigation. */
    fun injectYouDropScripts(view: WebView?) {
        if (view == null) return
        view.evaluateJavascript(YouTubeJsScripts.INJECTION_SCRIPT, null)
        val defaultsNow = DownloadDefaults.current
        view.evaluateJavascript(
            YouTubeJsScripts.buildConfigScript(
                defaultsNow.cardActionMode,
                defaultsNow.showQuickButton,
                queuedVideoIdsRef.get()
            ),
            null
        )
    }

    LaunchedEffect(webViewInstance, queuedVideoIds, downloadDefaults.cardActionMode, downloadDefaults.showQuickButton) {
        val view = webViewInstance ?: return@LaunchedEffect
        runCatching {
            view.evaluateJavascript(
                YouTubeJsScripts.buildConfigScript(
                    downloadDefaults.cardActionMode,
                    downloadDefaults.showQuickButton,
                    queuedVideoIds
                ),
                null
            )
        }
    }

    // Android System Back Navigation: route through WebView history when on Browser page
    BackHandler(enabled = currentNavScreen == BrowserNavScreen.BROWSER && canGoBack) {
        webViewInstance?.goBack()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            containerColor = theme.phoneBg,
            contentColor = theme.textPrimary,
            topBar = {
                BrowserTopBar(
                    currentUrl = currentUrl,
                    isLoading = isLoading,
                    progress = pageProgress,
                    activeTaskCount = activeTasks.size,
                    onNavigate = { targetUrl ->
                        webViewInstance?.loadUrl(targetUrl)
                    },
                    onOpenQueue = { currentNavScreen = BrowserNavScreen.DOWNLOADS },
                    onOpenSettings = { currentNavScreen = BrowserNavScreen.SETTINGS }
                )
            },
            floatingActionButton = {
            // Show the native FAB on videos, playlists, and (when enabled) channel Videos/Shorts/Live tabs.
            val currentType = browserViewModel.classifyUrl(currentUrl)
            val isChannelTab = downloadDefaults.channelDownloaderEnabled &&
                browserViewModel.isChannelMediaTab(currentUrl)
            AnimatedVisibility(
                visible = currentNavScreen == BrowserNavScreen.BROWSER &&
                    (currentType == "VIDEO" || currentType == "PLAYLIST" || isChannelTab),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                FloatingActionButton(
                    onClick = {
                        val liveUrl = webViewInstance?.url ?: currentUrl
                        val liveTitle = webViewInstance?.title ?: pageTitle
                        val isPlaylist = liveUrl.contains("/playlist") || liveUrl.contains("list=")
                        val isPlaylistPage = liveUrl.contains("/playlist")
                        val liveIsChannelTab = downloadDefaults.channelDownloaderEnabled &&
                            browserViewModel.isChannelMediaTab(liveUrl)
                        if (liveIsChannelTab) {
                            openChannelDownloader(liveUrl, liveTitle, isChannel = true)
                            return@FloatingActionButton
                        }
                        if (isPlaylistPage && downloadDefaults.channelDownloaderEnabled && downloadDefaults.useChannelPanelForPlaylists) {
                            openChannelDownloader(liveUrl, liveTitle, isChannel = false)
                            return@FloatingActionButton
                        }
                        val targetVid = if (isPlaylist) null else com.youdrop.app.core.extractor.DualEngineMetadataResolver.extractVideoId(liveUrl)

                        // Pause video playback immediately
                        webViewInstance?.evaluateJavascript(
                            "document.querySelectorAll('video').forEach(function(v) { try { v.pause(); } catch(e){} });",
                            null
                        )

                        // Fast-path for single videos: In-memory live cache (<5ms)
                        if (!isPlaylist && targetVid != null && WebViewSessionManager.latestVideoId == targetVid && !WebViewSessionManager.latestPlayerResponseJson.isNullOrBlank()) {
                            val cachedPayload = browserViewModel.createFabDownloadPayload(
                                overrideUrl = liveUrl,
                                overrideTitle = liveTitle,
                                overrideInlineJson = WebViewSessionManager.latestPlayerResponseJson
                            )
                            qualityPickerViewModel.load(cachedPayload)
                            return@FloatingActionButton
                        }

                        // Show initial shimmer while payload resolves (<200ms)
                        val initialPayload = browserViewModel.createFabDownloadPayload(overrideUrl = liveUrl, overrideTitle = liveTitle)
                        qualityPickerViewModel.load(initialPayload)

                        val jsCode = """
                            (function() {
                                try {
                                    var isPlaylist = window.location.pathname.indexOf('/playlist') !== -1 || window.location.href.indexOf('list=') !== -1;
                                    var vid = isPlaylist ? null : '$targetVid';
                                    var url = '$liveUrl';
                                    var title = ${org.json.JSONObject.quote(liveTitle)};
                                    var playlistItems = isPlaylist && (typeof window.__youdropGetPlaylistVideos === 'function') ? window.__youdropGetPlaylistVideos() : [];
                                    var playlistJson = playlistItems.length > 0 ? JSON.stringify(playlistItems) : '';
                                    
                                    function deliver(finalJson) {
                                        if (window.YouDropBridge && window.YouDropBridge.onFabPayloadReady) {
                                            window.YouDropBridge.onFabPayloadReady(url, title, vid, finalJson || '', playlistJson);
                                        }
                                    }

                                    if (!isPlaylist && vid && window.__youdropMintPoTokens) {
                                        window.__youdropMintPoTokens(vid);
                                    }
                                    if (!isPlaylist && window.__youdropFetchDirectPlayerJson && vid) {
                                        window.__youdropFetchDirectPlayerJson(vid).then(function(res) {
                                            deliver(res ? JSON.stringify(res) : '');
                                        }).catch(function() {
                                            deliver('');
                                        });
                                    } else {
                                        deliver('');
                                    }
                                } catch(e) {
                                    if (window.YouDropBridge && window.YouDropBridge.onFabPayloadReady) {
                                        window.YouDropBridge.onFabPayloadReady('$liveUrl', ${org.json.JSONObject.quote(liveTitle)}, '$targetVid', '', '');
                                    }
                                }
                            })();
                        """.trimIndent()
                        webViewInstance?.evaluateJavascript(jsCode, null)
                    },
                    modifier = Modifier
                        .padding(8.dp)
                        .size(68.dp),
                    shape = CircleShape,
                    containerColor = accent.color,
                    contentColor = accent.text,
                    elevation = FloatingActionButtonDefaults.elevation(
                        defaultElevation = 10.dp,
                        pressedElevation = 4.dp,
                        focusedElevation = 8.dp,
                        hoveredElevation = 8.dp
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Download $currentType",
                        modifier = Modifier.size(30.dp),
                        tint = accent.text
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    BraveMediaWebView(ctx).apply {
                        webViewInstance = this
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )

                        // Hardware Acceleration & Smooth Scrolling
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        isScrollbarFadingEnabled = true

                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            cacheMode = WebSettings.LOAD_DEFAULT
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

                            // Sanitize User-Agent: strips '; wv' and 'Version/X.X' to bypass Google Sign-In Error 403
                            val rawUa = userAgentString
                            val sanitizedUa = NetworkConstants.sanitizeUserAgent(rawUa)
                            userAgentString = sanitizedUa
                            NetworkConstants.activeUserAgent = sanitizedUa
                            Timber.i("WebView User-Agent sanitized: %s", sanitizedUa)
                        }

                        // Enable Third-Party Cookies (essential for Google Auth inside YouTube mobile)
                        val cookieManager = CookieManager.getInstance()
                        cookieManager.setAcceptCookie(true)
                        cookieManager.setAcceptThirdPartyCookies(this, true)

                        // ServiceWorker is allowed to run uninhibited to prevent player stream decoding failures

                        // Register JavascriptInterface for BotGuard tokens, button events, and URL sync
                        val jsBridge = YouTubeJsBridge(
                            onDownloadTriggered = { payload ->
                                post {
                                    evaluateJavascript(
                                        "document.querySelectorAll('video').forEach(function(v) { try { v.pause(); } catch(e){} });",
                                        null
                                    )
                                    // The sheet is (or is about to be) visible: stop the injected button spinner.
                                    evaluateJavascript("if (window.__youdropTriggerAck) window.__youdropTriggerAck();", null)
                                }
                                browserViewModel.onDownloadTriggered(payload)
                                qualityPickerViewModel.load(payload)
                            },
                            onPayloadRefreshed = { payload ->
                                // Only upgrade an in-flight resolve for the same URL. If the picker
                                // already showed (Success), the backlog refresh is irrelevant; if it was
                                // dismissed, we must not re-open it.
                                val current = qualityPickerViewModel.uiState.value
                                if (current is QualityPickerUiState.Loading && current.payload.url == payload.url) {
                                    Timber.i("Refreshing in-flight picker payload for %s", payload.url)
                                    qualityPickerViewModel.load(payload)
                                }
                            },
                            onUrlChanged = { newUrl, newTitle ->
                                browserViewModel.onPageFinished(newUrl, newTitle)
                            },
                            onQuickDownload = { payload ->
                                val vid = DualEngineMetadataResolver.extractVideoId(payload.url)
                                qualityPickerViewModel.prepareQuickDownload(payload) { result ->
                                    result.onSuccess { spec ->
                                        enqueueSpecWithPermissions(
                                            spec,
                                            onQueued = {
                                                notifyQuickResult(
                                                    vid,
                                                    true,
                                                    "Queued: ${spec.title.take(28)}... (${spec.outputExtension.uppercase()})"
                                                )
                                            }
                                        )
                                    }.onFailure { error ->
                                        Timber.w(error, "Quick download failed for %s", payload.url)
                                        notifyQuickResult(vid, false, "Could not queue: ${error.message ?: "unavailable"}")
                                    }
                                }
                            },
                            onCardModeChanged = { mode ->
                                val persisted = when (mode) {
                                    "panel" -> DownloadDefaults.CARD_ACTION_PANEL
                                    "off" -> DownloadDefaults.CARD_ACTION_OFF
                                    else -> DownloadDefaults.CARD_ACTION_QUICK
                                }
                                DownloadDefaults.setCardActionMode(context, persisted)
                                val label = when (persisted) {
                                    DownloadDefaults.CARD_ACTION_PANEL -> "Card buttons: open picker"
                                    DownloadDefaults.CARD_ACTION_OFF -> "Card buttons: off"
                                    else -> "Card buttons: one-tap download"
                                }
                                android.widget.Toast.makeText(context, label, android.widget.Toast.LENGTH_SHORT).show()
                            },
                            onBatchScrollProgress = { loaded, need, done, reason, itemsJson ->
                                val action = channelDownloaderViewModel.onAutoScrollProgress(loaded, need, done, reason, itemsJson)
                                if (done) {
                                    when (action) {
                                        PendingScrollAction.QUEUE -> enqueueChannelSelection()
                                        PendingScrollAction.OPEN_PICKER -> channelDownloaderViewModel.openChoosePicker()
                                        PendingScrollAction.NONE -> Unit
                                    }
                                }
                            }
                        )
                        addJavascriptInterface(jsBridge, "YouDropBridge")

                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                val targetUri = request?.url ?: return super.shouldInterceptRequest(view, request)
                                val targetUrl = targetUri.toString()
                                val host = targetUri.host?.lowercase(java.util.Locale.ROOT).orEmpty()
                                val path = targetUri.path.orEmpty()
                                if ((host == "googlevideo.com" || host.endsWith(".googlevideo.com")) &&
                                    path.contains("/videoplayback")
                                ) {
                                    // Passive read-only observation of live playback pot=/c= params.
                                    runCatching {
                                        WebViewSessionManager.recordNativePlaybackRequest(
                                            pot = targetUri.getQueryParameter("pot"),
                                            clientName = targetUri.getQueryParameter("c")
                                        )
                                    }
                                }
                                if (AdBlockEngine.isAdBlockEnabled.value && AdBlockEngine.shouldBlockRequest(targetUrl)) {
                                    return AdBlockEngine.createEmptyResourceResponse()
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                qualityPickerViewModel.clearDraftsOnPageRefresh()
                                channelDownloaderViewModel.clearDraftsOnPageRefresh()
                                url?.let { browserViewModel.onPageStarted(it) }
                                injectYouDropScripts(view)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                url?.let { browserViewModel.onPageFinished(it, view?.title) }
                                browserViewModel.onNavigationStateChanged(canGoBack(), canGoForward())
                                injectYouDropScripts(view)
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                if (isReload) {
                                    qualityPickerViewModel.clearDraftsOnPageRefresh()
                                    channelDownloaderViewModel.clearDraftsOnPageRefresh()
                                }
                                browserViewModel.onNavigationStateChanged(canGoBack(), canGoForward())
                                url?.let {
                                    browserViewModel.onPageStarted(it)
                                    browserViewModel.onPageFinished(it, view?.title)
                                }
                                injectYouDropScripts(view)
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val targetUri = request?.url ?: return false
                                val host = targetUri.host?.lowercase(java.util.Locale.ROOT) ?: return false
                                val isYouTubeOrGoogle = host == "youtube.com" || host.endsWith(".youtube.com") ||
                                        host == "youtu.be" || host.endsWith(".youtu.be") ||
                                        host == "accounts.google.com" || host == "consent.youtube.com" ||
                                        host == "myaccount.google.com"

                                return if (isYouTubeOrGoogle) {
                                    false
                                } else {
                                    try {
                                        val externalIntent = android.content.Intent(android.content.Intent.ACTION_VIEW, targetUri).apply {
                                            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        view?.context?.startActivity(externalIntent)
                                    } catch (e: Exception) {
                                        Timber.w(e, "Failed to launch external browser for %s", targetUri)
                                    }
                                    true
                                }
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                super.onProgressChanged(view, newProgress)
                                browserViewModel.onProgressChanged(newProgress)
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                super.onReceivedTitle(view, title)
                                browserViewModel.onPageFinished(view?.url.orEmpty(), title)
                            }
                        }

                        val startUrl = if (!initialSharedUrl.isNullOrBlank()) initialSharedUrl else "https://m.youtube.com"
                        loadUrl(startUrl)
                    }
                },
                update = { webView ->
                    webViewInstance = webView
                }
            )

            // Milestone 3: Instant Quality Picker Modal BottomSheet
            QualityPickerBottomSheet(
                viewModel = qualityPickerViewModel,
                onConfirmDownload = { spec ->
                    // Pause video inside WebView immediately to free CDN bandwidth
                    webViewInstance?.evaluateJavascript(
                        "document.querySelectorAll('video').forEach(function(v) { try { v.pause(); } catch(e){} });",
                        null
                    )
                    enqueueSpecWithPermissions(spec)
                },
                onDismiss = {
                    browserViewModel.dismissDownloadTrigger()
                }
            )

            // Channel / Playlist batch downloader sheet (1DM parity, app theme)
            if (channelDownloaderState != null) {
                ChannelDownloaderSheet(
                    viewModel = channelDownloaderViewModel,
                    onQueueRequested = { cur ->
                        val need = cur.rangeNeededCount()
                        val shouldAutoScroll = cur.rangeNeedsAutoLoad() ||
                            (cur.autoScroll && (need == 0 || cur.items.size < need))
                        if (shouldAutoScroll && !cur.isScrolling) {
                            channelDownloaderViewModel.beginAutoScroll(need, PendingScrollAction.QUEUE)
                            webViewInstance?.evaluateJavascript(
                                "if(window.__youdropStartAutoScroll) window.__youdropStartAutoScroll($need);",
                                null
                            )
                        } else {
                            enqueueChannelSelection()
                        }
                    },
                    onOpenPickerRequested = { cur ->
                        val need = cur.rangeNeededCount()
                        val needsScroll = cur.rangeNeedsAutoLoad() ||
                            (cur.autoScroll && (need == 0 || cur.items.size < need))
                        if (needsScroll) {
                            channelDownloaderViewModel.beginAutoScroll(need, PendingScrollAction.OPEN_PICKER)
                            webViewInstance?.evaluateJavascript(
                                "if(window.__youdropStartAutoScroll) window.__youdropStartAutoScroll($need);",
                                null
                            )
                        } else {
                            channelDownloaderViewModel.openChoosePicker()
                        }
                    },
                    onQueueSkippedSelected = { vids ->
                        val spec = channelDownloaderViewModel.buildQueueSpec(onlyVideoIds = vids)
                        if (spec != null) {
                            val confirmation = channelDownloaderViewModel.state.value?.statusMessage
                            enqueueSpecWithPermissions(spec, successMessage = confirmation)
                        }
                    },
                    onStopScroll = {
                        webViewInstance?.evaluateJavascript(
                            "if(window.__youdropStopAutoScroll) window.__youdropStopAutoScroll();",
                            null
                        )
                    },
                    onDismiss = {
                        browserViewModel.dismissDownloadTrigger()
                    }
                )
            }
        }
    }

    // Full-Page Downloads Screen
    if (currentNavScreen == BrowserNavScreen.DOWNLOADS) {
        DownloadsScreen(
            queueRepository = queueRepository,
            onNavigateBack = { currentNavScreen = BrowserNavScreen.BROWSER },
            onOpenUrl = { url ->
                currentNavScreen = BrowserNavScreen.BROWSER
                webViewInstance?.loadUrl(url)
            },
            onOpenFormatPicker = { task ->
                // Open the single-video picker over the Downloads tab so the user can choose
                // fresh options and queue the same video again.
                qualityPickerViewModel.load(
                    DownloadTriggerPayload(
                        url = task.url,
                        itemType = "VIDEO",
                        title = task.title,
                        inlinePlayerJson = null,
                        durationSeconds = task.durationSeconds
                    )
                )
            }
        )
    }

    // Full-Page Settings Screen
    if (currentNavScreen == BrowserNavScreen.SETTINGS) {
        SettingsScreen(
            onNavigateBack = { currentNavScreen = BrowserNavScreen.BROWSER }
        )
    }
    }
}

@Composable
fun BrowserTopBar(
    currentUrl: String,
    isLoading: Boolean,
    progress: Int,
    activeTaskCount: Int,
    onNavigate: (String) -> Unit,
    onOpenQueue: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    val clipboardManager = LocalClipboardManager.current
    var inputText by remember { mutableStateOf("") }
    var isInputFocused by remember { mutableStateOf(false) }

    LaunchedEffect(currentUrl) {
        if (!isInputFocused) {
            inputText = currentUrl
        }
    }

    fun submitSearch() {
        val trimmed = inputText.trim()
        if (trimmed.isNotBlank()) {
            val finalUrl = when {
                trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
                trimmed.contains("youtube.com") || trimmed.contains("youtu.be") -> "https://$trimmed"
                else -> {
                    val encoded = try {
                        URLEncoder.encode(trimmed, "UTF-8")
                    } catch (e: Exception) {
                        trimmed
                    }
                    "https://m.youtube.com/results?search_query=$encoded"
                }
            }
            onNavigate(finalUrl)
            focusManager.clearFocus()
        }
    }

    val theme = AppTheme.colors
    val accent = AppTheme.accent

    Surface(
        color = theme.phoneBg,
        shadowElevation = 1.dp,
        modifier = Modifier.statusBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Item 1: Search / URL Input Box with dynamic accent focus ring
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .background(theme.pillBg, RoundedCornerShape(20.dp))
                        .border(
                            width = 1.5.dp,
                            color = if (isInputFocused) accent.color else Color.Transparent,
                            shape = RoundedCornerShape(20.dp)
                        )
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = if (isInputFocused) accent.color else theme.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (inputText.isEmpty()) {
                                Text(
                                    text = "Search or paste YouTube URL...",
                                    fontSize = 13.sp,
                                    color = theme.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Normal,
                                    color = theme.textPrimary
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isInputFocused = it.isFocused }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (inputText.isNotEmpty()) {
                                IconButton(
                                    onClick = { inputText = "" },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear",
                                        tint = theme.textSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(theme.pillTrackBg)
                                    .clickable {
                                        val clip = clipboardManager.getText()?.text?.trim()
                                        if (!clip.isNullOrBlank()) {
                                            inputText = clip
                                            submitSearch()
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.ContentPaste,
                                        contentDescription = "Paste",
                                        tint = accent.color,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "Paste",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = accent.color
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.width(4.dp))

                // Item 2: Downloads Button (Clean capsule pill when active, standard icon when idle)
                if (activeTaskCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(accent.color.copy(alpha = 0.18f))
                            .clickable(onClick = onOpenQueue)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Downloads",
                                tint = accent.color,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "$activeTaskCount",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent.color
                            )
                        }
                    }
                } else {
                    IconButton(
                        onClick = onOpenQueue,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Download,
                            contentDescription = "Downloads",
                            tint = theme.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // Item 3: Settings Icon Button (borderless, no bg)
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "Settings",
                        tint = theme.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // Thin radiant accent progress indicator when loading
            AnimatedVisibility(
                visible = isLoading,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = accent.color,
                    trackColor = Color.Transparent
                )
            }
        }
    }
}
