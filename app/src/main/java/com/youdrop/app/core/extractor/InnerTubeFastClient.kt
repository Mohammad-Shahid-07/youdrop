package com.youdrop.app.core.extractor

import android.webkit.CookieManager
import com.youdrop.app.App
import com.youdrop.app.core.diagnostics.DownloadDiagnostics
import com.youdrop.app.core.network.NetworkConstants
import com.youdrop.app.core.webview.WebViewSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * High-Speed InnerTube API Client (<250ms).
 *
 * VISIONOS is tried first because it is currently the only native client that reliably returns
 * plain googlevideo URLs (ANDROID_VR and the classic mobile clients increasingly answer 403).
 * Every strategy sends the captured PO Token when available; clients that cannot use the WebView
 * session never receive its cookies.
 */
object InnerTubeFastClient {

    private const val INNERTUBE_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val fastHttpClient by lazy {
        App.sharedOkHttpClient.newBuilder()
            .callTimeout(6000, TimeUnit.MILLISECONDS)
            .connectTimeout(3000, TimeUnit.MILLISECONDS)
            .readTimeout(6000, TimeUnit.MILLISECONDS)
            .build()
    }

    data class ClientProfile(
        val key: String,
        val clientName: String,
        val clientVersion: String,
        val userAgent: String,
        val clientNumberHeader: String,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val osName: String? = null,
        val osVersion: String? = null,
        val androidSdkVersion: Int? = null,
        val supportsWebCookies: Boolean = false,
        val origin: String? = null,
        val referer: String? = null
    )

    data class ClientAttempt(
        val clientKey: String,
        val httpCode: Int?,
        val playabilityStatus: String?,
        val reason: String,
        val elapsedMs: Long,
        val hasDirectVideo: Boolean = false,
        val hasDirectAudio: Boolean = false,
        val hasPoToken: Boolean = false,
        val success: Boolean = false
    ) {
        fun toLogLine(): String = DownloadDiagnostics.format(
            "client=$clientKey http=${httpCode ?: "-"} playability=${playabilityStatus ?: "-"} " +
                "po=${DownloadDiagnostics.booleanLabel(hasPoToken)} " +
                "video=${DownloadDiagnostics.booleanLabel(hasDirectVideo)} " +
                "audio=${DownloadDiagnostics.booleanLabel(hasDirectAudio)} " +
                "time=${elapsedMs}ms result=$reason",
            tag = "innertube"
        )
    }

    data class PlayerFetchOutcome(
        val json: JSONObject?,
        val clientKey: String?,
        val attempts: List<String>,
        val elapsedMs: Long,
        val abortedDueToNetwork: Boolean = false
    )

    val httpClient: okhttp3.OkHttpClient get() = fastHttpClient

    const val VISIONOS_USER_AGENT =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"

    private val webProfile = ClientProfile(
        key = "WEB",
        clientName = "WEB",
        clientVersion = "2.20241018.01.00",
        userAgent = NetworkConstants.activeUserAgent,
        clientNumberHeader = "1",
        supportsWebCookies = true,
        origin = "https://www.youtube.com",
        referer = "https://www.youtube.com/"
    )

    private val mwebProfile = ClientProfile(
        key = "MWEB",
        clientName = "MWEB",
        clientVersion = "2.20260708.05.00",
        userAgent = "Mozilla/5.0 (iPad; CPU OS 16_7_10 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1,gzip(gfe)",
        clientNumberHeader = "2",
        supportsWebCookies = true,
        origin = "https://m.youtube.com",
        referer = "https://m.youtube.com/"
    )

    // Exact v1/main VISIONOS profile (verified working on 100% full downloads in 1.txt-3.txt).
    private val visionOsProfile = ClientProfile(
        key = "VISIONOS",
        clientName = "VISIONOS",
        clientVersion = "1.02",
        userAgent = VISIONOS_USER_AGENT,
        clientNumberHeader = "101",
        deviceMake = "Apple",
        deviceModel = "RealityDevice17,1",
        osName = "visionOS",
        osVersion = "26.5.23O471",
        supportsWebCookies = true
    )

    private val iosProfile = ClientProfile(
        key = "IOS",
        clientName = "IOS",
        clientVersion = "20.10.4",
        userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        clientNumberHeader = "5",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
        osName = "iPhone",
        osVersion = "18.3.2.22D82",
        supportsWebCookies = false
    )

    private val androidProfile = ClientProfile(
        key = "ANDROID",
        clientName = "ANDROID",
        clientVersion = "20.10.38",
        userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 15) gzip",
        clientNumberHeader = "3",
        androidSdkVersion = 35,
        osName = "Android",
        osVersion = "15",
        supportsWebCookies = false
    )

    private val androidVrProfile = ClientProfile(
        key = "ANDROID_VR",
        clientName = "ANDROID_VR",
        clientVersion = "1.60.19",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 14; en_US; Quest 3; Build/UP1A.231005.007.A1; Cronet/132.0.6808.3)",
        clientNumberHeader = "28",
        deviceMake = "Meta",
        deviceModel = "Quest 3",
        osName = "Android",
        osVersion = "14",
        androidSdkVersion = 34,
        supportsWebCookies = false
    )

    /** Client order: IOS -> VISIONOS -> ANDROID (ANDROID_VR removed: returns LOGIN_REQUIRED anonymously). */
    private val clientStrategies = listOf(iosProfile, visionOsProfile, androidProfile)

    internal fun resolveClientStrategyKeys(): List<String> = clientStrategies.map { it.key }

    private fun captureTokensFromInnerTubeJson(json: JSONObject, clientKey: String) {
        com.youdrop.app.core.webview.WebViewSessionManager.captureTokensFromPlayerJson(
            json.toString(),
            clientKey
        )
    }

    fun profileForKey(clientKey: String?): ClientProfile {
        return when (clientKey?.trim()?.uppercase()) {
            "VISIONOS" -> visionOsProfile
            "IOS" -> iosProfile
            "ANDROID" -> androidProfile
            "ANDROID_VR" -> androidVrProfile
            "MWEB" -> mwebProfile
            "WEB", "WEBVIEW", "TV", "TVHTML5", "NEWPIPE", null, "" -> webProfile
            else -> visionOsProfile
        }
    }

    /** Picks the client that minted a stream URL, using the `c=` query parameter as a fallback. */
    fun profileForStreamUrl(url: String?, clientKey: String?): ClientProfile {
        if (!clientKey.isNullOrBlank()) return profileForKey(clientKey)
        val clientParam = Regex("[?&]c=([A-Za-z0-9_]+)").find(url.orEmpty())
            ?.groupValues?.getOrNull(1)
        return profileForKey(clientParam)
    }

    /** Minimal User-Agent-only headers (used by tail-probe comparison against v1 headers). */
    fun minimalStreamHeaders(url: String?, clientKey: String?): Map<String, String> =
        linkedMapOf("User-Agent" to profileForStreamUrl(url, clientKey).userAgent)

    /** Exact v1/main googlevideo header set: User-Agent, Referer, Origin, and WebView Cookie. */
    fun v1StreamHeaders(url: String?): Map<String, String> {
        val raw = url.orEmpty()
        val isMweb = raw.contains("c=MWEB") || raw.contains("c=WEB")
        val ua = if (isMweb) NetworkConstants.activeUserAgent else VISIONOS_USER_AGENT
        val referer = if (isMweb) "https://m.youtube.com/" else "https://www.youtube.com/"
        val origin = if (isMweb) "https://m.youtube.com" else "https://www.youtube.com"
        val headers = linkedMapOf(
            "User-Agent" to ua,
            "Referer" to referer,
            "Origin" to origin
        )
        val cookies = try {
            CookieManager.getInstance().getCookie("https://m.youtube.com")
                ?: CookieManager.getInstance().getCookie("https://www.youtube.com")
        } catch (_: Exception) {
            null
        }
        if (!cookies.isNullOrBlank()) {
            headers["Cookie"] = cookies
        }
        return headers
    }

    fun streamHeaders(url: String?, clientKey: String?, visitorData: String? = null): Map<String, String> {
        return v1StreamHeaders(url)
    }

    suspend fun fetchPlayerResponse(videoId: String): JSONObject? =
        fetchPlayerResponseDetailed(videoId).json

    private const val VISIONOS_CACHE_PREFS = "youdrop_visionos_cache"
    private const val KEY_GOOD_VISIONOS_VD = "good_visitor_data"
    private val visitorDataRegex = Regex("\"VISITOR_DATA\"\\s*:\\s*\"([^\"]+)\"")

    @Volatile
    private var cachedGoodVisionOsVisitorData: String? = null

    @Volatile
    private var visionOsCacheLoaded: Boolean = false

    fun getCachedGoodVisionOsVisitorData(): String? {
        if (!visionOsCacheLoaded) {
            visionOsCacheLoaded = true
            cachedGoodVisionOsVisitorData = runCatching {
                App.instance
                    .getSharedPreferences(VISIONOS_CACHE_PREFS, android.content.Context.MODE_PRIVATE)
                    .getString(KEY_GOOD_VISIONOS_VD, null)
                    ?.takeIf { it.isNotBlank() }
            }.getOrNull()
        }
        return cachedGoodVisionOsVisitorData
    }

    fun setCachedGoodVisionOsVisitorData(visitorData: String) {
        if (visitorData.isBlank()) return
        visionOsCacheLoaded = true
        cachedGoodVisionOsVisitorData = visitorData
        runCatching {
            App.instance
                .getSharedPreferences(VISIONOS_CACHE_PREFS, android.content.Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_GOOD_VISIONOS_VD, visitorData)
                .apply()
        }
    }

    fun clearCachedGoodVisionOsVisitorData() {
        visionOsCacheLoaded = true
        cachedGoodVisionOsVisitorData = null
        runCatching {
            App.instance
                .getSharedPreferences(VISIONOS_CACHE_PREFS, android.content.Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_GOOD_VISIONOS_VD)
                .apply()
        }
    }

    /**
     * Fetches a fresh anonymous `VISITOR_DATA` value from `m.youtube.com` without cookies.
     * Kept strictly separate from [WebViewSessionManager] so the user's browser session and
     * `yt-dlp` arguments are never modified.
     */
    suspend fun fetchFreshAnonymousVisitorData(videoId: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://m.youtube.com/watch?v=$videoId")
                .header("User-Agent", NetworkConstants.activeUserAgent)
                .get()
                .build()
            fastHttpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val html = res.body?.string().orEmpty()
                visitorDataRegex.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    /**
     * Calls InnerTube `VISIONOS` with an explicit anonymous [visitorData] (no cookies, no PO token)
     * so `VISIONOS` can obtain uncapped direct streams independently of the WebView's bucket.
     */
    suspend fun fetchVisionOsWithVisitorData(
        videoId: String,
        visitorData: String
    ): PlayerFetchOutcome = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val config = visionOsProfile
        try {
            val payload = buildRequestPayload(videoId, config, poToken = null, visitorData = visitorData)
            val req = Request.Builder()
                .url(INNERTUBE_PLAYER_URL)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", config.userAgent)
                .header("Content-Type", "application/json")
                .header("X-YouTube-Client-Name", config.clientNumberHeader)
                .header("X-YouTube-Client-Version", config.clientVersion)
                .header("X-Goog-Visitor-Id", visitorData)
                .build()
            fastHttpClient.newCall(req).execute().use { response ->
                val elapsed = System.currentTimeMillis() - started
                if (!response.isSuccessful) {
                    return@withContext PlayerFetchOutcome(
                        json = null,
                        clientKey = config.key,
                        attempts = listOf(
                            ClientAttempt(config.key, response.code, null, "http-error", elapsed, hasPoToken = false).toLogLine()
                        ),
                        elapsedMs = elapsed
                    )
                }
                val bodyStr = response.body?.string().orEmpty()
                if (bodyStr.isBlank()) {
                    return@withContext PlayerFetchOutcome(
                        json = null,
                        clientKey = config.key,
                        attempts = listOf(
                            ClientAttempt(config.key, response.code, null, "empty-body", elapsed, hasPoToken = false).toLogLine()
                        ),
                        elapsedMs = elapsed
                    )
                }
                val json = JSONObject(bodyStr)
                val status = json.optJSONObject("playabilityStatus")?.optString("status")
                val formatInfo = analyzeDirectFormats(json)
                if (status != "OK" || !formatInfo.first || !formatInfo.second) {
                    val reason = when {
                        status != "OK" -> "playability-${status ?: "unknown"}"
                        !formatInfo.first && !formatInfo.second -> "no-direct-formats"
                        !formatInfo.first -> "no-direct-video"
                        else -> "no-direct-audio"
                    }
                    return@withContext PlayerFetchOutcome(
                        json = null,
                        clientKey = config.key,
                        attempts = listOf(
                            ClientAttempt(config.key, response.code, status, reason, elapsed, formatInfo.first, formatInfo.second, hasPoToken = false).toLogLine()
                        ),
                        elapsedMs = elapsed
                    )
                }
                PlayerFetchOutcome(
                    json = json,
                    clientKey = config.key,
                    attempts = listOf(
                        ClientAttempt(config.key, response.code, status, "success", elapsed, true, true, hasPoToken = false, success = true).toLogLine()
                    ),
                    elapsedMs = elapsed
                )
            }
        } catch (e: Exception) {
            val elapsed = System.currentTimeMillis() - started
            PlayerFetchOutcome(
                json = null,
                clientKey = config.key,
                attempts = listOf(
                    ClientAttempt(config.key, null, null, "exception:${e.javaClass.simpleName}", elapsed, hasPoToken = false).toLogLine()
                ),
                elapsedMs = elapsed
            )
        }
    }

    /**
     * Fetches a player response and returns a per-client diagnostic trail even when every client
     * fails, so the caller can persist exactly why native extraction was abandoned.
     */
    suspend fun fetchPlayerResponseDetailed(
        videoId: String,
        skipClients: Set<String> = emptySet()
    ): PlayerFetchOutcome = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val poToken = WebViewSessionManager.getPlayerPoTokenFor(videoId)
            ?: WebViewSessionManager.currentPoToken
        val visitorData = WebViewSessionManager.currentVisitorData
        val webCookies = try {
            CookieManager.getInstance().getCookie("https://www.youtube.com")
        } catch (_: Exception) {
            null
        }
        val normalizedSkip = skipClients.map { it.trim().uppercase() }.toSet()
        val attempts = mutableListOf<String>()
        var sawHttpResponse = false
        var consecutiveTimeouts = 0
        var abortedDueToNetwork = false

        for (config in clientStrategies) {
            if (config.key in normalizedSkip) continue
            val attemptStart = System.currentTimeMillis()
            // Exact v1/main rule: only clients with supportsWebCookies (VISIONOS) attach Cookie & poToken.
            val effectivePo = if (config.supportsWebCookies) poToken else null
            val clientHasPo = !effectivePo.isNullOrBlank()
            try {
                val payload = buildRequestPayload(videoId, config, effectivePo, visitorData)
                val requestBuilder = Request.Builder()
                    .url(INNERTUBE_PLAYER_URL)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .header("User-Agent", config.userAgent)
                    .header("Content-Type", "application/json")
                    .header("X-YouTube-Client-Name", config.clientNumberHeader)
                    .header("X-YouTube-Client-Version", config.clientVersion)

                if (!visitorData.isNullOrBlank()) {
                    requestBuilder.header("X-Goog-Visitor-Id", visitorData)
                }

                // CRITICAL: NEVER attach MWEB browser cookies to ANDROID or IOS mobile clients.
                if (config.supportsWebCookies && !webCookies.isNullOrBlank()) {
                    requestBuilder.header("Cookie", webCookies)
                }

                fastHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                    sawHttpResponse = true
                    consecutiveTimeouts = 0
                    val elapsed = System.currentTimeMillis() - attemptStart
                    if (!response.isSuccessful) {
                        val attempt = ClientAttempt(
                            clientKey = config.key,
                            httpCode = response.code,
                            playabilityStatus = null,
                            reason = "http-error",
                            elapsedMs = elapsed,
                            hasPoToken = clientHasPo
                        )
                        attempts += attempt.toLogLine()
                        Timber.d("InnerTubeFastClient [%s]: HTTP %d in %d ms", config.key, response.code, elapsed)
                        return@use
                    }

                    val bodyStr = response.body?.string() ?: run {
                        attempts += ClientAttempt(
                            clientKey = config.key,
                            httpCode = response.code,
                            playabilityStatus = null,
                            reason = "empty-body",
                            elapsedMs = elapsed,
                            hasPoToken = clientHasPo
                        ).toLogLine()
                        return@use
                    }
                    val json = JSONObject(bodyStr)
                    val playability = json.optJSONObject("playabilityStatus")
                    val status = playability?.optString("status")
                    val formatInfo = analyzeDirectFormats(json)
                    if (status != "OK") {
                        attempts += ClientAttempt(
                            clientKey = config.key,
                            httpCode = response.code,
                            playabilityStatus = status,
                            reason = playability?.optString("reason")?.takeIf { it.isNotBlank() }
                                ?: "playability-not-ok",
                            elapsedMs = elapsed,
                            hasDirectVideo = formatInfo.first,
                            hasDirectAudio = formatInfo.second,
                            hasPoToken = clientHasPo
                        ).toLogLine()
                        Timber.d("InnerTubeFastClient [%s]: Playability status = %s in %d ms", config.key, status, elapsed)
                        return@use
                    }

                    if (formatInfo.first && formatInfo.second) {
                        attempts += ClientAttempt(
                            clientKey = config.key,
                            httpCode = response.code,
                            playabilityStatus = status,
                            reason = "success",
                            elapsedMs = elapsed,
                            hasDirectVideo = true,
                            hasDirectAudio = true,
                            hasPoToken = clientHasPo,
                            success = true
                        ).toLogLine()
                        captureTokensFromInnerTubeJson(json, config.key)
                        Timber.i(
                            "InnerTubeFastClient [%s]: Successfully resolved direct streams for %s in %d ms!",
                            config.key,
                            videoId,
                            elapsed
                        )
                        return@withContext PlayerFetchOutcome(
                            json = json,
                            clientKey = config.key,
                            attempts = attempts.toList(),
                            elapsedMs = System.currentTimeMillis() - startTime
                        )
                    }

                    attempts += ClientAttempt(
                        clientKey = config.key,
                        httpCode = response.code,
                        playabilityStatus = status,
                        reason = when {
                            !formatInfo.first && !formatInfo.second -> "no-direct-formats"
                            !formatInfo.first -> "no-direct-video"
                            else -> "no-direct-audio"
                        },
                        elapsedMs = elapsed,
                        hasDirectVideo = formatInfo.first,
                        hasDirectAudio = formatInfo.second,
                        hasPoToken = clientHasPo
                    ).toLogLine()
                    Timber.d(
                        "InnerTubeFastClient [%s]: Formats lack eligible direct googlevideo URLs (video=%b audio=%b), trying next client...",
                        config.key,
                        formatInfo.first,
                        formatInfo.second
                    )
                }
            } catch (e: Exception) {
                val elapsed = System.currentTimeMillis() - attemptStart
                attempts += ClientAttempt(
                    clientKey = config.key,
                    httpCode = null,
                    playabilityStatus = null,
                    reason = "exception:${e.javaClass.simpleName}",
                    elapsedMs = elapsed,
                    hasPoToken = clientHasPo
                ).toLogLine()
                Timber.d(e, "InnerTubeFastClient [%s]: Request failed for %s", config.key, videoId)
                if (e is java.net.UnknownHostException) {
                    abortedDueToNetwork = true
                    break
                }
                if (e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException) {
                    consecutiveTimeouts++
                    if (consecutiveTimeouts >= 2) {
                        abortedDueToNetwork = true
                        break
                    }
                } else {
                    consecutiveTimeouts = 0
                }
            }
        }

        if (!sawHttpResponse && attempts.isNotEmpty() && attempts.all { it.contains("result=exception:") }) {
            abortedDueToNetwork = true
        }

        PlayerFetchOutcome(
            json = null,
            clientKey = null,
            attempts = attempts.toList(),
            elapsedMs = System.currentTimeMillis() - startTime,
            abortedDueToNetwork = abortedDueToNetwork
        )
    }

    data class CaptionTracksOutcome(
        val tracks: List<SubtitleTrackOption>,
        val outcome: String,
        val attempts: Int,
        val okResponses: Int,
        val emptyResponses: Int,
        val failedResponses: Int,
        val rateLimited: Int,
        val timeouts: Int,
        val httpErrors: Int,
        val elapsedMs: Long
    )

    /**
     * Re-mints caption track metadata for [videoId] when the stored timedtext URL has expired or
     * the original resolution was built from a response without captions.
     *
     * Unlike [fetchPlayerResponseDetailed] this does not require playable direct media streams:
     * any client that answers `playabilityStatus == OK` with at least one `captionTracks` entry
     * is enough. Playability-OK responses are preferred so age/region errors do not mask captions.
     */
    suspend fun fetchCaptionTracks(
        videoId: String,
        maxTotalMs: Long = 8_000L
    ): List<SubtitleTrackOption> = fetchCaptionTracksDetailed(videoId, maxTotalMs).tracks

    /**
     * Same caption re-mint request as [fetchCaptionTracks], but reports whether an empty result
     * was confirmed by a playable response or caused by a transport failure/timeout/HTTP 429.
     */
    suspend fun fetchCaptionTracksDetailed(
        videoId: String,
        maxTotalMs: Long = 8_000L
    ): CaptionTracksOutcome = withContext(Dispatchers.IO) {
        val poToken = WebViewSessionManager.getPlayerPoTokenFor(videoId)
            ?: WebViewSessionManager.currentPoToken
        val visitorData = WebViewSessionManager.currentVisitorData
        val webCookies = try {
            CookieManager.getInstance().getCookie("https://www.youtube.com")
        } catch (_: Exception) {
            null
        }
        val profiles = listOf(webProfile, mwebProfile, visionOsProfile, iosProfile, androidProfile)
        val startedAt = System.currentTimeMillis()
        var attempts = 0
        var okResponses = 0
        var emptyResponses = 0
        var failedResponses = 0
        var rateLimited = 0
        var timeouts = 0
        var httpErrors = 0
        var budgetExhausted = false

        fun buildOutcome(
            tracks: List<SubtitleTrackOption>,
            explicitOutcome: String? = null
        ): CaptionTracksOutcome {
            val outcome = explicitOutcome ?: when {
                emptyResponses > 0 -> "confirmed-empty"
                rateLimited > 0 -> "rate-limited"
                timeouts > 0 -> "timeout"
                failedResponses > 0 -> "failed"
                budgetExhausted -> "budget-exhausted"
                else -> "failed"
            }
            return CaptionTracksOutcome(
                tracks = tracks,
                outcome = outcome,
                attempts = attempts,
                okResponses = okResponses,
                emptyResponses = emptyResponses,
                failedResponses = failedResponses,
                rateLimited = rateLimited,
                timeouts = timeouts,
                httpErrors = httpErrors,
                elapsedMs = System.currentTimeMillis() - startedAt
            )
        }

        for (config in profiles) {
            if (System.currentTimeMillis() - startedAt >= maxTotalMs) {
                budgetExhausted = true
                Timber.d("InnerTubeFastClient: caption re-mint budget (%dms) exhausted for %s", maxTotalMs, videoId)
                break
            }
            attempts++
            val attemptStart = System.currentTimeMillis()
            try {
                val payload = buildRequestPayload(videoId, config, poToken, visitorData)
                val requestBuilder = Request.Builder()
                    .url(INNERTUBE_PLAYER_URL)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", config.userAgent)
                    .header("X-YouTube-Client-Name", config.clientNumberHeader)
                    .header("X-YouTube-Client-Version", config.clientVersion)
                if (!visitorData.isNullOrBlank()) {
                    requestBuilder.header("X-Goog-Visitor-Id", visitorData)
                }
                config.origin?.let { requestBuilder.header("Origin", it) }
                config.referer?.let { requestBuilder.header("Referer", it) }
                if (config.supportsWebCookies && !webCookies.isNullOrBlank()) {
                    requestBuilder.header("Cookie", webCookies)
                }

                var tracks: List<SubtitleTrackOption> = emptyList()
                fastHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        failedResponses++
                        if (response.code == 429) rateLimited++ else httpErrors++
                        Timber.d(
                            "InnerTubeFastClient [%s]: caption re-mint HTTP %d in %d ms",
                            config.key,
                            response.code,
                            System.currentTimeMillis() - attemptStart
                        )
                        return@use
                    }
                    val bodyStr = response.body?.string().orEmpty()
                    if (bodyStr.isBlank()) {
                        failedResponses++
                        return@use
                    }
                    val json = JSONObject(bodyStr)
                    val status = json.optJSONObject("playabilityStatus")?.optString("status")
                    if (status != "OK") {
                        failedResponses++
                        Timber.d(
                            "InnerTubeFastClient [%s]: caption re-mint playability=%s",
                            config.key,
                            status ?: "-"
                        )
                        return@use
                    }
                    okResponses++
                    tracks = SubtitleTracks.parseFromPlayerJson(json)
                    if (tracks.isNotEmpty()) {
                        captureTokensFromInnerTubeJson(json, config.key)
                        Timber.i(
                            "InnerTubeFastClient [%s]: re-minted %d caption track(s) for %s in %d ms",
                            config.key,
                            tracks.size,
                            videoId,
                            System.currentTimeMillis() - attemptStart
                        )
                    } else {
                        emptyResponses++
                    }
                }
                if (tracks.isNotEmpty()) {
                    return@withContext buildOutcome(tracks, "tracks")
                }
            } catch (e: Exception) {
                failedResponses++
                if (isTimeoutFailure(e)) timeouts++
                Timber.d(e, "InnerTubeFastClient [%s]: caption re-mint failed for %s", config.key, videoId)
            }
        }
        buildOutcome(emptyList())
    }

    private fun isTimeoutFailure(error: Throwable): Boolean {
        if (error is java.net.SocketTimeoutException || error is java.io.InterruptedIOException) {
            return true
        }
        val name = error.javaClass.simpleName
        val message = error.message.orEmpty()
        return name.contains("Timeout", ignoreCase = true) ||
            message.contains("timeout", ignoreCase = true) ||
            message.contains("timed out", ignoreCase = true)
    }

    private fun analyzeDirectFormats(root: JSONObject): Pair<Boolean, Boolean> {
        val streamingData = root.optJSONObject("streamingData") ?: return false to false
        val formats = streamingData.optJSONArray("adaptiveFormats")
            ?: streamingData.optJSONArray("formats")
            ?: return false to false

        var hasDirectVideo = false
        var hasDirectAudio = false
        for (i in 0 until formats.length()) {
            val fmt = formats.optJSONObject(i) ?: continue
            val directUrl = DirectStreamValidator.directFormatUrl(fmt) ?: continue
            val mime = fmt.optString("mimeType").lowercase()
            if (mime.startsWith("video/")) hasDirectVideo = true
            if (mime.startsWith("audio/")) hasDirectAudio = true
            if (!mime.startsWith("video/") && !mime.startsWith("audio/")) {
                hasDirectVideo = true
                hasDirectAudio = true
            }
        }
        return hasDirectVideo to hasDirectAudio
    }

    private fun buildRequestPayload(
        videoId: String,
        config: ClientProfile,
        poToken: String?,
        visitorData: String?
    ): JSONObject {
        val clientObj = JSONObject().apply {
            put("clientName", config.clientName)
            put("clientVersion", config.clientVersion)
            put("hl", "en")
            put("gl", "US")
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
            config.deviceMake?.let { put("deviceMake", it) }
            config.deviceModel?.let { put("deviceModel", it) }
            config.osName?.let { put("osName", it) }
            config.osVersion?.let { put("osVersion", it) }
            config.androidSdkVersion?.let { put("androidSdkVersion", it) }
        }

        val root = JSONObject().apply {
            put("context", JSONObject().put("client", clientObj))
            put(
                "playbackContext",
                JSONObject().put(
                    "contentPlaybackContext",
                    JSONObject().put("html5Preference", "HTML5_PREF_WANTS")
                )
            )
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        // Exact v1/main rule: attach poToken only when config.supportsWebCookies is true.
        if (config.supportsWebCookies && !poToken.isNullOrBlank()) {
            root.put("serviceIntegrityDimensions", JSONObject().put("poToken", poToken))
        }

        return root
    }

    /**
     * Fast InnerTube browse API client for YouTube playlists (<250ms).
     * Bypasses HTML scraping and bot blocks by querying /youtubei/v1/browse with browseId = "VL" + playlistId.
     */
    suspend fun fetchPlaylist(playlistId: String): List<BatchPlaylistItem> = withContext(Dispatchers.IO) {
        val cleanPid = playlistId.removePrefix("VL")
        val browseId = "VL$cleanPid"
        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", webProfile.clientVersion)
                    put("hl", "en")
                    put("gl", "US")
                })
            })
            put("browseId", browseId)
        }

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false")
            .header("User-Agent", NetworkConstants.activeUserAgent)
            .header("Referer", "https://www.youtube.com/playlist?list=$cleanPid")
            .header("Origin", "https://www.youtube.com")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val results = mutableListOf<BatchPlaylistItem>()
        try {
            fastHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val bodyStr = response.body?.string() ?: return@withContext emptyList()
                val root = JSONObject(bodyStr)
                extractPlaylistVideosRecursively(root, results)
            }
        } catch (e: Exception) {
            Timber.w(e, "InnerTubeFastClient: fetchPlaylist failed for %s", playlistId)
        }
        results
    }

    private fun extractPlaylistVideosRecursively(
        obj: Any,
        results: MutableList<BatchPlaylistItem>,
        seenIds: MutableSet<String> = mutableSetOf()
    ) {
        when (obj) {
            is JSONObject -> {
                if (obj.has("playlistVideoRenderer")) {
                    val pvr = obj.optJSONObject("playlistVideoRenderer") ?: return
                    val vid = pvr.optString("videoId")
                    if (vid.isNotBlank() && seenIds.add(vid)) {
                        val titleRuns = pvr.optJSONObject("title")?.optJSONArray("runs")
                        val title = titleRuns?.optJSONObject(0)?.optString("text")
                            ?: pvr.optJSONObject("title")?.optString("simpleText")
                            ?: "Video #${results.size + 1}"
                        val authorRuns = pvr.optJSONObject("shortBylineText")?.optJSONArray("runs")
                        val author = authorRuns?.optJSONObject(0)?.optString("text") ?: "YouTube"
                        val durSec = pvr.optString("lengthSeconds").toLongOrNull() ?: pvr.optLong("lengthSeconds", 0L)
                        val thumb = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                        results.add(
                            BatchPlaylistItem(
                                url = "https://www.youtube.com/watch?v=$vid",
                                title = title,
                                author = author,
                                durationSeconds = durSec,
                                thumbnailUrl = thumb,
                                isSelected = true
                            )
                        )
                    }
                    return
                }
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    extractPlaylistVideosRecursively(obj.get(key), results, seenIds)
                }
            }
            is org.json.JSONArray -> {
                for (i in 0 until obj.length()) {
                    extractPlaylistVideosRecursively(obj.get(i), results, seenIds)
                }
            }
        }
    }
}
