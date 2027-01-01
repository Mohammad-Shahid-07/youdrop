package com.youdrop.app.core.extractor

import com.youdrop.app.core.diagnostics.DownloadDiagnostics
import com.youdrop.app.core.webview.WebViewSessionManager
import org.json.JSONObject
import timber.log.Timber
import kotlin.math.abs

/**
 * Re-mints direct googlevideo URLs for an already queued task.
 *
 * Player URLs expire (usually after a few hours) and are also invalidated when the CDN rotates
 * signatures. The download engine validates the stored URLs at start and calls this refresher once
 * when they are missing, expired, or rejected with HTTP 403/410. Selection is strict: when the
 * task carries a concrete format id / codec / audio container, the refreshed stream must match it,
 * otherwise the caller falls back to yt-dlp instead of silently substituting a different track.
 */
object DirectStreamRefresher {

    data class RefreshedStreams(
        val video: DirectStreamSource?,
        val audio: DirectStreamSource?,
        val clientKey: String?,
        val attempts: List<String>,
        val note: String
    )

    internal data class ParsedFormat(
        val url: String,
        val itag: String?,
        val mimeType: String,
        val codecFamily: String?,
        val container: String,
        val height: Int,
        val bitrateKbps: Int,
        val hasVideo: Boolean,
        val hasAudio: Boolean,
        val progressive: Boolean,
        val audioTrackId: String? = null
    )

    suspend fun refresh(
        videoId: String,
        preferredVideoFormatId: String?,
        preferredAudioFormatId: String?,
        targetHeight: Int?,
        audioOnly: Boolean,
        preferredVideoCodec: String?,
        preferredAudioContainer: String?,
        preferredAudioBitrateKbps: Int?,
        preferredOutputContainer: String? = null,
        preferredAudioTrackId: String? = null,
        skipClients: Set<String> = emptySet()
    ): RefreshedStreams {
        val outcome = InnerTubeFastClient.fetchPlayerResponseDetailed(videoId, skipClients)
        return buildFromOutcome(
            videoId = videoId,
            outcome = outcome,
            preferredVideoFormatId = preferredVideoFormatId,
            preferredAudioFormatId = preferredAudioFormatId,
            targetHeight = targetHeight,
            audioOnly = audioOnly,
            preferredVideoCodec = preferredVideoCodec,
            preferredAudioContainer = preferredAudioContainer,
            preferredAudioBitrateKbps = preferredAudioBitrateKbps,
            preferredOutputContainer = preferredOutputContainer,
            preferredAudioTrackId = preferredAudioTrackId
        )
    }

    /**
     * Resolves an uncapped anonymous `VISIONOS` stream pair when the WebView's persisted
     * `VISITOR_DATA` lands in YouTube's range-gated `403` bucket. Tries the cached known-good
     * `visitorData` first (evicting it if rejected), then up to [maxFreshAttempts] fresh
     * anonymous `m.youtube.com` `VISITOR_DATA` tokens. Never mutates [WebViewSessionManager].
     */
    suspend fun resolveUncappedVisionOs(
        videoId: String,
        preferredVideoFormatId: String?,
        preferredAudioFormatId: String?,
        targetHeight: Int?,
        audioOnly: Boolean,
        isDirectMuxed: Boolean,
        preferredVideoCodec: String?,
        preferredAudioContainer: String?,
        preferredAudioBitrateKbps: Int?,
        preferredOutputContainer: String? = null,
        preferredAudioTrackId: String? = null,
        failedVisitorData: String? = null,
        maxFreshAttempts: Int = 5,
        onDiag: suspend (String) -> Unit = {},
        tailCheck: suspend (video: DirectStreamSource?, audio: DirectStreamSource?) -> com.youdrop.app.core.engine.FastDirectDownloader.TailProbeResult
    ): Pair<RefreshedStreams, com.youdrop.app.core.engine.FastDirectDownloader.TailProbeResult>? {
        suspend fun tryCandidate(label: String, vd: String, saveOnSuccess: Boolean): Pair<RefreshedStreams, com.youdrop.app.core.engine.FastDirectDownloader.TailProbeResult>? {
            val outcome = InnerTubeFastClient.fetchVisionOsWithVisitorData(videoId, vd)
            val refreshed = buildFromOutcome(
                videoId = videoId,
                outcome = outcome,
                preferredVideoFormatId = preferredVideoFormatId,
                preferredAudioFormatId = preferredAudioFormatId,
                targetHeight = targetHeight,
                audioOnly = audioOnly,
                preferredVideoCodec = preferredVideoCodec,
                preferredAudioContainer = preferredAudioContainer,
                preferredAudioBitrateKbps = preferredAudioBitrateKbps,
                preferredOutputContainer = preferredOutputContainer,
                preferredAudioTrackId = preferredAudioTrackId
            )
            val checkVideo = if (audioOnly) null else refreshed.video
            val checkAudio = if (!audioOnly && isDirectMuxed) null else refreshed.audio
            val hasNeeded = when {
                audioOnly -> checkAudio != null
                isDirectMuxed -> checkVideo != null
                else -> checkVideo != null && checkAudio != null
            }
            if (!hasNeeded) {
                onDiag("$label vdLen:${vd.length} -> missing matching format (${refreshed.note})")
                return null
            }
            val probe = tailCheck(checkVideo, checkAudio)
            if (probe.allowed) {
                if (saveOnSuccess) InnerTubeFastClient.setCachedGoodVisionOsVisitorData(vd)
                onDiag("$label vdLen:${vd.length} ${probe.summary} -> OK${if (saveOnSuccess) " (cached)" else ""}")
                return refreshed to probe
            }
            onDiag("$label vdLen:${vd.length} ${probe.summary} -> rejected")
            return null
        }

        val cached = InnerTubeFastClient.getCachedGoodVisionOsVisitorData()
        if (!cached.isNullOrBlank() && cached != failedVisitorData) {
            tryCandidate("source=cache", cached, saveOnSuccess = false)?.let { return it }
            InnerTubeFastClient.clearCachedGoodVisionOsVisitorData()
            onDiag("source=cache evicted after 403")
        }

        for (attempt in 1..maxFreshAttempts) {
            val freshVd = InnerTubeFastClient.fetchFreshAnonymousVisitorData(videoId)
            if (freshVd.isNullOrBlank()) {
                onDiag("attempt=$attempt/$maxFreshAttempts -> no anonymous visitorData")
                continue
            }
            tryCandidate("attempt=$attempt/$maxFreshAttempts", freshVd, saveOnSuccess = true)?.let { return it }
        }
        return null
    }

    internal fun selectVideoFormat(
        formats: List<ParsedFormat>,
        preferredVideoFormatId: String?,
        targetHeight: Int?,
        preferredVideoCodec: String?
    ): ParsedFormat? {
        val videos = formats.filter { it.hasVideo }
        if (videos.isEmpty()) return null
        preferredVideoFormatId?.let { id ->
            videos.firstOrNull { it.itag == id }?.let { return it }
        }
        val pool = videos.filter { !it.progressive }.ifEmpty { videos }
        val codecOrder = FormatSelectorBuilder.videoCodecFallbackOrder(preferredVideoCodec)

        fun pickByCodec(candidates: List<ParsedFormat>): ParsedFormat? {
            if (candidates.isEmpty()) return null
            for (codec in codecOrder) {
                val match = candidates.filter { it.codecFamily == codec }.maxByOrNull { it.bitrateKbps }
                if (match != null) return match
            }
            return candidates.maxByOrNull { it.bitrateKbps }
        }

        if (targetHeight == null || targetHeight <= 0) {
            return pickByCodec(pool)
        }
        val heights = pool.map { it.height }.filter { it > 0 }.distinct()
        val chosenHeight = when {
            targetHeight in heights -> targetHeight
            else -> heights.filter { it > targetHeight }.minOrNull()
                ?: heights.filter { it < targetHeight }.maxOrNull()
        } ?: return pickByCodec(pool)
        return pickByCodec(pool.filter { it.height == chosenHeight })
    }

    internal fun selectAudioFormat(
        formats: List<ParsedFormat>,
        preferredAudioFormatId: String?,
        audioContainerConstraint: String?,
        preferredAudioBitrateKbps: Int?,
        preferredAudioTrackId: String?
    ): ParsedFormat? {
        val allAudios = formats.filter { it.hasAudio }
        if (allAudios.isEmpty()) return null
        // A language-specific task must never silently switch to another audio track.
        val trackPool = if (!preferredAudioTrackId.isNullOrBlank()) {
            allAudios.filter { it.audioTrackId == preferredAudioTrackId }
        } else {
            allAudios
        }
        if (trackPool.isEmpty()) return null

        val preferredPool = if (audioContainerConstraint != null) {
            trackPool.filter { it.container == audioContainerConstraint }.ifEmpty { trackPool }
        } else {
            trackPool
        }
        preferredAudioFormatId?.let { id ->
            preferredPool.firstOrNull { it.itag == id }?.let { return it }
            trackPool.firstOrNull { it.itag == id }?.let { return it }
        }
        if (preferredAudioBitrateKbps == null || preferredAudioBitrateKbps <= 0) {
            return preferredPool.maxByOrNull { it.bitrateKbps }
        }
        val tolerance = 16
        return preferredPool
            .filter { abs(it.bitrateKbps - preferredAudioBitrateKbps) <= tolerance }
            .maxByOrNull { it.bitrateKbps }
            ?: preferredPool
                .filter { it.bitrateKbps <= preferredAudioBitrateKbps + tolerance }
                .maxByOrNull { it.bitrateKbps }
            ?: preferredPool.minByOrNull { abs(it.bitrateKbps - preferredAudioBitrateKbps) }
    }

    private fun buildFromOutcome(
        videoId: String,
        outcome: InnerTubeFastClient.PlayerFetchOutcome,
        preferredVideoFormatId: String?,
        preferredAudioFormatId: String?,
        targetHeight: Int?,
        audioOnly: Boolean,
        preferredVideoCodec: String?,
        preferredAudioContainer: String?,
        preferredAudioBitrateKbps: Int?,
        preferredOutputContainer: String? = null,
        preferredAudioTrackId: String? = null
    ): RefreshedStreams {
        val root = outcome.json
        val attempts = outcome.attempts
        if (root == null) {
            return RefreshedStreams(
                video = null,
                audio = null,
                clientKey = outcome.clientKey,
                attempts = attempts,
                note = "no player response after ${outcome.elapsedMs}ms"
            )
        }

        val formats = parseFormats(root)
        if (formats.isEmpty()) {
            return RefreshedStreams(
                video = null,
                audio = null,
                clientKey = outcome.clientKey,
                attempts = attempts,
                note = "player response contained no eligible direct formats"
            )
        }

        val clientKey = outcome.clientKey ?: "VISIONOS"
        val isWebPoClient = clientKey.equals("MWEB", ignoreCase = true) || clientKey.equals("WEB", ignoreCase = true)
        val gvsPo = if (isWebPoClient) WebViewSessionManager.getGvsPoToken() else null
        fun decorateUrl(rawUrl: String): String =
            if (isWebPoClient && !gvsPo.isNullOrBlank()) {
                WebViewSessionManager.appendPotToStreamUrl(rawUrl, gvsPo)
            } else rawUrl
        val requestedContainer = preferredAudioContainer?.lowercase()?.takeIf { it == "mp4" || it == "webm" }

        val videoFormat = if (audioOnly) {
            null
        } else {
            selectVideoFormat(
                formats = formats,
                preferredVideoFormatId = preferredVideoFormatId,
                targetHeight = targetHeight,
                preferredVideoCodec = preferredVideoCodec
            )
        }

        val audioContainerConstraint = requestedContainer ?: run {
            val outputContainer = preferredOutputContainer?.lowercase()?.takeIf { it.isNotBlank() }
            if (audioOnly) {
                when (outputContainer) {
                    "m4a" -> "mp4"
                    "webm", "opus" -> "webm"
                    else -> null
                }
            } else {
                when {
                    outputContainer == "mp4" && videoFormat?.container == "mp4" -> "mp4"
                    outputContainer == "webm" && videoFormat?.container == "webm" -> "webm"
                    else -> null
                }
            }
        }

        val audioFormat = selectAudioFormat(
            formats = formats,
            preferredAudioFormatId = preferredAudioFormatId,
            audioContainerConstraint = audioContainerConstraint,
            preferredAudioBitrateKbps = preferredAudioBitrateKbps,
            preferredAudioTrackId = preferredAudioTrackId
        )

        val video = videoFormat?.let {
            DirectStreamSource(
                url = decorateUrl(it.url),
                clientKey = clientKey,
                formatId = it.itag,
                container = it.container,
                codec = it.codecFamily
            )
        }
        val audio = audioFormat?.let {
            DirectStreamSource(
                url = decorateUrl(it.url),
                clientKey = clientKey,
                formatId = it.itag,
                container = it.container,
                codec = it.codecFamily
            )
        }

        val note = buildString {
            append("client=")
            append(clientKey)
            if (isWebPoClient) {
                append(" pot=${DownloadDiagnostics.booleanLabel(!gvsPo.isNullOrBlank())}")
            }
            append(" video=")
            append(video?.let { "${it.formatId ?: "-"}/${it.container}/${it.codec ?: "-"}" } ?: "none")
            append(" audio=")
            append(audio?.let { "${it.formatId ?: "-"}/${it.container}/${it.codec ?: "-"}" } ?: "none")
            append(" formats=")
            append(formats.size)
        }
        Timber.i("DirectStreamRefresher: %s for %s", note, videoId)
        return RefreshedStreams(
            video = video,
            audio = audio,
            clientKey = clientKey,
            attempts = attempts,
            note = note
        )
    }

    private fun parseFormats(root: JSONObject): List<ParsedFormat> {
        val streaming = root.optJSONObject("streamingData") ?: return emptyList()
        val parsed = mutableListOf<ParsedFormat>()

        fun collect(array: org.json.JSONArray?, progressive: Boolean) {
            if (array == null) return
            for (index in 0 until array.length()) {
                val format = array.optJSONObject(index) ?: continue
                val url = DirectStreamValidator.directFormatUrl(format) ?: continue
                val mime = format.optString("mimeType").lowercase()
                val hasVideo = mime.startsWith("video/")
                val hasAudio = mime.startsWith("audio/")
                if (!hasVideo && !hasAudio) continue
                val container = if (mime.contains("webm")) "webm" else "mp4"
                val codecFamily = if (hasVideo) {
                    videoCodecFamily(mime)
                } else {
                    audioCodecFamily(mime)
                }
                val itag = format.optString("itag").takeIf { it.isNotBlank() && it != "null" }
                    ?: format.optInt("itag", 0).takeIf { it > 0 }?.toString()
                val audioTrackId = format.optJSONObject("audioTrack")?.optString("id")
                    ?.takeIf { it.isNotBlank() && it != "null" }
                val bitrate = format.optInt("bitrate", 0)
                    .takeIf { it > 0 }
                    ?: format.optInt("averageBitrate", 0)
                parsed += ParsedFormat(
                    url = url,
                    itag = itag,
                    mimeType = mime,
                    codecFamily = codecFamily,
                    container = container,
                    height = format.optInt("height", 0),
                    bitrateKbps = if (bitrate > 0) bitrate / 1000 else 0,
                    hasVideo = hasVideo,
                    hasAudio = hasAudio,
                    progressive = progressive,
                    audioTrackId = audioTrackId
                )
            }
        }

        collect(streaming.optJSONArray("adaptiveFormats"), progressive = false)
        collect(streaming.optJSONArray("formats"), progressive = true)
        return parsed
    }

    private fun videoCodecFamily(mime: String): String? = when {
        mime.contains("avc1") || mime.contains("avc3") || mime.contains("h264") -> "H.264"
        mime.contains("vp9") || mime.contains("vp09") -> "VP9"
        mime.contains("av01") -> "AV1"
        else -> null
    }

    private fun audioCodecFamily(mime: String): String? = when {
        mime.contains("opus") -> "Opus"
        mime.contains("mp4a") || mime.contains("aac") -> "AAC"
        mime.contains("vorbis") -> "Vorbis"
        else -> null
    }

    private fun normalizeCodecFamily(value: String?): String? = when (value?.trim()?.uppercase()) {
        "H.264", "H264", "AVC", "AVC1" -> "H.264"
        "VP9", "VP09" -> "VP9"
        "AV1", "AV01" -> "AV1"
        else -> null
    }

    /** One-line description of a source for the debug log; never includes the signed URL. */
    fun describe(source: DirectStreamSource?): String {
        if (source == null) return "none"
        return "client=${source.clientKey} itag=${source.formatId ?: "-"} " +
            "container=${source.container} codec=${source.codec ?: "-"} " +
            "url=${DownloadDiagnostics.describeUrl(source.url)}"
    }
}
