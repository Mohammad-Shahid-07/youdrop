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
 * Builds the copyable debug report shown in Settings.
 *
 * Includes the engine mode, whether the WebView captured a PO Token / visitorData (presence only,
 * never values), the yt-dlp version, and the persisted resolution/download timeline of the most
 * recent tasks. Every line passes through [DownloadDiagnostics.redact] before leaving the app so
 * signatures, PO Tokens, cookies and similar secrets can never be pasted into a chat by mistake.
 */
object DebugReportBuilder {

    private const val RECENT_TASK_LIMIT = 15

    suspend fun build(context: Context): String = withContext(Dispatchers.IO) {
        val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val dao = AppDatabase.getInstance(context).downloadDao()
        val tasks = runCatching { dao.getRecentTasksForDiagnostics(RECENT_TASK_LIMIT) }
            .getOrElse { emptyList() }
        val ytDlpVersion = runCatching { YoutubeDL.getInstance().version(context) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "unknown"
        val engineMode = runCatching { DownloadEnginePreferences.getMode(context).name }
            .getOrElse { "unknown" }

        val report = buildString {
            appendLine("YouDrop debug diagnostics")
            appendLine("generatedAt=${timestampFormat.format(Date())}")
            appendLine("appVersion=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) debug=${BuildConfig.DEBUG}")
            appendLine(
                "android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT} " +
                    "device=${Build.MANUFACTURER} ${Build.MODEL} abis=${Build.SUPPORTED_ABIS.joinToString(",")}"
            )
            appendLine("engineMode=$engineMode")
            appendLine("ytDlpVersion=$ytDlpVersion")
            appendLine(
                "webViewSession: poTokenCaptured=${DownloadDiagnostics.booleanLabel(!WebViewSessionManager.currentPoToken.isNullOrBlank())} " +
                    "poTokenClient=${WebViewSessionManager.currentPoTokenClient ?: "-"} " +
                    "visitorDataCaptured=${DownloadDiagnostics.booleanLabel(!WebViewSessionManager.currentVisitorData.isNullOrBlank())}"
            )
            appendLine("recentTasks=${tasks.size}")
            if (tasks.isEmpty()) {
                appendLine("(no queued tasks recorded yet)")
            } else {
                tasks.forEach { task ->
                    appendLine()
                    appendLine(formatTask(task, timestampFormat))
                }
            }
        }
        DownloadDiagnostics.redact(report)
    }

    private fun formatTask(
        task: DownloadTaskEntity,
        timestampFormat: SimpleDateFormat
    ): String = buildString {
        appendLine("=== task ${task.id} ===")
        appendLine(
            "status=${task.status.name} progress=${task.progressPercent}% type=${if (task.isAudioOnly) "AUDIO" else "VIDEO"} " +
                "ext=${task.outputExt} targetHeight=${task.targetHeight ?: "-"} directMuxed=${DownloadDiagnostics.booleanLabel(task.isDirectMuxed)}"
        )
        appendLine("title=${task.title.take(120)}")
        appendLine("url=${DownloadDiagnostics.redactUrl(task.url)}")
        appendLine(
            "requested: videoCodec=${task.videoCodecPreference ?: "Auto"} " +
                "mergeAudioExt=${task.mergeAudioExtension ?: "Auto"} " +
                "mergeAudioTrack=${task.mergeAudioTrackId ?: task.mergeAudioTrackName ?: "-"} " +
                "mergeAudioLang=${task.mergeAudioLanguage ?: "-"} " +
                "mergeAudioBitrateKbps=${task.mergeAudioBitrateKbps ?: "-"} " +
                "formatSelector=${task.formatSelector}"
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
            "bytes: total=${task.totalBytes} downloaded=${task.downloadedBytes} " +
                "video=${task.videoBytes} audio=${task.audioBytes} activeConnections=${task.activeConnections}"
        )
        appendLine(
            "timestamps: created=${timestampFormat.format(Date(task.createdAt))} " +
                "updated=${timestampFormat.format(Date(task.updatedAt))}"
        )
        if (!task.errorMessage.isNullOrBlank()) {
            appendLine("error=${task.errorMessage.take(300)}")
        }
        appendLine("diagnostics:")
        val log = task.diagnosticsLog
        if (log.isBlank()) {
            appendLine("  (none recorded)")
        } else {
            log.lineSequence().forEach { line -> appendLine("  $line") }
        }
    }
}
