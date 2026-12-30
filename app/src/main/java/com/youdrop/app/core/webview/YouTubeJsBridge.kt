package com.youdrop.app.core.webview

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import timber.log.Timber

/**
 * Data payload emitted whenever the user taps an injected Shadow DOM download button
 * or the native Compose Floating Action Button.
 */
data class DownloadTriggerPayload(
    val url: String,
    val itemType: String, // "VIDEO", "PLAYLIST", "CHANNEL"
    val title: String,
    val inlinePlayerJson: String?,
    val durationSeconds: Long = 0L,
    val playlistItemsJson: String? = null,
    /** True when the user requested a one-tap download using persisted defaults. */
    val quick: Boolean = false
)

/**
 * Kotlin-to-JavaScript Interface exposed to the WebView under window.YouDropBridge.
 */
class YouTubeJsBridge(
    private val onDownloadTriggered: (DownloadTriggerPayload) -> Unit,
    private val onPayloadRefreshed: ((DownloadTriggerPayload) -> Unit)? = null,
    private val onUrlChanged: ((String, String) -> Unit)? = null,
    private val onQuickDownload: ((DownloadTriggerPayload) -> Unit)? = null,
    private val onCardModeChanged: ((String) -> Unit)? = null,
    private val onBatchScrollProgress: ((Int, Int, Boolean, String, String) -> Unit)? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onUrlChanged(url: String?, title: String?) {
        if (!url.isNullOrBlank()) {
            mainHandler.post {
                onUrlChanged?.invoke(url, title.orEmpty())
            }
        }
    }

    @JavascriptInterface
    fun onSessionTokens(poToken: String?, visitorData: String?, clientName: String?) {
        Timber.d(
            "YouTubeJsBridge: onSessionTokens received (poToken=%b, visitorData=%b, client=%s)",
            !poToken.isNullOrBlank(),
            !visitorData.isNullOrBlank(),
            clientName ?: "unknown"
        )
        WebViewSessionManager.updateSessionTokens(poToken, visitorData, clientName)
    }

    /**
     * Passively observed `pot=` parameter from a live `googlevideo.com/videoplayback` request or
     * resource timing entry. Recorded under the `gvs` context so it is never mislabeled as player.
     */
    @JavascriptInterface
    fun onVideoPlaybackPot(pot: String?, clientName: String?, source: String?) {
        if (pot.isNullOrBlank()) return
        Timber.d(
            "YouTubeJsBridge: onVideoPlaybackPot received (client=%s, source=%s)",
            clientName ?: "unknown",
            source ?: "videoplayback_js"
        )
        WebViewSessionManager.updateVideoPlaybackPot(
            pot = pot,
            clientName = clientName,
            source = source ?: "videoplayback_js"
        )
    }

    /**
     * Token actively minted in-page via YouTube's WebPoClient (`bevasrs.wpc`).
     * Never logs the raw token value.
     */
    @JavascriptInterface
    fun onPoTokenMinted(context: String?, binding: String?, token: String?, elapsedMs: Long, error: String?) {
        Timber.d(
            "YouTubeJsBridge: onPoTokenMinted (ctx=%s, ok=%b, elapsed=%dms)",
            context ?: "?",
            !token.isNullOrBlank(),
            elapsedMs
        )
        WebViewSessionManager.recordMintedToken(context, binding, token, elapsedMs, error)
    }

    /**
     * Secret-free diagnostic snapshot of passive PO Token observation and read-only WebPoClient
     * availability on the current YouTube page.
     */
    @JavascriptInterface
    fun onPoDiagnostics(
        playerReqs: Int,
        playerReqKinds: String?,
        playerClients: String?,
        reqHasSid: Boolean,
        respHasSid: Boolean,
        respHasPot: Boolean,
        jsPlaybackReqs: Int,
        jsPlaybackHasPot: Boolean,
        jsPlaybackClients: String?,
        bgStHr: String?,
        hasWpc: Boolean,
        wpcPath: String?
    ) {
        WebViewSessionManager.updateJsDiagnostics(
            playerReqs = playerReqs,
            playerReqKinds = playerReqKinds,
            playerClients = playerClients,
            reqHasSid = reqHasSid,
            respHasSid = respHasSid,
            respHasPot = respHasPot,
            jsPlaybackReqs = jsPlaybackReqs,
            jsPlaybackHasPot = jsPlaybackHasPot,
            jsPlaybackClients = jsPlaybackClients,
            bgStHr = bgStHr,
            hasWpc = hasWpc,
            wpcPath = wpcPath
        )
    }

    /**
     * Page chrome state for the native download chip: whether a watch/shorts player is on screen
     * (chip hides so it can never float over the video) and which theme YouTube is using.
     */
    @JavascriptInterface
    fun onPageChromeState(playerVisible: Boolean, isDarkTheme: Boolean) {
        WebViewSessionManager.updatePageChrome(playerVisible, isDarkTheme)
    }

    @JavascriptInterface
    fun onPlayerResponse(videoId: String?, json: String?) {
        if (!videoId.isNullOrBlank() && !json.isNullOrBlank()) {
            Timber.d("YouTubeJsBridge: onPlayerResponse received for videoId: %s (%d bytes)", videoId, json.length)
            WebViewSessionManager.updatePlayerResponse(videoId, json)
            WebViewSessionManager.captureTokensFromPlayerJson(json)
        }
    }

    private fun cleanTriggerUrl(url: String, itemType: String): String =
        if (itemType == "PLAYLIST") {
            val pid = com.youdrop.app.core.extractor.DualEngineMetadataResolver.extractPlaylistId(url)
            if (pid != null) "https://www.youtube.com/playlist?list=$pid" else url
        } else {
            com.youdrop.app.core.extractor.DualEngineMetadataResolver.sanitizeMediaUrl(url)
        }

    @JavascriptInterface
    fun onDownloadClicked(url: String, itemType: String, title: String, inlinePlayerJson: String?, durationSeconds: Long, playlistItemsJson: String?) {
        val cleanUrl = cleanTriggerUrl(url, itemType)
        Timber.i("YouTubeJsBridge: onDownloadClicked [type=%s, cleanUrl=%s, title=%s, dur=%ds, hasPlaylistItems=%b]",
            itemType, cleanUrl, title, durationSeconds, !playlistItemsJson.isNullOrBlank())

        WebViewSessionManager.captureTokensFromPlayerJson(inlinePlayerJson)

        val payload = DownloadTriggerPayload(
            url = cleanUrl,
            itemType = itemType,
            title = title.ifBlank { "YouTube Media" },
            inlinePlayerJson = inlinePlayerJson?.takeIf { it.isNotBlank() },
            durationSeconds = durationSeconds.coerceAtLeast(0L),
            playlistItemsJson = playlistItemsJson?.takeIf { it.isNotBlank() }
        )

        // Post to Main Looper for Compose UI consumption
        mainHandler.post {
            onDownloadTriggered(payload)
        }
    }

    @JavascriptInterface
    fun onDownloadClicked(url: String, itemType: String, title: String, inlinePlayerJson: String?, durationSeconds: Long) {
        onDownloadClicked(url, itemType, title, inlinePlayerJson, durationSeconds, null)
    }

    @JavascriptInterface
    fun onDownloadClicked(url: String, itemType: String, title: String, inlinePlayerJson: String?) {
        onDownloadClicked(url, itemType, title, inlinePlayerJson, 0L, null)
    }

    /**
     * One-tap quick download from an injected card chip (Quick mode) or the in-page quick button.
     * The picker sheet is never opened: native resolves the media and queues persisted defaults.
     */
    @JavascriptInterface
    fun onQuickDownloadClicked(url: String, itemType: String, title: String, inlinePlayerJson: String?, durationSeconds: Long, playlistItemsJson: String?) {
        val cleanUrl = cleanTriggerUrl(url, itemType)
        Timber.i("YouTubeJsBridge: onQuickDownloadClicked [type=%s, cleanUrl=%s, title=%s, dur=%ds]",
            itemType, cleanUrl, title, durationSeconds)

        WebViewSessionManager.captureTokensFromPlayerJson(inlinePlayerJson)

        val payload = DownloadTriggerPayload(
            url = cleanUrl,
            itemType = itemType,
            title = title.ifBlank { "YouTube Media" },
            inlinePlayerJson = inlinePlayerJson?.takeIf { it.isNotBlank() },
            durationSeconds = durationSeconds.coerceAtLeast(0L),
            playlistItemsJson = playlistItemsJson?.takeIf { it.isNotBlank() },
            quick = true
        )

        mainHandler.post {
            onQuickDownload?.invoke(payload)
        }
    }

    @JavascriptInterface
    fun onQuickDownloadClicked(url: String, itemType: String, title: String, inlinePlayerJson: String?, durationSeconds: Long) {
        onQuickDownloadClicked(url, itemType, title, inlinePlayerJson, durationSeconds, null)
    }

    /**
     * Long-press on an injected card chip toggles quick <-> panel in the page. Native persists the
     * choice in DownloadDefaults so Settings and every future page load agree.
     */
    @JavascriptInterface
    fun onBatchScrollProgress(loaded: Int, need: Int, done: Boolean, reason: String?, itemsJson: String?) {
        val safeReason = reason.orEmpty()
        val safeItems = itemsJson.orEmpty()
        mainHandler.post {
            onBatchScrollProgress?.invoke(loaded, need, done, safeReason, safeItems)
        }
    }

    @JavascriptInterface
    fun onCardModeChanged(mode: String?) {
        val clean = mode?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        if (clean != "quick" && clean != "panel" && clean != "off") return
        Timber.i("YouTubeJsBridge: onCardModeChanged mode=%s", clean)
        mainHandler.post {
            onCardModeChanged?.invoke(clean)
        }
    }

    /**
     * Late-arriving fresher player response for a trigger that was already delivered to the UI.
     * Native applies it only while the quality picker is still loading for the same URL, so this
     * can never re-open a dismissed sheet or clobber selections the user already made.
     */
    @JavascriptInterface
    fun onDownloadPayloadRefreshed(url: String, itemType: String, title: String, inlinePlayerJson: String?, durationSeconds: Long, playlistItemsJson: String?) {
        if (inlinePlayerJson.isNullOrBlank()) return
        val cleanUrl = cleanTriggerUrl(url, itemType)
        Timber.d("YouTubeJsBridge: onDownloadPayloadRefreshed [type=%s, cleanUrl=%s, %d bytes]", itemType, cleanUrl, inlinePlayerJson.length)
        WebViewSessionManager.captureTokensFromPlayerJson(inlinePlayerJson)

        val payload = DownloadTriggerPayload(
            url = cleanUrl,
            itemType = itemType,
            title = title.ifBlank { "YouTube Media" },
            inlinePlayerJson = inlinePlayerJson,
            durationSeconds = durationSeconds.coerceAtLeast(0L),
            playlistItemsJson = playlistItemsJson?.takeIf { it.isNotBlank() }
        )
        mainHandler.post {
            onPayloadRefreshed?.invoke(payload)
        }
    }

    @JavascriptInterface
    fun onFabPayloadReady(url: String, title: String, videoId: String?, json: String?, playlistItemsJson: String?) {
        if (!videoId.isNullOrBlank() && !json.isNullOrBlank()) {
            Timber.i("YouTubeJsBridge: onFabPayloadReady for video %s (%d bytes)", videoId, json.length)
            WebViewSessionManager.updatePlayerResponse(videoId, json)
            WebViewSessionManager.captureTokensFromPlayerJson(json)
        }
        val isPlaylist = url.contains("list=") || url.contains("/playlist")
        val cleanUrl = if (isPlaylist) {
            val pid = com.youdrop.app.core.extractor.DualEngineMetadataResolver.extractPlaylistId(url)
            if (pid != null) "https://www.youtube.com/playlist?list=$pid" else url
        } else {
            com.youdrop.app.core.extractor.DualEngineMetadataResolver.sanitizeMediaUrl(url)
        }

        val isChannel = url.contains("/@") || url.contains("/channel/") || url.contains("/c/") || url.contains("/user/")
        val effectiveType = when {
            isPlaylist -> "PLAYLIST"
            !videoId.isNullOrBlank() -> "VIDEO"
            isChannel -> "CHANNEL"
            else -> "PAGE"
        }
        Timber.i("YouTubeJsBridge: onFabPayloadReady [type=%s, cleanUrl=%s, hasPlaylistItems=%b]",
            effectiveType, cleanUrl, !playlistItemsJson.isNullOrBlank())

        val payload = DownloadTriggerPayload(
            url = cleanUrl,
            itemType = effectiveType,
            title = title.ifBlank { "YouTube Media" },
            inlinePlayerJson = json?.takeIf { it.isNotBlank() },
            playlistItemsJson = playlistItemsJson?.takeIf { it.isNotBlank() }
        )
        mainHandler.post {
            onDownloadTriggered(payload)
        }
    }

    @JavascriptInterface
    fun onFabPayloadReady(url: String, title: String, videoId: String?, json: String?) {
        onFabPayloadReady(url, title, videoId, json, null)
    }
}
