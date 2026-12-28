package com.youdrop.app.core.diagnostics

import android.content.Context
import android.os.Build
import com.youdrop.app.BuildConfig
import com.youdrop.app.core.database.AppDatabase
import com.youdrop.app.core.database.DownloadTaskEntity
import com.youdrop.app.core.engine.DownloadEnginePreferences
import com.youdrop.app.core.webview.WebViewSessionManager
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds compact, copyable debug reports.
 *
 * Two modes:
 * - [build]: combined report (settings button) with the last few tasks + app-level queue events.
 * - [buildTask]: one task report (downloads tab three-dot menu) with detailed log output while debugging.
 *
 * The report intentionally focuses on the facts that explain failures and delays: engine
 * decisions, resolver choice, token presence/source/age, queue pickup latency, timings, cycles
 * and errors. Every line passes through [DownloadDiagnostics.redact] before leaving the app.
 */
object DebugReportBuilder {

    private const val RECENT_TASK_LIMIT = 5
    private const val MAX_COMBINED_LOG_LINES = 25
    private const val MAX_SINGLE_LOG_LINES = 120
    private const val MAX_LOG_HEAD_LINES = 4
    private const val MAX_LINE_CHARS = 240
    private const val MAX_EVENT_LINES = 16
    private const val MAX_GAP_LINES = 8

    suspend fun build(context: Context): String = withContext(Dispatchers.IO) {
        val dao = AppDatabase.getInstance(context).downloadDao()
        val tasks = runCatching { dao.getRecentTasksForDiagnostics(RECENT_TASK_LIMIT) }
            .getOrElse { emptyList() }
        buildReport(context, tasks, singleTaskMode = false)
    }

    suspend fun buildTask(context: Context, taskId: String): String = withContext(Dispatchers.IO) {
        val dao = AppDatabase.getInstance(context).downloadDao()
        val task = runCatching { dao.getTaskById(taskId) }.getOrNull()
        if (task == null) {
            "YouDrop debug: task $taskId was not found (it may have been deleted)."
        } else {
            buildReport(context, listOf(task), singleTaskMode = true)
        }
    }

    /** Clears persisted task timelines and the app-level queue event ring buffer. */
    suspend fun clear(context: Context): Unit = withContext(Dispatchers.IO) {
        DebugEventLog.clear(context)
        runCatching { AppDatabase.getInstance(context).downloadDao().clearAllDiagnostics() }
        Unit
    }

    private suspend fun buildReport(
        context: Context,
        tasks: List<DownloadTaskEntity>,
        singleTaskMode: Boolean
    ): String {
        val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val timeOnlyFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
        val ytDlpVersion = runCatching { YoutubeDL.getInstance().version(context) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "unknown"
        val engineMode = runCatching { DownloadEnginePreferences.getMode(context).name }
            .getOrElse { "unknown" }
        val events = DebugEventLog.read(context).takeLast(MAX_EVENT_LINES)
        val poAge = WebViewSessionManager.poTokenAgeSeconds()
        val playerPoAge = WebViewSessionManager.playerPoTokenAgeSeconds()
        val gvsPoAge = WebViewSessionManager.gvsPoTokenAgeSeconds()

        val report = buildString {
            appendLine(
                "YouDrop debug ${if (singleTaskMode) "(task)" else "(combined)"} " +
                    timestampFormat.format(Date())
            )
            appendLine(
                "app=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) debug=${BuildConfig.DEBUG} " +
                    "android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} " +
                    "device=${Build.MANUFACTURER} ${Build.MODEL} abi=${Build.SUPPORTED_ABIS.firstOrNull() ?: "-"}"
            )
            appendLine("engine=$engineMode ytDlp=$ytDlpVersion tasks=${tasks.size}")
            appendLine(
                "tokens: poToken=${DownloadDiagnostics.booleanLabel(!WebViewSessionManager.currentPoToken.isNullOrBlank())} " +
                    "ctx=${WebViewSessionManager.currentPoTokenContext ?: "-"} " +
                    "src=${WebViewSessionManager.currentPoTokenSource ?: "-"} " +
                    "client=${WebViewSessionManager.currentPoTokenClient ?: "-"} " +
                    "age=${if (poAge >= 0L) "${poAge}s" else "-"} " +
                    "playerPo=${DownloadDiagnostics.booleanLabel(!WebViewSessionManager.currentPlayerPoToken.isNullOrBlank())}" +
                    "(${WebViewSessionManager.currentPlayerPoTokenClient ?: "-"},${if (playerPoAge >= 0L) "${playerPoAge}s" else "-"}) " +
                    "gvsPo=${DownloadDiagnostics.booleanLabel(!WebViewSessionManager.currentGvsPoToken.isNullOrBlank())}" +
                    "(${WebViewSessionManager.currentGvsPoTokenClient ?: "-"},${if (gvsPoAge >= 0L) "${gvsPoAge}s" else "-"}) " +
                    "visitorData=${DownloadDiagnostics.booleanLabel(!WebViewSessionManager.currentVisitorData.isNullOrBlank())}"
            )
            appendLine("poDiag: ${WebViewSessionManager.formatDiagnosticsSummary()}")
            appendLine("poMint: ${WebViewSessionManager.formatMintSummary()}")
            if (events.isNotEmpty()) {
                appendLine("events (last ${events.size}):")
                events.forEach { line ->
                    appendLine("  ${compactEventLine(line)}")
                }
            }
            if (tasks.isEmpty()) {
                appendLine("(no queued tasks recorded yet)")
            } else {
                val maxLogLines = if (singleTaskMode) MAX_SINGLE_LOG_LINES else MAX_COMBINED_LOG_LINES
                tasks.forEach { task ->
                    appendLine()
                    append(formatTask(task, timestampFormat, timeOnlyFormat, maxLogLines, singleTaskMode))
                }
            }
        }
        return DownloadDiagnostics.redact(report)
    }

    private fun formatTask(
        task: DownloadTaskEntity,
        timestampFormat: SimpleDateFormat,
        timeOnlyFormat: SimpleDateFormat,
        maxLogLines: Int,
        singleTaskMode: Boolean
    ): String {
        val rawLogLines = task.diagnosticsLog
            .lineSequence()
            .filter { it.isNotBlank() }
            .map { it.trim() }
            .toList()
        val logLines = rawLogLines.map { truncate(it, MAX_LINE_CHARS) }
        val entries = rawLogLines.mapNotNull { line ->
            parseEventTimestampMs(line)?.let { timestamp -> LogEntry(timestamp, line) }
        }
        val pickedAt = entries.firstOrNull { it.line.contains("] [worker] picked") }?.timestampMs
        val startLoggedAt = entries.firstOrNull { it.line.contains("] [start]") }?.timestampMs
        val ytdlpStartAt = entries.firstOrNull { entry ->
            entry.line.contains("] [ytdlp1] start") || entry.line.contains("] [ytdlp2] start")
        }?.timestampMs
        val ytdlpFirstOutputAt = entries.firstOrNull { it.line.contains("first output") }?.timestampMs
        val firstTransferAt = entries.firstOrNull { entry ->
            entry.line.contains("first transfer") ||
                entry.line.contains("first byte after") ||
                entry.line.contains("[download] Destination:")
        }?.timestampMs
        val ytdlpSuccessAt = entries.lastOrNull { entry ->
            entry.line.contains("] [ytdlp1] success") || entry.line.contains("] [ytdlp2] success")
        }?.timestampMs
        val taskMode = extractTaskMode(rawLogLines)
        val totalMs = (task.updatedAt - task.createdAt).coerceAtLeast(0L)
        val cycleCount = entries.count { it.line.contains("cycle#") }
        val gaps = entries.zipWithNext().mapNotNull { (first, second) ->
            val delta = second.timestampMs - first.timestampMs
            if (delta >= 1_000L) Triple(delta, first, second) else null
        }.sortedByDescending { it.first }.take(MAX_GAP_LINES)
        fun relativeToCreated(timestampMs: Long?): String =
            if (timestampMs == null) "-" else "+" + formatDuration((timestampMs - task.createdAt).coerceAtLeast(0L))

        return buildString {
            appendLine("-- task ${task.id} --")
            appendLine(
                "status=${task.status.name} progress=${task.progressPercent.toInt()}% " +
                    "mode=${taskMode ?: "unknown"} " +
                    "type=${if (task.isAudioOnly) "audio" else "video"} ext=${task.outputExt} " +
                    "target=${task.targetHeight?.let { "${it}p" } ?: "-"} " +
                    "directMuxed=${DownloadDiagnostics.booleanLabel(task.isDirectMuxed)} " +
                    "title=${truncate(task.title, 100)}"
            )
            appendLine(
                "timing: created=${timeOnlyFormat.format(Date(task.createdAt))} " +
                    "updated=${timeOnlyFormat.format(Date(task.updatedAt))} total=${formatDuration(totalMs)} " +
                    "pickupDelay=${pickedAt?.let { formatDuration((it - task.createdAt).coerceAtLeast(0L)) } ?: "-"} " +
                    "engineStart=${relativeToCreated(startLoggedAt)} " +
                    "ytdlpStart=${relativeToCreated(ytdlpStartAt)} " +
                    "ytdlpFirstOutput=${relativeToCreated(ytdlpFirstOutputAt)} " +
                    "firstTransfer=${relativeToCreated(firstTransferAt)} " +
                    "ytdlpSuccess=${relativeToCreated(ytdlpSuccessAt)} " +
                    "cycles=$cycleCount queueIndex=${task.queueIndex}"
            )
            appendLine(
                "request: videoCodec=${task.videoCodecPreference ?: "Auto"} " +
                    "audioExt=${task.mergeAudioExtension ?: "Auto"} " +
                    "audioTrack=${task.mergeAudioTrackId ?: task.mergeAudioTrackName ?: "-"} " +
                    "audioLang=${task.mergeAudioLanguage ?: "-"} " +
                    "audioKbps=${task.mergeAudioBitrateKbps ?: "-"} " +
                    "subs=${DownloadDiagnostics.booleanLabel(task.embedSubtitles)} " +
                    "chapters=${DownloadDiagnostics.booleanLabel(task.embedChapters)} " +
                    "selector=${truncate(task.formatSelector, 90)}"
            )
            appendLine(
                "directVideo: client=${task.directVideoClientKey ?: "-"} itag=${task.directVideoFormatId ?: "-"} " +
                    "container=${task.directVideoContainer ?: "-"} codec=${task.directVideoCodec ?: "-"} " +
                    "url=${DownloadDiagnostics.describeUrl(task.directVideoUrl ?: task.resolvedVideoStreamUrl)}"
            )
            appendLine(
                "directAudio: client=${task.directAudioClientKey ?: "-"} itag=${task.directAudioFormatId ?: "-"} " +
                    "container=${task.directAudioContainer ?: "-"} codec=${task.directAudioCodec ?: "-"} " +
                    "url=${DownloadDiagnostics.describeUrl(task.directAudioUrl ?: task.resolvedAudioStreamUrl)}"
            )
            appendLine(
                "bytes: downloaded=${task.downloadedBytes} total=${task.totalBytes} " +
                    "video=${task.videoBytes} audio=${task.audioBytes} connections=${task.activeConnections}"
            )
            if (!task.errorMessage.isNullOrBlank()) {
                appendLine("error=${truncate(task.errorMessage.trim(), 260)}")
            }
            if (gaps.isNotEmpty()) {
                appendLine("slow gaps (top ${gaps.size} of >=1s between log lines):")
                gaps.forEach { (delta, first, second) ->
                    appendLine(
                        "  ${formatDuration(delta)}: " +
                            "${timeOnlyFormat.format(Date(first.timestampMs))} ${describeLogLine(first.line, 85)} -> " +
                            "${timeOnlyFormat.format(Date(second.timestampMs))} ${describeLogLine(second.line, 85)}"
                    )
                }
            }
            if (logLines.isEmpty()) {
                appendLine("log: (none recorded)")
            } else {
                appendLine("log (${logLines.size} lines):")
                val selected = if (logLines.size <= maxLogLines) {
                    logLines
                } else {
                    val priorityLines = logLines.filter { isPriorityLogLine(it) }
                    val source = priorityLines.takeIf { it.isNotEmpty() } ?: logLines
                    val head = source.take(MAX_LOG_HEAD_LINES)
                    val tailCount = maxLogLines - head.size - 1
                    val tail = if (tailCount > 0) source.takeLast(tailCount) else emptyList()
                    val omitted = source.size - head.size - tail.size
                    head + "... ($omitted lines omitted) ..." + tail
                }
                selected.forEach { line -> appendLine("  $line") }
            }
        }
    }

    /**
     * Keeps diagnostic lines that explain failures, timing, and yt-dlp extraction phases while
     * trimming only truly repetitive noise when a task exceeds the line cap.
     */
    private fun isPriorityLogLine(line: String): Boolean {
        val markers = listOf(
            "cycle#",
            "] [start]",
            "] [subtitle]",
            "] [resume]",
            "] [native]",
            "] [fast]",
            "] [jvm]",
            "] [error]",
            "] [worker]",
            "] [refresh]",
            "] [innertube]",
            "] [resolver]",
            "first transfer",
            "first output",
            "first byte",
            "aborted",
            "failed after",
            "success file=",
            "unable to",
            "http error",
            "exception",
            "error",
            "retry",
            "downloading webpage",
            "downloading player",
            "player api json",
            "quickjs",
            "downloading m3u8",
            "downloading subtitles",
            "downloading 1 format",
            "writing video subtitles",
            "destination:",
            "[merger]",
            "playercache",
            "player download",
            "session end",
            "re-extraction",
            "final streams",
            "outcome="
        )
        return markers.any { line.contains(it, ignoreCase = true) }
    }

    private val taskModeRegex = Regex("""\bmode=([A-Za-z0-9_-]+)""")

    /** Reads the actual mode recorded when this task started, not the current global setting. */
    private fun extractTaskMode(rawLogLines: List<String>): String? {
        val startLine = rawLogLines.firstOrNull { it.contains("] [start]") } ?: return null
        return taskModeRegex.find(startLine)?.groupValues?.getOrNull(1)
    }

    private data class LogEntry(val timestampMs: Long, val line: String)

    private val eventTimestampRegex = Regex("^\\[(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3})]")
    private val eventTimestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val compactEventRegex = Regex("^\\[\\d{4}-\\d{2}-\\d{2} (\\d{2}:\\d{2}:\\d{2}\\.\\d{3})]\\s*(.*)$")
    private val leadingTimestampRegex = Regex("^\\[[^\\]]+]\\s*")

    private fun parseEventTimestampMs(line: String): Long? {
        val raw = eventTimestampRegex.find(line)?.groupValues?.getOrNull(1) ?: return null
        return synchronized(eventTimestampFormat) {
            runCatching { eventTimestampFormat.parse(raw)?.time }.getOrNull()
        }
    }

    private fun compactEventLine(line: String): String {
        val match = compactEventRegex.find(line)
        if (match != null) {
            return truncate("${match.groupValues[1]} ${match.groupValues[2]}", MAX_LINE_CHARS)
        }
        return truncate(line, MAX_LINE_CHARS)
    }

    private fun describeLogLine(line: String, maxChars: Int): String =
        truncate(leadingTimestampRegex.replaceFirst(line, ""), maxChars)

    private fun formatDuration(ms: Long): String {
        if (ms < 1000L) return "${ms}ms"
        val totalSeconds = ms / 1000L
        if (totalSeconds < 60L) return "${totalSeconds}s"
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "${minutes}m${seconds}s"
    }

    private fun truncate(text: String, maxChars: Int): String =
        if (text.length <= maxChars) text else text.take(maxChars - 1) + "…"
}
