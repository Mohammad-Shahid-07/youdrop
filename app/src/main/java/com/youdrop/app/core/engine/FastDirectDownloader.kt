package com.youdrop.app.core.engine

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import com.youdrop.app.core.extractor.DirectStreamSource
import com.youdrop.app.core.extractor.InnerTubeFastClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

object FastDirectDownloader {

    const val PARALLEL_CONNECTIONS = 8
    const val USER_AGENT = InnerTubeFastClient.VISIONOS_USER_AGENT
    const val REFERER = "https://www.youtube.com/"
    const val ORIGIN = "https://www.youtube.com"

    /** Per-range retries. Each retry resumes from the last byte actually written. */
    private const val MAX_RANGE_ATTEMPTS = 3

    /** Spacing between segment start-ups so 8 sockets never open in the same millisecond. */
    private const val SEGMENT_START_STAGGER_MS = 110L

    /** Safe bounded Range chunk size for non-WebPO YouTube clients (debug (7).txt: <= 1 MiB returned 206). */
    private const val YOUTUBE_SAFE_CHUNK_BYTES = 512L * 1024L

    /**
     * Thrown when the CDN rejects the signature outright; retrying cannot help. The executor
     * catches this to re-mint the URL once before falling back to yt-dlp.
     */
    class StreamUrlDeadException(message: String) : Exception(message)

    private val highSpeedDispatcher = Dispatcher().apply {
        maxRequests = 64
        maxRequestsPerHost = 32
    }

    private val highSpeedConnectionPool = ConnectionPool(32, 5, TimeUnit.MINUTES)

    private val streamHttpClient by lazy {
        com.youdrop.app.App.sharedOkHttpClient.newBuilder()
            .dispatcher(highSpeedDispatcher)
            .connectionPool(highSpeedConnectionPool)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS) // No call timeout for large media streams
            .build()
    }

    /**
     * Short-deadline client for the 1-byte Content-Length probe. The stream client deliberately has
     * no call timeout (transfers run for minutes), which let a stalled probe hold the whole task at
     * "Connecting..." for the full 25 s read timeout before a single byte was requested.
     */
    private val probeHttpClient by lazy {
        com.youdrop.app.App.sharedOkHttpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    }

    enum class StreamHeaderMode {
        MINIMAL,
        V1_COOKIES
    }

    data class TailProbeResult(
        val allowed: Boolean,
        val headerMode: StreamHeaderMode,
        val summary: String
    )

    data class AudioMetadata(
        val title: String?,
        val artist: String?,
        val sourceUrl: String?,
        val thumbnailUrl: String?,
        val videoId: String?
    )

    /**
     * Builds the request for one CDN stream using either minimal UA-only headers or exact v1
     * headers (User-Agent + Referer + Origin + WebView Cookie), whichever passed the tail probe.
     */
    private fun createStreamRequestBuilder(
        url: String,
        source: DirectStreamSource? = null,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES
    ): Request.Builder {
        val builder = Request.Builder().url(url)
        val headers = when (headerMode) {
            StreamHeaderMode.MINIMAL -> InnerTubeFastClient.minimalStreamHeaders(url, source?.clientKey)
            StreamHeaderMode.V1_COOKIES -> InnerTubeFastClient.v1StreamHeaders(url)
        }
        headers.forEach { (name, value) -> builder.addHeader(name, value) }
        return builder
    }

    /**
     * Fast (< 500ms) parallel 1 KB tail-byte probe comparing minimal UA-only headers vs exact v1
     * headers (UA + Referer + Origin + Cookie). Catches YouTube's ~31% non-JS cutoff immediately
     * before transferring any media bytes, and selects the header set that passes HTTP 206.
     */
    suspend fun probeTailAccess(
        videoUrl: String?,
        audioUrl: String?,
        videoClientKey: String?,
        audioClientKey: String?
    ): TailProbeResult = coroutineScope {
        val started = System.currentTimeMillis()
        fun tailRange(url: String): String? {
            val clen = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return null
            if (clen <= 2048L) return null
            return "bytes=${clen - 1024L}-${clen - 1L}"
        }
        suspend fun checkOne(url: String, clientKey: String?, mode: StreamHeaderMode): Int {
            val range = tailRange(url) ?: return 206
            val headers = when (mode) {
                StreamHeaderMode.MINIMAL -> InnerTubeFastClient.minimalStreamHeaders(url, clientKey)
                StreamHeaderMode.V1_COOKIES -> InnerTubeFastClient.v1StreamHeaders(url)
            }
            return runCatching {
                val req = Request.Builder().url(url).apply {
                    headers.forEach { (k, v) -> addHeader(k, v) }
                    addHeader("Range", range)
                }.build()
                probeHttpClient.newCall(req).execute().use { it.code }
            }.getOrDefault(-1)
        }

        val vMinJob = videoUrl?.let { async(Dispatchers.IO) { checkOne(it, videoClientKey, StreamHeaderMode.MINIMAL) } }
        val vV1Job = videoUrl?.let { async(Dispatchers.IO) { checkOne(it, videoClientKey, StreamHeaderMode.V1_COOKIES) } }
        val aMinJob = audioUrl?.let { async(Dispatchers.IO) { checkOne(it, audioClientKey, StreamHeaderMode.MINIMAL) } }
        val aV1Job = audioUrl?.let { async(Dispatchers.IO) { checkOne(it, audioClientKey, StreamHeaderMode.V1_COOKIES) } }

        val vMin = vMinJob?.await()
        val vV1 = vV1Job?.await()
        val aMin = aMinJob?.await()
        val aV1 = aV1Job?.await()

        val minOk = (vMin == null || vMin == 206) && (aMin == null || aMin == 206)
        val v1Ok = (vV1 == null || vV1 == 206) && (aV1 == null || aV1 == 206)
        val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(0L)
        fun fmt(code: Int?): String = when (code) {
            null -> "-"
            -1 -> "err"
            else -> code.toString()
        }
        val (allowed, mode) = when {
            minOk -> true to StreamHeaderMode.MINIMAL
            v1Ok -> true to StreamHeaderMode.V1_COOKIES
            else -> false to StreamHeaderMode.V1_COOKIES
        }
        val pickLabel = if (!allowed) "reject" else mode.name.lowercase()
        TailProbeResult(
            allowed = allowed,
            headerMode = mode,
            summary = "vMin=${fmt(vMin)} vV1=${fmt(vV1)} aMin=${fmt(aMin)} aV1=${fmt(aV1)} pick=$pickLabel elapsed=${elapsed}ms"
        )
    }

    /**
     * Checks if a direct stream URL is present and not expired (with 60-second buffer, matching 1DM logic).
     */
    fun isStreamUrlValid(url: String?): Boolean =
        com.youdrop.app.core.extractor.DirectStreamValidator.isEligibleUrl(url)

    /**
     * Downloads direct googlevideo.com streams using true IDM-style 8-connection parallel segmented streaming.
     */
    suspend fun downloadFast(
        taskId: String?,
        videoUrl: String?,
        audioUrl: String?,
        outputFile: File,
        videoSource: DirectStreamSource? = null,
        audioSource: DirectStreamSource? = null,
        concurrency: Int = PARALLEL_CONNECTIONS,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES,
        tailVerified: Boolean = false,
        audioMetadata: AudioMetadata? = null,
        onDiag: suspend (String) -> Unit = {},
        onProgress: suspend (
            percent: Int,
            downloadedBytes: Long,
            totalBytes: Long,
            speedBytesPerSec: Long,
            activeConnections: Int,
            segmentProgressCsv: String
        ) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val startTime = System.currentTimeMillis()
            var lastCallbackTime = 0L
            val parallelCount = concurrency.coerceIn(1, PARALLEL_CONNECTIONS)

            if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                throw kotlinx.coroutines.CancellationException("Task $taskId was paused before start")
            }

            val parentDir = outputFile.parentFile ?: outputFile
            parentDir.mkdirs()

            // Case 1: Single stream (Audio-only OR pre-muxed progressive video)
            if (videoUrl.isNullOrBlank() || audioUrl.isNullOrBlank()) {
                val singleUrl = if (!videoUrl.isNullOrBlank()) videoUrl else (audioUrl ?: error("No direct URL provided"))
                val singleSource = if (!videoUrl.isNullOrBlank()) videoSource else audioSource
                val totalBytes = fetchContentLength(singleUrl, singleSource, headerMode)
                val downloadedAtomic = AtomicLong(0L)
                val activeConns = AtomicInteger(0)

                val segmentFractions = FloatArray(parallelCount) { 0f }

                // Download into a .part file so an interrupted attempt is never picked up as a finished media file.
                // The .vgstate sidecar records per-segment byte offsets so a paused transfer resumes instead of restarting.
                val partialFile = File(parentDir, outputFile.name + ".part")
                val stateFile = File(parentDir, outputFile.name + ".part.vgstate")

                val emitProgress: (Boolean) -> Unit = { force ->
                    val current = downloadedAtomic.get()
                    val now = System.currentTimeMillis()
                    if (force || now - lastCallbackTime >= 250 || (totalBytes > 0 && current >= totalBytes)) {
                        lastCallbackTime = now
                        val elapsedSec = ((now - startTime) / 1000.0).coerceAtLeast(0.1)
                        val speed = if (force) 0L else (current / elapsedSec).toLong()
                        val pct = if (totalBytes > 0) ((current * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                        val csv = segmentFractions.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) }
                        val conns = activeConns.get().coerceIn(1, parallelCount)
                        kotlinx.coroutines.runBlocking {
                            onProgress(pct, current, totalBytes, speed, conns, csv)
                        }
                    }
                }

                downloadStreamInSegments(
                    taskId = taskId,
                    url = singleUrl,
                    source = singleSource,
                    targetFile = partialFile,
                    stateFile = stateFile,
                    totalBytes = totalBytes,
                    parallelCount = parallelCount,
                    headerMode = headerMode,
                    tailVerified = tailVerified,
                    activeConns = activeConns,
                    onSegmentProgress = { segIndex, fraction ->
                        if (segIndex in segmentFractions.indices) {
                            segmentFractions[segIndex] = fraction
                        }
                    },
                    onResumedBytes = { resumed ->
                        if (resumed > 0L) {
                            downloadedAtomic.set(resumed)
                            emitProgress(true)
                        }
                    },
                    onDiag = onDiag,
                    onBytesRead = { bytesJustRead ->
                        downloadedAtomic.addAndGet(bytesJustRead)
                        emitProgress(false)
                    }
                )

                if (partialFile.length() <= 0L) {
                    error("Direct stream produced an empty file")
                }
                // A pause that lands after the last byte must keep the finished .part resumable,
                // so the next run only has to rename it instead of transferring again.
                if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                    throw kotlinx.coroutines.CancellationException("Task $taskId was paused before finalizing")
                }
                SegmentResumeState.delete(stateFile)
                runCatching { File(parentDir, partialFile.name + ".identity").delete() }
                if (outputFile.exists() && !outputFile.delete()) {
                    error("Could not replace existing output file ${outputFile.name}")
                }
                val isOpusTarget = outputFile.extension.equals("opus", ignoreCase = true)
                val targetExtLower = outputFile.extension.lowercase()
                val sourceLooksWebm = (singleSource?.container?.equals("webm", ignoreCase = true) == true) ||
                    containerFromUrl(singleUrl) == "webm"
                val jpegBytes = if (audioMetadata != null && targetExtLower in setOf("opus", "m4a", "webm")) {
                    kotlinx.coroutines.withTimeoutOrNull(3_000L) {
                        com.youdrop.app.core.storage.ThumbnailStore.loadJpegBytes(
                            audioMetadata.thumbnailUrl,
                            audioMetadata.videoId
                        )
                    }
                } else null
                if (isOpusTarget && sourceLooksWebm) {
                    val remuxed = File(parentDir, "${outputFile.nameWithoutExtension}.remux.opus")
                    runCatching { remuxed.delete() }
                    var remuxOk = false
                    if (audioMetadata != null) {
                        onDiag("remuxing WebM/Opus -> Ogg .opus with tags (cover=${if (jpegBytes != null) "${jpegBytes.size}B" else "none"})")
                        remuxOk = remuxWebmOpusToOgg(partialFile, remuxed, audioMetadata, jpegBytes)
                        if (!remuxOk) {
                            onDiag("tagged opus remux failed; retrying plain -vn -c:a copy")
                            runCatching { remuxed.delete() }
                        }
                    } else {
                        onDiag("remuxing WebM/Opus -> Ogg .opus via FFmpeg -vn -c:a copy")
                    }
                    if (!remuxOk) {
                        remuxOk = remuxWebmOpusToOgg(partialFile, remuxed, null, null)
                    }
                    if (!remuxOk) {
                        error("FFmpeg could not remux WebM/Opus stream to .opus")
                    }
                    if (!remuxed.renameTo(outputFile)) {
                        remuxed.copyTo(outputFile, overwrite = true)
                        remuxed.delete()
                    }
                    runCatching { partialFile.delete() }
                } else if (audioMetadata != null && targetExtLower in setOf("m4a", "webm")) {
                    val tagged = File(parentDir, "${outputFile.nameWithoutExtension}.tagged.$targetExtLower")
                    runCatching { tagged.delete() }
                    val tagOk = tagAudioFileBestEffort(partialFile, tagged, targetExtLower, audioMetadata, jpegBytes)
                    if (tagOk) {
                        onDiag("embedded metadata/cover into .$targetExtLower (cover=${if (jpegBytes != null) "${jpegBytes.size}B" else "none"})")
                        if (!tagged.renameTo(outputFile)) {
                            tagged.copyTo(outputFile, overwrite = true)
                            tagged.delete()
                        }
                        runCatching { partialFile.delete() }
                    } else {
                        onDiag("audio metadata/cover embed skipped for .$targetExtLower; keeping clean original stream")
                        runCatching { tagged.delete() }
                        if (!partialFile.renameTo(outputFile)) {
                            partialFile.copyTo(outputFile, overwrite = true)
                            partialFile.delete()
                        }
                    }
                } else if (!partialFile.renameTo(outputFile)) {
                    partialFile.copyTo(outputFile, overwrite = true)
                    partialFile.delete()
                }
                return@runCatching outputFile
            }

            // Case 2: Separate video + audio streams -> download with client-matched headers, then mux.
            // Temp files carry the real delivery container so FFmpeg (and resume state) never see a
            // WebM/Opus payload under a .mp4/.m4a name. MediaMuxer is only used for H.264+AAC -> MP4;
            // every other pair goes straight to FFmpeg stream copy.
            val videoContainer = videoSource?.container ?: containerFromUrl(videoUrl)
            val audioContainer = audioSource?.container ?: containerFromUrl(audioUrl)
            val videoTempExt = if (videoContainer == "webm") "webm" else "mp4"
            val audioTempExt = if (audioContainer == "webm") "webm" else "m4a"
            val tempVideo = File(parentDir, "${outputFile.nameWithoutExtension}_temp_v.$videoTempExt.part")
            val tempAudio = File(parentDir, "${outputFile.nameWithoutExtension}_temp_a.$audioTempExt.part")
            val videoStateFile = File(parentDir, "${outputFile.nameWithoutExtension}_temp_v.vgstate")
            val audioStateFile = File(parentDir, "${outputFile.nameWithoutExtension}_temp_a.vgstate")
            val partialFile = File(parentDir, outputFile.name + ".part")

            val (videoSize, audioSize) = coroutineScope {
                val vJob = async { fetchContentLength(videoUrl, videoSource, headerMode) }
                val aJob = async { fetchContentLength(audioUrl, audioSource, headerMode) }
                vJob.await() to aJob.await()
            }
            val combinedTotal = (videoSize.takeIf { it > 0 } ?: 0L) + (audioSize.takeIf { it > 0 } ?: 0L)
            val downloadedAtomic = AtomicLong(0L)
            val activeConns = AtomicInteger(0)

            val segmentFractions = FloatArray(parallelCount) { 0f }

            val reportProgress: (Boolean) -> Unit = { force ->
                val current = downloadedAtomic.get()
                val now = System.currentTimeMillis()
                if (force || now - lastCallbackTime >= 250) {
                    lastCallbackTime = now
                    val elapsedSec = ((now - startTime) / 1000.0).coerceAtLeast(0.1)
                    val speed = if (force) 0L else (current / elapsedSec).toLong()
                    val pct = if (combinedTotal > 0) ((current * 95L) / combinedTotal).toInt().coerceIn(0, 95) else 0
                    val csv = segmentFractions.joinToString(",") { String.format(java.util.Locale.US, "%.2f", it) }
                    val conns = activeConns.get().coerceIn(1, parallelCount)
                    kotlinx.coroutines.runBlocking {
                        onProgress(pct, current, combinedTotal, speed, conns, csv)
                    }
                }
            }

            val audioSockets = if (parallelCount >= 3) 2 else 1
            val videoSockets = (parallelCount - audioSockets).coerceAtLeast(1)

            val downloadVideoSegments: suspend () -> Unit = {
                downloadStreamInSegments(
                    taskId = taskId,
                    url = videoUrl,
                    source = videoSource,
                    targetFile = tempVideo,
                    stateFile = videoStateFile,
                    totalBytes = videoSize,
                    parallelCount = if (parallelCount == 1) 1 else videoSockets,
                    headerMode = headerMode,
                    tailVerified = tailVerified,
                    activeConns = activeConns,
                    onSegmentProgress = { idx, frac ->
                        if (idx in segmentFractions.indices) segmentFractions[idx] = frac
                    },
                    onResumedBytes = { resumed ->
                        if (resumed > 0L) {
                            downloadedAtomic.addAndGet(resumed)
                            reportProgress(true)
                        }
                    },
                    onDiag = { line -> onDiag("video: $line") },
                    onBytesRead = { delta ->
                        downloadedAtomic.addAndGet(delta)
                        reportProgress(false)
                    }
                )
            }
            val downloadAudioSegments: suspend () -> Unit = {
                downloadStreamInSegments(
                    taskId = taskId,
                    url = audioUrl,
                    source = audioSource,
                    targetFile = tempAudio,
                    stateFile = audioStateFile,
                    totalBytes = audioSize,
                    parallelCount = if (parallelCount == 1) 1 else audioSockets,
                    headerMode = headerMode,
                    tailVerified = tailVerified,
                    activeConns = activeConns,
                    onSegmentProgress = { idx, frac ->
                        val slot = if (parallelCount == 1) 0 else videoSockets + idx
                        if (slot in segmentFractions.indices) segmentFractions[slot] = frac
                    },
                    onResumedBytes = { resumed ->
                        if (resumed > 0L) {
                            downloadedAtomic.addAndGet(resumed)
                            reportProgress(true)
                        }
                    },
                    onDiag = { line -> onDiag("audio: $line") },
                    onBytesRead = { delta ->
                        downloadedAtomic.addAndGet(delta)
                        reportProgress(false)
                    }
                )
            }

            // Fast mode opens video (6 sockets) & audio (2 sockets) simultaneously = 8 connections.
            // Compatibility mode is strictly single-connection: video first, then audio.
            if (parallelCount == 1) {
                downloadVideoSegments()
                downloadAudioSegments()
            } else {
                coroutineScope {
                    val vJob = async { downloadVideoSegments() }
                    val aJob = async { downloadAudioSegments() }
                    awaitAll(vJob, aJob)
                }
            }

            if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                throw kotlinx.coroutines.CancellationException("Task $taskId was paused before muxing")
            }

            // Fast hardware-level mux only for H.264 + AAC -> MP4 (~0.5s). WebM/MKV, VP9/AV1 and
            // Opus pairs always go through FFmpeg stream copy so the container stays legal.
            onProgress(97, combinedTotal, combinedTotal, 0L, 0, "")
            val outputExt = File(outputFile.name.removeSuffix(".part")).extension.lowercase()
            val videoCodecIsH264 = videoSource?.codec?.contains("H.264", ignoreCase = true) == true ||
                videoSource?.codec?.contains("avc", ignoreCase = true) == true ||
                videoUrl.contains("avc1", ignoreCase = true) || videoUrl.contains("avc3", ignoreCase = true)
            val audioCodecIsAac = audioSource?.codec?.contains("AAC", ignoreCase = true) == true ||
                audioSource?.codec?.contains("mp4a", ignoreCase = true) == true ||
                audioUrl.contains("mp4a", ignoreCase = true)
            val allowMediaMuxer = outputExt == "mp4" && audioContainer == "mp4" &&
                videoCodecIsH264 && audioCodecIsAac
            muxVideoAndAudio(tempVideo, tempAudio, partialFile, allowMediaMuxer)

            if (partialFile.length() <= 0L) {
                error("Muxing produced an empty media file")
            }
            // Both streams are complete; a pause here only costs the (fast) mux again.
            if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                throw kotlinx.coroutines.CancellationException("Task $taskId was paused after muxing")
            }
            if (outputFile.exists() && !outputFile.delete()) {
                error("Could not replace existing output file ${outputFile.name}")
            }
            if (!partialFile.renameTo(outputFile)) {
                partialFile.copyTo(outputFile, overwrite = true)
                partialFile.delete()
            }

            // Only a finished file clears the byte maps and the stream partials.
            SegmentResumeState.delete(videoStateFile)
            SegmentResumeState.delete(audioStateFile)
            runCatching { File(parentDir, tempVideo.name + ".identity").delete() }
            runCatching { File(parentDir, tempAudio.name + ".identity").delete() }
            runCatching { tempVideo.delete() }
            runCatching { tempAudio.delete() }

            val finalSize = outputFile.length().takeIf { it > 0L } ?: combinedTotal
            onProgress(100, finalSize, finalSize, 0L, 0, "")
            outputFile
        }
    }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }

    private suspend fun downloadStreamInSegments(
        taskId: String?,
        url: String,
        source: DirectStreamSource?,
        targetFile: File,
        stateFile: File,
        totalBytes: Long,
        parallelCount: Int = PARALLEL_CONNECTIONS,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES,
        tailVerified: Boolean = false,
        activeConns: AtomicInteger,
        onSegmentProgress: (Int, Float) -> Unit = { _, _ -> },
        onResumedBytes: (Long) -> Unit = {},
        onDiag: suspend (String) -> Unit = {},
        onBytesRead: (Long) -> Unit
    ) = coroutineScope {
        if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
            throw kotlinx.coroutines.CancellationException("Task $taskId was paused")
        }

        var effectiveTotal = totalBytes
        if (effectiveTotal <= 0L) {
            val savedTotal = SegmentResumeState.readSavedTotalBytes(stateFile)
            if (savedTotal != null && savedTotal > 0L) {
                effectiveTotal = savedTotal
                onDiag("${targetFile.name}: length probe failed; using saved segment-state total=$savedTotal")
            }
        }

        // Unknown length OR non-WebPO YouTube client (VISIONOS/IOS/ANDROID/ANDROID_VR):
        // debug (7).txt proved VISIONOS accepts every bounded Range up to 1 MiB (v64k..v1m=206)
        // while plain GET, 2 MB chunks, and full-file requests (6.29 MiB) all return HTTP 403.
        // Use sequential 512 KB bounded Range chunks (zero parallel sockets, byte-exact resume),
        // and fall back to open-ended Range only when Content-Length is genuinely unknown.
        val isNonWebPoYouTube = url.contains("googlevideo.com", ignoreCase = true) &&
            !InnerTubeFastClient.profileForStreamUrl(url, source?.clientKey).supportsWebCookies
        val hasSavedSegmentState = stateFile.isFile &&
            (SegmentResumeState.readSavedTotalBytes(stateFile) ?: 0L) > 0L
        if (effectiveTotal <= 0L) {
            activeConns.incrementAndGet()
            try {
                downloadUnknownLengthResumable(
                    taskId = taskId,
                    url = url,
                    source = source,
                    targetFile = targetFile,
                    knownTotalBytes = 0L,
                    headerMode = headerMode,
                    onResumedBytes = onResumedBytes,
                    onSegmentProgress = onSegmentProgress,
                    onDiag = onDiag,
                    onBytesRead = onBytesRead
                )
                onSegmentProgress(0, 1f)
            } finally {
                activeConns.decrementAndGet()
            }
            return@coroutineScope
        }
        // Only downgrade to sequential 512 KB chunks when the tail probe was NOT verified at HTTP 206.
        // When the tail probe passes (matching v1), use fast parallel bounded Range sockets (6+2).
        if (!tailVerified && isNonWebPoYouTube && !hasSavedSegmentState) {
            activeConns.incrementAndGet()
            try {
                downloadFixedChunksResumable(
                    taskId = taskId,
                    url = url,
                    source = source,
                    targetFile = targetFile,
                    knownTotalBytes = effectiveTotal,
                    chunkSizeBytes = YOUTUBE_SAFE_CHUNK_BYTES,
                    headerMode = headerMode,
                    onResumedBytes = onResumedBytes,
                    onSegmentProgress = onSegmentProgress,
                    onDiag = onDiag,
                    onBytesRead = onBytesRead
                )
                onSegmentProgress(0, 1f)
            } finally {
                activeConns.decrementAndGet()
            }
            return@coroutineScope
        }

        // One socket for tiny streams (<= 2 MB), IDM-style parallel ranges above it.
        val requestedSegments = if (effectiveTotal <= 2L * 1024L * 1024L) 1 else parallelCount.coerceAtLeast(1)
        if (!targetFile.exists()) {
            // Byte offsets recorded for a temp file that is gone cannot be restored safely.
            SegmentResumeState.delete(stateFile)
        }
        val partBytesBefore = if (targetFile.exists()) targetFile.length() else 0L
        val stateBytesBefore = if (stateFile.exists()) stateFile.length() else 0L
        val notes = mutableListOf<String>()
        val streamId = SegmentResumeState.streamIdentity(url, effectiveTotal, source?.formatId)
        val resume = SegmentResumeState.open(
            stateFile = stateFile,
            streamId = streamId,
            totalBytes = effectiveTotal,
            planned = SegmentResumeState.plan(effectiveTotal, requestedSegments),
            onMessage = { notes.add(it) }
        )
        val restoredBytes = resume.downloadedTotal()
        if (restoredBytes > 0L) {
            onDiag(
                "${targetFile.name}: resume restored $restoredBytes/$effectiveTotal bytes " +
                    "(partBytes=$partBytesBefore stateBytes=$stateBytesBefore id=$streamId)"
            )
        } else {
            onDiag(
                "${targetFile.name}: fresh start 0/$effectiveTotal bytes " +
                    "(partBytes=$partBytesBefore stateBytes=$stateBytesBefore id=$streamId " +
                    "${notes.joinToString("; ").ifBlank { "state had no saved segments" }})"
            )
        }
        if (restoredBytes == 0L && targetFile.exists() && targetFile.length() > 0L) {
            // Fresh map over a stale/foreign `.part` (rotated format id or leftover bytes):
            // truncate so old trailing bytes can never survive behind the rewritten ranges.
            onDiag("${targetFile.name}: truncating stale partial bytes=${targetFile.length()}")
            RandomAccessFile(targetFile, "rw").use { it.setLength(0L) }
        }

        // Paint the restored byte map before the first socket opens so the UI resumes at the real
        // percentage instead of dropping to zero.
        resume.segments.indices.forEach { index -> onSegmentProgress(index, resume.fraction(index)) }
        restoredBytes.takeIf { it > 0L }?.let(onResumedBytes)

        try {
            resume.segments.mapIndexed { index, segment ->
                async(Dispatchers.IO) {
                    coroutineContext.ensureActive()
                    if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                        throw kotlinx.coroutines.CancellationException("Task $taskId was paused")
                    }
                    // Opening 8 ranged connections in the same millisecond is what makes
                    // googlevideo answer 429/503 on mobile networks; a small ramp avoids it.
                    if (index > 0 && segment.nextOffset <= segment.end) {
                        delay(SEGMENT_START_STAGGER_MS * index)
                    }
                    activeConns.incrementAndGet()
                    try {
                        val from = segment.nextOffset
                        if (from <= segment.end) {
                            downloadByteRange(
                                taskId = taskId,
                                url = url,
                                source = source,
                                targetFile = targetFile,
                                startByte = from,
                                endByte = segment.end,
                                expectedBytes = segment.end - from + 1L,
                                headerMode = headerMode,
                                segmentIndex = index,
                                onDiag = onDiag
                            ) { bytesRead ->
                                resume.recordBytes(index, bytesRead)
                                onSegmentProgress(index, resume.fraction(index))
                                resume.persist()
                                onBytesRead(bytesRead)
                            }
                        }
                        onSegmentProgress(index, 1f)
                    } finally {
                        activeConns.decrementAndGet()
                    }
                }
            }.awaitAll()
        } finally {
            // Pause/cancellation lands here too: flush the byte map so the next run continues.
            resume.persist(force = true)
        }
    }

    /**
     * Sequential bounded-Range downloader for non-WebPO YouTube clients (`VISIONOS`/`IOS`/etc.).
     * debug (7).txt proved VISIONOS accepts bounded Ranges up to 1 MiB while rejecting larger
     * ranges and plain GET with HTTP 403. Uses 1 socket per stream (512 KB slices) with byte-exact
     * resume via `.identity` and logs the exact failing byte range on any 403/410.
     */
    private suspend fun downloadFixedChunksResumable(
        taskId: String?,
        url: String,
        source: DirectStreamSource?,
        targetFile: File,
        knownTotalBytes: Long,
        chunkSizeBytes: Long,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES,
        onResumedBytes: (Long) -> Unit = {},
        onSegmentProgress: (Int, Float) -> Unit = { _, _ -> },
        onDiag: suspend (String) -> Unit,
        onBytesRead: (Long) -> Unit
    ) {
        val identityFile = File(targetFile.parentFile, targetFile.name + ".identity")
        val currentIdentity = SegmentResumeState.streamIdentity(url, knownTotalBytes, source?.formatId)
        var offset = if (targetFile.exists()) targetFile.length() else 0L
        if (offset > knownTotalBytes) {
            onDiag("${targetFile.name}: partial bytes=$offset exceeds total=$knownTotalBytes; restarting from byte 0")
            runCatching { RandomAccessFile(targetFile, "rw").use { it.setLength(0L) } }
            offset = 0L
        }
        if (offset > 0L) {
            val savedIdentity = runCatching { if (identityFile.isFile) identityFile.readText().trim() else null }.getOrNull()
            if (savedIdentity != currentIdentity) {
                onDiag(
                    "${targetFile.name}: partial bytes=$offset has no matching identity " +
                        "(state=${savedIdentity ?: "none"} current=$currentIdentity); restarting from byte 0"
                )
                runCatching { RandomAccessFile(targetFile, "rw").use { it.setLength(0L) } }
                offset = 0L
            } else {
                onDiag("${targetFile.name}: 512K-chunk resuming at byte $offset/$knownTotalBytes")
                onSegmentProgress(0, (offset.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 1f))
                onResumedBytes(offset)
            }
        } else {
            onDiag("${targetFile.name}: 512K-chunk fresh start 0/$knownTotalBytes bytes")
        }
        runCatching {
            targetFile.parentFile?.mkdirs()
            identityFile.writeText(currentIdentity)
        }
        if (offset >= knownTotalBytes) {
            onDiag("${targetFile.name}: already complete ($offset/$knownTotalBytes bytes)")
            onSegmentProgress(0, 1f)
            return
        }

        var attempt = 0
        RandomAccessFile(targetFile, "rw").use { raf ->
            while (offset < knownTotalBytes) {
                coroutineContext.ensureActive()
                if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                    throw kotlinx.coroutines.CancellationException("Task $taskId was paused")
                }
                val chunkStart = offset
                val chunkEnd = minOf(chunkStart + chunkSizeBytes - 1L, knownTotalBytes - 1L)
                val req = createStreamRequestBuilder(url, source, headerMode)
                    .addHeader("Range", "bytes=$chunkStart-$chunkEnd")
                    .build()
                try {
                    streamHttpClient.newCall(req).execute().use { response ->
                        if (response.code == 403 || response.code == 410) {
                            onDiag("${targetFile.name}: chunk HTTP ${response.code} at bytes=$chunkStart-$chunkEnd/$knownTotalBytes")
                            throw StreamUrlDeadException("Stream URL rejected (HTTP ${response.code}) at $chunkStart-$chunkEnd")
                        }
                        if (response.code != 206) {
                            error("Expected HTTP 206 for range $chunkStart-$chunkEnd, got HTTP ${response.code}")
                        }
                        val rangeStart = response.header("Content-Range")
                            ?.substringAfter("bytes ", "")
                            ?.substringBefore("-")
                            ?.trim()
                            ?.toLongOrNull()
                        if (rangeStart != null && rangeStart != chunkStart) {
                            error("Mismatched Content-Range start=$rangeStart expected=$chunkStart")
                        }
                        val body = response.body ?: error("Empty chunk body")
                        raf.seek(chunkStart)
                        val buffer = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        var chunkRead = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            coroutineContext.ensureActive()
                            if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                                throw kotlinx.coroutines.CancellationException("Task $taskId was paused")
                            }
                            raf.write(buffer, 0, read)
                            chunkRead += read
                            offset = chunkStart + chunkRead
                            onSegmentProgress(0, (offset.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 1f))
                            onBytesRead(read.toLong())
                        }
                        val expected = chunkEnd - chunkStart + 1L
                        if (chunkRead != expected) {
                            error("Short chunk read at $chunkStart-$chunkEnd: expected=$expected got=$chunkRead")
                        }
                    }
                    attempt = 0
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: StreamUrlDeadException) {
                    throw e
                } catch (e: Exception) {
                    attempt++
                    if (attempt >= MAX_RANGE_ATTEMPTS) throw e
                    onDiag(
                        "${targetFile.name}: chunk $chunkStart-$chunkEnd failed (${e.javaClass.simpleName}: ${e.message}); " +
                            "retrying ${attempt + 1}/$MAX_RANGE_ATTEMPTS at byte $offset"
                    )
                    delay(250L * attempt)
                }
            }
        }
    }

    /**
     * Sequential fallback for streams whose length cannot be probed. Partial bytes are appended
     * with an open-ended `Range: bytes=<n>-` request (verified with 206 + Content-Range) instead
     * of overwriting the `.part` from byte 0. If the server ignores Range (200), the partial is
     * truncated and the stream restarts, and diagnostics record that exact reason.
     */
    private suspend fun downloadUnknownLengthResumable(
        taskId: String?,
        url: String,
        source: DirectStreamSource?,
        targetFile: File,
        knownTotalBytes: Long = 0L,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES,
        onResumedBytes: (Long) -> Unit = {},
        onSegmentProgress: (Int, Float) -> Unit = { _, _ -> },
        onDiag: suspend (String) -> Unit,
        onBytesRead: (Long) -> Unit
    ) {
        val identityFile = File(targetFile.parentFile, targetFile.name + ".identity")
        val currentIdentity = SegmentResumeState.streamIdentity(url, knownTotalBytes.coerceAtLeast(0L), source?.formatId)
        var existing = if (targetFile.exists()) targetFile.length() else 0L
        if (existing > 0L) {
            val savedIdentity = runCatching { if (identityFile.isFile) identityFile.readText().trim() else null }.getOrNull()
            if (savedIdentity != currentIdentity) {
                onDiag(
                    "${targetFile.name}: partial bytes=$existing has no matching identity " +
                        "(state=${savedIdentity ?: "none"} current=$currentIdentity); restarting from byte 0"
                )
                runCatching { RandomAccessFile(targetFile, "rw").use { it.setLength(0L) } }
                existing = 0L
            } else {
                onDiag("${targetFile.name}: plain GET resuming at byte $existing/$knownTotalBytes")
                if (knownTotalBytes > 0L) {
                    onSegmentProgress(0, (existing.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 1f))
                }
                onResumedBytes(existing)
            }
        } else {
            val label = if (knownTotalBytes > 0L) "plain GET fresh start 0/$knownTotalBytes bytes" else "unknown stream length; starting from byte 0"
            onDiag("${targetFile.name}: $label")
        }
        runCatching {
            targetFile.parentFile?.mkdirs()
            identityFile.writeText(currentIdentity)
        }

        var attempt = 0
        var streamedSoFar = existing
        while (true) {
            attempt++
            val startByte = if (targetFile.exists()) targetFile.length() else 0L
            if (knownTotalBytes > 0L && startByte >= knownTotalBytes && attempt == 1) {
                onDiag("${targetFile.name}: already complete ($startByte/$knownTotalBytes bytes)")
                onSegmentProgress(0, 1f)
                return
            }
            val reqBuilder = createStreamRequestBuilder(url, source, headerMode)
            if (startByte > 0L) reqBuilder.addHeader("Range", "bytes=$startByte-")
            try {
                streamHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                    if (response.code == 403 || response.code == 410) {
                        throw StreamUrlDeadException("Stream URL rejected (HTTP ${response.code})")
                    }
                    if (!response.isSuccessful) error("Stream HTTP error: ${response.code}")
                    val body = response.body ?: error("Empty stream body")
                    var append = false
                    if (startByte > 0L) {
                        if (response.code == 206) {
                            val rangeStart = response.header("Content-Range")
                                ?.substringAfter("bytes ", "")
                                ?.substringBefore("-")
                                ?.trim()
                                ?.toLongOrNull()
                            if (rangeStart != null && rangeStart != startByte) {
                                onDiag(
                                    "${targetFile.name}: open-ended Range mismatch start=$rangeStart " +
                                        "expected=$startByte; restarting from byte 0"
                                )
                                append = false
                            } else {
                                append = true
                                onDiag("${targetFile.name}: open-ended resume accepted at byte $startByte")
                            }
                        } else {
                            onDiag(
                                "${targetFile.name}: server ignored open-ended Range " +
                                    "(HTTP ${response.code}); restarting from byte 0"
                            )
                            append = false
                        }
                    }
                    RandomAccessFile(targetFile, "rw").use { raf ->
                        if (append) {
                            raf.seek(startByte)
                            streamedSoFar = startByte
                        } else {
                            raf.setLength(0L)
                            raf.seek(0L)
                            streamedSoFar = 0L
                        }
                        val buffer = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            coroutineContext.ensureActive()
                            if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                                throw kotlinx.coroutines.CancellationException("Task $taskId was paused")
                            }
                            raf.write(buffer, 0, read)
                            streamedSoFar += read
                            if (knownTotalBytes > 0L) {
                                onSegmentProgress(0, (streamedSoFar.toFloat() / knownTotalBytes.toFloat()).coerceIn(0f, 1f))
                            }
                            onBytesRead(read.toLong())
                        }
                    }
                    return
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: StreamUrlDeadException) {
                throw e
            } catch (e: Exception) {
                if (attempt >= 3) throw e
                val nowBytes = if (targetFile.exists()) targetFile.length() else 0L
                onDiag(
                    "${targetFile.name}: open-ended stream interrupted at byte $nowBytes " +
                        "(${e.javaClass.simpleName}: ${e.message}); retrying attempt ${attempt + 1}/3"
                )
                delay(250L * attempt)
            }
        }
    }

    /**
     * Downloads one range, retrying only the bytes that have not arrived yet.
     *
     * A single transient failure used to abort the whole engine: with 8 sockets open, one 429 or
     * one dropped connection discarded every byte already on disk and pushed the task onto the
     * slower JVM/yt-dlp fallbacks (the 30–60 s "Connecting/Downloading" flap users see). Now a
     * failed range resumes from its own last written offset, and only a dead URL aborts instantly.
     */
    private suspend fun downloadByteRange(
        taskId: String?,
        url: String,
        source: DirectStreamSource?,
        targetFile: File,
        startByte: Long,
        endByte: Long,
        expectedBytes: Long = -1L,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES,
        segmentIndex: Int = -1,
        onDiag: suspend (String) -> Unit = {},
        onBytesRead: (Long) -> Unit
    ) {
        val isRangeRequest = endByte >= startByte
        val totalExpected = if (isRangeRequest) endByte - startByte + 1L else expectedBytes
        val maxAttempts = if (isRangeRequest) MAX_RANGE_ATTEMPTS else 1
        var written = 0L
        var attempt = 0

        while (true) {
            attempt++
            try {
                written += streamByteRange(
                    taskId = taskId,
                    url = url,
                    source = source,
                    targetFile = targetFile,
                    startByte = startByte + written,
                    endByte = endByte,
                    isRangeRequest = isRangeRequest,
                    headerMode = headerMode,
                    segmentIndex = segmentIndex,
                    onDiag = onDiag,
                    onBytesRead = onBytesRead
                )
                break
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: StreamUrlDeadException) {
                // 403/410 means the signature is gone; retrying only burns the user's time.
                throw e
            } catch (e: Exception) {
                if (attempt >= maxAttempts) throw e
                Timber.w(
                    e,
                    "FastDirectDownloader: range %d-%d failed (attempt %d/%d), resuming at %d",
                    startByte,
                    endByte,
                    attempt,
                    maxAttempts,
                    startByte + written
                )
                delay(250L * attempt)
            }
        }

        if (totalExpected > 0L && written != totalExpected) {
            // A truncated body must never be treated as a completed segment.
            error("Short range read: expected $totalExpected bytes but received $written")
        }
    }

    /** Streams one HTTP range into [targetFile] at [startByte] and returns the bytes written. */
    private suspend fun streamByteRange(
        taskId: String?,
        url: String,
        source: DirectStreamSource?,
        targetFile: File,
        startByte: Long,
        endByte: Long,
        isRangeRequest: Boolean,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES,
        segmentIndex: Int = -1,
        onDiag: suspend (String) -> Unit = {},
        onBytesRead: (Long) -> Unit
    ): Long {
        val reqBuilder = createStreamRequestBuilder(url, source, headerMode)
        if (isRangeRequest) {
            reqBuilder.addHeader("Range", "bytes=$startByte-$endByte")
        }

        streamHttpClient.newCall(reqBuilder.build()).execute().use { response ->
            onDiag("seg#$segmentIndex bytes=$startByte-$endByte -> HTTP ${response.code} proto=${response.protocol} hdr=${headerMode.name.lowercase()}")
            if (response.code == 403 || response.code == 410) {
                throw StreamUrlDeadException("Stream URL rejected (HTTP ${response.code}) at seg#$segmentIndex $startByte-$endByte")
            }
            if (!response.isSuccessful) {
                Timber.e("FastDirectDownloader: HTTP %d for url: %s", response.code, url)
                error("Stream HTTP error: ${response.code}")
            }

            // Anti-Corruption Defense: a ranged request MUST come back as 206 Partial Content.
            // If the server ignores Range and sends 200 OK, writing at a byte offset would corrupt the file.
            if (isRangeRequest) {
                if (response.code != 206) {
                    Timber.w("FastDirectDownloader: Server ignored byte range %d-%d (HTTP %d)", startByte, endByte, response.code)
                    error("Server ignored byte range request (returned ${response.code})")
                }
                val contentRange = response.header("Content-Range")
                val rangeStart = contentRange
                    ?.substringAfter("bytes ", "")
                    ?.substringBefore("-")
                    ?.trim()
                    ?.toLongOrNull()
                if (rangeStart != null && rangeStart != startByte) {
                    Timber.w("FastDirectDownloader: Wrong Content-Range start '%s' (expected %d)", contentRange, startByte)
                    error("Server returned a mismatched Content-Range")
                }
            }

            val body = response.body ?: error("Empty stream body")
            var totalRead = 0L

            RandomAccessFile(targetFile, "rw").use { raf ->
                raf.seek(startByte)
                val buffer = ByteArray(64 * 1024) // 64 KB buffer for high-throughput writes
                val input = body.byteStream()
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    coroutineContext.ensureActive()
                    if (taskId != null && DownloadEngineExecutor.isPaused(taskId)) {
                        throw kotlinx.coroutines.CancellationException("Task $taskId was paused")
                    }
                    raf.write(buffer, 0, read)
                    totalRead += read
                    onBytesRead(read.toLong())
                }
            }

            return totalRead
        }
    }

    /**
     * Quick parallel read-only probe matrix run only after an HTTP 403/410 on a direct stream URL
     * so diagnostics pinpoint the exact range-size, `range=`, `pot=`, or header rule in ~1–2s.
     * Closes each response immediately without draining the body and never logs raw URLs/tokens.
     */
    suspend fun probeRejectedStream(
        url: String,
        clientKey: String?,
        label: String = "vid"
    ): String = coroutineScope {
        val ua = InnerTubeFastClient.profileForStreamUrl(url, clientKey).userAgent
        val gvsPot = com.youdrop.app.core.webview.WebViewSessionManager.getGvsPoToken()
        val clen = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val fullEnd = if (clen > 1L) clen - 1L else 1023L
        fun hasKey(k: String): String =
            if (Regex("[?&]$k=").containsMatchIn(url)) "y" else "n"
        // Use ':' instead of '=' so DownloadDiagnostics.redact never masks presence flags.
        val flags = if (label == "vid") {
            "hasN:${hasKey("n")} hasLsig:${hasKey("lsig")} hasSig:${hasKey("sig")} hasPot:${hasKey("pot")} clen=$clen"
        } else {
            "clen=$clen"
        }
        fun withParam(target: String, key: String, value: String): String {
            val sep = if (target.contains('?')) '&' else '?'
            return "$target$sep$key=$value"
        }
        val potUrl = if (!gvsPot.isNullOrBlank()) {
            com.youdrop.app.core.webview.WebViewSessionManager.appendPotToStreamUrl(url, gvsPot)
        } else null
        val qFullUrl = withParam(url, "range", "0-$fullEnd")

        val specs = mutableListOf<Triple<String, String, Map<String, String>>>()
        if (label == "vid") {
            specs += Triple("v64k", url, mapOf("User-Agent" to ua, "Range" to "bytes=0-${minOf(65535L, fullEnd)}"))
            specs += Triple("v512k", url, mapOf("User-Agent" to ua, "Range" to "bytes=0-${minOf(524287L, fullEnd)}"))
            specs += Triple("v1m", url, mapOf("User-Agent" to ua, "Range" to "bytes=0-${minOf(1048575L, fullEnd)}"))
            if (fullEnd > 1049599L) {
                specs += Triple("vAt1m", url, mapOf("User-Agent" to ua, "Range" to "bytes=1048576-1049599"))
            }
            if (fullEnd > 2098175L) {
                specs += Triple("vAt2m", url, mapOf("User-Agent" to ua, "Range" to "bytes=2097152-2098175"))
            }
            if (fullEnd > 2048L) {
                specs += Triple("vTail", url, mapOf("User-Agent" to ua, "Range" to "bytes=${fullEnd - 1023L}-$fullEnd"))
            }
            specs += Triple("vFull", url, mapOf("User-Agent" to ua, "Range" to "bytes=0-$fullEnd"))
            if (potUrl != null) {
                specs += Triple("vFullPot", potUrl, mapOf("User-Agent" to ua, "Range" to "bytes=0-$fullEnd"))
            }
            specs += Triple("vQFull", qFullUrl, emptyMap())
        } else {
            specs += Triple("a64k", url, mapOf("User-Agent" to ua, "Range" to "bytes=0-${minOf(65535L, fullEnd)}"))
            if (fullEnd > 1049599L) {
                specs += Triple("aAt1m", url, mapOf("User-Agent" to ua, "Range" to "bytes=1048576-1049599"))
            }
            if (fullEnd > 2048L) {
                specs += Triple("aTail", url, mapOf("User-Agent" to ua, "Range" to "bytes=${fullEnd - 1023L}-$fullEnd"))
            }
            specs += Triple("aFull", url, mapOf("User-Agent" to ua, "Range" to "bytes=0-$fullEnd"))
            specs += Triple("aQFull", qFullUrl, emptyMap())
        }

        val results = specs.map { (probeLabel, targetUrl, headers) ->
            async(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder().url(targetUrl).apply {
                        headers.forEach { (k, v) -> addHeader(k, v) }
                    }.build()
                    probeHttpClient.newCall(req).execute().use { res -> "$probeLabel=${res.code}" }
                }.getOrElse { e -> "$probeLabel=err:${e.javaClass.simpleName}" }
            }
        }.awaitAll()

        "$flags ${results.joinToString(" ")}"
    }

    private fun fetchContentLength(
        url: String,
        source: DirectStreamSource? = null,
        headerMode: StreamHeaderMode = StreamHeaderMode.V1_COOKIES
    ): Long {
        // 1. Check if 'clen=' parameter is already in the googlevideo.com URL (0ms network cost)
        Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            if (it > 0L) return it
        }
        // 2. Otherwise request 1 byte with Range: bytes=0-0
        val req = createStreamRequestBuilder(url, source, headerMode)
            .addHeader("Range", "bytes=0-0")
            .build()
        return runCatching {
            probeHttpClient.newCall(req).execute().use { res ->
                val contentRange = res.header("Content-Range")
                contentRange?.substringAfterLast('/')?.toLongOrNull()
                    ?: res.header("Content-Length")?.toLongOrNull()
                    ?: -1L
            }
        }.getOrDefault(-1L)
    }

    private fun muxVideoAndAudio(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        allowMediaMuxer: Boolean
    ) {
        val unsupportedMime = if (allowMediaMuxer) findUnsupportedPreQMuxerMime(videoFile, audioFile) else "disabled"
        if (!allowMediaMuxer) {
            Timber.i("FastDirectDownloader: MediaMuxer not applicable for this pair; using FFmpeg -c copy")
        } else if (unsupportedMime != null) {
            Timber.i(
                "FastDirectDownloader: Skipping MediaMuxer on API %d for unsupported track MIME %s; using FFmpeg -c copy",
                Build.VERSION.SDK_INT,
                unsupportedMime
            )
        } else {
            try {
                muxVideoAndAudioMp4(videoFile, audioFile, outputFile)
                return
            } catch (e: Exception) {
                Timber.w(e, "FastDirectDownloader: MediaMuxer failed, attempting FFmpeg -c copy fallback")
                runCatching { outputFile.delete() }
            }
        }
        val ffmpegSuccess = muxViaFfmpeg(videoFile, audioFile, outputFile)
        if (!ffmpegSuccess) {
            throw RuntimeException("Both MediaMuxer and FFmpeg copy failed to mux audio and video")
        }
    }

    /** Best-effort container guess for legacy (non-VisionOS) URLs that carry `mime=` in the query. */
    private fun containerFromUrl(url: String?): String {
        if (url.isNullOrBlank()) return "mp4"
        val decoded = try {
            java.net.URLDecoder.decode(url, "UTF-8")
        } catch (_: Exception) {
            url
        }
        return if (decoded.contains("webm", ignoreCase = true)) "webm" else "mp4"
    }

    /**
     * Checks whether [videoFile] or [audioFile] contains a track MIME unsupported by
     * Android 9 (API 28) MP4 MediaMuxer (e.g. AV1 or Opus), returning the offending MIME.
     */
    private fun findUnsupportedPreQMuxerMime(videoFile: File, audioFile: File): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return null
        return findUnsupportedTrackMime(videoFile, "video/")
            ?: findUnsupportedTrackMime(audioFile, "audio/")
    }

    /**
     * Inspects the primary track matching [expectedPrefix] and returns its MIME if
     * pre-Android 10 MediaMuxer cannot mux it into MP4.
     */
    private fun findUnsupportedTrackMime(mediaFile: File, expectedPrefix: String): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(mediaFile.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.lowercase() ?: continue
                if (!mime.startsWith(expectedPrefix)) continue
                val isUnsupportedOnPreQ = mime == "video/av01" ||
                    mime == "audio/opus" ||
                    mime == "video/x-vnd.on2.vp9" ||
                    mime == "audio/vorbis" ||
                    mime.contains("av01") ||
                    mime.contains("opus")
                return if (isUnsupportedOnPreQ) mime else null
            }
            null
        } catch (e: Exception) {
            Timber.d(e, "FastDirectDownloader: Track MIME pre-check failed for %s", mediaFile.name)
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    /**
     * Real FFmpeg stream-copy mux fallback (used when MediaMuxer cannot handle the codecs).
     * Runs the bundled libffmpeg.so binary directly from the app's native library dir.
     */
    private fun muxViaFfmpeg(videoFile: File, audioFile: File, outputFile: File): Boolean {
        return runCatching {
            val nativeDir = com.youdrop.app.App.instance.applicationInfo.nativeLibraryDir
            val ffmpegBin = File(nativeDir, "libffmpeg.so")
            if (!ffmpegBin.exists() || !ffmpegBin.canExecute()) {
                Timber.w("FastDirectDownloader: libffmpeg.so missing at %s", ffmpegBin.absolutePath)
                return@runCatching false
            }

            // Output files are often staged as `<name>.mp4.part`; pass `-f` explicitly so
            // FFmpeg does not fail trying to infer the muxer format from `.part`.
            val targetExt = File(outputFile.name.removeSuffix(".part")).extension.lowercase()
            val ffmpegFormat = when (targetExt) {
                "mkv" -> "matroska"
                "webm" -> "webm"
                else -> "mp4"
            }

            val command = buildList {
                add(ffmpegBin.absolutePath)
                add("-y")
                add("-hide_banner")
                add("-loglevel")
                add("error")
                add("-i")
                add(videoFile.absolutePath)
                add("-i")
                add(audioFile.absolutePath)
                add("-c")
                add("copy")
                if (ffmpegFormat == "mp4") {
                    add("-movflags")
                    add("+faststart")
                }
                add("-f")
                add(ffmpegFormat)
                add(outputFile.absolutePath)
            }
            val process = ProcessBuilder(command).apply {
                val existing = environment()["LD_LIBRARY_PATH"]?.takeIf { it.isNotBlank() }
                val ldPaths = SubtitleEmbedder.resolveFFmpegLibDirs(com.youdrop.app.App.instance, ffmpegBin)
                environment()["LD_LIBRARY_PATH"] = (ldPaths + listOfNotNull(existing))
                    .distinct()
                    .joinToString(File.pathSeparator)
                redirectErrorStream(true)
            }.start()

            val drainThread = kotlin.concurrent.thread(isDaemon = true, name = "fast-ffmpeg-drain") {
                try {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> Timber.v("FFmpeg: %s", line) }
                    }
                } catch (_: Exception) {}
            }

            val finished = process.waitFor(10, TimeUnit.MINUTES)
            if (!finished) {
                process.destroyForcibly()
                runCatching { process.waitFor(200, TimeUnit.MILLISECONDS) }
                drainThread.interrupt()
                return@runCatching false
            }
            drainThread.join(500)
            val exitCode = process.exitValue()
            val success = exitCode == 0 && outputFile.exists() && outputFile.length() > 0L
            if (!success) {
                Timber.w("FastDirectDownloader: FFmpeg mux failed (exit=%d)", exitCode)
            }
            success
        }.getOrElse { e ->
            Timber.w(e, "FastDirectDownloader: FFmpeg mux failed")
            false
        }.also { ok ->
            if (!ok) {
                runCatching { outputFile.delete() }
            }
        }
    }

    /** Lossless stream-copy remux from YouTube's WebM/Opus container into a valid Ogg `.opus` file. */
    private fun remuxWebmOpusToOgg(
        inputFile: File,
        outputFile: File,
        metadata: AudioMetadata? = null,
        jpegBytes: ByteArray? = null
    ): Boolean {
        var metaFile: File? = null
        return runCatching {
            val ffmpegBin = resolveFFmpegBin() ?: run {
                Timber.w("FastDirectDownloader: libffmpeg.so missing for opus remux")
                return@runCatching false
            }
            if (metadata != null) {
                metaFile = writeFfMetadataFile(
                    dir = outputFile.parentFile ?: inputFile.parentFile ?: com.youdrop.app.App.instance.cacheDir,
                    metadata = metadata,
                    opusCoverJpeg = jpegBytes
                )
            }
            val command = buildList {
                add(ffmpegBin.absolutePath)
                add("-y")
                add("-hide_banner")
                add("-loglevel")
                add("error")
                add("-i")
                add(inputFile.absolutePath)
                metaFile?.let {
                    add("-f")
                    add("ffmetadata")
                    add("-i")
                    add(it.absolutePath)
                    add("-map")
                    add("0:a:0")
                    add("-map_metadata")
                    add("1")
                    add("-map_metadata:s:a:0")
                    add("1")
                }
                add("-vn")
                add("-c:a")
                add("copy")
                add("-f")
                add("opus")
                add(outputFile.absolutePath)
            }
            runFFmpegCommand(ffmpegBin, command, "fast-opus-remux-drain", outputFile)
        }.getOrElse { e ->
            Timber.w(e, "FastDirectDownloader: FFmpeg opus remux failed")
            false
        }.also { ok ->
            runCatching { metaFile?.delete() }
            if (!ok) {
                runCatching { outputFile.delete() }
            }
        }
    }

    /** Best-effort FFmpeg stream-copy tag/cover embedder for `.m4a` and `.webm` audio-only files. */
    private fun tagAudioFileBestEffort(
        inputFile: File,
        outputFile: File,
        extLower: String,
        metadata: AudioMetadata,
        jpegBytes: ByteArray?
    ): Boolean {
        val ffmpegBin = resolveFFmpegBin() ?: return false
        val workDir = outputFile.parentFile ?: inputFile.parentFile ?: com.youdrop.app.App.instance.cacheDir
        var metaFile: File? = null
        var coverFile: File? = null
        return try {
            metaFile = writeFfMetadataFile(workDir, metadata, opusCoverJpeg = null)
            if (jpegBytes != null && jpegBytes.isNotEmpty()) {
                coverFile = File(workDir, ".youdrop-cover-${System.nanoTime()}.jpg").apply {
                    writeBytes(jpegBytes)
                }
            }
            if (extLower == "m4a") {
                val cmdWithCover = buildList {
                    add(ffmpegBin.absolutePath)
                    add("-y")
                    add("-hide_banner")
                    add("-loglevel")
                    add("error")
                    add("-i")
                    add(inputFile.absolutePath)
                    if (coverFile != null) {
                        add("-i")
                        add(coverFile!!.absolutePath)
                    }
                    add("-f")
                    add("ffmetadata")
                    add("-i")
                    add(metaFile!!.absolutePath)
                    add("-map")
                    add("0:a:0")
                    if (coverFile != null) {
                        add("-map")
                        add("1:v:0")
                        add("-c:v")
                        add("copy")
                        add("-disposition:v:0")
                        add("attached_pic")
                        add("-map_metadata")
                        add("2")
                    } else {
                        add("-map_metadata")
                        add("1")
                    }
                    add("-c:a")
                    add("copy")
                    add("-movflags")
                    add("+faststart")
                    add(outputFile.absolutePath)
                }
                if (runFFmpegCommand(ffmpegBin, cmdWithCover, "fast-m4a-tag-drain", outputFile)) return true
                if (coverFile != null) {
                    runCatching { outputFile.delete() }
                    val cmdMetaOnly = listOf(
                        ffmpegBin.absolutePath, "-y", "-hide_banner", "-loglevel", "error",
                        "-i", inputFile.absolutePath,
                        "-f", "ffmetadata", "-i", metaFile!!.absolutePath,
                        "-map", "0:a:0", "-map_metadata", "1",
                        "-c:a", "copy", "-movflags", "+faststart",
                        outputFile.absolutePath
                    )
                    return runFFmpegCommand(ffmpegBin, cmdMetaOnly, "fast-m4a-meta-drain", outputFile)
                }
                false
            } else {
                // WebM (Matroska): metadata tags + optional attached JPEG (safe fallback to metadata-only).
                val cmdWithAttach = buildList {
                    add(ffmpegBin.absolutePath)
                    add("-y")
                    add("-hide_banner")
                    add("-loglevel")
                    add("error")
                    add("-i")
                    add(inputFile.absolutePath)
                    add("-f")
                    add("ffmetadata")
                    add("-i")
                    add(metaFile!!.absolutePath)
                    add("-map")
                    add("0:a:0")
                    add("-map_metadata")
                    add("1")
                    add("-c:a")
                    add("copy")
                    if (coverFile != null) {
                        add("-attach")
                        add(coverFile!!.absolutePath)
                        add("-metadata:s:t")
                        add("mimetype=image/jpeg")
                        add("-metadata:s:t")
                        add("filename=cover.jpg")
                    }
                    add(outputFile.absolutePath)
                }
                if (runFFmpegCommand(ffmpegBin, cmdWithAttach, "fast-webm-tag-drain", outputFile)) return true
                if (coverFile != null) {
                    runCatching { outputFile.delete() }
                    val cmdMetaOnly = listOf(
                        ffmpegBin.absolutePath, "-y", "-hide_banner", "-loglevel", "error",
                        "-i", inputFile.absolutePath,
                        "-f", "ffmetadata", "-i", metaFile!!.absolutePath,
                        "-map", "0:a:0", "-map_metadata", "1",
                        "-c:a", "copy",
                        outputFile.absolutePath
                    )
                    return runFFmpegCommand(ffmpegBin, cmdMetaOnly, "fast-webm-meta-drain", outputFile)
                }
                false
            }
        } catch (e: Exception) {
            Timber.w(e, "FastDirectDownloader: best-effort audio tagging failed for .%s", extLower)
            runCatching { outputFile.delete() }
            false
        } finally {
            runCatching { metaFile?.delete() }
            runCatching { coverFile?.delete() }
        }
    }

    private fun resolveFFmpegBin(): File? {
        val nativeDir = com.youdrop.app.App.instance.applicationInfo.nativeLibraryDir
        val bin = File(nativeDir, "libffmpeg.so")
        return bin.takeIf { it.exists() && it.canExecute() }
    }

    private fun runFFmpegCommand(
        ffmpegBin: File,
        command: List<String>,
        drainThreadName: String,
        outputFile: File
    ): Boolean {
        val process = ProcessBuilder(command).apply {
            val existing = environment()["LD_LIBRARY_PATH"]?.takeIf { it.isNotBlank() }
            val ldPaths = SubtitleEmbedder.resolveFFmpegLibDirs(com.youdrop.app.App.instance, ffmpegBin)
            environment()["LD_LIBRARY_PATH"] = (ldPaths + listOfNotNull(existing))
                .distinct()
                .joinToString(File.pathSeparator)
            redirectErrorStream(true)
        }.start()
        val drainThread = kotlin.concurrent.thread(isDaemon = true, name = drainThreadName) {
            try {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> Timber.v("FFmpeg: %s", line) }
                }
            } catch (_: Exception) {}
        }
        val finished = process.waitFor(5, TimeUnit.MINUTES)
        if (!finished) {
            process.destroyForcibly()
            runCatching { process.waitFor(200, TimeUnit.MILLISECONDS) }
            drainThread.interrupt()
            runCatching { outputFile.delete() }
            return false
        }
        drainThread.join(500)
        val ok = process.exitValue() == 0 && outputFile.exists() && outputFile.length() > 0L
        if (!ok) {
            Timber.w("FastDirectDownloader: FFmpeg command failed (exit=%d)", process.exitValue())
            runCatching { outputFile.delete() }
        }
        return ok
    }

    private fun writeFfMetadataFile(
        dir: File,
        metadata: AudioMetadata,
        opusCoverJpeg: ByteArray?
    ): File {
        fun esc(value: String): String = value
            .replace("\r", "")
            .replace("\\", "\\\\")
            .replace("=", "\\=")
            .replace(";", "\\;")
            .replace("#", "\\#")
            .replace("\n", "\\\n")
        val content = buildString {
            append(";FFMETADATA1\n")
            metadata.title?.trim()?.takeIf { it.isNotEmpty() }?.let { append("title=").append(esc(it)).append('\n') }
            metadata.artist?.trim()?.takeIf { it.isNotEmpty() }?.let { append("artist=").append(esc(it)).append('\n') }
            metadata.sourceUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { append("comment=").append(esc(it)).append('\n') }
            if (opusCoverJpeg != null && opusCoverJpeg.isNotEmpty()) {
                append("METADATA_BLOCK_PICTURE=").append(buildFlacPictureBlockBase64(opusCoverJpeg)).append('\n')
            }
        }
        return File(dir, ".youdrop-meta-${System.nanoTime()}.txt").apply {
            writeText(content, Charsets.UTF_8)
        }
    }

    /** Encodes a JPEG image into a base64 FLAC PICTURE block (RFC 7845 / Ogg Opus cover art). */
    private fun buildFlacPictureBlockBase64(jpegBytes: ByteArray): String {
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { android.graphics.BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts) }
        val mime = "image/jpeg".toByteArray(Charsets.US_ASCII)
        val baos = java.io.ByteArrayOutputStream(32 + mime.size + jpegBytes.size)
        java.io.DataOutputStream(baos).use { out ->
            out.writeInt(3) // Picture type: Cover (front)
            out.writeInt(mime.size)
            out.write(mime)
            out.writeInt(0) // Description length
            out.writeInt(opts.outWidth.coerceAtLeast(0))
            out.writeInt(opts.outHeight.coerceAtLeast(0))
            out.writeInt(24) // Color depth
            out.writeInt(0) // Indexed colors
            out.writeInt(jpegBytes.size)
            out.write(jpegBytes)
        }
        return android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
    }

    /**
     * Uses Android's built-in MediaMuxer to combine MP4 video + M4A audio in ~0.5s without FFmpeg.
     */
    private fun muxVideoAndAudioMp4(videoFile: File, audioFile: File, outputFile: File) {
        val muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            var videoTrackIndex = -1
            for (i in 0 until videoExtractor.trackCount) {
                val format = videoExtractor.getTrackFormat(i)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                    videoExtractor.selectTrack(i)
                    videoTrackIndex = muxer.addTrack(format)
                    break
                }
            }

            var audioTrackIndex = -1
            for (i in 0 until audioExtractor.trackCount) {
                val format = audioExtractor.getTrackFormat(i)
                if (format.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    audioExtractor.selectTrack(i)
                    audioTrackIndex = muxer.addTrack(format)
                    break
                }
            }

            if (videoTrackIndex == -1 && audioTrackIndex == -1) {
                error("No valid video or audio track found for MediaMuxer")
            }

            muxer.start()
            val buffer = ByteBuffer.allocate(1024 * 1024) // 1 MB sample buffer
            val bufferInfo = MediaCodec.BufferInfo()

            if (videoTrackIndex != -1) {
                while (true) {
                    val sampleSize = videoExtractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = videoExtractor.sampleTime
                    bufferInfo.flags = videoExtractor.sampleFlags
                    muxer.writeSampleData(videoTrackIndex, buffer, bufferInfo)
                    videoExtractor.advance()
                }
            }

            if (audioTrackIndex != -1) {
                while (true) {
                    val sampleSize = audioExtractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    bufferInfo.offset = 0
                    bufferInfo.size = sampleSize
                    bufferInfo.presentationTimeUs = audioExtractor.sampleTime
                    bufferInfo.flags = audioExtractor.sampleFlags
                    muxer.writeSampleData(audioTrackIndex, buffer, bufferInfo)
                    audioExtractor.advance()
                }
            }

            muxer.stop()
            Timber.i("MediaMuxer successfully produced %s (%d bytes)", outputFile.name, outputFile.length())
        } finally {
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            runCatching { muxer.release() }
        }
    }
}
