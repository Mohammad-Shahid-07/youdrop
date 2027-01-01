package com.youdrop.app.core.extractor

/**
 * Generates yt-dlp -f format selector expressions guaranteeing:
 * 1. H.264 (avc1) + M4A (mp4a) preference for universal hardware MP4 compatibility and fast FFmpeg -c copy.
 * 2. Automatic fallback to VP9/AV1 + Opus if H.264 is unavailable at the chosen resolution.
 * 3. Graceful downgrade to the next highest available resolution (height<=H) if the specific quality is absent.
 */
object FormatSelectorBuilder {

    /**
     * Video codec fallback order with VP9 placed last unless the user explicitly requested VP9.
     */
    fun videoCodecFallbackOrder(preferredCodec: String?): List<String> {
        val raw = preferredCodec.orEmpty().trim().uppercase()
        return when {
            raw.contains("AV1") || raw.contains("AV01") -> listOf("AV1", "H.264", "VP9")
            raw.contains("VP9") || raw.contains("VP09") || raw.contains("VP8") -> listOf("VP9", "H.264", "AV1")
            else -> listOf("H.264", "AV1", "VP9")
        }
    }

    private fun videoSelectorClause(codecFamily: String, heightExpr: String): String = when (codecFamily) {
        "AV1" -> "bestvideo[$heightExpr][vcodec^=av01]"
        "VP9" -> "bestvideo[$heightExpr][vcodec^=vp9]"
        else -> "bestvideo[$heightExpr][vcodec^=avc1]"
    }

    /**
     * Builds the yt-dlp video format selector for a given height constraint, video codec
     * preference, and audio container preference.
     *
     * [vcodec] accepts "H.264", "VP9", "AV1" or "Auto" (null / blank also means Auto).
     * [audioPreference] accepts "M4A", "Opus" or "Auto".
     */
    fun buildVideoSelector(
        height: Int,
        vcodec: String = "H.264",
        audioPreference: String = "Auto",
        audioLanguage: String? = null,
        audioBitrateKbps: Int? = null
    ): String {
        val codecOrder = videoCodecFallbackOrder(vcodec)
        val normalizedAudio = audioPreference.trim().uppercase()
        val languageFilter = audioLanguage
            ?.trim()
            ?.substringBefore('-')
            ?.takeIf { it.matches(Regex("[A-Za-z]{2,3}")) }
            ?.let { "[language^=$it]" }
        val bitrateCap = audioBitrateKbps
            ?.takeIf { it > 0 }
            // Small tolerance: the player response and yt-dlp report abr slightly differently,
            // and an exact cap would otherwise exclude the very stream the user picked.
            ?.let { "[abr<=${it + 16}]" }

        val audioBase = when (normalizedAudio) {
            "M4A", "AAC" -> "bestaudio[ext=m4a]"
            "OPUS", "WEBM" -> "bestaudio[ext=webm]"
            else -> "bestaudio"
        }
        val preferredAudio = "$audioBase${bitrateCap.orEmpty()}${languageFilter.orEmpty()}"

        // Preserve exact codec order (VP9 last unless requested) across exact height, then
        // height<=target, then any available video+audio if nothing <= target exists.
        if (normalizedAudio == "AUTO" && languageFilter == null && bitrateCap == null) {
            val defaultAudio = when (codecOrder.first()) {
                "VP9" -> "bestaudio[acodec^=opus]"
                else -> "bestaudio[acodec^=mp4a]"
            }
            return buildString {
                codecOrder.forEachIndexed { idx, codec ->
                    val vClause = videoSelectorClause(codec, "height=$height")
                    append("$vClause+$defaultAudio/")
                    if (idx == 0 && codec == "VP9") {
                        append("bestvideo[height=$height][vcodec^=vp09]+bestaudio/")
                    }
                    append("$vClause+bestaudio/")
                }
                codecOrder.forEach { codec ->
                    val vClause = videoSelectorClause(codec, "height<=$height")
                    append("$vClause+$defaultAudio/")
                    append("$vClause+bestaudio/")
                }
                append("bestvideo[height<=$height]+bestaudio/")
                append("best[height<=$height]/")
                append("bestvideo+bestaudio/best")
            }
        }

        return buildString {
            codecOrder.forEach { codec ->
                val vClause = videoSelectorClause(codec, "height=$height")
                append("$vClause+$preferredAudio/")
                if (preferredAudio != audioBase) {
                    append("$vClause+$audioBase/")
                }
            }
            codecOrder.forEach { codec ->
                val vClause = videoSelectorClause(codec, "height<=$height")
                append("$vClause+$preferredAudio/")
                if (preferredAudio != audioBase) {
                    append("$vClause+$audioBase/")
                }
            }
            append("bestvideo[height<=$height]+bestaudio/")
            append("best[height<=$height]/")
            append("bestvideo+bestaudio/best")
        }
    }

    /**
     * Builds the yt-dlp audio-only format selector.
     * [bitrateKbps] caps the chosen stream (with a small tolerance) when the user picked a
     * concrete bitrate in the audio tab, falling back to the closest container/audio stream.
     */
    fun buildAudioSelector(extension: String, bitrateKbps: Int? = null): String {
        val cap = bitrateKbps
            ?.takeIf { it > 0 }
            ?.let { "[abr<=${it + 16}]" }
            .orEmpty()
        return when (extension.lowercase()) {
            "m4a", "aac" -> buildString {
                if (cap.isNotEmpty()) {
                    append("bestaudio[ext=m4a]$cap/bestaudio[acodec^=mp4a]$cap/")
                }
                append("bestaudio[ext=m4a]/bestaudio[acodec^=mp4a]/")
                if (cap.isNotEmpty()) append("bestaudio$cap/")
                append("bestaudio/best")
            }
            "opus", "webm" -> buildString {
                if (cap.isNotEmpty()) {
                    append("bestaudio[ext=webm]$cap/bestaudio[acodec^=opus]$cap/")
                }
                append("bestaudio[ext=webm]/bestaudio[acodec^=opus]/")
                if (cap.isNotEmpty()) append("bestaudio$cap/")
                append("bestaudio/best")
            }
            else -> if (cap.isNotEmpty()) "bestaudio$cap/bestaudio/best" else "bestaudio/best"
        }
    }

    /**
     * Codec- and resolution-aware average YouTube VOD video bitrate (bps) for pre-download
     * estimates when exact stream `contentLength` is unavailable (playlists, channels, presets).
     */
    fun estimateVideoBitrateBps(height: Int, videoCodec: String?): Long {
        val h264BaselineBps = when {
            height >= 2160 -> 12_000_000L
            height >= 1440 -> 6_000_000L
            height >= 1080 -> 2_500_000L
            height >= 720 -> 1_200_000L
            height >= 480 -> 650_000L
            height >= 360 -> 350_000L
            height >= 240 -> 190_000L
            else -> 90_000L
        }
        val codecNorm = videoCodec.orEmpty().trim().uppercase()
        val codecFactor = when {
            codecNorm.contains("AV1") || codecNorm.contains("AV01") -> 0.55
            codecNorm.contains("VP9") || codecNorm.contains("VP09") -> 0.68
            else -> 1.0
        }
        return (h264BaselineBps * codecFactor).toLong().coerceAtLeast(32_000L)
    }

    /**
     * Standard 2026 resolution presets for Tier 3 fallback and default displays.
     */
    fun buildStandardPresets(estimatedDurationSec: Long = 0L): Pair<List<VideoQualityOption>, List<AudioQualityOption>> {
        val dur = if (estimatedDurationSec > 0L) estimatedDurationSec else 180L
        val pairedAudioBytes = (128000L * dur) / 8L

        fun videoPreset(height: Int, label: String, fps: Int, vBitrate: Long): VideoQualityOption {
            val videoBytes = (vBitrate * dur) / 8L
            return VideoQualityOption(
                height = height,
                label = label,
                fps = fps,
                vcodec = "H.264",
                container = "mp4",
                videoOnlyBytes = videoBytes,
                audioStreamBytes = pairedAudioBytes,
                estimatedTotalBytes = videoBytes + pairedAudioBytes,
                formatSelector = buildVideoSelector(height)
            )
        }

        val videoPresets = listOf(
            videoPreset(1080, "1080p Full HD", 60, 2500000L),
            videoPreset(720, "720p HD", 60, 1200000L),
            videoPreset(480, "480p Standard", 30, 650000L),
            videoPreset(360, "360p Medium", 30, 400000L),
            videoPreset(240, "240p Compact", 30, 220000L),
            videoPreset(144, "144p Data Saver", 30, 110000L)
        )

        val audioPresets = listOf(
            AudioQualityOption(
                label = "M4A High Quality (160k AAC)",
                extension = "m4a",
                acodec = "AAC",
                bitrateKbps = 160,
                estimatedBytes = (160000L * dur) / 8L,
                formatSelector = buildAudioSelector("m4a")
            ),
            AudioQualityOption(
                label = "M4A Standard (128k AAC)",
                extension = "m4a",
                acodec = "AAC",
                bitrateKbps = 128,
                estimatedBytes = (128000L * dur) / 8L,
                formatSelector = buildAudioSelector("m4a")
            ),
            AudioQualityOption(
                label = "Opus High Efficiency (160k)",
                extension = "opus",
                acodec = "Opus",
                bitrateKbps = 160,
                estimatedBytes = (160000L * dur) / 8L,
                formatSelector = buildAudioSelector("opus")
            ),
            AudioQualityOption(
                label = "Opus Compact (70k)",
                extension = "opus",
                acodec = "Opus",
                bitrateKbps = 70,
                estimatedBytes = (70000L * dur) / 8L,
                formatSelector = buildAudioSelector("opus")
            ),
            AudioQualityOption(
                label = "MP3 Universal (192k)",
                extension = "mp3",
                acodec = "MP3",
                bitrateKbps = 192,
                estimatedBytes = (192000L * dur) / 8L,
                formatSelector = buildAudioSelector("mp3")
            ),
            AudioQualityOption(
                label = "FLAC Lossless Audio",
                extension = "flac",
                acodec = "FLAC",
                bitrateKbps = 320,
                estimatedBytes = (320000L * dur) / 8L,
                formatSelector = buildAudioSelector("flac")
            )
        )

        return Pair(videoPresets, audioPresets)
    }
}
