package com.youdrop.app.core.webview

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileWriter
import java.util.Locale

/**
 * Thread-safe singleton managing live YouTube WebView session state:
 * 1. BotGuard poToken & visitorData captured from intercepted /youtubei/v1/player calls.
 * 2. In-memory window.ytInitialPlayerResponse JSON for <50ms Tier 1 format extraction.
 * 3. Netscape cookies.txt exporter for downstream yt-dlp execution workers.
 */
object WebViewSessionManager {

    data class SessionTokens(
        val poToken: String? = null,
        val poTokenClient: String? = null,
        val visitorData: String? = null,
        val updatedAt: Long = 0L
    ) {
        val isValid: Boolean get() = !poToken.isNullOrBlank() || !visitorData.isNullOrBlank()
    }

    data class WatchPageMetadata(
        val videoId: String,
        val playerResponseJson: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    /**
     * Chrome state reported by the page itself: whether a watch/shorts player currently occupies
     * the viewport, and whether YouTube is rendering its dark theme. The native download chip uses
     * both so it can match the page and stay off the video.
     */
    data class PageChrome(
        val playerVisible: Boolean = false,
        val isDarkTheme: Boolean = true
    )

    private val _sessionTokens = MutableStateFlow(SessionTokens())
    val sessionTokens: StateFlow<SessionTokens> = _sessionTokens.asStateFlow()

    private val _latestWatchMetadata = MutableStateFlow<WatchPageMetadata?>(null)
    val latestWatchMetadata: StateFlow<WatchPageMetadata?> = _latestWatchMetadata.asStateFlow()

    private val _pageChrome = MutableStateFlow(PageChrome())
    val pageChrome: StateFlow<PageChrome> = _pageChrome.asStateFlow()

    fun updatePageChrome(playerVisible: Boolean, isDarkTheme: Boolean) {
        val next = PageChrome(playerVisible = playerVisible, isDarkTheme = isDarkTheme)
        if (_pageChrome.value != next) {
            _pageChrome.value = next
        }
    }

    private const val PREFS_NAME = "youdrop_session_tokens"
    private const val KEY_PO_TOKEN = "po_token"
    private const val KEY_PO_CLIENT = "po_client"
    private const val KEY_PO_CONTEXT = "po_context"
    private const val KEY_PO_SOURCE = "po_source"
    private const val KEY_PO_CAPTURED_AT = "po_captured_at"
    private const val KEY_GVS_PO_TOKEN = "gvs_po_token"
    private const val KEY_GVS_PO_CLIENT = "gvs_po_client"
    private const val KEY_GVS_PO_SOURCE = "gvs_po_source"
    private const val KEY_GVS_PO_CAPTURED_AT = "gvs_po_captured_at"
    private const val KEY_VISITOR_DATA = "visitor_data"

    data class PoCaptureDiag(
        val playerReqs: Int = 0,
        val playerReqKinds: String = "-",
        val playerClients: String = "-",
        val reqHasSid: Boolean = false,
        val respHasSid: Boolean = false,
        val respHasPot: Boolean = false,
        val jsPlaybackReqs: Int = 0,
        val jsPlaybackHasPot: Boolean = false,
        val jsPlaybackClients: String = "-",
        val nativePlaybackReqs: Int = 0,
        val nativePlaybackHasPot: Boolean = false,
        val nativePlaybackClients: String = "-",
        val bgStHr: String = "?",
        val hasWpc: Boolean = false,
        val wpcPath: String = "none"
    )

    private const val MAX_MINTED_PLAYER_TOKENS = 32
    private const val MINTED_TOKEN_MAX_AGE_MS = 6L * 3600L * 1000L

    private data class MintedTokenEntry(
        val token: String,
        val client: String,
        val capturedAtMs: Long
    )

    private val diagLock = Any()
    private val nativePlaybackClientSet = LinkedHashSet<String>()
    private val mintedPlayerTokens = object : LinkedHashMap<String, MintedTokenEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MintedTokenEntry>?): Boolean =
            size > MAX_MINTED_PLAYER_TOKENS
    }

    @Volatile
    private var poMintOkCount: Int = 0

    @Volatile
    private var poMintErrCount: Int = 0

    @Volatile
    private var poMintLastSummary: String = "none"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var currentPoToken: String? = null
        private set

    /** yt-dlp client key that emitted the intercepted /youtubei/v1/player request (web, mweb, ...). */
    @Volatile
    var currentPoTokenClient: String? = null
        private set

    /** Context of [currentPoToken]: "player" (serviceIntegrityDimensions) or "gvs" (videoplayback pot=). */
    @Volatile
    var currentPoTokenContext: String? = null
        private set

    /** Where [currentPoToken] was observed (e.g. player_req, player_resp, videoplayback_native). */
    @Volatile
    var currentPoTokenSource: String? = null
        private set

    @Volatile
    var currentPoTokenCapturedAt: Long = 0L
        private set

    @Volatile
    var currentPlayerPoToken: String? = null
        private set

    @Volatile
    var currentPlayerPoTokenClient: String? = null
        private set

    @Volatile
    var currentPlayerPoTokenSource: String? = null
        private set

    @Volatile
    var currentPlayerPoTokenCapturedAt: Long = 0L
        private set

    @Volatile
    var currentGvsPoToken: String? = null
        private set

    @Volatile
    var currentGvsPoTokenClient: String? = null
        private set

    @Volatile
    var currentGvsPoTokenSource: String? = null
        private set

    @Volatile
    var currentGvsPoTokenCapturedAt: Long = 0L
        private set

    @Volatile
    var currentVisitorData: String? = null
        private set

    @Volatile
    var poCaptureDiag: PoCaptureDiag = PoCaptureDiag()
        private set

    @Volatile
    var latestVideoId: String? = null
        private set

    @Volatile
    var latestPlayerResponseJson: String? = null
        private set

    /**
     * Restores previously captured tokens. Without this a WorkManager delay / activity recreation
     * could leave the in-memory token empty at execution time and silently disable native direct
     * downloads even though the page had already captured a valid token.
     */
    fun init(context: Context) {
        val application = context.applicationContext
        appContext = application
        try {
            val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val storedPo = prefs.getString(KEY_PO_TOKEN, null)?.takeIf { it.isNotBlank() }
            val storedClient = prefs.getString(KEY_PO_CLIENT, null)?.takeIf { it.isNotBlank() }
            val storedContext = prefs.getString(KEY_PO_CONTEXT, null)?.takeIf { it.isNotBlank() }
            val storedSource = prefs.getString(KEY_PO_SOURCE, null)?.takeIf { it.isNotBlank() }
            val storedAt = prefs.getLong(KEY_PO_CAPTURED_AT, 0L)
            val storedGvsPo = prefs.getString(KEY_GVS_PO_TOKEN, null)?.takeIf { it.isNotBlank() }
            val storedGvsClient = prefs.getString(KEY_GVS_PO_CLIENT, null)?.takeIf { it.isNotBlank() }
            val storedGvsSource = prefs.getString(KEY_GVS_PO_SOURCE, null)?.takeIf { it.isNotBlank() }
            val storedGvsAt = prefs.getLong(KEY_GVS_PO_CAPTURED_AT, 0L)
            val storedVisitor = prefs.getString(KEY_VISITOR_DATA, null)?.takeIf { it.isNotBlank() }

            if (currentPlayerPoToken.isNullOrBlank() && storedPo != null && (storedContext == null || storedContext == "player")) {
                currentPlayerPoToken = storedPo
                currentPlayerPoTokenClient = storedClient ?: "web"
                currentPlayerPoTokenSource = storedSource ?: "persisted"
                currentPlayerPoTokenCapturedAt = storedAt
            }
            if (currentGvsPoToken.isNullOrBlank() && storedGvsPo != null) {
                currentGvsPoToken = storedGvsPo
                currentGvsPoTokenClient = storedGvsClient ?: "mweb"
                currentGvsPoTokenSource = storedGvsSource ?: "persisted"
                currentGvsPoTokenCapturedAt = storedGvsAt
            } else if (currentGvsPoToken.isNullOrBlank() && storedPo != null && storedContext == "gvs") {
                currentGvsPoToken = storedPo
                currentGvsPoTokenClient = storedClient ?: "mweb"
                currentGvsPoTokenSource = storedSource ?: "persisted"
                currentGvsPoTokenCapturedAt = storedAt
            }
            if (currentVisitorData.isNullOrBlank() && storedVisitor != null) {
                currentVisitorData = storedVisitor
            }
            syncEffectivePoToken()
            if (!currentPoToken.isNullOrBlank() || !currentVisitorData.isNullOrBlank()) {
                _sessionTokens.value = SessionTokens(
                    poToken = currentPoToken,
                    poTokenClient = currentPoTokenClient,
                    visitorData = currentVisitorData,
                    updatedAt = currentPoTokenCapturedAt
                )
            }
        } catch (e: Exception) {
            Timber.w(e, "WebViewSessionManager: Could not restore persisted tokens")
        }
    }

    private fun normalizeClientKey(raw: String?): String? = raw
        ?.trim()
        ?.lowercase(Locale.US)
        ?.takeIf { it.matches(Regex("[a-z0-9_]{2,32}")) }
        ?.let { key -> if (key == "tvhtml5") "tv" else key }

    private fun sanitizeDiagToken(raw: String?, maxLen: Int = 64): String {
        val cleaned = raw
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9_,.:+?-]"), "")
            .orEmpty()
        return if (cleaned.isBlank()) "-" else cleaned.take(maxLen)
    }

    private fun syncEffectivePoToken() {
        val player = currentPlayerPoToken
        val gvs = currentGvsPoToken
        if (!player.isNullOrBlank()) {
            currentPoToken = player
            currentPoTokenClient = currentPlayerPoTokenClient
            currentPoTokenContext = "player"
            currentPoTokenSource = currentPlayerPoTokenSource
            currentPoTokenCapturedAt = currentPlayerPoTokenCapturedAt
        } else if (!gvs.isNullOrBlank()) {
            currentPoToken = gvs
            currentPoTokenClient = currentGvsPoTokenClient
            currentPoTokenContext = "gvs"
            currentPoTokenSource = currentGvsPoTokenSource
            currentPoTokenCapturedAt = currentGvsPoTokenCapturedAt
        }
    }

    private fun ageSeconds(capturedAt: Long, hasToken: Boolean): Long {
        if (!hasToken || capturedAt <= 0L) return -1L
        return ((System.currentTimeMillis() - capturedAt) / 1000L).coerceAtLeast(0L)
    }

    /** Age of the captured PO token in seconds, or -1 when unavailable/unknown. */
    fun poTokenAgeSeconds(): Long =
        ageSeconds(currentPoTokenCapturedAt, !currentPoToken.isNullOrBlank())

    fun playerPoTokenAgeSeconds(): Long =
        ageSeconds(currentPlayerPoTokenCapturedAt, !currentPlayerPoToken.isNullOrBlank())

    fun gvsPoTokenAgeSeconds(): Long =
        ageSeconds(currentGvsPoTokenCapturedAt, !currentGvsPoToken.isNullOrBlank())

    /**
     * Records a token actively minted via the page's WebPoClient (`bevasrs.wpc`).
     * `gvs` tokens are bound to `visitorData` (session-scoped); `player` tokens are bound to
     * the 11-char `videoId` (cached per video). Both belong to the `mweb` WebPO platform.
     */
    fun recordMintedToken(
        context: String?,
        binding: String?,
        token: String?,
        elapsedMs: Long,
        error: String?
    ) {
        val cleanCtx = if (context?.trim()?.lowercase(Locale.US) == "gvs") "gvs" else "player"
        val cleanBinding = binding?.trim().orEmpty()
        val isVideoBinding = cleanCtx == "player" && cleanBinding.matches(Regex("[A-Za-z0-9_-]{11}"))
        val bindingLabel = when {
            isVideoBinding -> "vid=$cleanBinding"
            cleanCtx == "gvs" -> "visitor"
            else -> "session"
        }
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        val cleanToken = token?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

        if (cleanToken == null) {
            val safeErr = error
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.take(80)
                ?.takeIf { it.isNotBlank() }
                ?: "empty"
            synchronized(diagLock) {
                poMintErrCount++
                poMintLastSummary = "err ctx=$cleanCtx $bindingLabel ${safeElapsed}ms reason=$safeErr"
            }
            Timber.w("WebViewSessionManager: PO mint failed (%s)", poMintLastSummary)
            return
        }

        val now = System.currentTimeMillis()
        if (isVideoBinding) {
            synchronized(diagLock) {
                mintedPlayerTokens[cleanBinding] = MintedTokenEntry(cleanToken, "mweb", now)
            }
        }
        synchronized(diagLock) {
            poMintOkCount++
            poMintLastSummary = "ok ctx=$cleanCtx $bindingLabel ${safeElapsed}ms len=${cleanToken.length}"
        }
        updateSessionTokensInternal(
            poToken = cleanToken,
            visitorData = null,
            clientName = "mweb",
            context = cleanCtx,
            source = "wpc_mint"
        )
    }

    /** Returns a per-video minted player token when available and fresh, else the latest player token. */
    fun getPlayerPoTokenFor(videoId: String?): String? {
        val now = System.currentTimeMillis()
        if (!videoId.isNullOrBlank()) {
            val entry = synchronized(diagLock) { mintedPlayerTokens[videoId] }
            if (entry != null && (now - entry.capturedAtMs) <= MINTED_TOKEN_MAX_AGE_MS) {
                return entry.token
            }
        }
        return currentPlayerPoToken?.takeIf { it.isNotBlank() }
    }

    /** Returns the client key associated with [getPlayerPoTokenFor]. */
    fun getPlayerPoClientFor(videoId: String?): String? {
        val now = System.currentTimeMillis()
        if (!videoId.isNullOrBlank()) {
            val entry = synchronized(diagLock) { mintedPlayerTokens[videoId] }
            if (entry != null && (now - entry.capturedAtMs) <= MINTED_TOKEN_MAX_AGE_MS) {
                return entry.client
            }
        }
        return currentPlayerPoTokenClient
    }

    /** Returns the session GVS PO Token if present and fresh. */
    fun getGvsPoToken(): String? {
        val token = currentGvsPoToken?.takeIf { it.isNotBlank() } ?: return null
        val capturedAt = currentGvsPoTokenCapturedAt
        if (capturedAt > 0L && (System.currentTimeMillis() - capturedAt) > MINTED_TOKEN_MAX_AGE_MS) {
            return null
        }
        return token
    }

    fun hasAnyPoTokenFor(videoId: String?): Boolean =
        !getPlayerPoTokenFor(videoId).isNullOrBlank() ||
            !getGvsPoToken().isNullOrBlank() ||
            !currentPoToken.isNullOrBlank()

    /**
     * Appends `&pot=<gvsToken>` onto a direct `googlevideo.com` URL if it does not already carry
     * one. Never touches non-googlevideo URLs or blank tokens.
     */
    fun appendPotToStreamUrl(url: String, gvsToken: String?): String {
        val cleanToken = gvsToken?.trim()?.takeIf { it.isNotBlank() } ?: return url
        val parsed = url.toHttpUrlOrNull() ?: return url
        val host = parsed.host.lowercase(Locale.ROOT)
        if (host != "googlevideo.com" && !host.endsWith(".googlevideo.com")) return url
        if (!parsed.queryParameter("pot").isNullOrBlank()) return url
        return parsed.newBuilder().setQueryParameter("pot", cleanToken).build().toString()
    }

    fun formatMintSummary(): String {
        val cachedCount = synchronized(diagLock) { mintedPlayerTokens.size }
        return "ok=$poMintOkCount err=$poMintErrCount cachedVideos=$cachedCount last=[$poMintLastSummary]"
    }

    fun updateSessionTokens(poToken: String?, visitorData: String?, clientName: String? = null) {
        updateSessionTokensInternal(
            poToken = poToken,
            visitorData = visitorData,
            clientName = clientName,
            context = "player",
            source = "player"
        )
    }

    fun updateVideoPlaybackPot(pot: String?, clientName: String?, source: String = "videoplayback_js") {
        val cleanPot = pot?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ?: return
        val cleanClient = normalizeClientKey(clientName) ?: currentGvsPoTokenClient ?: "mweb"
        val cleanSource = sanitizeDiagToken(source, 32).takeUnless { it == "-" } ?: "videoplayback_js"
        updateSessionTokensInternal(
            poToken = cleanPot,
            visitorData = null,
            clientName = cleanClient,
            context = "gvs",
            source = cleanSource
        )
    }

    private fun updateSessionTokensInternal(
        poToken: String?,
        visitorData: String?,
        clientName: String?,
        context: String,
        source: String
    ) {
        val cleanPoToken = poToken?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        val cleanVisitorData = visitorData?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        val cleanClient = normalizeClientKey(clientName)
        val cleanContext = if (context == "gvs") "gvs" else "player"
        val cleanSource = sanitizeDiagToken(source, 32).takeUnless { it == "-" } ?: cleanContext

        val now = System.currentTimeMillis()
        var playerChanged = false
        var gvsChanged = false
        var visitorChanged = false

        if (cleanPoToken != null) {
            if (cleanContext == "gvs") {
                val resolvedClient = cleanClient ?: currentGvsPoTokenClient ?: "mweb"
                if (cleanPoToken != currentGvsPoToken ||
                    resolvedClient != currentGvsPoTokenClient ||
                    cleanSource != currentGvsPoTokenSource ||
                    (now - currentGvsPoTokenCapturedAt) > 60_000L
                ) {
                    currentGvsPoToken = cleanPoToken
                    currentGvsPoTokenClient = resolvedClient
                    currentGvsPoTokenSource = cleanSource
                    currentGvsPoTokenCapturedAt = now
                    gvsChanged = true
                }
            } else {
                // A page response can omit context.client.clientName even when it carries a valid
                // serviceIntegrityDimensions.poToken. Keep the token instead of dropping it; the
                // WebView's player request is WEB unless a more specific client was observed.
                val resolvedClient = cleanClient ?: currentPlayerPoTokenClient ?: "web"
                if (cleanPoToken != currentPlayerPoToken ||
                    resolvedClient != currentPlayerPoTokenClient ||
                    cleanSource != currentPlayerPoTokenSource ||
                    (now - currentPlayerPoTokenCapturedAt) > 60_000L
                ) {
                    currentPlayerPoToken = cleanPoToken
                    currentPlayerPoTokenClient = resolvedClient
                    currentPlayerPoTokenSource = cleanSource
                    currentPlayerPoTokenCapturedAt = now
                    playerChanged = true
                }
            }
        }
        if (cleanVisitorData != null && cleanVisitorData != currentVisitorData) {
            currentVisitorData = cleanVisitorData
            visitorChanged = true
        }

        if (!playerChanged && !gvsChanged && !visitorChanged) {
            return
        }

        syncEffectivePoToken()
        _sessionTokens.value = SessionTokens(
            poToken = currentPoToken,
            poTokenClient = currentPoTokenClient,
            visitorData = currentVisitorData,
            updatedAt = now
        )

        try {
            appContext?.let { ctx ->
                val editor = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                if (playerChanged) {
                    editor.putString(KEY_PO_TOKEN, currentPlayerPoToken)
                    editor.putString(KEY_PO_CLIENT, currentPlayerPoTokenClient)
                    editor.putString(KEY_PO_CONTEXT, "player")
                    editor.putString(KEY_PO_SOURCE, currentPlayerPoTokenSource)
                    editor.putLong(KEY_PO_CAPTURED_AT, currentPlayerPoTokenCapturedAt)
                }
                if (gvsChanged) {
                    editor.putString(KEY_GVS_PO_TOKEN, currentGvsPoToken)
                    editor.putString(KEY_GVS_PO_CLIENT, currentGvsPoTokenClient)
                    editor.putString(KEY_GVS_PO_SOURCE, currentGvsPoTokenSource)
                    editor.putLong(KEY_GVS_PO_CAPTURED_AT, currentGvsPoTokenCapturedAt)
                }
                if (visitorChanged) {
                    editor.putString(KEY_VISITOR_DATA, currentVisitorData)
                }
                editor.apply()
            }
        } catch (_: Exception) {
        }

        Timber.d(
            "WebViewSessionManager: Tokens updated | ctx=%s src=%s poToken=%s client=%s visitorData=%s",
            cleanContext,
            cleanSource,
            if (!currentPoToken.isNullOrBlank()) "yes" else "no",
            currentPoTokenClient ?: "none",
            if (!currentVisitorData.isNullOrBlank()) "yes" else "no"
        )
    }

    /**
     * Passively inspects a live `googlevideo.com/videoplayback` request URL seen by WebView's
     * `shouldInterceptRequest`. Read-only and secret-free in diagnostics; deduplicates updates.
     */
    fun recordNativePlaybackRequest(pot: String?, clientName: String?) {
        val cleanClient = normalizeClientKey(clientName)
        val hasPot = !pot.isNullOrBlank()
        synchronized(diagLock) {
            if (cleanClient != null && nativePlaybackClientSet.size < 6) {
                nativePlaybackClientSet.add(cleanClient)
            }
            val current = poCaptureDiag
            val clientsLabel = if (nativePlaybackClientSet.isEmpty()) "-" else nativePlaybackClientSet.joinToString(",")
            val nextReqs = (current.nativePlaybackReqs + 1).coerceAtMost(999_999)
            val nextHasPot = current.nativePlaybackHasPot || hasPot
            if (nextReqs != current.nativePlaybackReqs ||
                nextHasPot != current.nativePlaybackHasPot ||
                clientsLabel != current.nativePlaybackClients
            ) {
                poCaptureDiag = current.copy(
                    nativePlaybackReqs = nextReqs,
                    nativePlaybackHasPot = nextHasPot,
                    nativePlaybackClients = clientsLabel
                )
            }
        }
        if (hasPot) {
            updateVideoPlaybackPot(pot, cleanClient, source = "videoplayback_native")
        }
    }

    /** Updates the secret-free passive capture diagnostic counters reported by injected JS. */
    fun updateJsDiagnostics(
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
        val cleanBg = when (bgStHr?.trim()?.lowercase(Locale.US)) {
            "true", "1", "yes" -> "yes"
            "false", "0", "no" -> "no"
            else -> "?"
        }
        synchronized(diagLock) {
            val current = poCaptureDiag
            poCaptureDiag = current.copy(
                playerReqs = playerReqs.coerceAtLeast(0),
                playerReqKinds = sanitizeDiagToken(playerReqKinds, 32),
                playerClients = sanitizeDiagToken(playerClients, 64),
                reqHasSid = current.reqHasSid || reqHasSid,
                respHasSid = current.respHasSid || respHasSid,
                respHasPot = current.respHasPot || respHasPot,
                jsPlaybackReqs = jsPlaybackReqs.coerceAtLeast(0),
                jsPlaybackHasPot = current.jsPlaybackHasPot || jsPlaybackHasPot,
                jsPlaybackClients = sanitizeDiagToken(jsPlaybackClients, 64),
                bgStHr = cleanBg,
                hasWpc = hasWpc,
                wpcPath = sanitizeDiagToken(wpcPath, 24).takeUnless { it == "-" } ?: "none"
            )
        }
    }

    fun formatDiagnosticsSummary(): String {
        val d = poCaptureDiag
        return "playerReqs=${d.playerReqs}(${d.playerReqKinds}) clients=${d.playerClients} " +
            "reqSid=${if (d.reqHasSid) "yes" else "no"} respSid=${if (d.respHasSid) "yes" else "no"} " +
            "respPot=${if (d.respHasPot) "yes" else "no"} " +
            "jsPlay=${d.jsPlaybackReqs}(pot=${if (d.jsPlaybackHasPot) "yes" else "no"},c=${d.jsPlaybackClients}) " +
            "natPlay=${d.nativePlaybackReqs}(pot=${if (d.nativePlaybackHasPot) "yes" else "no"},c=${d.nativePlaybackClients}) " +
            "bgStHr=${d.bgStHr} wpc=${if (d.hasWpc) "yes" else "no"}(${d.wpcPath})"
    }

    /**
     * Extracts BotGuard tokens from a player response JSON without touching network state.
     * VISIONOS responses can be minted without a player request carrying serviceIntegrityDimensions,
     * so parsing the JSON we already hold is the cheapest way to keep native direct downloads
     * armed. Falls back to the stream URLs' `pot=` query parameter when present.
     */
    fun captureTokensFromPlayerJson(rawJson: String?, fallbackClient: String? = null) {
        if (rawJson.isNullOrBlank()) return
        try {
            val root = JSONObject(rawJson)
            var poToken = root.optJSONObject("serviceIntegrityDimensions")
                ?.optString("poToken")
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            var poContext = "player"
            var poSource = if (fallbackClient != null) "player_json_${fallbackClient.lowercase(Locale.US)}" else "player_json"
            val visitorData = root.optJSONObject("responseContext")
                ?.optString("visitorData")
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                ?: root.optJSONObject("context")
                    ?.optJSONObject("client")
                    ?.optString("visitorData")
                    ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            val clientName = root.optJSONObject("context")
                ?.optJSONObject("client")
                ?.optString("clientName")
                ?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                ?: fallbackClient

            if (poToken.isNullOrBlank()) {
                val streaming = root.optJSONObject("streamingData")
                val arrays = listOfNotNull(
                    streaming?.optJSONArray("adaptiveFormats"),
                    streaming?.optJSONArray("formats")
                )
                outer@ for (formats in arrays) {
                    for (i in 0 until formats.length()) {
                        val url = formats.optJSONObject(i)?.optString("url").orEmpty()
                        if (url.isBlank()) continue
                        val parsed = try {
                            Uri.parse(url)
                        } catch (_: Exception) {
                            null
                        }
                        val pot = parsed?.getQueryParameter("pot")
                        if (!pot.isNullOrBlank()) {
                            poToken = pot
                            poContext = "gvs"
                            poSource = "format_url"
                            break@outer
                        }
                    }
                }
            }

            if (!poToken.isNullOrBlank() || !visitorData.isNullOrBlank()) {
                updateSessionTokensInternal(poToken, visitorData, clientName, poContext, poSource)
            }
        } catch (_: Exception) {
        }
    }

    fun updatePlayerResponse(videoId: String, playerJson: String) {
        if (videoId.isBlank() || playerJson.isBlank()) return

        latestVideoId = videoId
        latestPlayerResponseJson = playerJson
        _latestWatchMetadata.value = WatchPageMetadata(videoId, playerJson)

        Timber.d("WebViewSessionManager: Cached watch page metadata for videoId=%s", videoId)
    }

    fun getExtractorArgs(videoId: String? = null): String? {
        val playerPo = getPlayerPoTokenFor(videoId)
        val playerClient = getPlayerPoClientFor(videoId)
        val gvsPo = getGvsPoToken()
        val gvsClient = currentGvsPoTokenClient
        val visitor = currentVisitorData

        if (playerPo.isNullOrBlank() && gvsPo.isNullOrBlank() && visitor.isNullOrBlank()) return null

        val parts = mutableListOf<String>()
        if (!playerPo.isNullOrBlank() && !playerClient.isNullOrBlank()) {
            // Tokens from serviceIntegrityDimensions or WebPoClient videoId binding are PLAYER tokens.
            parts.add("po_token=$playerClient.player+$playerPo")
        }
        if (!gvsPo.isNullOrBlank() && !gvsClient.isNullOrBlank()) {
            // Tokens from videoplayback pot= or WebPoClient visitorData binding are GVS tokens.
            parts.add("po_token=$gvsClient.gvs+$gvsPo")
        }
        if (!visitor.isNullOrBlank()) {
            parts.add("visitor_data=$visitor")
        }
        if (parts.isEmpty()) return null
        return "youtube:" + parts.joinToString(";")
    }

    /**
     * Reads live cookies from CookieManager and writes a strictly formatted
     * Netscape HTTP Cookie File for Python's http.cookiejar.MozillaCookieJar.
     */
    fun exportCookiesToNetscapeFile(context: Context): File? {
        return try {
            val cookieManager = CookieManager.getInstance()
            val mYtCookies = cookieManager.getCookie("https://m.youtube.com").orEmpty()
            val ytCookies = cookieManager.getCookie("https://www.youtube.com").orEmpty()

            val cookieMap = mutableMapOf<String, String>()

            fun parseCookies(raw: String) {
                if (raw.isBlank()) return
                raw.split(";").forEach { item ->
                    val trimmed = item.trim()
                    val eqIdx = trimmed.indexOf('=')
                    if (eqIdx > 0) {
                        val key = trimmed.substring(0, eqIdx).trim()
                        val value = trimmed.substring(eqIdx + 1).trim()
                        // Filter out keys or values containing illegal control characters
                        if (key.isNotEmpty() && !key.contains(" ") && !key.contains("\t") && !key.contains("\n") && !value.contains("\n")) {
                            cookieMap[key] = value
                        }
                    }
                }
            }

            parseCookies(ytCookies)
            parseCookies(mYtCookies)

            if (cookieMap.isEmpty()) {
                Timber.w("No valid cookies found in CookieManager for YouTube")
                return null
            }

            val cookiesFile = File(context.noBackupFilesDir, "cookies.txt")
            FileWriter(cookiesFile, false).use { writer ->
                // Exact Python MozillaCookieJar header specification
                writer.write("# Netscape HTTP Cookie File\n")
                writer.write("# https://curl.se/docs/http-cookies.html\n\n")

                // Far future expiration: 1 year from now
                val expiry = (System.currentTimeMillis() / 1000L) + (365L * 24 * 3600)

                for ((name, value) in cookieMap) {
                    // Strict 7 tab-separated columns:
                    // 1: domain (.youtube.com)
                    // 2: flag (TRUE)
                    // 3: path (/)
                    // 4: secure (TRUE)
                    // 5: expiration (epoch seconds)
                    // 6: name
                    // 7: value
                    writer.write(".youtube.com\tTRUE\t/\tTRUE\t$expiry\t$name\t$value\n")
                }
            }

            Timber.i("Exported %d clean Netscape cookies to %s", cookieMap.size, cookiesFile.absolutePath)
            cookiesFile
        } catch (e: Exception) {
            Timber.e(e, "Failed to export Netscape cookies file")
            null
        }
    }
}
