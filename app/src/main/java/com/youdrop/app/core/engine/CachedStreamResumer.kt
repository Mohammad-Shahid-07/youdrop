package com.youdrop.app.core.engine

import android.content.Context
import com.youdrop.app.App
import com.youdrop.app.core.database.DownloadTaskEntity
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.diagnostics.DownloadDiagnostics
import com.youdrop.app.core.extractor.DirectStreamValidator
import com.youdrop.app.core.extractor.formatBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * Resumes a paused `yt-dlp` task directly from its already-deciphered stream URLs + headers
 * saved at `before_dl:` — avoiding Python startup (~7s), webpage configs (~5s), QuickJS (~45s),
 * and `m3u8` parsing (~8s) whenever the link is still valid (`expire` > 60s left).
 *
 * Appends directly onto `yt-dlp`'s existing `*.f<format_id>.<ext>.part` files via HTTP `Range`
 * (`206` + `Content-Range` verified), then merges with FFmpeg `-c copy`. On expired/403/mismatch
 * it preserves `.part` files and returns `null` so `DownloadEngineExecutor` falls back cleanly
 * to `yt-dlp --continue`.
 */
object CachedStreamResumer {

    /** Intentionally not `.txt` or `.json` so `cleanSandboxForRetry` preserves it across retries. */
    const val CACHE_FILE_NAME = ".youdrop-ytdlp-streams.cache"

    /** yt-dlp `--print-to-file` template emitting one compact JSON object at `before_dl:`. */
    const val YTDLP_PRINT_TEMPLATE =
        "before_dl:{\"id\":%(id)j,\"title\":%(title)j,\"ext\":%(ext)j,\"fid\":%(format_id)j," +
            "\"fs\":%(filesize,filesize_approx)j,\"url\":%(url)j,\"headers\":%(http_headers)j," +
            "\"rf\":%(requested_formats)j}"

    private val resumeHttpClient by lazy {
        App.sharedOkHttpClient.newBuilder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    data class SavedStream(
        val formatId: String,
        val ext: String,
        val url: String,
        val headers: Map<String, String>,
        val expectedBytes: Long
    )

    data class SavedSession(
        val videoId: String?,
        val title: String?,
        val outputExt: String?,
        val streams: List<SavedStream>
    )

    fun cacheFile(workDir: File): File = File(workDir, CACHE_FILE_NAME)

    fun clearCache(workDir: File) {
        runCatching { cacheFile(workDir).delete() }
    }

    fun loadSession(workDir: File): SavedSession? {
        val file = cacheFile(workDir)
        if (!file.isFile || file.length() <= 2L) return null
        val line = runCatching {
            file.readLines().lastOrNull { it.trim().startsWith("{") }
        }.getOrNull() ?: return null
        return runCatching {
            val root = JSONObject(line)
            val videoId = root.optString("id").takeIf { it.isNotBlank() && it != "NA" && it != "null" }
            val title = root.optString("title").takeIf { it.isNotBlank() && it != "NA" && it != "null" }
            val outputExt = root.optString("ext").takeIf { it.isNotBlank() && it != "NA" && it != "null" }
            val rf = root.optJSONArray("rf")
            val streams = mutableListOf<SavedStream>()
            if (rf != null && rf.length() > 0) {
                for (i in 0 until rf.length()) {
                    val obj = rf.optJSONObject(i) ?: continue
                    parseStream(obj)?.let { streams += it }
                }
            } else {
                parseStream(root)?.let { streams += it }
            }
            if (streams.isEmpty()) null else SavedSession(videoId, title, outputExt, streams)
        }.getOrNull()
    }

    private fun parseStream(obj: JSONObject): SavedStream? {
        val url = obj.optString("url").takeIf { it.isNotBlank() && it != "NA" && it != "null" } ?: return null
        val fid = obj.optString("fid").takeIf { it.isNotBlank() && it != "NA" && it != "null" }
            ?: obj.optString("format_id").takeIf { it.isNotBlank() && it != "NA" && it != "null" }
            ?: return null
        val ext = obj.optString("ext").takeIf { it.isNotBlank() && it != "NA" && it != "null" } ?: "mp4"
        val fs = obj.optLong("fs", 0L).takeIf { it > 0L }
            ?: obj.optLong("filesize", 0L).takeIf { it > 0L }
            ?: obj.optLong("filesize_approx", 0L).takeIf { it > 0L }
            ?: Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: 0L
        val headers = linkedMapOf<String, String>()
        val hdrObj = obj.optJSONObject("headers") ?: obj.optJSONObject("http_headers")
        if (hdrObj != null) {
            val keys = hdrObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = hdrObj.optString(key)
                if (key.isNotBlank() && value.isNotBlank() && value != "null") {
                    headers[key] = value
                }
            }
        }
        return SavedStream(fid, ext, url, headers, fs)
    }

    suspend fun tryResume(
        context: Context,
        task: DownloadTaskEntity,
        workDir: File,
        isCancelled: () -> Boolean,
        onDiag: suspend (String) -> Unit,
        onProgress: suspend (ProgressUpdate) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        val session = loadSession(workDir) ?: run {
            onDiag("cached resume skipped: no saved yt-dlp stream cache")
            return@withContext null
        }
        // Validate every saved URL before touching disk or opening sockets.
        for (stream in session.streams) {
            val reason = DirectStreamValidator.eligibilityReason(stream.url)
            if (reason != "eligible") {
                onDiag("cached resume skipped: format=${stream.formatId} $reason")
                clearCache(workDir)
                return@withContext null
            }
        }
        if (session.streams.size > 2) {
            onDiag("cached resume skipped: unsupported stream count=${session.streams.size}")
            return@withContext null
        }

        val streamFiles = session.streams.map { stream ->
            stream to resolveStreamTargetFiles(workDir, task.title, stream)
        }
        val totalExpected = session.streams.sumOf { it.expectedBytes }
            .takeIf { it > 0L } ?: task.totalBytes.coerceAtLeast(0L)
        val initialBytes = streamFiles.sumOf { (_, pair) ->
            val (finished, part) = pair
            when {
                finished.isFile && finished.length() > 0L -> finished.length()
                part.isFile -> part.length()
                else -> 0L
            }
        }
        onDiag(
            "cached resume start streams=${session.streams.joinToString("+") { "${it.formatId}/${it.ext}" }} " +
                "existingBytes=$initialBytes total=$totalExpected " +
                "firstUrl=${DownloadDiagnostics.describeUrl(session.streams.first().url)}"
        )

        val startedAt = System.currentTimeMillis()
        var completedBytesBeforeStream = 0L
        val finishedFiles = mutableListOf<File>()

        for ((idx, entry) in streamFiles.withIndex()) {
            val (stream, pair) = entry
            val (finishedFile, partFile) = pair
            if (isCancelled()) throw CancellationException("Task ${task.id} was paused")

            if (finishedFile.isFile && finishedFile.length() > 0L) {
                val len = finishedFile.length()
                onDiag("stream ${stream.formatId}: already complete bytes=$len")
                completedBytesBeforeStream += len
                finishedFiles += finishedFile
                continue
            }

            val existing = if (partFile.isFile) partFile.length() else 0L
            val result = try {
                downloadRangeAppend(
                    stream = stream,
                    partFile = partFile,
                    finishedFile = finishedFile,
                    existingBytes = existing,
                    completedBefore = completedBytesBeforeStream,
                    combinedTotal = totalExpected,
                    startedAt = startedAt,
                    initialTotalBytes = initialBytes,
                    streamIndex = idx,
                    isCancelled = isCancelled,
                    onDiag = onDiag,
                    onProgress = onProgress
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: InterruptedException) {
                throw CancellationException("Task ${task.id} was paused")
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                onDiag("stream ${stream.formatId} failed: ${e.javaClass.simpleName}: ${msg.take(140)}")
                if (msg.contains("HTTP 403") || msg.contains("HTTP 410")) {
                    clearCache(workDir)
                }
                return@withContext null
            }

            completedBytesBeforeStream += result.length()
            finishedFiles += result
        }

        if (isCancelled()) throw CancellationException("Task ${task.id} was paused before merge")

        val sanitizedTitle = task.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(120)
            .ifBlank { "YouDrop_${task.id.take(8)}" }
        val finalOutput = File(workDir, "$sanitizedTitle.${task.outputExt.lowercase()}")

        if (finishedFiles.size == 1) {
            val single = finishedFiles.first()
            if (single.canonicalPath != finalOutput.canonicalPath) {
                if (finalOutput.exists()) finalOutput.delete()
                if (!single.renameTo(finalOutput)) {
                    single.copyTo(finalOutput, overwrite = true)
                    runCatching { single.delete() }
                }
            }
            onDiag("cached resume single-stream success file=${finalOutput.name} bytes=${finalOutput.length()}")
            clearCache(workDir)
            return@withContext finalOutput.takeIf { it.isFile && it.length() > 0L }
        }

        // Dual stream: FFmpeg -c copy merge using resolved companion library directories.
        onProgress(
            ProgressUpdate(
                progress = 98f,
                speedText = "Merging audio and video...",
                etaSeconds = -1L,
                status = TaskStatus.MERGING,
                downloadedBytes = completedBytesBeforeStream,
                totalBytes = maxOf(totalExpected, completedBytesBeforeStream),
                activeConnections = 1
            )
        )
        val merged = mergeWithFfmpeg(context, finishedFiles[0], finishedFiles[1], finalOutput, task.outputExt, isCancelled, onDiag)
        if (!merged) {
            return@withContext null
        }
        onDiag("cached resume merged success file=${finalOutput.name} bytes=${finalOutput.length()} elapsed=${System.currentTimeMillis() - startedAt}ms")
        clearCache(workDir)
        finishedFiles.forEach { f ->
            if (f.canonicalPath != finalOutput.canonicalPath) runCatching { f.delete() }
        }
        finalOutput
    }

    private suspend fun downloadRangeAppend(
        stream: SavedStream,
        partFile: File,
        finishedFile: File,
        existingBytes: Long,
        completedBefore: Long,
        combinedTotal: Long,
        startedAt: Long,
        initialTotalBytes: Long,
        streamIndex: Int,
        isCancelled: () -> Boolean,
        onDiag: suspend (String) -> Unit,
        onProgress: suspend (ProgressUpdate) -> Unit
    ): File {
        var offset = existingBytes
        if (offset > 0L && stream.expectedBytes > 0L && offset >= stream.expectedBytes) {
            if (finishedFile.exists()) finishedFile.delete()
            if (!partFile.renameTo(finishedFile)) {
                partFile.copyTo(finishedFile, overwrite = true)
                partFile.delete()
            }
            onDiag("stream ${stream.formatId}: part already complete ($offset bytes), renamed")
            return finishedFile
        }

        val reqBuilder = Request.Builder().url(stream.url)
        stream.headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (offset > 0L) {
            reqBuilder.header("Range", "bytes=$offset-")
            onDiag("stream ${stream.formatId}: resuming directly at byte $offset/${stream.expectedBytes}")
        } else {
            onDiag("stream ${stream.formatId}: starting fresh from byte 0/${stream.expectedBytes}")
        }

        resumeHttpClient.newCall(reqBuilder.build()).execute().use { response ->
            val code = response.code
            if (code == 403 || code == 410) {
                error("HTTP $code")
            }
            if (!response.isSuccessful && code != 206) {
                error("HTTP $code")
            }
            val body = response.body ?: error("Empty body")
            var append = code == 206 && offset > 0L
            if (append) {
                val rangeStart = response.header("Content-Range")
                    ?.substringAfter("bytes ", "")
                    ?.substringBefore("-")
                    ?.trim()
                    ?.toLongOrNull()
                if (rangeStart != null && rangeStart != offset) {
                    onDiag("stream ${stream.formatId}: Content-Range start=$rangeStart != offset=$offset; restarting stream")
                    runCatching { RandomAccessFile(partFile, "rw").use { it.setLength(0L) } }
                    offset = 0L
                    append = false
                }
            } else if (offset > 0L) {
                // Server returned 200 instead of 206: must not append at offset.
                onDiag("stream ${stream.formatId}: server ignored Range (HTTP $code); restarting stream")
                offset = 0L
            }

            partFile.parentFile?.mkdirs()
            var streamBytes = offset
            var lastEmitMs = 0L
            val buf = ByteArray(64 * 1024)
            FileOutputStream(partFile, append).use { out ->
                body.byteStream().use { input ->
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        if (isCancelled()) throw CancellationException("Paused")
                        out.write(buf, 0, read)
                        streamBytes += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 250L) {
                            lastEmitMs = now
                            val totalDone = completedBefore + streamBytes
                            val elapsedSec = ((now - startedAt).coerceAtLeast(100L)) / 1000.0
                            val deltaSinceResume = (totalDone - initialTotalBytes).coerceAtLeast(0L)
                            val speedBps = (deltaSinceResume / elapsedSec).toLong()
                            val pct = if (combinedTotal > 0L) {
                                ((totalDone.toFloat() / combinedTotal.toFloat()) * 95f).coerceIn(0f, 95f)
                            } else 0f
                            val eta = if (speedBps > 0L && combinedTotal > totalDone) {
                                (combinedTotal - totalDone) / speedBps
                            } else -1L
                            onProgress(
                                ProgressUpdate(
                                    progress = pct,
                                    speedText = if (speedBps > 0L) formatBytes(speedBps) + "/s" else "Resuming...",
                                    etaSeconds = eta,
                                    status = TaskStatus.DOWNLOADING,
                                    downloadedBytes = totalDone,
                                    totalBytes = maxOf(combinedTotal, totalDone),
                                    videoBytes = if (streamIndex == 0) streamBytes else completedBefore,
                                    audioBytes = if (streamIndex > 0) streamBytes else 0L,
                                    activeConnections = 1
                                )
                            )
                        }
                    }
                }
            }
        }

        if (finishedFile.exists()) finishedFile.delete()
        if (!partFile.renameTo(finishedFile)) {
            partFile.copyTo(finishedFile, overwrite = true)
            partFile.delete()
        }
        return finishedFile
    }

    private fun resolveStreamTargetFiles(workDir: File, title: String, stream: SavedStream): Pair<File, File> {
        val pattern = Regex("""\.f${Regex.escape(stream.formatId)}\.${Regex.escape(stream.ext)}(\.part)?$""", RegexOption.IGNORE_CASE)
        val existing = workDir.listFiles()?.filter { it.isFile && pattern.containsMatchIn(it.name) }.orEmpty()
        val existingFinished = existing.firstOrNull { !it.name.endsWith(".part", ignoreCase = true) }
        val existingPart = existing.firstOrNull { it.name.endsWith(".part", ignoreCase = true) }
        if (existingFinished != null) {
            return existingFinished to File(workDir, existingFinished.name + ".part")
        }
        if (existingPart != null) {
            return File(workDir, existingPart.name.removeSuffix(".part")) to existingPart
        }
        val stem = title.replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').take(100).ifBlank { "media" }
        val finished = File(workDir, "$stem.f${stream.formatId}.${stream.ext}")
        return finished to File(workDir, "${finished.name}.part")
    }

    private fun mergeWithFfmpeg(
        context: Context,
        videoFile: File,
        audioFile: File,
        outputFile: File,
        fallbackExt: String,
        isCancelled: () -> Boolean,
        onDiag: suspend (String) -> Unit
    ): Boolean = try {
        val ffmpegBin = listOf(
            File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.filesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        ).firstOrNull { it.exists() && it.canExecute() } ?: File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")

        if (!ffmpegBin.exists()) {
            Timber.w("CachedStreamResumer: ffmpeg missing at %s", ffmpegBin.absolutePath)
            false
        } else {
            val ext = outputFile.extension.ifBlank { fallbackExt }.lowercase()
            val fmt = when (ext) {
                "webm" -> "webm"
                "mkv" -> "matroska"
                else -> "mp4"
            }
            val cmd = buildList {
                add(ffmpegBin.absolutePath)
                add("-y"); add("-hide_banner"); add("-loglevel"); add("error")
                add("-i"); add(videoFile.absolutePath)
                add("-i"); add(audioFile.absolutePath)
                add("-c"); add("copy")
                if (fmt == "mp4") {
                    add("-movflags"); add("+faststart")
                }
                add("-f"); add(fmt)
                add(outputFile.absolutePath)
            }
            val ldPaths = SubtitleEmbedder.resolveFFmpegLibDirs(context, ffmpegBin)
            val proc = ProcessBuilder(cmd).apply {
                directory(outputFile.parentFile)
                val existing = environment()["LD_LIBRARY_PATH"]?.takeIf { it.isNotBlank() }
                environment()["LD_LIBRARY_PATH"] = (ldPaths + listOfNotNull(existing))
                    .distinct()
                    .joinToString(File.pathSeparator)
                redirectErrorStream(true)
            }.start()
            val tail = ArrayDeque<String>()
            val drain = kotlin.concurrent.thread(isDaemon = true, name = "cached-resume-ffmpeg") {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line ->
                            if (line.isNotBlank()) {
                                if (tail.size >= 4) tail.removeFirst()
                                tail.addLast(line.trim().take(160))
                            }
                        }
                    }
                }
            }
            val start = System.currentTimeMillis()
            while (System.currentTimeMillis() - start < 600_000L) {
                if (isCancelled()) {
                    proc.destroyForcibly()
                    drain.interrupt()
                    throw CancellationException("Paused during merge")
                }
                if (proc.waitFor(250, TimeUnit.MILLISECONDS)) break
                if (!proc.isAlive) break
            }
            if (proc.isAlive) {
                proc.destroyForcibly()
                drain.interrupt()
                false
            } else {
                drain.join(500)
                val ok = proc.exitValue() == 0 && outputFile.isFile && outputFile.length() > 0L
                if (!ok) {
                    runCatching { outputFile.delete() }
                    Timber.w("CachedStreamResumer: ffmpeg merge failed: %s", tail.joinToString(" | "))
                }
                ok
            }
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        Timber.w(e, "CachedStreamResumer: merge exception")
        false
    }
}
