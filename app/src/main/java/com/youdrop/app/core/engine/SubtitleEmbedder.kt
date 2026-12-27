package com.youdrop.app.core.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Embeds a validated WebVTT file as a soft subtitle stream inside an already merged media file
 * using FFmpeg stream copy (`-c copy`) plus one subtitle encoder:
 *  - MP4/M4A: `mov_text` (3GPP timed text, universally supported by Android players)
 *  - WebM/MKV: `webvtt`
 *
 * Media streams are never re-encoded and the subtitle is never burned into the picture. The
 * result replaces the input file in place when possible so downstream export/cleanup keeps
 * working with the exact file name the download engine produced.
 */
object SubtitleEmbedder {

    data class Result(
        val success: Boolean,
        val file: File? = null,
        val error: String? = null
    )

    suspend fun embed(
        context: Context,
        mediaFile: File,
        subtitleFile: File,
        fallbackExt: String,
        languageCode: String?,
        isCancelled: () -> Boolean = { false }
    ): Result = withContext(Dispatchers.IO) {
        try {
            if (!mediaFile.exists() || mediaFile.length() <= 0L) {
                return@withContext Result(false, error = "media file missing or empty")
            }
            if (!subtitleFile.exists() || subtitleFile.length() <= 30L) {
                return@withContext Result(false, error = "subtitle file missing or empty")
            }
            val ffmpegBin = findFFmpegExecutable(context)
                ?: return@withContext Result(false, error = "ffmpeg executable not found")

            val ext = mediaFile.extension.ifBlank { fallbackExt }.lowercase()
            val subtitleCodec: String
            val muxFormat: String
            when (ext) {
                "mp4", "m4a" -> {
                    subtitleCodec = "mov_text"
                    muxFormat = "mp4"
                }
                "webm" -> {
                    subtitleCodec = "webvtt"
                    muxFormat = "webm"
                }
                else -> {
                    subtitleCodec = "webvtt"
                    muxFormat = "matroska"
                }
            }
            val languageTag = normaliseLanguageTag(languageCode)
            val tempFile = File(
                mediaFile.parentFile,
                "subbed_${mediaFile.nameWithoutExtension}.$ext"
            )
            runCatching { tempFile.delete() }

            val command = buildList {
                add(ffmpegBin.absolutePath)
                add("-y")
                add("-hide_banner")
                add("-loglevel")
                add("error")
                add("-i")
                add(mediaFile.absolutePath)
                add("-i")
                add(subtitleFile.absolutePath)
                add("-map")
                add("0")
                add("-map")
                add("1:0")
                add("-c")
                add("copy")
                add("-c:s")
                add(subtitleCodec)
                add("-metadata:s:s:0")
                add("language=$languageTag")
                add("-metadata:s:s:0")
                add("title=English")
                if (muxFormat == "mp4") {
                    add("-movflags")
                    add("+faststart")
                }
                add("-f")
                add(muxFormat)
                add(tempFile.absolutePath)
            }

            val process = startFFmpegProcess(context, command, mediaFile.parentFile)
            val (exitCode, outputTail) = runProcess(process, timeoutSeconds = 600L, isCancelled = isCancelled)
            val produced = exitCode == 0 && tempFile.exists() && tempFile.length() > 0L
            if (!produced) {
                runCatching { tempFile.delete() }
                val reason = outputTail.ifBlank { "exit=$exitCode" }
                Timber.w("SubtitleEmbedder: failed for %s: %s", mediaFile.name, reason)
                return@withContext Result(false, error = reason)
            }

            // Replace the original media file in place when the filesystem allows it.
            val originalLength = mediaFile.length()
            if (mediaFile.delete() && tempFile.renameTo(mediaFile)) {
                Timber.i(
                    "SubtitleEmbedder: embedded webvtt (%s) into %s (%d -> %d bytes)",
                    subtitleCodec,
                    mediaFile.name,
                    originalLength,
                    mediaFile.length()
                )
                Result(true, mediaFile, null)
            } else {
                // Fall back to the temp file; callers return the exact file they were given.
                val sibling = File(mediaFile.parentFile, "final_${mediaFile.name}")
                if (sibling.exists()) sibling.delete()
                if (tempFile.renameTo(sibling)) {
                    if (!mediaFile.exists() || mediaFile.length() <= 0L) {
                        // Original was deleted but rename to original path failed; use sibling.
                        Result(true, sibling, null)
                    } else {
                        // Original still present; keep the embedded file under a distinct name.
                        runCatching { sibling.delete() }
                        Result(true, tempFile, null)
                    }
                } else {
                    Result(true, tempFile, null)
                }
            }
        } catch (e: Exception) {
            if (e is InterruptedException) throw e
            Timber.w(e, "SubtitleEmbedder: exception while embedding subtitle")
            Result(false, error = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(120)}")
        }
    }

    private fun normaliseLanguageTag(languageCode: String?): String {
        val base = languageCode?.trim()?.substringBefore('-')?.lowercase().orEmpty()
        return when (base) {
            "", "en" -> "eng"
            else -> base
        }
    }

    private fun findFFmpegExecutable(context: Context): File? {
        val candidates = listOf(
            File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.filesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
            ?: candidates.firstOrNull { it.exists() }
    }

    /**
     * Resolves all runtime library directories required to execute `libffmpeg.so` directly
     * (in `youtubedl-android:0.18.1`, `libffmpeg.so` links against `libavdevice.so.61` and
     * companion `.so` files unpacked from `libffmpeg.zip.so` into `packages/ffmpeg/usr/lib`).
     */
    fun resolveFFmpegLibDirs(context: Context, ffmpegBin: File): List<String> {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val candidates = linkedSetOf<String>()
        fun addIfDir(dir: File?) {
            if (dir != null && dir.isDirectory) candidates.add(dir.absolutePath)
        }
        addIfDir(ffmpegBin.parentFile?.parentFile?.let { File(it, "lib") })
        addIfDir(File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib"))
        addIfDir(File(context.filesDir, "youtubedl-android/packages/ffmpeg/usr/lib"))
        addIfDir(File(context.noBackupFilesDir, "youtubedl-android/packages/python/usr/lib"))
        addIfDir(File(context.filesDir, "youtubedl-android/packages/python/usr/lib"))
        // Fallback: locate libavdevice.so* if youtubedl-android unpacked under a nested layout.
        if (candidates.none { path ->
                File(path).list()?.any { it.startsWith("libavdevice.so") } == true
            }
        ) {
            listOf(
                File(context.noBackupFilesDir, "youtubedl-android"),
                File(context.filesDir, "youtubedl-android")
            ).filter { it.isDirectory }.forEach { root ->
                runCatching {
                    root.walkTopDown().maxDepth(6).firstOrNull { f ->
                        f.isFile && f.name.startsWith("libavdevice.so")
                    }?.parentFile
                }.getOrNull()?.let { addIfDir(it) }
            }
        }
        if (nativeDir.isNotBlank()) candidates.add(nativeDir)
        return candidates.toList()
    }

    private fun startFFmpegProcess(context: Context, cmd: List<String>, workingDir: File?): Process {
        val ldPaths = resolveFFmpegLibDirs(context, File(cmd.first()))
        return ProcessBuilder(cmd).apply {
            workingDir?.let { directory(it) }
            val existing = environment()["LD_LIBRARY_PATH"]?.takeIf { it.isNotBlank() }
            environment()["LD_LIBRARY_PATH"] = (ldPaths + listOfNotNull(existing))
                .distinct()
                .joinToString(File.pathSeparator)
            redirectErrorStream(true)
        }.start()
    }

    /** Drains FFmpeg output (keeps only the last lines for diagnostics) with timeout/cancel support. */
    private fun runProcess(
        proc: Process,
        timeoutSeconds: Long,
        isCancelled: () -> Boolean
    ): Pair<Int, String> {
        val tail = ArrayDeque<String>()
        val drainThread = kotlin.concurrent.thread(isDaemon = true, name = "subtitle-ffmpeg-drain") {
            try {
                proc.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        Timber.v("SubtitleFFmpeg: %s", line)
                        if (line.isNotBlank()) {
                            if (tail.size >= 4) tail.removeFirst()
                            tail.addLast(line.trim().take(180))
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        val started = System.currentTimeMillis()
        var timedOut = false
        while (System.currentTimeMillis() - started < timeoutSeconds * 1000L) {
            if (isCancelled()) {
                proc.destroyForcibly()
                drainThread.interrupt()
                return -1 to "cancelled"
            }
            if (proc.waitFor(250, TimeUnit.MILLISECONDS)) break
            if (!proc.isAlive) break
        }
        if (proc.isAlive) {
            timedOut = true
            proc.destroyForcibly()
            drainThread.interrupt()
        } else {
            drainThread.join(500)
        }
        val exitCode = if (timedOut) -1 else runCatching { proc.exitValue() }.getOrDefault(-1)
        return exitCode to tail.joinToString(" | ")
    }
}
