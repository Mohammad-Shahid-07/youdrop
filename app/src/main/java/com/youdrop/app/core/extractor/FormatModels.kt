package com.youdrop.app.core.extractor

import java.util.UUID

enum class ResolutionSource(val displayName: String) {
    TIER_1_WEBVIEW_MEMORY("Tier 1: WebView Memory (<50ms)"),
    TIER_2_INNERTUBE("Tier 2: InnerTube API (~300ms)"),
    TIER_2_NEWPIPE_JVM("Tier 2: Warm JVM (~300ms)"),
    TIER_3_SMART_PRESET("Tier 3: Smart Preset Fallback")
}

data class VideoQualityOption(
    val height: Int,
    val label: String,
    val fps: Int = 30,
    val vcodec: String = "H.264",
    val container: String = "mp4",
    val videoOnlyBytes: Long = 0L,
    val audioStreamBytes: Long = 0L,
    val estimatedTotalBytes: Long = 0L,
    val formatSelector: String,
    val directStreamUrl: String? = null,
    val matchedAudioStreamUrl: String? = null,
    val isMuxed: Boolean = false,
    /** YouTube format itag when the response supplied one. */
    val formatId: String? = null,
    /** Client that minted [directStreamUrl] (VISIONOS/IOS/ANDROID/WEBVIEW/NEWPIPE/PRESET). */
    val clientKey: String? = null,
    /** Resolution tier that produced this option. */
    val provenance: ResolutionSource? = null,
    /** Metadata of the paired/matched audio stream URL (when it differs from the chosen audio). */
    val matchedAudioFormatId: String? = null,
    val matchedAudioClientKey: String? = null,
    val matchedAudioContainer: String? = null,
    val matchedAudioCodec: String? = null
) {
    val formattedSize: String
        get() = formatBytes(if (estimatedTotalBytes > 0L) estimatedTotalBytes else (videoOnlyBytes + audioStreamBytes))
}

data class AudioQualityOption(
    val label: String,
    val extension: String,
    val acodec: String,
    val bitrateKbps: Int,
    val estimatedBytes: Long = 0L,
    val formatSelector: String,
    val directStreamUrl: String? = null,
    /** YouTube audio-track identifier (e.g. "en-US.4"); null for legacy single-track responses. */
    val audioTrackId: String? = null,
    /** Human readable track name (e.g. "English (US) original"). */
    val audioTrackName: String? = null,
    /** ISO language code when known. */
    val audioLanguage: String? = null,
    /** NewPipe's AudioTrackType name (ORIGINAL, DUBBED, DESCRIPTIVE, SECONDARY). */
    val audioTrackType: String? = null,
    /** True for YouTube's default / original audio track. */
    val isDefaultTrack: Boolean = false,
    /** Actual delivery container of the raw stream ("mp4" for M4A, "webm" for Opus). */
    val container: String? = null,
    /** Raw player-response MIME type (e.g. audio/webm; codecs="opus"). */
    val mimeType: String? = null,
    val formatId: String? = null,
    val clientKey: String? = null,
    val provenance: ResolutionSource? = null
) {
    val formattedSize: String
        get() = formatBytes(estimatedBytes)

    /** Stable key for grouping multiple bitrates of the same physical audio track. */
    val trackKey: String
        get() = audioTrackId?.takeIf { it.isNotBlank() }
            ?: audioTrackName?.takeIf { it.isNotBlank() }
            ?: "default"

    /**
     * Identifies one concrete audio stream (track + container + bitrate). Used by the picker so a
     * user can mux any specific audio stream into any video stream, IDM style.
     */
    val streamKey: String
        get() = "$trackKey|${extension.lowercase()}|$bitrateKbps"

    /**
     * True when this is the uploader's original/default track. Some player responses omit the
     * audioTrack object for the original track, so the absence of a track id is also treated
     * as original unless a track name explicitly says otherwise.
     */
    val isOriginalOrDefault: Boolean
        get() = isDefaultTrack ||
            isExplicitOriginalTrack ||
            (audioTrackId == null && audioTrackName == null)

    /** Metadata explicitly marks this stream as the uploader's original track. */
    val isExplicitOriginalTrack: Boolean
        get() = audioTrackType.equals("ORIGINAL", ignoreCase = true) ||
            audioTrackName?.contains("original", ignoreCase = true) == true

    /**
     * Userscript rule across the full option list: when any track is explicitly marked original
     * (NewPipe `AudioTrackType.ORIGINAL` or display name containing "original"), only those
     * tracks count as original; otherwise YouTube's default-track flag / legacy untracked stream
     * wins. This prevents a default-flagged dub from shadowing the actual original audio.
     */
    fun isOriginalTrackAmong(all: List<AudioQualityOption>): Boolean {
        val explicit = all.filter { it.isExplicitOriginalTrack }
        return if (explicit.isNotEmpty()) {
            explicit.any { it.trackKey == trackKey }
        } else {
            isOriginalOrDefault
        }
    }
}

/**
 * Picker ordering requested for audio streams: original track(s) highest→lowest bitrate first,
 * then all other tracks/groups highest→lowest bitrate. Mirrors the userscript's
 * `defaultTrack desc, bitrate desc, key asc` sort.
 */
fun List<AudioQualityOption>.sortedForPicker(): List<AudioQualityOption> {
    val all = this
    return sortedWith(
        compareByDescending<AudioQualityOption> { it.isOriginalTrackAmong(all) }
            .thenByDescending { it.bitrateKbps }
            .thenBy { it.streamKey }
    )
}

data class BatchPlaylistItem(
    val url: String,
    val title: String,
    val author: String = "",
    val durationSeconds: Long = 0L,
    val thumbnailUrl: String? = null,
    val isSelected: Boolean = true
)

sealed interface ResolvedMediaInfo {
    val title: String
    val url: String
    val source: ResolutionSource
    val resolutionTimeMs: Long
    val videoOptions: List<VideoQualityOption>
    val audioOptions: List<AudioQualityOption>
    val thumbnailUrl: String?
    val durationSeconds: Long
    /** Human-readable resolution timeline (already redacted) persisted with the download task. */
    val diagnostics: List<String> get() = emptyList()
    /** Caption tracks advertised by the resolved player response (empty for playlists/channels). */
    val subtitleTracks: List<SubtitleTrackOption> get() = emptyList()

    data class SingleVideo(
        val videoId: String,
        override val url: String,
        override val title: String,
        val author: String,
        override val durationSeconds: Long,
        override val thumbnailUrl: String?,
        override val videoOptions: List<VideoQualityOption>,
        override val audioOptions: List<AudioQualityOption>,
        val sponsorSegments: List<Pair<Long, Long>> = emptyList(),
        override val source: ResolutionSource,
        override val resolutionTimeMs: Long,
        override val diagnostics: List<String> = emptyList(),
        override val subtitleTracks: List<SubtitleTrackOption> = emptyList()
    ) : ResolvedMediaInfo

    data class PlaylistOrChannel(
        val id: String,
        override val url: String,
        override val title: String,
        val author: String,
        override val thumbnailUrl: String?,
        val isPlaylist: Boolean,
        val totalItemCount: Int,
        val items: List<BatchPlaylistItem>,
        override val videoOptions: List<VideoQualityOption>,
        override val audioOptions: List<AudioQualityOption>,
        override val source: ResolutionSource,
        override val resolutionTimeMs: Long,
        override val diagnostics: List<String> = emptyList()
    ) : ResolvedMediaInfo {
        override val durationSeconds: Long
            get() = items.filter { it.isSelected }.sumOf { it.durationSeconds }
    }

    data class FallbackPreset(
        override val url: String,
        override val title: String,
        val itemType: String,
        override val durationSeconds: Long = 0L,
        override val thumbnailUrl: String? = null,
        override val videoOptions: List<VideoQualityOption>,
        override val audioOptions: List<AudioQualityOption>,
        override val source: ResolutionSource = ResolutionSource.TIER_3_SMART_PRESET,
        override val resolutionTimeMs: Long = 0L,
        override val diagnostics: List<String> = emptyList()
    ) : ResolvedMediaInfo
}

/**
 * Immutable download request contract to be queued into Room DB & WorkManager in Milestone 4.
 */
data class DownloadRequestSpec(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String,
    val author: String = "YouTube",
    val thumbnailUrl: String? = null,
    val mediaType: String, // "VIDEO", "AUDIO", "PLAYLIST", "CHANNEL"
    val targetHeight: Int? = null,
    val formatSelector: String,
    val outputExtension: String = "mp4",
    val expectedSizeBytes: Long = 0L,
    /** Resolved media runtime in seconds when known; 0 hides the thumbnail length badge. */
    val durationSeconds: Long = 0L,
    val isBatch: Boolean = false,
    val batchUrls: List<String> = emptyList(),
    val batchItems: List<BatchPlaylistItem> = emptyList(),
    val cutSponsor: Boolean = false,
    val sponsorSegments: List<Pair<Long, Long>> = emptyList(),
    val embedSubtitles: Boolean = false,
    val embedChapters: Boolean = false,
    /** yt-dlp `--sub-langs` list; null/blank = exact English list (manual English then auto fallback). */
    val subtitleLanguages: String? = null,
    /** Allow automatic captions when manual subtitles are missing. */
    val writeAutoSubtitles: Boolean = true,
    /** Save validated WebVTT sidecar files instead of embedding subtitles. */
    val saveSubtitleFile: Boolean = false,
    /** English caption track selected during resolution (manual or auto fallback); may expire. */
    val subtitleUrl: String? = null,
    val subtitleLanguage: String? = null,
    val subtitleIsAuto: Boolean = false,
    val downloadFolder: String? = null,
    val poToken: String? = null,
    val visitorData: String? = null,
    val enableAria2c: Boolean = false,
    val concurrentFragments: Int = 8,
    val resolvedVideoStreamUrl: String? = null,
    val resolvedAudioStreamUrl: String? = null,
    val directVideoUrl: String? = resolvedVideoStreamUrl,
    val directAudioUrl: String? = resolvedAudioStreamUrl,
    val isDirectMuxed: Boolean = false,
    /** Preferred video codec family ("H.264", "VP9", "AV1", or null for Auto). */
    val videoCodecPreference: String? = null,
    /** Exact audio track id to mux with the video (null = automatic/default). */
    val mergeAudioTrackId: String? = null,
    val mergeAudioTrackName: String? = null,
    val mergeAudioLanguage: String? = null,
    /** Preferred container for the muxed audio stream ("m4a", "opus", or null for Auto). */
    val mergeAudioExtension: String? = null,
    /** Exact bitrate of the chosen merge-audio stream, when the user picked one. */
    val mergeAudioBitrateKbps: Int? = null,
    /** Resolution timeline captured before the task was queued (already redacted). */
    val resolutionDiagnostics: List<String> = emptyList(),
    /** Client that minted directVideoUrl (VISIONOS/IOS/ANDROID/WEB/WEBVIEW/NEWPIPE). */
    val directVideoClientKey: String? = null,
    val directVideoFormatId: String? = null,
    val directVideoContainer: String? = null,
    val directVideoCodec: String? = null,
    val directAudioClientKey: String? = null,
    val directAudioFormatId: String? = null,
    val directAudioContainer: String? = null,
    val directAudioCodec: String? = null,
    /** When true, bypasses active-URL deduplication (used when re-queueing skipped items). */
    val allowDuplicates: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * One concrete direct media stream plus the client context that minted its URL.
 *
 * googlevideo signatures are tied to the requesting client, so the downloader must use the
 * exact User-Agent / client headers / visitorData from [clientKey] instead of a hardcoded UA.
 */
data class DirectStreamSource(
    val url: String,
    val clientKey: String,
    val formatId: String? = null,
    /** Actual delivery container: "mp4" or "webm". */
    val container: String = "mp4",
    val codec: String? = null,
    val visitorData: String? = null
)

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(java.util.Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(java.util.Locale.US, "%.1f MB", mb)
        else -> String.format(java.util.Locale.US, "%.0f KB", kb)
    }
}
