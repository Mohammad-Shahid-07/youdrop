package com.youdrop.app.core.engine

import android.content.Context
import android.webkit.CookieManager
import com.youdrop.app.App
import com.youdrop.app.core.database.DownloadTaskEntity
import com.youdrop.app.core.extractor.DualEngineMetadataResolver
import com.youdrop.app.core.extractor.InnerTubeFastClient
import com.youdrop.app.core.extractor.SubtitleTrackOption
import com.youdrop.app.core.extractor.SubtitleTracks
import com.youdrop.app.core.network.NetworkConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Fetches the validated English WebVTT track for a download task, mirroring the userscript's
 * `pickSubtitle` + `subtitleOk` + `saveSubtitle` workflow:
 *
 * 1. Prefer the caption track captured during resolution (manual English first, auto fallback).
 * 2. Validate it with a small `Range: bytes=0-1023` probe: HTTP 200/206, starts with WEBVTT and
 *    is longer than 30 bytes.
 * 3. If the stored URL is missing/expired/not WebVTT, re-mint caption metadata once through
 *    InnerTube ([InnerTubeFastClient.fetchCaptionTracks]) and retry.
 * 4. Download the validated body into the task work dir.
 *
 * Every failure is diagnostic-only: this object never throws to the download pipeline. Callers
 * decide whether a failure should route the task to the yt-dlp subtitle fallback.
 */
object SubtitleFetcher {

    private const val SUBTITLE_WORK_FILE_NAME = "youdrop-subtitles.vtt"
    private const val PROBE_REUSE_MAX_BYTES = 64 * 1024
    private val englishRegex = Regex("^en(?:-|$)", RegexOption.IGNORE_CASE)

    // Subtitle prefetch runs before any media engine. Keep its worst-case wall time bounded so a
    // dead/rate-limited timedtext host or unresponsive InnerTube cannot stall the download start.
    private const val PREFETCH_BUDGET_MS = 20_000L
    private const val REMINT_BUDGET_MS = 8_000L

    private val probeClient by lazy {
        App.sharedOkHttpClient.newBuilder()
            .callTimeout(5, TimeUnit.SECONDS)
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private val httpClient by lazy {
        App.sharedOkHttpClient.newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    data class FetchedSubtitle(
        val file: File,
        val languageCode: String?,
        val isAuto: Boolean
    )

    /** Result of a prefetch attempt; [rateLimited] is true when timedtext answered HTTP 429. */
    data class FetchOutcome(
        val subtitle: FetchedSubtitle? = null,
        val rateLimited: Boolean = false,
        val result: String = "failed"
    )

    private data class HttpOutcome(
        val ok: Boolean,
        val code: Int,
        val bytes: Int,
        val note: String,
        val completeBody: ByteArray? = null
    )

    private fun isRateLimitText(value: String?): Boolean {
        val text = value.orEmpty().lowercase(Locale.US)
        return text.contains("429") || text.contains("too many requests") || text.contains("rate limit")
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

    /**
     * @return the validated VTT file in [workDir] (or null when no usable English caption track
     * could be fetched) plus whether timedtext rate-limited us. Diagnostics are emitted through
     * [log] with safe labels only.
     */
    suspend fun fetchForTask(
        context: Context,
        task: DownloadTaskEntity,
        workDir: File,
        log: suspend (String) -> Unit = {}
    ): FetchOutcome = withContext(Dispatchers.IO) {
        var rateLimited = false
        var probeOk = false
        var probeFailed = false
        var probeTimeout = false
        var probeRateLimited = false
        var timedtextFailed = false
        var timedtextTimeout = false
        var timedtextRateLimited = false
        var remintOutcome = "not-attempted"
        val deadlineMs = System.currentTimeMillis() + PREFETCH_BUDGET_MS
        fun remainingMs(): Long = deadlineMs - System.currentTimeMillis()
        suspend fun emit(message: String) {
            try {
                log(message)
            } catch (_: Exception) {
            }
        }
        try {
            workDir.mkdirs()
            val videoId = task.videoId?.takeIf { it.length == 11 }
                ?: DualEngineMetadataResolver.extractVideoId(task.url)
            val allowAuto = task.writeAutoSubtitles
            val storedLang = task.subtitleLanguage?.takeIf { it.isNotBlank() }
            val storedIsEnglish = storedLang == null || englishRegex.containsMatchIn(storedLang)
            val storedUsable = !task.subtitleIsAuto || allowAuto
            var candidateUrl = if (storedUsable && storedIsEnglish) {
                SubtitleTracks.normalizeVttUrl(task.subtitleUrl)
            } else null
            var candidateLang = storedLang
            var candidateAuto = task.subtitleIsAuto

            await@ emit(
                "start stored=${if (candidateUrl != null) "yes" else "no"} " +
                    "lang=${candidateLang ?: "-"} auto=${if (candidateAuto) "yes" else "no"} " +
                    "allowAuto=${if (allowAuto) "yes" else "no"} video=${videoId ?: "-"}"
            )
            if (candidateUrl == null && !task.subtitleUrl.isNullOrBlank()) {
                await@ emit("stored track ignored (lang=${storedLang ?: "-"} auto=${if (task.subtitleIsAuto) "yes" else "no"})")
            }

            val outputFile = File(workDir, SUBTITLE_WORK_FILE_NAME)

            suspend fun tryCandidate(
                url: String,
                lang: String?,
                auto: Boolean,
                attemptLabel: String
            ): FetchedSubtitle? {
                if (remainingMs() <= 500L) {
                    await@ emit("$attemptLabel skipped: prefetch budget exhausted")
                    return null
                }
                val probe = try {
                    probe(url, videoId)
                } catch (e: Exception) {
                    val kind = when {
                        isRateLimitText(e.message) -> "429"
                        isTimeoutFailure(e) -> "timeout"
                        else -> "failed"
                    }
                    if (kind == "429") rateLimited = true
                    await@ emit("$attemptLabel probe exception=${e.javaClass.simpleName} outcome=$kind")
                    HttpOutcome(false, if (kind == "429") 429 else 0, 0, kind)
                }
                val probeClassification = when {
                    probe.ok -> "ok"
                    probe.code == 429 -> "429"
                    probe.note.contains("timeout", ignoreCase = true) -> "timeout"
                    else -> "failed"
                }
                when (probeClassification) {
                    "ok" -> probeOk = true
                    "429" -> {
                        rateLimited = true
                        probeRateLimited = true
                        timedtextRateLimited = true
                    }
                    "timeout" -> {
                        probeTimeout = true
                        timedtextTimeout = true
                    }
                    else -> {
                        probeFailed = true
                        timedtextFailed = true
                    }
                }
                await@ emit(
                    "$attemptLabel probe http=${probe.code} bytes=${probe.bytes} " +
                        "vtt=${if (probe.ok) "yes" else "no"} outcome=$probeClassification note=${probe.note}"
                )
                if (!probe.ok) return null

                // Reuse the full body when probe() already received the entire HTTP 200 response
                // (avoids a second round-trip that stalled 10.4s in task 3).
                val reused = probe.completeBody
                if (reused != null) {
                    val saved = writeSubtitleBytes(reused, outputFile)
                    if (saved) {
                        await@ emit("$attemptLabel download reused-from-probe bytes=${reused.size} vtt=yes note=ok")
                        await@ emit("$attemptLabel success file=${outputFile.name} lang=${lang ?: "-"} auto=${if (auto) "yes" else "no"}")
                        return FetchedSubtitle(file = outputFile, languageCode = lang, isAuto = auto)
                    }
                }

                if (remainingMs() <= 500L) {
                    await@ emit("$attemptLabel download skipped: prefetch budget exhausted")
                    return null
                }
                val download = try {
                    download(url, videoId, outputFile)
                } catch (e: Exception) {
                    val kind = when {
                        isRateLimitText(e.message) -> "429"
                        isTimeoutFailure(e) -> "timeout"
                        else -> "failed"
                    }
                    if (kind == "429") rateLimited = true
                    await@ emit("$attemptLabel download exception=${e.javaClass.simpleName} outcome=$kind")
                    HttpOutcome(false, if (kind == "429") 429 else 0, 0, kind)
                }
                val downloadClassification = when {
                    download.ok -> "ok"
                    download.code == 429 -> "429"
                    download.note.contains("timeout", ignoreCase = true) -> "timeout"
                    else -> "failed"
                }
                when (downloadClassification) {
                    "429" -> {
                        rateLimited = true
                        timedtextRateLimited = true
                    }
                    "timeout" -> timedtextTimeout = true
                    "ok" -> Unit
                    else -> timedtextFailed = true
                }
                await@ emit(
                    "$attemptLabel download http=${download.code} bytes=${download.bytes} " +
                        "vtt=${if (download.ok) "yes" else "no"} outcome=$downloadClassification note=${download.note}"
                )
                if (!download.ok) return null
                await@ emit("$attemptLabel success file=${outputFile.name} lang=${lang ?: "-"} auto=${if (auto) "yes" else "no"}")
                return FetchedSubtitle(file = outputFile, languageCode = lang, isAuto = auto)
            }

            if (candidateUrl != null) {
                tryCandidate(candidateUrl, candidateLang, candidateAuto, "stored")?.let {
                    return@withContext FetchOutcome(subtitle = it, result = "ok")
                }
                await@ emit("stored track failed; attempting InnerTube caption re-mint")
            }

            if (videoId != null) {
                if (remainingMs() <= 500L) {
                    remintOutcome = "budget-exhausted"
                    await@ emit("remint skipped: prefetch budget exhausted")
                } else {
                    val remint = try {
                        InnerTubeFastClient.fetchCaptionTracksDetailed(
                            videoId,
                            maxTotalMs = remainingMs().coerceIn(500L, REMINT_BUDGET_MS)
                        )
                    } catch (e: Exception) {
                        val kind = when {
                            isRateLimitText(e.message) -> {
                                rateLimited = true
                                "rate-limited"
                            }
                            isTimeoutFailure(e) -> "timeout"
                            else -> "failed"
                        }
                        remintOutcome = kind
                        await@ emit("remint exception=${e.javaClass.simpleName} outcome=$kind")
                        null
                    }
                    if (remint != null) {
                        remintOutcome = remint.outcome
                        if (remint.rateLimited > 0) rateLimited = true
                        val tracks: List<SubtitleTrackOption> = remint.tracks
                        val picked = SubtitleTracks.pickEnglish(tracks, allowAuto)
                        await@ emit(
                            "remint outcome=${remint.outcome} tracks=${tracks.size} " +
                                "manual=${tracks.count { !it.isAutoGenerated }} " +
                                "auto=${tracks.count { it.isAutoGenerated }} " +
                                "picked=${SubtitleTracks.describe(picked)} " +
                                "attempts=${remint.attempts} ok=${remint.okResponses} " +
                                "empty=${remint.emptyResponses} failed=${remint.failedResponses} " +
                                "http429=${remint.rateLimited} timeouts=${remint.timeouts} " +
                                "elapsed=${remint.elapsedMs}ms"
                        )
                        val remintedUrl = picked?.let { SubtitleTracks.normalizeVttUrl(it.baseUrl) }
                        if (picked != null && remintedUrl != null) {
                            tryCandidate(remintedUrl, picked.languageCode, picked.isAutoGenerated, "reminted")?.let {
                                return@withContext FetchOutcome(subtitle = it, result = "ok")
                            }
                        } else if (picked != null) {
                            await@ emit("reminted url rejected by normalization")
                        }
                    }
                }
            } else {
                remintOutcome = "skipped-no-video-id"
                await@ emit("remint skipped: no video id")
            }

            val probeSummary = when {
                probeRateLimited -> "429"
                probeTimeout -> "timeout"
                probeOk && !probeFailed -> "ok"
                probeFailed -> "failed"
                else -> "not-attempted"
            }
            val outcome = when {
                rateLimited || probeRateLimited || timedtextRateLimited || remintOutcome == "rate-limited" -> "429"
                probeTimeout || timedtextTimeout ||
                    remintOutcome == "timeout" || remintOutcome == "budget-exhausted" -> "timeout"
                remintOutcome == "confirmed-empty" && !probeOk -> "confirmed-empty"
                else -> "failed"
            }
            await@ emit(
                "unavailable outcome=$outcome probe=$probeSummary remint=$remintOutcome: " +
                    "no validated English WebVTT track" +
                    (if (rateLimited) " (timedtext http 429 rate-limited)" else "")
            )
            FetchOutcome(subtitle = null, rateLimited = rateLimited, result = outcome)
        } catch (e: Exception) {
            Timber.w(e, "SubtitleFetcher: unexpected failure for task %s", task.id)
            val outcome = when {
                isRateLimitText(e.message) -> {
                    rateLimited = true
                    "429"
                }
                isTimeoutFailure(e) -> "timeout"
                else -> "failed"
            }
            try {
                log("failed outcome=$outcome exception=${e.javaClass.simpleName}: ${e.message.orEmpty().take(120)}")
            } catch (_: Exception) {
            }
            FetchOutcome(subtitle = null, rateLimited = rateLimited, result = outcome)
        }
    }

    /** Script `subtitleOk`: GET Range bytes=0-1023, require status 200/206, WEBVTT prefix and >30 bytes. */
    private fun probe(url: String, videoId: String?): HttpOutcome {
        val first = probeOnce(url, videoId, includeCookies = true)
        if (!first.ok && (first.code == 403 || first.code == 429)) {
            val noCookie = probeOnce(url, videoId, includeCookies = false)
            if (noCookie.ok) return noCookie
            return HttpOutcome(false, noCookie.code.takeIf { it != 0 } ?: first.code, noCookie.bytes, "${noCookie.note}/nocookie")
        }
        return first
    }

    private fun probeOnce(url: String, videoId: String?, includeCookies: Boolean): HttpOutcome {
        val request = baseRequest(url, videoId, includeCookies)
            .header("Range", "bytes=0-1023")
            .build()
        probeClient.newCall(request).execute().use { response ->
            val code = response.code
            if (code != 200 && code != 206) {
                return HttpOutcome(false, code, 0, "http-$code")
            }
            val bodyStream = response.body?.byteStream() ?: return HttpOutcome(false, code, 0, "empty-body")
            val buffer = ByteArray(8 * 1024)
            val collected = java.io.ByteArrayOutputStream()
            var hitEof = false
            while (collected.size() <= PROBE_REUSE_MAX_BYTES) {
                val read = bodyStream.read(buffer)
                if (read == -1) {
                    hitEof = true
                    break
                }
                val remaining = (PROBE_REUSE_MAX_BYTES + 1) - collected.size()
                collected.write(buffer, 0, minOf(read, remaining))
            }
            val bytes = collected.toByteArray()
            val ok = bytes.size > 30 && SubtitleTracks.looksLikeWebVtt(bytes)
            val contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
            val complete = ok &&
                code == 200 &&
                hitEof &&
                bytes.size <= PROBE_REUSE_MAX_BYTES &&
                (contentLength <= 0L || contentLength == bytes.size.toLong())
            return HttpOutcome(
                ok = ok,
                code = code,
                bytes = bytes.size,
                note = if (ok) "ok" else "not-webvtt",
                completeBody = if (complete) bytes else null
            )
        }
    }

    private fun writeSubtitleBytes(bytes: ByteArray, outputFile: File): Boolean = runCatching {
        val tmp = File(outputFile.parentFile, outputFile.name + ".part")
        runCatching { tmp.delete() }
        FileOutputStream(tmp).use { it.write(bytes) }
        if (outputFile.exists()) outputFile.delete()
        if (!tmp.renameTo(outputFile)) {
            tmp.copyTo(outputFile, overwrite = true)
            runCatching { tmp.delete() }
        }
        outputFile.isFile && outputFile.length() == bytes.size.toLong()
    }.getOrDefault(false)

    private fun download(url: String, videoId: String?, outputFile: File): HttpOutcome {
        val first = downloadOnce(url, videoId, outputFile, includeCookies = true)
        if (!first.ok && (first.code == 403 || first.code == 429)) {
            val noCookie = downloadOnce(url, videoId, outputFile, includeCookies = false)
            if (noCookie.ok) return noCookie
            return HttpOutcome(false, noCookie.code.takeIf { it != 0 } ?: first.code, noCookie.bytes, "${noCookie.note}/nocookie")
        }
        return first
    }

    private fun downloadOnce(url: String, videoId: String?, outputFile: File, includeCookies: Boolean): HttpOutcome {
        val request = baseRequest(url, videoId, includeCookies).build()
        httpClient.newCall(request).execute().use { response ->
            val code = response.code
            if (code != 200 && code != 206) {
                return HttpOutcome(false, code, 0, "http-$code")
            }
            val body = response.body ?: return HttpOutcome(false, code, 0, "empty-body")
            val tmp = File(outputFile.parentFile, outputFile.name + ".part")
            runCatching { tmp.delete() }
            body.byteStream().use { input ->
                FileOutputStream(tmp).use { output ->
                    input.copyTo(output)
                }
            }
            val length = tmp.length()
            val head = ByteArray(minOf(length, 256L).toInt())
            if (head.isNotEmpty()) {
                FileInputStream(tmp).use { it.read(head) }
            }
            val valid = length > 30 && SubtitleTracks.looksLikeWebVtt(head)
            if (!valid) {
                runCatching { tmp.delete() }
                return HttpOutcome(false, code, length.toInt(), "not-webvtt")
            }
            if (outputFile.exists()) outputFile.delete()
            if (!tmp.renameTo(outputFile)) {
                tmp.copyTo(outputFile, overwrite = true)
                runCatching { tmp.delete() }
            }
            return HttpOutcome(true, code, length.toInt(), "ok")
        }
    }

    private fun baseRequest(url: String, videoId: String?, includeCookies: Boolean): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", NetworkConstants.activeUserAgent)
            .header("Referer", refererFor(videoId))
            .header("Accept-Language", "en-US,en;q=0.9")
        if (includeCookies) {
            cookieHeader()?.let { builder.header("Cookie", it) }
        }
        return builder
    }

    private fun refererFor(videoId: String?): String = if (!videoId.isNullOrBlank()) {
        "https://www.youtube.com/watch?v=$videoId"
    } else {
        "https://www.youtube.com/"
    }

    private fun cookieHeader(): String? {
        return try {
            val manager = CookieManager.getInstance()
            listOfNotNull(
                manager.getCookie("https://www.youtube.com"),
                manager.getCookie("https://m.youtube.com")
            ).joinToString("; ")
                .replace(Regex(";+"), ";")
                .trim(' ', ';')
                .takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }
}
