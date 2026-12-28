package com.youdrop.app.core.engine

/**
 * Pure parser and byte-accounting state for yt-dlp `[download]` output.
 *
 * yt-dlp prints a `[download] Destination: <path>` line for every download attempt, including
 * resume/re-extraction retries of the same file. Counting each Destination line as a new stream
 * inflated `videoBytes`/`audioBytes` by N x stream size in previous builds.
 *
 * This tracker keys totals and downloaded bytes by the normalized destination path, so repeated
 * Destination lines for the same file are idempotent. Progress percent changes on the same path
 * overwrite that path's downloaded estimate instead of inventing phantom streams, and subtitle
 * `[download]` lines are ignored because they are not media bytes.
 *
 * The class intentionally has no Android dependencies so it can be unit-tested on the JVM.
 */
class YtDlpProgressTracker(
    private val isAudioOnly: Boolean,
    private val expectedCombinedTotalBytes: Long = 0L,
    private val expectedAudioBytes: Long = 0L
) {
    data class Sample(
        val subtitlePhase: Boolean,
        val rawPercent: Float,
        val linePercent: Float,
        val expectedStreamCount: Int,
        val destinationLines: Int,
        val uniqueDestinations: Int,
        val activeDestination: String?,
        val parsedLineTotalBytes: Long,
        val unifiedTotalBytes: Long,
        val unifiedDownloadedBytes: Long,
        val videoBytes: Long,
        val audioBytes: Long,
        val transferStarted: Boolean,
        val isRetryLine: Boolean
    )

    // Insertion-ordered maps preserve stream order for video/audio attribution.
    private val destinationTotals = LinkedHashMap<String, Long>()
    private val destinationDownloaded = LinkedHashMap<String, Long>()

    private var activeDestination: String? = null
    private var ignoredDestination: String? = null
    private var subtitleWritePhase = false
    private var expectedStreamCount = 1
    private var explicitStreamCount = false
    private var destinationLineCount = 0
    private var implicitStreamCounter = 0
    private var pendingResumeBytes: Long? = null
    private var transferStarted = false
    private var lastRawPercent = -1f
    private var lastLinePercent = -1f
    private var lastParsedLineTotal = 0L
    private var lastIsRetryLine = false

    fun onLine(rawLine: String, hookProgress: Float = 0f): Sample {
        val cleanLine = rawLine.orEmpty()
        val isRetry = isRetryLine(cleanLine)
        val isDestinationLine = destinationLineRegex.containsMatchIn(cleanLine)

        if (isSubtitleWritingLine(cleanLine)) {
            subtitleWritePhase = true
        }

        if (isDestinationLine) {
            val destinationPath = extractDestinationPath(cleanLine)
            if (isSubtitlePath(destinationPath)) {
                // Subtitle downloads are never media streams. Keep ignoring their progress lines
                // until the next media format/Destination resets the phase.
                subtitleWritePhase = true
                pendingResumeBytes = null
            } else {
                subtitleWritePhase = false
                registerDestination(destinationPath)
            }
        }

        formatListRegex.find(cleanLine)?.groupValues?.getOrNull(1)?.let { formats ->
            val parsedCount = (formats.count { it == '+' } + 1).coerceAtLeast(1)
            // A format list is a media-format line; any prior subtitle download phase is over.
            subtitleWritePhase = false
            if (!explicitStreamCount || parsedCount != expectedStreamCount) {
                expectedStreamCount = parsedCount
                explicitStreamCount = true
                trimDestinationsToExpected()
            }
        }

        val mediaDownloadLine = cleanLine.contains("[download]") &&
            !subtitleWritePhase &&
            !isDestinationLine &&
            !isRetry
        val linePercent = if (mediaDownloadLine) {
            percentRegex.find(cleanLine)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: -1f
        } else {
            -1f
        }
        // Only trust yt-dlp progress on actual progress lines. Some callback implementations carry
        // a stale progress value onto unrelated `[download]` notices.
        val isProgressLine = mediaDownloadLine &&
            (linePercent >= 0f || (hookProgress > 0f && totalBytesRegex.containsMatchIn(cleanLine)))
        // Prefer the explicit percentage printed on the current line. The callback hook value can
        // still carry the previous stream's percent on a stale/duplicate line.
        val rawPercent = when {
            !isProgressLine -> -1f
            linePercent >= 0f -> linePercent.coerceIn(0f, 100f)
            else -> hookProgress.coerceIn(0f, 100f)
        }
        val parsedLineTotal = if (mediaDownloadLine) {
            totalBytesRegex.find(cleanLine)?.let { match ->
                parseSizeToBytes(match.groupValues[1], match.groupValues[2])
            } ?: 0L
        } else {
            0L
        }
        val resumeBytes = if (!subtitleWritePhase && !isDestinationLine && !isRetry) {
            resumeByteRegex.find(cleanLine)?.groupValues?.getOrNull(1)?.toLongOrNull()
        } else {
            null
        }

        if (!subtitleWritePhase && !isDestinationLine && !isRetry) {
            if (resumeBytes != null && ignoredDestination == null) {
                // yt-dlp emits this line before the corresponding Destination line. Stash it so
                // a fresh-session resume never creates an implicit phantom stream, and a resume
                // for the next stream never overwrites the previously active stream.
                pendingResumeBytes = resumeBytes.coerceAtLeast(0L)
            } else if (isProgressLine) {
                if (ignoredDestination == null) {
                    val key = activeDestination ?: createImplicitDestination()
                    if (key != null) {
                        if (pendingResumeBytes != null) applyPendingResume(key)
                        if (parsedLineTotal > 0L) {
                            destinationTotals[key] = parsedLineTotal
                        }
                        val total = destinationTotals[key] ?: 0L
                        if (rawPercent >= 0f && total > 0L) {
                            val downloaded = ((total.toDouble() * rawPercent.toDouble()) / 100.0).toLong()
                            destinationDownloaded[key] = downloaded.coerceIn(0L, total)
                            if (rawPercent > 0f || downloaded > 0L) transferStarted = true
                        } else if (total > 0L) {
                            val existing = destinationDownloaded[key] ?: 0L
                            destinationDownloaded[key] = existing.coerceIn(0L, total)
                        }
                    }
                }
            }
        }

        lastRawPercent = rawPercent
        lastLinePercent = linePercent
        lastParsedLineTotal = parsedLineTotal
        lastIsRetryLine = isRetry
        return buildSample(
            rawPercent = rawPercent,
            linePercent = linePercent,
            parsedLineTotal = parsedLineTotal,
            isRetryLine = isRetry
        )
    }

    /** Returns the current accounting snapshot without consuming an output line. */
    fun snapshot(): Sample = buildSample(
        rawPercent = lastRawPercent,
        linePercent = lastLinePercent,
        parsedLineTotal = lastParsedLineTotal,
        isRetryLine = lastIsRetryLine
    )

    /**
     * Marks all known media streams complete. yt-dlp only starts merging after every requested
     * format has finished, and the last progress line is not always emitted/dispatched before
     * `[Merger]`.
     */
    fun completeForMerge(): Sample {
        destinationTotals.forEach { (key, total) ->
            if (total > 0L) destinationDownloaded[key] = total
        }
        return snapshot()
    }

    /**
     * Returns final stream bytes clamped to the actual finished media file. Used for diagnostics
     * and to guarantee `videoBytes + audioBytes <= actualFileBytes`.
     */
    fun finalize(actualFileBytes: Long = 0L): Sample {
        val completed = completeForMerge()
        val (clampedVideo, clampedAudio) = clampStreamBytes(
            completed.videoBytes,
            completed.audioBytes,
            actualFileBytes
        )
        return completed.copy(videoBytes = clampedVideo, audioBytes = clampedAudio)
    }

    private fun extractDestinationPath(cleanLine: String): String {
        val raw = destinationLineRegex.find(cleanLine)?.groupValues?.getOrNull(1)?.trim()
            ?: cleanLine.substringAfter("Destination:", "").trim()
        val unquoted = raw.removeSurrounding("\"").removeSurrounding("'").trim()
        val normalized = unquoted.replace('\\', '/')
        val withoutPart = if (normalized.endsWith(".part", ignoreCase = true)) {
            normalized.dropLast(".part".length)
        } else {
            normalized
        }
        return withoutPart.trim().ifBlank { "__unknown_destination" }
    }

    private fun registerDestination(path: String) {
        destinationLineCount++
        if (destinationTotals.containsKey(path)) {
            // Repeated Destination for the same normalized path (resume/re-extraction): keep the
            // existing stream bucket and progress instead of creating a phantom stream.
            markPreviousDestinationComplete(path)
            ignoredDestination = null
            activeDestination = path
            if (pendingResumeBytes != null) applyPendingResume(path)
            return
        }
        if (explicitStreamCount && destinationTotals.size >= expectedStreamCount.coerceAtLeast(1)) {
            // More unique paths than announced formats (for example an unexpected auxiliary
            // file). Do not count it as a media stream or let its progress overwrite a real one.
            ignoredDestination = path
            activeDestination = null
            pendingResumeBytes = null
            return
        }
        ignoredDestination = null
        // Moving to a new stream means the previous stream's downloader finished: yt-dlp
        // downloads requested formats sequentially and only then merges. Repeating an existing
        // path never creates another bucket.
        markPreviousDestinationComplete(path)
        destinationTotals[path] = 0L
        destinationDownloaded[path] = 0L
        activeDestination = path
        if (pendingResumeBytes != null) applyPendingResume(path)
    }

    private fun applyPendingResume(key: String) {
        val pending = pendingResumeBytes ?: return
        if (!destinationTotals.containsKey(key)) return
        val total = destinationTotals[key] ?: 0L
        val bounded = if (total > 0L) pending.coerceIn(0L, total) else pending.coerceAtLeast(0L)
        destinationDownloaded[key] = bounded
        if (bounded > 0L) transferStarted = true
        pendingResumeBytes = null
    }

    private fun markPreviousDestinationComplete(nextKey: String) {
        val previous = activeDestination
        if (previous != null && previous != nextKey && destinationTotals.containsKey(previous)) {
            val total = destinationTotals[previous] ?: 0L
            if (total > 0L) {
                destinationDownloaded[previous] = total
            }
        }
    }

    private fun trimDestinationsToExpected() {
        if (!explicitStreamCount) return
        val limit = expectedStreamCount.coerceAtLeast(1)
        while (destinationTotals.size > limit) {
            val newest = destinationTotals.keys.last()
            destinationTotals.remove(newest)
            destinationDownloaded.remove(newest)
            if (activeDestination == newest) {
                activeDestination = destinationTotals.keys.lastOrNull()
            }
            if (ignoredDestination == newest) ignoredDestination = null
        }
    }

    private fun createImplicitDestination(): String? {
        if (explicitStreamCount && destinationTotals.size >= expectedStreamCount.coerceAtLeast(1)) {
            ignoredDestination = "__ignored_stream_${++implicitStreamCounter}"
            activeDestination = null
            return null
        }
        val key = "__stream_${++implicitStreamCounter}"
        destinationTotals[key] = 0L
        destinationDownloaded[key] = 0L
        activeDestination = key
        return key
    }

    private fun buildSample(
        rawPercent: Float,
        linePercent: Float,
        parsedLineTotal: Long,
        isRetryLine: Boolean
    ): Sample {
        val knownTotals = destinationTotals.values.filter { it > 0L }
        val unifiedTotalBytes = when {
            isAudioOnly -> {
                val activeTotal = activeDestination?.let { destinationTotals[it] } ?: 0L
                activeTotal.takeIf { it > 0L }
                    ?: knownTotals.firstOrNull()
                    ?: expectedCombinedTotalBytes
            }
            knownTotals.isEmpty() -> expectedCombinedTotalBytes
            knownTotals.size == 1 && expectedStreamCount > 1 -> {
                val firstTotal = knownTotals.first()
                val audioReserve = when {
                    expectedAudioBytes > 0L -> expectedAudioBytes
                    else -> (firstTotal * 9L) / 100L
                }
                // If a second destination already reported resume bytes before its first size
                // line, keep the progress denominator at least that large so downloaded bytes
                // stay <= total while the stream size is still unknown.
                val pendingUnknownBytes = destinationTotals.entries.sumOf { (key, total) ->
                    if (total <= 0L) (destinationDownloaded[key] ?: 0L) else 0L
                }
                firstTotal + maxOf(audioReserve, pendingUnknownBytes)
            }
            else -> knownTotals.sum()
        }

        val rawDownloaded = destinationDownloaded.values.sum()
        val unifiedDownloadedBytes = if (unifiedTotalBytes > 0L) {
            rawDownloaded.coerceIn(0L, unifiedTotalBytes)
        } else {
            rawDownloaded.coerceAtLeast(0L)
        }

        fun boundedDownloaded(key: String): Long {
            val downloaded = (destinationDownloaded[key] ?: 0L).coerceAtLeast(0L)
            val total = destinationTotals[key] ?: 0L
            return if (total > 0L) downloaded.coerceAtMost(total) else downloaded
        }

        val orderedKeys = destinationTotals.keys.toList()
        var videoBytes = 0L
        var audioBytes = 0L
        if (isAudioOnly) {
            audioBytes = unifiedDownloadedBytes
        } else if (orderedKeys.isEmpty() || orderedKeys.size == 1) {
            videoBytes = unifiedDownloadedBytes
        } else {
            videoBytes = boundedDownloaded(orderedKeys[0])
            audioBytes = boundedDownloaded(orderedKeys[1])
        }
        // Guarantee the exported stream breakdown can never exceed the accounted media total.
        if (!isAudioOnly && unifiedTotalBytes > 0L && videoBytes + audioBytes > unifiedTotalBytes) {
            val overflow = videoBytes + audioBytes - unifiedTotalBytes
            val trimmedAudio = (audioBytes - overflow).coerceAtLeast(0L)
            val remainingOverflow = overflow - (audioBytes - trimmedAudio)
            audioBytes = trimmedAudio
            if (remainingOverflow > 0L) {
                videoBytes = (videoBytes - remainingOverflow).coerceAtLeast(0L)
            }
        }

        val reportedExpectedCount = if (explicitStreamCount) {
            expectedStreamCount
        } else {
            maxOf(expectedStreamCount, destinationTotals.size.coerceAtLeast(1))
        }

        return Sample(
            subtitlePhase = subtitleWritePhase,
            rawPercent = rawPercent,
            linePercent = linePercent,
            expectedStreamCount = reportedExpectedCount,
            destinationLines = destinationLineCount,
            uniqueDestinations = destinationTotals.size,
            activeDestination = activeDestination,
            parsedLineTotalBytes = parsedLineTotal,
            unifiedTotalBytes = unifiedTotalBytes,
            unifiedDownloadedBytes = unifiedDownloadedBytes,
            videoBytes = videoBytes,
            audioBytes = audioBytes,
            transferStarted = transferStarted,
            isRetryLine = isRetryLine
        )
    }

    companion object {
        private val destinationLineRegex = Regex("""\[download]\s+Destination:\s*(.*)""")
        private val percentRegex = Regex("""(\d+(?:\.\d+)?)%""")
        private val totalBytesRegex = Regex("""of\s+~?\s*([\d.]+)\s*([KMGT]?i?B)""", RegexOption.IGNORE_CASE)
        private val resumeByteRegex = Regex("""Resuming download at byte\s+(\d+)""", RegexOption.IGNORE_CASE)
        private val formatListRegex =
            Regex("""Downloading\s+\d+\s+format\(s\):\s*([0-9A-Za-z._-]+(?:\s*\+\s*[0-9A-Za-z._-]+)*)""")
        private val subtitleExtensions = listOf(
            ".vtt", ".srt", ".ass", ".ssa", ".lrc", ".ttml", ".json3", ".sbv"
        )

        fun isFormatListLine(line: String): Boolean = formatListRegex.containsMatchIn(line)

        fun isRetryLine(line: String): Boolean =
            line.contains("Retrying", ignoreCase = true) ||
                line.contains("Will retry", ignoreCase = true) ||
                line.contains("Got error", ignoreCase = true)

        fun isSubtitleWritingLine(line: String): Boolean =
            line.contains("Writing video subtitles", ignoreCase = true) ||
                line.contains("Writing video automatic captions", ignoreCase = true) ||
                line.contains("Downloading subtitles:", ignoreCase = true)

        fun isSubtitlePath(path: String): Boolean {
            val lower = path.lowercase()
            return subtitleExtensions.any { lower.endsWith(it) }
        }

        fun parseSizeToBytes(valueStr: String, unitStr: String): Long {
            val num = valueStr.toDoubleOrNull() ?: return 0L
            val unit = unitStr.uppercase()
            val multiplier = when {
                unit.startsWith("T") -> 1024L * 1024L * 1024L * 1024L
                unit.startsWith("G") -> 1024L * 1024L * 1024L
                unit.startsWith("M") -> 1024L * 1024L
                unit.startsWith("K") -> 1024L
                else -> 1L
            }
            return (num * multiplier).toLong()
        }

        /**
         * Clamps reported per-stream bytes so video + audio can never exceed the actual final
         * merged/exported media size. Audio is trimmed first, then video if it alone overflows.
         */
        fun clampStreamBytes(videoBytes: Long, audioBytes: Long, actualFileBytes: Long): Pair<Long, Long> {
            val video = videoBytes.coerceAtLeast(0L)
            val audio = audioBytes.coerceAtLeast(0L)
            if (actualFileBytes <= 0L) return video to audio
            if (video >= actualFileBytes) return actualFileBytes to 0L
            val remaining = actualFileBytes - video
            return video to minOf(audio, remaining)
        }
    }
}
