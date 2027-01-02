package com.youdrop.app.core.queue

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.youdrop.app.core.database.AppDatabase
import com.youdrop.app.core.database.DownloadTaskEntity
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.diagnostics.DebugEventLog
import com.youdrop.app.core.diagnostics.DownloadDiagnostics
import com.youdrop.app.core.engine.CachedStreamResumer
import com.youdrop.app.core.engine.DownloadEngineExecutor
import com.youdrop.app.core.extractor.DownloadRequestSpec
import com.youdrop.app.core.extractor.DualEngineMetadataResolver
import com.youdrop.app.core.extractor.FormatSelectorBuilder
import com.youdrop.app.core.storage.MediaStoreExporter
import com.youdrop.app.core.storage.ThumbnailStore
import com.youdrop.app.core.worker.DownloadNotificationManager
import com.youdrop.app.core.worker.DownloadQueueProcessor
import com.youdrop.app.core.worker.DownloadQueueService
import com.youdrop.app.core.worker.DownloadQueueWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import timber.log.Timber
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

data class RenameTaskResult(
    val success: Boolean,
    val errorMessage: String? = null
)

class QueueRepository(private val context: Context) {

    private val database = AppDatabase.getInstance(context)
    private val dao = database.downloadDao()
    private val workManager = WorkManager.getInstance(context)
    private val scope = CoroutineScope(Dispatchers.IO)

    // Every user control transition (pause/resume/retry/delete/pauseAll/resumeAll) runs in
    // submission order on one serialized lane. Previously each launched independently on IO and
    // a late PAUSED write could land after a resume's PENDING write, leaving the row stuck PAUSED
    // ("Download will start in a moment") or re-pausing a freshly resumed task.
    private val controlDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "youdrop-queue-control").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val controlScope = CoroutineScope(SupervisorJob() + controlDispatcher)
    private val controlMutex = Mutex()

    private fun runControl(action: suspend () -> Unit) {
        controlScope.launch {
            controlMutex.withLock { action() }
        }
    }

    private suspend fun logTaskDiag(taskId: String, tag: String, message: String) {
        runCatching {
            dao.appendDiagnostics(
                taskId,
                DownloadDiagnostics.format(
                    message = DownloadDiagnostics.redact(message),
                    tag = tag
                )
            )
        }
    }

    val allTasks: Flow<List<DownloadTaskEntity>> = dao.getAllTasksFlow()
    val activeTasks: Flow<List<DownloadTaskEntity>> = dao.getActiveTasksFlow()
    val completedTasks: Flow<List<DownloadTaskEntity>> = dao.getCompletedTasksFlow()

    init {
        // Older builds stored the picker's bitrate estimate as the completed size (and only ever
        // let it grow). Correct every completed row once the real file can be queried.
        scope.launch {
            runCatching { reconcileCompletedSizes() }
                .onFailure { Timber.w(it, "Could not reconcile completed download sizes") }
        }
    }

    /** True when a task for [url] is already pending or actively downloading. */
    suspend fun isAlreadyQueued(url: String): Boolean {
        return runCatching { dao.countActiveByUrl(url) > 0 }.getOrDefault(false)
    }

    /** Active, paused, and completed task markers for the channel/playlist duplicate filter & skipped picker. */
    suspend fun getQueuedMarkers(): List<com.youdrop.app.core.database.QueuedTaskMarker> {
        return runCatching { dao.getQueuedMarkers() }.getOrDefault(emptyList())
    }

    fun enqueue(spec: DownloadRequestSpec) {
        scope.launch {
            DebugEventLog.record(
                context,
                "queue",
                "enqueue requested type=${spec.mediaType} batch=${spec.isBatch} id=${spec.id.take(8)}"
            )
            val activeUrls = runCatching { dao.getActiveUrls().toSet() }.getOrDefault(emptySet())
            if (!spec.isBatch && !spec.allowDuplicates && activeUrls.contains(spec.url)) {
                DebugEventLog.record(context, "queue", "duplicate skipped url=${spec.url.take(64)}")
                Timber.i("QueueRepository: Skipped duplicate active single download: %s", spec.url)
                return@launch
            }
            val sponsorJson = spec.sponsorSegments.takeIf { it.isNotEmpty() }?.let { segs ->
                segs.joinToString(";") { "${it.first}-${it.second}" }
            }

            val queueGroupTimestamp = System.currentTimeMillis()

            if (spec.isBatch) {
                if (spec.batchItems.isNotEmpty()) {
                    // Bulk insert pre-selected playlist items with genuine titles and thumbnails
                    val batchItemsToQueue = if (spec.allowDuplicates) {
                        spec.batchItems
                    } else {
                        spec.batchItems.filterNot { activeUrls.contains(it.url) }
                    }
                    if (batchItemsToQueue.isEmpty()) {
                        DebugEventLog.record(context, "queue", "duplicate skipped all ${spec.batchItems.size} batch items")
                        Timber.i("QueueRepository: Skipped batch; all %d items already queued", spec.batchItems.size)
                        return@launch
                    }
                    val entities = batchItemsToQueue.mapIndexed { index, item ->
                        val itemBytes = estimateItemBytes(
                            isAudio = spec.mediaType == "AUDIO",
                            targetHeight = spec.targetHeight,
                            durationSeconds = item.durationSeconds,
                            videoCodec = spec.videoCodecPreference,
                            audioCodec = spec.mergeAudioExtension,
                            audioBitrateKbps = spec.mergeAudioBitrateKbps
                        )
                        val itemVid = DualEngineMetadataResolver.extractVideoId(item.url)
                        val itemThumb = item.thumbnailUrl?.takeIf { it.isNotBlank() } ?: itemVid?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                        DownloadTaskEntity(
                            id = UUID.randomUUID().toString(),
                            url = item.url,
                            videoId = itemVid,
                            title = item.title.ifBlank { "${spec.title} (#${index + 1})" },
                            author = item.author.ifBlank { spec.author },
                            thumbnailUrl = itemThumb,
                            isAudioOnly = spec.mediaType == "AUDIO",
                            durationSeconds = item.durationSeconds.coerceAtLeast(0L),
                            targetHeight = spec.targetHeight,
                            formatSelector = spec.formatSelector,
                            outputExt = spec.outputExtension,
                            useAria2c = spec.enableAria2c,
                            playlistId = spec.url,
                            playlistTitle = spec.title,
                            playlistIndex = index + 1,
                            queueGroup = queueGroupTimestamp,
                            queueIndex = index + 1,
                            status = TaskStatus.PENDING,
                            totalBytes = itemBytes,
                            cutSponsor = spec.cutSponsor,
                            sponsorSegmentsJson = sponsorJson,
                            embedSubtitles = spec.embedSubtitles,
                            embedChapters = spec.embedChapters,
                            subtitleLanguages = spec.subtitleLanguages,
                            writeAutoSubtitles = spec.writeAutoSubtitles,
                            saveSubtitleFile = spec.saveSubtitleFile,
                            subtitleUrl = null,
                            subtitleLanguage = spec.subtitleLanguage,
                            subtitleIsAuto = spec.subtitleIsAuto,
                            downloadFolder = spec.downloadFolder,
                            videoCodecPreference = spec.videoCodecPreference,
                            mergeAudioTrackId = spec.mergeAudioTrackId,
                            mergeAudioTrackName = spec.mergeAudioTrackName,
                            mergeAudioLanguage = spec.mergeAudioLanguage,
                            mergeAudioExtension = spec.mergeAudioExtension,
                            mergeAudioBitrateKbps = spec.mergeAudioBitrateKbps,
                            diagnosticsLog = DownloadDiagnostics.trimLog(
                                spec.resolutionDiagnostics.map { DownloadDiagnostics.redact(it) }
                            ).joinToString("\n")
                        )
                    }
                    dao.insertTasks(entities)
                    prefetchThumbnails(entities)
                    Timber.i("QueueRepository: Enqueued %d batch items for playlist: %s", entities.size, spec.title)
                } else if (spec.batchUrls.isNotEmpty()) {
                    val batchUrlsToQueue = if (spec.allowDuplicates) {
                        spec.batchUrls
                    } else {
                        spec.batchUrls.filterNot { activeUrls.contains(it) }
                    }
                    if (batchUrlsToQueue.isEmpty()) {
                        DebugEventLog.record(context, "queue", "duplicate skipped all ${spec.batchUrls.size} batch urls")
                        Timber.i("QueueRepository: Skipped batch; all %d URLs already queued", spec.batchUrls.size)
                        return@launch
                    }
                    val defaultItemBytes = estimateItemBytes(
                        isAudio = spec.mediaType == "AUDIO",
                        targetHeight = spec.targetHeight,
                        durationSeconds = 180L,
                        videoCodec = spec.videoCodecPreference,
                        audioCodec = spec.mergeAudioExtension,
                        audioBitrateKbps = spec.mergeAudioBitrateKbps
                    )
                    val entities = batchUrlsToQueue.mapIndexed { index, url ->
                        val itemVid = DualEngineMetadataResolver.extractVideoId(url)
                        val itemThumb = itemVid?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                        DownloadTaskEntity(
                            id = UUID.randomUUID().toString(),
                            url = url,
                            videoId = itemVid,
                            title = "${spec.title} (#${index + 1})",
                            author = spec.author,
                            thumbnailUrl = itemThumb,
                            isAudioOnly = spec.mediaType == "AUDIO",
                            targetHeight = spec.targetHeight,
                            formatSelector = spec.formatSelector,
                            outputExt = spec.outputExtension,
                            useAria2c = spec.enableAria2c,
                            playlistId = spec.url,
                            playlistTitle = spec.title,
                            playlistIndex = index + 1,
                            queueGroup = queueGroupTimestamp,
                            queueIndex = index + 1,
                            status = TaskStatus.PENDING,
                            totalBytes = defaultItemBytes,
                            cutSponsor = spec.cutSponsor,
                            sponsorSegmentsJson = sponsorJson,
                            embedSubtitles = spec.embedSubtitles,
                            embedChapters = spec.embedChapters,
                            subtitleLanguages = spec.subtitleLanguages,
                            writeAutoSubtitles = spec.writeAutoSubtitles,
                            saveSubtitleFile = spec.saveSubtitleFile,
                            subtitleUrl = null,
                            subtitleLanguage = spec.subtitleLanguage,
                            subtitleIsAuto = spec.subtitleIsAuto,
                            downloadFolder = spec.downloadFolder,
                            videoCodecPreference = spec.videoCodecPreference,
                            mergeAudioTrackId = spec.mergeAudioTrackId,
                            mergeAudioTrackName = spec.mergeAudioTrackName,
                            mergeAudioLanguage = spec.mergeAudioLanguage,
                            mergeAudioExtension = spec.mergeAudioExtension,
                            mergeAudioBitrateKbps = spec.mergeAudioBitrateKbps,
                            diagnosticsLog = DownloadDiagnostics.trimLog(
                                spec.resolutionDiagnostics.map { DownloadDiagnostics.redact(it) }
                            ).joinToString("\n")
                        )
                    }
                    dao.insertTasks(entities)
                    prefetchThumbnails(entities)
                    Timber.i("QueueRepository: Enqueued %d batch items for playlist: %s", entities.size, spec.title)
                } else {
                    // Lazy Expansion: Expand playlist on the fly via NewPipeExtractor
                    expandAndEnqueuePlaylist(spec)
                }
            } else {
                // Single Video / Audio
                val targetVid = DualEngineMetadataResolver.extractVideoId(spec.url)
                val fallbackThumb = targetVid?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                val effectiveThumb = spec.thumbnailUrl?.takeIf { it.isNotBlank() } ?: fallbackThumb

                val entity = DownloadTaskEntity(
                    id = spec.id,
                    url = spec.url,
                    videoId = targetVid,
                    title = spec.title,
                    author = spec.author,
                    thumbnailUrl = effectiveThumb,
                    isAudioOnly = spec.mediaType == "AUDIO",
                    durationSeconds = spec.durationSeconds.coerceAtLeast(0L),
                    targetHeight = spec.targetHeight,
                    formatSelector = spec.formatSelector,
                    outputExt = spec.outputExtension,
                    useAria2c = spec.enableAria2c,
                    queueGroup = queueGroupTimestamp,
                    queueIndex = 0,
                    status = TaskStatus.PENDING,
                    totalBytes = spec.expectedSizeBytes,
                    cutSponsor = spec.cutSponsor,
                    sponsorSegmentsJson = sponsorJson,
                    embedSubtitles = spec.embedSubtitles,
                    embedChapters = spec.embedChapters,
                    subtitleLanguages = spec.subtitleLanguages,
                    writeAutoSubtitles = spec.writeAutoSubtitles,
                    saveSubtitleFile = spec.saveSubtitleFile,
                    subtitleUrl = spec.subtitleUrl,
                    subtitleLanguage = spec.subtitleLanguage,
                    subtitleIsAuto = spec.subtitleIsAuto,
                    downloadFolder = spec.downloadFolder,
                    resolvedVideoStreamUrl = spec.resolvedVideoStreamUrl,
                    resolvedAudioStreamUrl = spec.resolvedAudioStreamUrl,
                    directVideoUrl = spec.directVideoUrl ?: spec.resolvedVideoStreamUrl,
                    directAudioUrl = spec.directAudioUrl ?: spec.resolvedAudioStreamUrl,
                    directVideoClientKey = spec.directVideoClientKey,
                    directVideoFormatId = spec.directVideoFormatId,
                    directVideoContainer = spec.directVideoContainer,
                    directVideoCodec = spec.directVideoCodec,
                    directAudioClientKey = spec.directAudioClientKey,
                    directAudioFormatId = spec.directAudioFormatId,
                    directAudioContainer = spec.directAudioContainer,
                    directAudioCodec = spec.directAudioCodec,
                    diagnosticsLog = DownloadDiagnostics.trimLog(
                        spec.resolutionDiagnostics.map { DownloadDiagnostics.redact(it) }
                    ).joinToString("\n"),
                    isDirectMuxed = spec.isDirectMuxed,
                    videoCodecPreference = spec.videoCodecPreference,
                    mergeAudioTrackId = spec.mergeAudioTrackId,
                    mergeAudioTrackName = spec.mergeAudioTrackName,
                    mergeAudioLanguage = spec.mergeAudioLanguage,
                    mergeAudioExtension = spec.mergeAudioExtension,
                    mergeAudioBitrateKbps = spec.mergeAudioBitrateKbps
                )
                dao.insertTask(entity)
                ThumbnailStore.prefetch(effectiveThumb, targetVid)
                Timber.i("QueueRepository: Enqueued single download: %s [%s] with thumb: %s", spec.title, spec.formatSelector, effectiveThumb)
            }

            // Start immediately via the dataSync foreground service; WorkManager remains the
            // durable fallback for process death / blocked background starts.
            DebugEventLog.record(context, "queue", "enqueue committed id=${spec.id.take(8)}")
            startQueueWorker()
        }
    }

    private fun prefetchThumbnails(tasks: List<DownloadTaskEntity>) {
        // Warm the local image cache in the background; playback and the worker are never blocked.
        tasks.forEach { task ->
            scope.launch { ThumbnailStore.prefetch(task.thumbnailUrl, task.videoId) }
        }
    }

    private suspend fun reconcileCompletedSizes() {
        val completed = dao.getCompletedTasks()
        if (completed.isEmpty()) return

        var corrected = 0
        var backfilledDurations = 0
        for (task in completed) {
            val fromUri = MediaStoreExporter.sizeBytesOf(context, task.outputFileUri)
            val fromPath = task.outputFilePath
                ?.let { path -> File(path).length().takeIf { it > 0L } }
                ?: 0L
            val realSize = fromUri.takeIf { it > 0L } ?: fromPath
            if (realSize > 0L && (task.totalBytes != realSize || task.downloadedBytes != realSize)) {
                dao.correctCompletedSize(task.id, realSize)
                corrected++
            }
            if (task.durationSeconds <= 0L) {
                val durationSeconds = MediaStoreExporter.readDurationSeconds(
                    context = context,
                    uriString = task.outputFileUri,
                    fallbackPath = task.outputFilePath
                )
                if (durationSeconds > 0L) {
                    dao.updateDurationSeconds(task.id, durationSeconds)
                    backfilledDurations++
                }
            }
        }
        if (corrected > 0) {
            Timber.i("QueueRepository: Corrected file sizes for %d completed task(s)", corrected)
        }
        if (backfilledDurations > 0) {
            Timber.i("QueueRepository: Backfilled durations for %d completed task(s)", backfilledDurations)
        }
    }

    private fun estimateItemBytes(
        isAudio: Boolean,
        targetHeight: Int?,
        durationSeconds: Long,
        videoCodec: String? = null,
        audioCodec: String? = null,
        audioBitrateKbps: Int? = null
    ): Long {
        val dur = if (durationSeconds > 0) durationSeconds else 180L
        val audioNorm = audioCodec.orEmpty().trim().uppercase()
        val videoNorm = videoCodec.orEmpty().trim().uppercase()
        val preferredOpus = audioNorm == "OPUS" || audioNorm == "WEBM" ||
            (audioNorm != "AAC" && audioNorm != "M4A" &&
                (videoNorm.contains("VP9") || videoNorm.contains("AV1")))
        val audioKbps = when {
            audioBitrateKbps != null && audioBitrateKbps > 0 ->
                if (audioBitrateKbps == 100 && preferredOpus) 70 else audioBitrateKbps
            preferredOpus -> 130
            else -> 128
        }
        val audioBytes = (audioKbps * 1000L * dur) / 8L
        if (isAudio) {
            return audioBytes
        }
        val h = targetHeight ?: 720
        val vBitrate = FormatSelectorBuilder.estimateVideoBitrateBps(h, videoCodec)
        return ((vBitrate * dur) / 8L) + audioBytes
    }

    private suspend fun expandAndEnqueuePlaylist(spec: DownloadRequestSpec) {
        try {
            val playlistInfo = PlaylistInfo.getInfo(ServiceList.YouTube, spec.url)
            val items = playlistInfo.relatedItems
            val activeUrls = runCatching { dao.getActiveUrls().toSet() }.getOrDefault(emptySet())
            val queueGroupTimestamp = System.currentTimeMillis()
            val entities = items.mapIndexedNotNull { index, item ->
                val cleanUrl = when {
                    item.url.isNullOrBlank() -> null
                    item.url.startsWith("http://") || item.url.startsWith("https://") -> item.url
                    item.url.startsWith("/") -> "https://www.youtube.com${item.url}"
                    else -> "https://www.youtube.com/watch?v=${item.url}"
                } ?: return@mapIndexedNotNull null
                if (activeUrls.contains(cleanUrl)) return@mapIndexedNotNull null

                val itemBytes = estimateItemBytes(
                    isAudio = spec.mediaType == "AUDIO",
                    targetHeight = spec.targetHeight,
                    durationSeconds = item.duration,
                    videoCodec = spec.videoCodecPreference,
                    audioCodec = spec.mergeAudioExtension,
                    audioBitrateKbps = spec.mergeAudioBitrateKbps
                )

                DownloadTaskEntity(
                    id = UUID.randomUUID().toString(),
                    url = cleanUrl,
                    title = item.name.orEmpty().ifBlank { "${spec.title} (#${index + 1})" },
                    author = item.uploaderName.orEmpty(),
                    thumbnailUrl = item.thumbnails.firstOrNull()?.url,
                    isAudioOnly = spec.mediaType == "AUDIO",
                    durationSeconds = item.duration.coerceAtLeast(0L),
                    targetHeight = spec.targetHeight,
                    formatSelector = spec.formatSelector,
                    outputExt = spec.outputExtension,
                    useAria2c = spec.enableAria2c,
                    playlistId = spec.url,
                    playlistTitle = spec.title,
                    playlistIndex = index + 1,
                    queueGroup = queueGroupTimestamp,
                    queueIndex = index + 1,
                    status = TaskStatus.PENDING,
                    totalBytes = itemBytes,
                    cutSponsor = spec.cutSponsor,
                    embedSubtitles = spec.embedSubtitles,
                    embedChapters = spec.embedChapters,
                    subtitleLanguages = spec.subtitleLanguages,
                    writeAutoSubtitles = spec.writeAutoSubtitles,
                    saveSubtitleFile = spec.saveSubtitleFile,
                    subtitleUrl = null,
                    subtitleLanguage = spec.subtitleLanguage,
                    subtitleIsAuto = spec.subtitleIsAuto,
                    videoCodecPreference = spec.videoCodecPreference,
                    mergeAudioTrackId = spec.mergeAudioTrackId,
                    mergeAudioTrackName = spec.mergeAudioTrackName,
                    mergeAudioLanguage = spec.mergeAudioLanguage,
                    mergeAudioExtension = spec.mergeAudioExtension,
                    mergeAudioBitrateKbps = spec.mergeAudioBitrateKbps,
                    diagnosticsLog = DownloadDiagnostics.trimLog(
                        spec.resolutionDiagnostics.map { DownloadDiagnostics.redact(it) }
                    ).joinToString("\n")
                )
            }
            dao.insertTasks(entities)
            prefetchThumbnails(entities)
            Timber.i("QueueRepository: Lazily expanded and enqueued %d playlist items", entities.size)
        } catch (e: Exception) {
            Timber.e(e, "Failed to lazily expand playlist: %s", spec.url)
            // Never enqueue a playlist URL as a single PENDING task (which would only download video 1). Mark as FAILED.
            val fallback = DownloadTaskEntity(
                id = spec.id,
                url = spec.url,
                title = spec.title,
                author = spec.author,
                isAudioOnly = spec.mediaType == "AUDIO",
                durationSeconds = spec.durationSeconds.coerceAtLeast(0L),
                targetHeight = spec.targetHeight,
                formatSelector = spec.formatSelector,
                outputExt = spec.outputExtension,
                useAria2c = spec.enableAria2c,
                queueGroup = System.currentTimeMillis(),
                queueIndex = 0,
                status = TaskStatus.FAILED,
                errorMessage = "Failed to load playlist: ${e.localizedMessage ?: "Unknown error"}",
                diagnosticsLog = DownloadDiagnostics.trimLog(
                    spec.resolutionDiagnostics.map { DownloadDiagnostics.redact(it) }
                ).joinToString("\n"),
                totalBytes = spec.expectedSizeBytes,
                cutSponsor = spec.cutSponsor,
                embedSubtitles = spec.embedSubtitles,
                embedChapters = spec.embedChapters,
                subtitleLanguages = spec.subtitleLanguages,
                writeAutoSubtitles = spec.writeAutoSubtitles,
                saveSubtitleFile = spec.saveSubtitleFile,
                subtitleUrl = null,
                subtitleLanguage = spec.subtitleLanguage,
                subtitleIsAuto = spec.subtitleIsAuto,
                videoCodecPreference = spec.videoCodecPreference,
                mergeAudioExtension = spec.mergeAudioExtension
            )
            dao.insertTask(fallback)
        }
    }

    fun startQueueWorker() {
        // Bypass JobScheduler's 2-4 minute expedited-job quota delays with an immediate
        // user-initiated dataSync foreground service. WorkManager is still enqueued as the
        // durable fallback (process death, reboot, background-restricted start).
        val immediate = DownloadQueueService.requestStart(context)
        DebugEventLog.record(context, "queue", "start requested immediate=$immediate")
        scope.launch {
            val activeCount = runCatching { dao.getActiveDownloadingCount() }.getOrDefault(0)
            DebugEventLog.record(
                context,
                "queue",
                "workmanager fallback enqueue active=$activeCount immediate=$immediate"
            )
            // Always KEEP so an existing live worker and active downloads are never cancelled.
            enqueueWorkManagerFallback(context)
            Timber.d(
                "QueueRepository: Queue start requested (immediate=%b, activeCount=%d)",
                immediate,
                activeCount
            )
        }
    }

    fun pauseTask(taskId: String) {
        runControl {
            val before = runCatching { dao.getTaskById(taskId) }.getOrNull()
            val artifacts = runCatching {
                DownloadEngineExecutor.inspectResumeArtifacts(context, taskId).summary
            }.getOrNull()
            DebugEventLog.record(
                context,
                "control",
                "pause requested task=${taskId.take(8)} status=${before?.status}"
            )
            logTaskDiag(
                taskId,
                "pause",
                "requested previous=${before?.status} progress=${before?.progressPercent?.toInt()}% " +
                    "downloaded=${before?.downloadedBytes} ${artifacts.orEmpty()}"
            )
            val killed = DownloadEngineExecutor.pauseTask(taskId)
            DownloadQueueWorker.cancelJob(taskId)
            val updatedRows = runCatching { dao.pauseTask(taskId) }.getOrDefault(0)
            val after = runCatching { dao.getTaskById(taskId) }.getOrNull()
            logTaskDiag(
                taskId,
                "pause",
                "applied rows=$updatedRows status=${after?.status} progress=${after?.progressPercent?.toInt()}% " +
                    "downloaded=${after?.downloadedBytes} processKilled=$killed ${artifacts.orEmpty()}"
            )
            DebugEventLog.record(
                context,
                "control",
                "pause applied task=${taskId.take(8)} rows=$updatedRows status=${after?.status}"
            )
            if (updatedRows > 0) {
                after?.let { task ->
                    DownloadNotificationManager.postStatusNotification(context, task)
                }
                Timber.i("QueueRepository: Paused task %s", taskId)
            } else {
                Timber.i("QueueRepository: Pause had no effect for %s (status=%s)", taskId, after?.status)
            }
        }
    }

    fun pauseAll() {
        runControl {
            val inFlight = runCatching { dao.getInFlightTasks() }.getOrDefault(emptyList())
            val active = inFlight.filter {
                it.status == TaskStatus.PENDING || it.status == TaskStatus.DOWNLOADING ||
                    it.status == TaskStatus.MERGING || it.status == TaskStatus.EXPANDING
            }
            DebugEventLog.record(context, "control", "pauseAll requested active=${active.size}")
            active.forEach { task ->
                val artifacts = runCatching {
                    DownloadEngineExecutor.inspectResumeArtifacts(context, task.id).summary
                }.getOrNull()
                logTaskDiag(
                    task.id,
                    "pause",
                    "requested (pauseAll) previous=${task.status} progress=${task.progressPercent.toInt()}% " +
                        "downloaded=${task.downloadedBytes} ${artifacts.orEmpty()}"
                )
            }
            DownloadEngineExecutor.pauseAllTasks()
            DownloadQueueWorker.cancelAllJobs()
            val rows = runCatching { dao.pauseAllTasks() }.getOrDefault(0)
            active.forEach { task ->
                logTaskDiag(
                    task.id,
                    "pause",
                    "applied (pauseAll) rows=$rows progress=${task.progressPercent.toInt()}% downloaded=${task.downloadedBytes}"
                )
            }
            DebugEventLog.record(context, "control", "pauseAll applied rows=$rows")
            Timber.i("QueueRepository: Paused all active tasks (rows=%d)", rows)
        }
    }

    fun resumeTask(taskId: String) {
        runControl {
            val before = runCatching { dao.getTaskById(taskId) }.getOrNull()
            val artifacts = runCatching {
                DownloadEngineExecutor.inspectResumeArtifacts(context, taskId)
            }.getOrNull()
            DebugEventLog.record(
                context,
                "control",
                "resume requested task=${taskId.take(8)} status=${before?.status}"
            )
            logTaskDiag(
                taskId,
                "resume",
                "requested previous=${before?.status} progress=${before?.progressPercent?.toInt()}% " +
                    "downloaded=${before?.downloadedBytes} ${artifacts?.summary ?: "artifacts=unavailable"}"
            )
            DownloadEngineExecutor.resumeTask(taskId)
            if (before?.status == TaskStatus.FAILED) {
                // A FAILED task shown with the retry/resume control must actually restart; the
                // scoped resume query only touches PAUSED rows, so route FAILED through a full
                // retry reset (progress cleared, error cleared, back to PENDING + queue wake).
                val rows = runCatching { dao.resetForRetry(taskId) }.getOrDefault(0)
                val afterReset = runCatching { dao.getTaskById(taskId) }.getOrNull()
                logTaskDiag(
                    taskId,
                    "resume",
                    "routed FAILED task to retry reset rows=$rows newStatus=${afterReset?.status} " +
                        "progress=${afterReset?.progressPercent?.toInt()}% ${artifacts?.summary.orEmpty()}"
                )
                DebugEventLog.record(
                    context,
                    "control",
                    "resume(FAILED->retry) task=${taskId.take(8)} rows=$rows status=${afterReset?.status}"
                )
                if (rows > 0) startQueueWorker()
                Timber.i("QueueRepository: Resume routed FAILED task %s to retry (rows=%d)", taskId, rows)
                return@runControl
            }
            val updatedRows = runCatching { dao.resumeTask(taskId) }.getOrDefault(0)
            val after = runCatching { dao.getTaskById(taskId) }.getOrNull()
            logTaskDiag(
                taskId,
                "resume",
                "applied rows=$updatedRows previous=${before?.status} newStatus=${after?.status} " +
                    "progress=${after?.progressPercent?.toInt()}% resumable=${artifacts?.hasPartial == true} " +
                    "${artifacts?.summary.orEmpty()}"
            )
            DebugEventLog.record(
                context,
                "control",
                "resume applied task=${taskId.take(8)} rows=$updatedRows status=${after?.status}"
            )
            if (updatedRows > 0) {
                startQueueWorker()
                Timber.i("QueueRepository: Resumed task %s", taskId)
            } else if (after?.status == TaskStatus.PENDING) {
                // Already resumed (or reset) by an earlier action; make sure the runner is awake.
                startQueueWorker()
                Timber.i("QueueRepository: Resume re-awoke queue for already-PENDING task %s", taskId)
            } else {
                Timber.i("QueueRepository: Resume had no effect for %s (status=%s)", taskId, after?.status)
            }
        }
    }

    fun resumeAll() {
        runControl {
            val paused = runCatching {
                dao.getInFlightTasks().filter { it.status == TaskStatus.PAUSED }
            }.getOrDefault(emptyList())
            paused.forEach { task ->
                val artifacts = runCatching {
                    DownloadEngineExecutor.inspectResumeArtifacts(context, task.id).summary
                }.getOrNull()
                logTaskDiag(
                    task.id,
                    "resume",
                    "requested (resumeAll) previous=PAUSED progress=${task.progressPercent.toInt()}% " +
                        "downloaded=${task.downloadedBytes} ${artifacts.orEmpty()}"
                )
            }
            DownloadEngineExecutor.resumeAllTasks()
            val rows = runCatching { dao.resumeAllTasks() }.getOrDefault(0)
            DebugEventLog.record(context, "control", "resumeAll applied rows=$rows")
            if (rows > 0) {
                startQueueWorker()
            }
            Timber.i("QueueRepository: Resumed all paused tasks (rows=%d)", rows)
        }
    }

    fun retryTask(taskId: String) {
        runControl {
            val before = runCatching { dao.getTaskById(taskId) }.getOrNull()
            logTaskDiag(
                taskId,
                "retry",
                "requested previous=${before?.status} progress=${before?.progressPercent?.toInt()}% " +
                    "downloaded=${before?.downloadedBytes}"
            )
            DownloadEngineExecutor.resumeTask(taskId)
            val rows = runCatching { dao.resetForRetry(taskId) }.getOrDefault(0)
            val after = runCatching { dao.getTaskById(taskId) }.getOrNull()
            logTaskDiag(
                taskId,
                "retry",
                "applied rows=$rows newStatus=${after?.status} progress=${after?.progressPercent?.toInt()}%"
            )
            DebugEventLog.record(
                context,
                "control",
                "retry started task=${taskId.take(8)} rows=$rows status=${after?.status}"
            )
            if (rows > 0) startQueueWorker()
            Timber.i("QueueRepository: Retried task %s (rows=%d)", taskId, rows)
        }
    }

    /**
     * Creates a fresh pending copy of [task] with the same download options (resolution,
     * codecs, subtitle flags, folder, etc.). The original task and any completed file are left
     * untouched so a redownload saves alongside the existing copy. Signed media URLs are cleared
     * so the new task resolves fresh streams using the preserved options.
     */
    fun redownloadTask(task: DownloadTaskEntity) {
        scope.launch {
            val now = System.currentTimeMillis()
            val copy = task.copy(
                id = UUID.randomUUID().toString(),
                status = TaskStatus.PENDING,
                progressPercent = 0f,
                downloadedBytes = 0L,
                totalBytes = if (task.totalBytes > 0L) task.totalBytes else task.videoBytes + task.audioBytes,
                speedText = "",
                etaSeconds = -1L,
                outputFileUri = null,
                outputFilePath = null,
                errorMessage = null,
                subtitlesAttached = false,
                subtitleUrl = null,
                diagnosticsLog = "",
                resolvedVideoStreamUrl = null,
                resolvedAudioStreamUrl = null,
                directVideoUrl = null,
                directAudioUrl = null,
                directVideoClientKey = null,
                directVideoFormatId = null,
                directVideoContainer = null,
                directVideoCodec = null,
                directAudioClientKey = null,
                directAudioFormatId = null,
                directAudioContainer = null,
                directAudioCodec = null,
                isDirectMuxed = false,
                queueGroup = now,
                queueIndex = 0,
                activeConnections = 8,
                segmentProgressCsv = "",
                createdAt = now,
                updatedAt = now
            )
            runCatching { dao.insertTask(copy) }
                .onSuccess {
                    ThumbnailStore.prefetch(copy.thumbnailUrl, copy.videoId)
                    DebugEventLog.record(
                        context,
                        "queue",
                        "redownload queued task=${copy.id.take(8)} from=${task.id.take(8)}"
                    )
                    startQueueWorker()
                    Timber.i("QueueRepository: Queued redownload of task %s", task.id)
                }
                .onFailure { error ->
                    Timber.w(error, "QueueRepository: Could not queue redownload of task %s", task.id)
                }
        }
    }

    /**
     * Refreshes the signed media links for an existing unfinished task and resumes it from its
     * saved progress/partial files instead of creating a copy or clearing progress.
     *
     * Stored direct URLs and the cached yt-dlp stream session are discarded so the normal
     * native-then-yt-dlp engine flow re-extracts fresh links; resume markers, `.part`/`.vgstate`
     * files and the task's format/options are preserved so the transfer continues in place.
     */
    fun refreshTaskLink(taskId: String) {
        runControl {
            val before = runCatching { dao.getTaskById(taskId) }.getOrNull()
            if (before == null) {
                DebugEventLog.record(context, "control", "refresh link ignored missing task=${taskId.take(8)}")
                return@runControl
            }
            if (before.status == TaskStatus.COMPLETED || before.status == TaskStatus.CANCELLED) {
                DebugEventLog.record(
                    context,
                    "control",
                    "refresh link ignored task=${taskId.take(8)} terminal=${before.status}"
                )
                return@runControl
            }
            val artifacts = runCatching {
                DownloadEngineExecutor.inspectResumeArtifacts(context, taskId)
            }.getOrNull()
            logTaskDiag(
                taskId,
                "refresh",
                "requested previous=${before.status} progress=${before.progressPercent.toInt()}% " +
                    "downloaded=${before.downloadedBytes} ${artifacts?.summary ?: "artifacts=unavailable"}"
            )
            DebugEventLog.record(
                context,
                "control",
                "refresh link requested task=${taskId.take(8)} status=${before.status}"
            )

            // Stop any runner currently attached without deleting its sandbox or progress.
            DownloadEngineExecutor.pauseTask(taskId)
            val runnerStopped = runCatching {
                DownloadQueueProcessor.cancelJobAndWait(taskId)
            }.getOrDefault(true)
            if (!runnerStopped) {
                runCatching { dao.pauseTask(taskId) }
                logTaskDiag(taskId, "refresh", "aborted: active runner did not stop")
                DebugEventLog.record(
                    context,
                    "control",
                    "refresh link aborted task=${taskId.take(8)} runner=still-running"
                )
                return@runControl
            }

            val cacheCleared = runCatching {
                val workDir = MediaStoreExporter.getTaskWorkDir(context, taskId)
                CachedStreamResumer.clearCache(workDir)
            }.isSuccess
            val rows = runCatching { dao.requeueForLinkRefresh(taskId) }.getOrDefault(0)
            DownloadEngineExecutor.resumeTask(taskId)
            val after = runCatching { dao.getTaskById(taskId) }.getOrNull()
            logTaskDiag(
                taskId,
                "refresh",
                "applied rows=$rows status=${after?.status} progress=${after?.progressPercent?.toInt()}% " +
                    "downloaded=${after?.downloadedBytes} cacheCleared=$cacheCleared ${artifacts?.summary.orEmpty()}"
            )
            DebugEventLog.record(
                context,
                "control",
                "refresh link applied task=${taskId.take(8)} rows=$rows status=${after?.status} cacheCleared=$cacheCleared"
            )
            if (rows > 0) {
                startQueueWorker()
                Timber.i(
                    "QueueRepository: Refreshed links and resumed task %s from %d%%",
                    taskId,
                    (after?.progressPercent ?: 0f).toInt()
                )
            } else {
                Timber.i(
                    "QueueRepository: Refresh link had no effect for %s (status=%s)",
                    taskId,
                    after?.status
                )
            }
        }
    }

    fun cancelTask(taskId: String) {
        runControl {
            DownloadEngineExecutor.cancelTask(context, taskId)
            DownloadQueueWorker.cancelJob(taskId)
            DownloadNotificationManager.cancelProgressNotification(context, taskId)
            dao.deleteTask(taskId)
            Timber.i("QueueRepository: Cancelled and deleted task %s", taskId)
        }
    }

    /**
     * Renames a task title on the serialized control lane. Completed tasks also rename their
     * exported file (preserving the extension) so the title and saved file stay in sync.
     */
    suspend fun renameTask(taskId: String, rawTitle: String): RenameTaskResult {
        val trimmedTitle = rawTitle.trim()
        if (trimmedTitle.isEmpty()) {
            return RenameTaskResult(success = false, errorMessage = "Title cannot be empty")
        }
        return withContext(controlDispatcher) {
            controlMutex.withLock {
                val task = runCatching { dao.getTaskById(taskId) }.getOrNull()
                    ?: return@withLock RenameTaskResult(
                        success = false,
                        errorMessage = "Download no longer exists"
                    )

                if (task.status == TaskStatus.COMPLETED) {
                    val renamedFile = MediaStoreExporter.renameCompletedFile(
                        context = context,
                        contentUri = task.outputFileUri,
                        displayPath = task.outputFilePath,
                        newTitle = trimmedTitle,
                        fallbackExt = task.outputExt
                    )
                    if (!renamedFile.success) {
                        return@withLock RenameTaskResult(
                            success = false,
                            errorMessage = renamedFile.errorMessage ?: "Could not rename the saved file"
                        )
                    }
                    val rows = try {
                        dao.renameCompletedTask(
                            id = taskId,
                            title = trimmedTitle,
                            outputFileUri = renamedFile.contentUri ?: task.outputFileUri,
                            outputFilePath = renamedFile.displayPath ?: task.outputFilePath
                        )
                    } catch (e: Exception) {
                        Timber.w(e, "QueueRepository: Could not persist renamed completed task %s", taskId)
                        return@withLock RenameTaskResult(
                            success = false,
                            errorMessage = "Could not update the task title"
                        )
                    }
                    if (rows <= 0) {
                        return@withLock RenameTaskResult(
                            success = false,
                            errorMessage = "Could not update the task title"
                        )
                    }
                } else {
                    val rows = try {
                        dao.renameTask(taskId, trimmedTitle)
                    } catch (e: Exception) {
                        Timber.w(e, "QueueRepository: Could not persist renamed task %s", taskId)
                        return@withLock RenameTaskResult(
                            success = false,
                            errorMessage = "Could not update the task title"
                        )
                    }
                    if (rows <= 0) {
                        return@withLock RenameTaskResult(
                            success = false,
                            errorMessage = "Could not update the task title"
                        )
                    }
                }

                logTaskDiag(taskId, "rename", "renamed status=${task.status} titleChars=${trimmedTitle.length}")
                DebugEventLog.record(
                    context,
                    "control",
                    "renamed task=${taskId.take(8)} status=${task.status}"
                )
                Timber.i("QueueRepository: Renamed task %s", taskId)
                RenameTaskResult(success = true)
            }
        }
    }

    fun resetInterruptedTasks() {
        runControl {
            val interruptedCount = runCatching { dao.countInterruptedTasks() }.getOrDefault(0)
            if (interruptedCount > 0) {
                dao.resetInterruptedTasks()
                DebugEventLog.record(context, "control", "reset interrupted rows=$interruptedCount")
                startQueueWorker()
                Timber.i("QueueRepository: Reset and re-queued %d interrupted task(s)", interruptedCount)
            }
        }
    }

    fun deleteTask(taskId: String) {
        runControl {
            deleteTaskOnControl(taskId)
        }
    }

    /** Batch variant of [deleteTask] used by the Downloads multi-select toolbar. */
    fun deleteTasks(taskIds: Collection<String>) {
        val ids = taskIds.distinct()
        if (ids.isEmpty()) return
        runControl {
            ids.forEach { taskId -> deleteTaskOnControl(taskId) }
            DebugEventLog.record(context, "control", "batch delete applied count=${ids.size}")
            Timber.i("QueueRepository: Deleted %d tasks from database and storage", ids.size)
        }
    }

    private suspend fun deleteTaskOnControl(taskId: String) {
        val task = runCatching { dao.getTaskById(taskId) }.getOrNull()
        DownloadEngineExecutor.cancelTask(context, taskId)
        DownloadQueueWorker.cancelJob(taskId)
        runCatching { dao.deleteTask(taskId) }
        DownloadNotificationManager.cancelProgressNotification(context, taskId)

        task?.let { t ->
            val uriStr = t.outputFileUri
            if (!uriStr.isNullOrBlank()) {
                try {
                    val uri = android.net.Uri.parse(uriStr)
                    if (uri.scheme == "content") {
                        context.contentResolver.delete(uri, null as String?, null as Array<String>?)
                    } else if (uri.scheme == "file") {
                        val filePath = uri.path
                        if (!filePath.isNullOrBlank()) {
                            File(filePath).delete()
                        }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Could not delete media file for %s", taskId)
                }
            }
            val displayPath = t.outputFilePath
            if (!displayPath.isNullOrBlank()) {
                try {
                    val f = File(displayPath)
                    if (f.exists()) f.delete()
                } catch (_: Exception) {}
            }
        }
        Timber.i("QueueRepository: Deleted task %s from database and storage", taskId)
    }

    companion object {
        const val WORK_NAME = "youdrop_download_queue"

        /** Schedules the WorkManager fallback runner without requiring a QueueRepository instance. */
        fun enqueueWorkManagerFallback(context: Context) {
            val appContext = context.applicationContext
            runCatching {
                val request = OneTimeWorkRequestBuilder<DownloadQueueWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()
                WorkManager.getInstance(appContext).enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    request
                )
            }.onFailure { error ->
                DebugEventLog.record(
                    appContext,
                    "queue",
                    "workmanager enqueue failed: ${error.javaClass.simpleName}: ${error.message}"
                )
                Timber.w(error, "QueueRepository: Could not enqueue WorkManager fallback")
            }
        }

        @Volatile
        private var INSTANCE: QueueRepository? = null

        fun getInstance(context: Context): QueueRepository {
            return INSTANCE ?: synchronized(this) {
                val instance = QueueRepository(context.applicationContext)
                INSTANCE = instance
                instance
            }
        }
    }
}
