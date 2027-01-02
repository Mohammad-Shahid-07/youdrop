package com.youdrop.app.core.worker

import android.content.Context
import com.youdrop.app.core.database.AppDatabase
import com.youdrop.app.core.database.DownloadTaskEntity
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.diagnostics.DebugEventLog
import com.youdrop.app.core.diagnostics.DownloadDiagnostics
import com.youdrop.app.core.engine.DownloadEngineExecutor
import com.youdrop.app.core.engine.DownloadEngineMode
import com.youdrop.app.core.engine.DownloadEnginePreferences
import com.youdrop.app.core.engine.DownloadRecoveryPolicy
import com.youdrop.app.core.engine.PlayerCacheSingleFlightGate
import com.youdrop.app.core.network.NetworkMonitor
import com.youdrop.app.core.storage.MediaStoreExporter
import com.youdrop.app.core.storage.ThumbnailImageLoader
import com.youdrop.app.core.webview.AdBlockEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared queue execution loop used by both the immediate foreground service and the
 * WorkManager fallback. A mutex guarantees only one loop owns the queue in this process, so
 * the fast foreground path and WorkManager can never download the same task twice.
 */
object DownloadQueueProcessor {

    private const val IDLE_GRACE_MS = 1_000L

    private val loopMutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val wakeCounter = AtomicLong(0L)

    @Volatile
    var isRunning: Boolean = false
        private set

    /** Monotonic wake sequence used by the service to avoid missing a start while exiting. */
    val wakeSequence: Long
        get() = wakeCounter.get()

    fun wake() {
        wakeCounter.incrementAndGet()
    }

    fun cancelJob(taskId: String) {
        val job = activeJobs[taskId]
        val cancelled = job?.cancel(CancellationException("Task $taskId was paused or cancelled")) ?: false
        Timber.i("DownloadQueueProcessor: cancelJob %s found=%b cancelled=%b", taskId, job != null, cancelled)
    }

    /**
     * Cancels the active job for [taskId] (if any) and waits up to [timeoutMs] for its
     * cancellation handler to finish. Used before requeueing a task from the control lane so an
     * old run can never race the fresh PENDING row or overwrite it with a failure.
     */
    suspend fun cancelJobAndWait(taskId: String, timeoutMs: Long = 5_000L): Boolean {
        val job = activeJobs[taskId] ?: return true
        job.cancel(CancellationException("Task $taskId was refreshed or requeued"))
        return withTimeoutOrNull(timeoutMs) {
            job.join()
            true
        } ?: false
    }

    fun cancelAllJobs() {
        // Do NOT clear the map here: each job removes itself in its finally block after its
        // NonCancellable status handler finishes. Clearing early let the loop launch a second job
        // for the same task while the old cancellation handler was still writing the database.
        val jobs = activeJobs.values.toList()
        jobs.forEach { it.cancel(CancellationException("All tasks paused or cancelled")) }
        Timber.i("DownloadQueueProcessor: cancelAllJobs count=%d", jobs.size)
    }

    /**
     * Runs until the queue has no pending tasks and no active jobs, or until [isStopped] is true.
     * [onLoopStarted] runs once the loop mutex is held (used by WorkManager to promote to
     * foreground only when it actually owns execution).
     */
    suspend fun run(
        context: Context,
        runner: String,
        isStopped: () -> Boolean,
        onLoopStarted: suspend () -> Unit = {}
    ) {
        loopMutex.withLock {
            isRunning = true
            val appContext = context.applicationContext
            val database = AppDatabase.getInstance(appContext)
            val dao = database.downloadDao()
            val initialConcurrency = AdBlockEngine.maxConcurrentDownloads.value.coerceIn(1, 5)
            var observedWake = wakeCounter.get()
            val loopMode = DownloadEnginePreferences.getMode(appContext)
            val loopFragmentN = if (loopMode == DownloadEngineMode.FAST) 8 else 1

            DebugEventLog.record(
                appContext,
                "worker",
                "loop started runner=$runner maxConcurrency=$initialConcurrency mode=${loopMode.name} fragmentN=$loopFragmentN"
            )
            Timber.i(
                "DownloadQueueProcessor started (runner=%s, maxConcurrency=%d, mode=%s, -N %d)",
                runner,
                initialConcurrency,
                loopMode.name,
                loopFragmentN
            )
            try {
                onLoopStarted()

                // A previous process may have been killed while tasks were marked
                // DOWNLOADING/MERGING. Nothing is running in this fresh loop yet, so recover them
                // before taking new work. PAUSED/PENDING rows are untouched.
                val interruptedCount = runCatching { dao.countInterruptedTasks() }.getOrDefault(0)
                if (interruptedCount > 0) {
                    runCatching { dao.resetInterruptedTasks() }
                    DebugEventLog.record(
                        appContext,
                        "worker",
                        "recovered interrupted rows=$interruptedCount runner=$runner"
                    )
                }

                coroutineScope {
                    val ytdlpCacheDir = java.io.File(appContext.cacheDir, "ytdlp_cache")
                    var lastDeferredGateLogKey = ""
                    var idleSinceMs = -1L
                    while (!isStopped()) {
                        val currentWake = wakeCounter.get()
                        if (currentWake != observedWake) {
                            observedWake = currentWake
                            idleSinceMs = -1L
                        }
                        // Safety net: an orphaned gate lease with no active jobs can never block pickup.
                        if (activeJobs.isEmpty()) {
                            val orphanLeader = PlayerCacheSingleFlightGate.currentLeader()
                            if (orphanLeader != null) {
                                PlayerCacheSingleFlightGate.release(orphanLeader)
                            }
                        }
                        val maxConcurrency = AdBlockEngine.maxConcurrentDownloads.value.coerceIn(1, 5)
                        val availableSlots = maxConcurrency - activeJobs.size
                        if (availableSlots > 0) {
                            val pendingTasks = dao.getNextPendingTasks(availableSlots)
                            if (pendingTasks.isNotEmpty()) {
                                idleSinceMs = -1L
                                for (task in pendingTasks) {
                                    if (activeJobs.containsKey(task.id)) continue
                                    if (DownloadEngineExecutor.isPaused(task.id)) continue
                                    val fresh = dao.getTaskById(task.id)
                                    if (fresh?.status != TaskStatus.PENDING) continue
                                    val isYouTubeTask = PlayerCacheSingleFlightGate.isYouTubeUrl(task.url)
                                    val gateResult = PlayerCacheSingleFlightGate.tryAcquire(
                                        ytdlpCacheDir = ytdlpCacheDir,
                                        taskId = task.id,
                                        isYouTube = isYouTubeTask
                                    )
                                    if (gateResult.status == PlayerCacheSingleFlightGate.AcquireStatus.WAIT) {
                                        val deferKey = "${task.id}:${gateResult.leaderTaskId}"
                                        if (deferKey != lastDeferredGateLogKey) {
                                            lastDeferredGateLogKey = deferKey
                                            DebugEventLog.record(
                                                appContext,
                                                "playerCacheGate",
                                                "deferring pending task=${task.id.take(8)} leader=${gateResult.leaderTaskId?.take(8) ?: "-"} " +
                                                    "waited=${gateResult.waitedMs}ms"
                                            )
                                        }
                                        continue
                                    }
                                    if (gateResult.status == PlayerCacheSingleFlightGate.AcquireStatus.TIMEOUT_PROCEED) {
                                        DebugEventLog.record(
                                            appContext,
                                            "playerCacheGate",
                                            "timeout proceeding task=${task.id.take(8)} priorLeader=${gateResult.leaderTaskId?.take(8) ?: "-"} " +
                                                "waited=${gateResult.waitedMs}ms"
                                        )
                                    }
                                    val acquiredLeader = gateResult.status == PlayerCacheSingleFlightGate.AcquireStatus.LEADER
                                    // Atomic claim: a concurrent pause/delete makes this return 0
                                    // instead of overwriting PAUSED with DOWNLOADING.
                                    if (dao.claimPendingTask(task.id) == 0) {
                                        if (acquiredLeader) {
                                            PlayerCacheSingleFlightGate.release(task.id)
                                        }
                                        continue
                                    }
                                    lastDeferredGateLogKey = ""

                                    val waitMs = (System.currentTimeMillis() - task.createdAt).coerceAtLeast(0L)
                                    val pickupMode = DownloadEnginePreferences.getMode(appContext)
                                    val pickupFragmentN = if (pickupMode == DownloadEngineMode.FAST) 8 else 1
                                    runCatching {
                                        dao.appendDiagnostics(
                                            task.id,
                                            DownloadDiagnostics.format(
                                                message = "picked status=DOWNLOADING runner=$runner " +
                                                    "maxConcurrency=$maxConcurrency mode=${pickupMode.name} " +
                                                    "fragmentN=$pickupFragmentN " +
                                                    "queueGroup=${task.queueGroup} queueIndex=${task.queueIndex} " +
                                                    "waited=${waitMs}ms progress=${task.progressPercent.toInt()}% " +
                                                    "downloaded=${task.downloadedBytes}",
                                                tag = "worker"
                                            )
                                        )
                                    }
                                    DebugEventLog.record(
                                        appContext,
                                        "worker",
                                        "picked task=${task.id.take(8)} runner=$runner waited=${waitMs}ms " +
                                            "maxConcurrency=$maxConcurrency mode=${pickupMode.name} fragmentN=$pickupFragmentN"
                                    )

                                    // LAZY + assign-before-start closes the race where a fast job
                                    // finished its finally block before activeJobs[task.id] was set.
                                    lateinit var job: kotlinx.coroutines.Job
                                    job = launch(start = CoroutineStart.LAZY) {
                                        try {
                                            executeSingleTask(appContext, dao, task)
                                        } catch (e: Throwable) {
                                            withContext(NonCancellable) {
                                                handleJobFailure(appContext, dao, task, runner, e, isStopped)
                                            }
                                        } finally {
                                            if (PlayerCacheSingleFlightGate.release(task.id)) {
                                                wake()
                                            }
                                            activeJobs.remove(task.id, job)
                                        }
                                    }
                                    activeJobs[task.id] = job
                                    job.start()
                                }
                            } else if (activeJobs.isEmpty()) {
                                val now = System.currentTimeMillis()
                                if (idleSinceMs < 0L) idleSinceMs = now
                                if (now - idleSinceMs >= IDLE_GRACE_MS) {
                                    Timber.i("DownloadQueueProcessor: Queue is empty and no active downloads; finishing.")
                                    DebugEventLog.record(
                                        appContext,
                                        "worker",
                                        "loop idle exit runner=$runner idle=${now - idleSinceMs}ms"
                                    )
                                    break
                                }
                            } else {
                                idleSinceMs = -1L
                            }
                        }
                        delay(250L)
                    }

                    if (isStopped()) {
                        activeJobs.values.forEach { it.cancel() }
                    }
                }
            } finally {
                if (isStopped()) {
                    activeJobs.values.forEach { it.cancel() }
                    activeJobs.clear()
                    withContext(NonCancellable) {
                        try {
                            dao.resetInterruptedTasks()
                        } catch (_: Exception) {
                        }
                    }
                }
                isRunning = false
                DebugEventLog.record(appContext, "worker", "loop finished runner=$runner")
            }
        }
    }

    /**
     * Cancellation/failure handler for one task job. All status writes are scoped (`...IfRunning`)
     * so a handler unwinding from an old run can never overwrite a concurrent pause (PAUSED) or
     * resume (PENDING) written by the serialized control lane.
     */
    private suspend fun handleJobFailure(
        appContext: Context,
        dao: com.youdrop.app.core.database.DownloadDao,
        task: DownloadTaskEntity,
        runner: String,
        e: Throwable,
        isStopped: () -> Boolean
    ) {
        val pausedFlag = DownloadEngineExecutor.isPaused(task.id)
        val current = runCatching { dao.getTaskById(task.id) }.getOrNull()
        val statusNow = current?.status
        val explicitPause = pausedFlag || statusNow == TaskStatus.PAUSED
        if (explicitPause) {
            val rows = if (statusNow == TaskStatus.DOWNLOADING ||
                statusNow == TaskStatus.MERGING ||
                statusNow == TaskStatus.EXPANDING
            ) {
                runCatching { dao.pauseTaskIfRunning(task.id) }.getOrDefault(0)
            } else {
                0
            }
            val after = runCatching { dao.getTaskById(task.id) }.getOrNull()
            runCatching {
                dao.appendDiagnostics(
                    task.id,
                    DownloadDiagnostics.format(
                        message = "pause handler runner=$runner exception=${e.javaClass.simpleName} flag=$pausedFlag " +
                            "dbBefore=$statusNow rows=$rows dbAfter=${after?.status} " +
                            "progress=${after?.progressPercent?.toInt()}% downloaded=${after?.downloadedBytes}",
                        tag = "worker"
                    )
                )
            }
            DebugEventLog.record(
                appContext,
                "worker",
                "task=${task.id.take(8)} pause unwind runner=$runner flag=$pausedFlag before=$statusNow after=${after?.status} rows=$rows"
            )
            if (after?.status == TaskStatus.PENDING) {
                // A serialized resume already moved the row to PENDING; wake so it is picked up.
                wake()
            }
            Timber.i(
                "DownloadQueueProcessor: Task %s preserved as PAUSED (status=%s rows=%d)",
                task.id,
                after?.status,
                rows
            )
        } else if (isStopped() || e is CancellationException || e is InterruptedException) {
            val rows = runCatching { dao.resetTaskToPendingIfRunning(task.id) }.getOrDefault(0)
            val after = runCatching { dao.getTaskById(task.id) }.getOrNull()
            runCatching {
                dao.appendDiagnostics(
                    task.id,
                    DownloadDiagnostics.format(
                        message = "loop interrupted/cancelled runner=$runner exception=${e.javaClass.simpleName} " +
                            "stopped=${isStopped()} rows=$rows dbAfter=${after?.status}",
                        tag = "worker"
                    )
                )
            }
            DebugEventLog.record(
                appContext,
                "worker",
                "task=${task.id.take(8)} reset runner=$runner rows=$rows after=${after?.status}"
            )
            Timber.i("DownloadQueueProcessor: Loop stopped; reset task %s to %s", task.id, after?.status)
        } else if (!NetworkMonitor.isOnline(appContext) ||
            DownloadRecoveryPolicy.isRetryableNetworkError(e)
        ) {
            // Network safety net: never fail a download just because connectivity dropped. Requeue
            // preserving all .part/.vgstate/yt-dlp state; the executor will wait for network and
            // resume from existing bytes. Retryable network errors are also requeued in case the
            // platform briefly reports an internet-capable network without working upstream.
            val offlineNow = !NetworkMonitor.isOnline(appContext)
            val rows = runCatching { dao.resetTaskToPendingIfRunning(task.id) }.getOrDefault(0)
            val after = runCatching { dao.getTaskById(task.id) }.getOrNull()
            runCatching {
                dao.appendDiagnostics(
                    task.id,
                    DownloadDiagnostics.format(
                        message = "network requeue offline=$offlineNow runner=$runner " +
                            "exception=${e.javaClass.simpleName} rows=$rows dbAfter=${after?.status} " +
                            "progress=${after?.progressPercent?.toInt()}% downloaded=${after?.downloadedBytes}",
                        tag = "worker"
                    )
                )
            }
            DebugEventLog.record(
                appContext,
                "worker",
                "task=${task.id.take(8)} network requeue offline=$offlineNow runner=$runner rows=$rows after=${after?.status}"
            )
            wake()
            Timber.i(
                "DownloadQueueProcessor: Network unavailable/transient failure; requeued task %s preserving progress",
                task.id
            )
        } else {
            val failureText = e.localizedMessage ?: "Download failed"
            runCatching {
                dao.appendDiagnostics(
                    task.id,
                    DownloadDiagnostics.format(
                        message = "failed runner=$runner: ${e.javaClass.simpleName}: ${DownloadDiagnostics.redact(failureText)}",
                        tag = "worker"
                    )
                )
            }
            dao.markFailed(task.id, failureText)
            DownloadNotificationManager.cancelProgressNotification(appContext, task.id)
        }
    }

    private suspend fun executeSingleTask(
        appContext: Context,
        dao: com.youdrop.app.core.database.DownloadDao,
        nextTask: DownloadTaskEntity
    ) {
        if (DownloadEngineExecutor.isPaused(nextTask.id) || dao.getTaskById(nextTask.id)?.status == TaskStatus.PAUSED) {
            Timber.i("DownloadQueueProcessor: Task %s is already paused. Halting before download.", nextTask.id)
            throw CancellationException("Task ${nextTask.id} was paused")
        }

        var lastNotifTimeMs = 0L
        var lastDbWriteMs = 0L
        var lastKnownTotalBytes = nextTask.totalBytes

        // A slow thumbnail CDN must never delay the transfer itself: the notification simply
        // starts without artwork when i.ytimg.com does not answer within 1.5 s.
        val thumbBmp = withTimeoutOrNull(1_500L) {
            ThumbnailImageLoader.loadBitmap(nextTask.thumbnailUrl, nextTask.videoId)
        }

        val downloadedFile = DownloadEngineExecutor.executeDownload(appContext, nextTask) { update ->
            val currentTask = dao.getTaskById(nextTask.id)
            val pausedFlag = DownloadEngineExecutor.isPaused(nextTask.id)
            if (currentTask?.status == TaskStatus.PAUSED ||
                currentTask?.status == TaskStatus.CANCELLED ||
                pausedFlag
            ) {
                runCatching {
                    dao.appendDiagnostics(
                        nextTask.id,
                        DownloadDiagnostics.format(
                            message = "pause observed during progress update at ${update.progress.toInt()}% " +
                                "status=${update.status} dbStatus=${currentTask?.status} flag=$pausedFlag",
                            tag = "worker"
                        )
                    )
                }
                DownloadEngineExecutor.pauseTask(nextTask.id)
                throw CancellationException("Task ${nextTask.id} was paused")
            }

            val currentTotal = if (update.totalBytes > 0L) {
                lastKnownTotalBytes = update.totalBytes
                update.totalBytes
            } else lastKnownTotalBytes
            val currentDownloaded = if (update.downloadedBytes > 0L) update.downloadedBytes else (currentTotal * (update.progress / 100f)).toLong()

            val now = System.currentTimeMillis()
            val isStatusChange = update.status == TaskStatus.MERGING || update.progress >= 100f
            if (isStatusChange || (now - lastDbWriteMs >= 500L)) {
                lastDbWriteMs = now
                dao.updateProgress(
                    id = nextTask.id,
                    progress = update.progress,
                    downloadedBytes = currentDownloaded,
                    totalBytes = currentTotal,
                    speed = update.speedText,
                    eta = update.etaSeconds,
                    status = update.status,
                    videoBytes = update.videoBytes,
                    audioBytes = update.audioBytes,
                    activeConnections = update.activeConnections,
                    segmentProgressCsv = update.segmentProgressCsv
                )
            }

            if (now - lastNotifTimeMs >= 1000L || update.progress >= 100f || update.status == TaskStatus.MERGING) {
                lastNotifTimeMs = now
                val notif = DownloadNotificationManager.buildProgressNotification(
                    context = appContext,
                    title = currentTask?.title?.trim()?.takeIf { it.isNotEmpty() } ?: nextTask.title,
                    progressPercent = update.progress,
                    speedText = update.speedText,
                    etaSeconds = update.etaSeconds,
                    status = update.status,
                    downloadedBytes = currentDownloaded,
                    totalBytes = currentTotal,
                    thumbnailBitmap = thumbBmp,
                    taskId = nextTask.id
                )
                runCatching {
                    val notifManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                    notifManager.notify(DownloadNotificationManager.getNotificationId(nextTask.id), notif)
                }.onFailure { Timber.w(it, "Notification progress update skipped") }
            }
        }

        val pauseAtCompletion = DownloadEngineExecutor.isPaused(nextTask.id)
        val dbTaskAtCompletion = runCatching { dao.getTaskById(nextTask.id) }.getOrNull()
        val dbAtCompletion = dbTaskAtCompletion?.status
        if (pauseAtCompletion || dbAtCompletion == TaskStatus.PAUSED) {
            runCatching {
                dao.appendDiagnostics(
                    nextTask.id,
                    DownloadDiagnostics.format(
                        message = "pause observed before export: suppressing export flag=$pauseAtCompletion dbStatus=$dbAtCompletion",
                        tag = "worker"
                    )
                )
            }
            Timber.i("DownloadQueueProcessor: Task %s was paused upon completion return. Suppressing export.", nextTask.id)
            throw CancellationException("Task ${nextTask.id} was paused")
        }

        val exportTitle = dbTaskAtCompletion?.title?.trim()?.takeIf { it.isNotEmpty() } ?: nextTask.title
        val exportResult = MediaStoreExporter.exportToPublicDownloads(
            context = appContext,
            sourceFile = downloadedFile,
            title = exportTitle,
            isAudioOnly = nextTask.isAudioOnly,
            fallbackExt = nextTask.outputExt,
            targetFolder = nextTask.downloadFolder
        )

        val actualBytes = exportResult.sizeBytes.takeIf { it > 0L }
            ?: downloadedFile.length().takeIf { downloadedFile.exists() && it > 0L }
            ?: MediaStoreExporter.sizeBytesOf(appContext, exportResult.contentUri)
                .takeIf { it > 0L }
            ?: nextTask.totalBytes

        // Optional sidecar subtitles: only when the user explicitly chose a .vtt file next to
        // the media. The sidecar is validated/fetched by the engine; export failure is diagnostic
        // only and never turns a completed media download into a failed task.
        if (nextTask.saveSubtitleFile && !nextTask.isAudioOnly) {
            try {
                val workDir = MediaStoreExporter.getTaskWorkDir(appContext, nextTask.id)
                val subtitleFile = MediaStoreExporter.findFinishedSubtitleFile(workDir)
                if (subtitleFile != null) {
                    val subtitleExport = MediaStoreExporter.exportToPublicDownloads(
                        context = appContext,
                        sourceFile = subtitleFile,
                        title = exportTitle,
                        isAudioOnly = false,
                        fallbackExt = "vtt",
                        targetFolder = nextTask.downloadFolder
                    )
                    if (subtitleExport.displayPath.isNotBlank() || subtitleExport.contentUri.isNotBlank()) {
                        runCatching {
                            dao.setSubtitlesAttached(nextTask.id, true)
                        }.onFailure { error ->
                            Timber.w(error, "Could not persist subtitle-attached flag for task %s", nextTask.id)
                        }
                    }
                    runCatching {
                        dao.appendDiagnostics(
                            nextTask.id,
                            DownloadDiagnostics.format(
                                message = "subtitle export=${DownloadDiagnostics.redact(subtitleExport.displayPath)} bytes=${subtitleExport.sizeBytes}",
                                tag = "worker"
                            )
                        )
                    }
                } else {
                    runCatching {
                        dao.appendDiagnostics(
                            nextTask.id,
                            DownloadDiagnostics.format(
                                message = "subtitle sidecar missing in work dir; media kept",
                                tag = "worker"
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                runCatching {
                    dao.appendDiagnostics(
                        nextTask.id,
                        DownloadDiagnostics.format(
                            message = "subtitle export failed: ${e.javaClass.simpleName}: ${DownloadDiagnostics.redact(e.message.orEmpty())}",
                            tag = "worker"
                        )
                    )
                }
                Timber.w(e, "Subtitle sidecar export failed for task %s", nextTask.id)
            }
        }

        if (nextTask.durationSeconds <= 0L) {
            val durationSeconds = MediaStoreExporter.readDurationSeconds(
                context = appContext,
                uriString = exportResult.contentUri,
                fallbackPath = downloadedFile.absolutePath
            )
            if (durationSeconds > 0L) {
                runCatching { dao.updateDurationSeconds(nextTask.id, durationSeconds) }
            }
        }

        runCatching {
            dao.appendDiagnostics(
                nextTask.id,
                DownloadDiagnostics.format(
                    message = "completed export=${DownloadDiagnostics.redact(exportResult.displayPath)} bytes=$actualBytes",
                    tag = "worker"
                )
            )
        }
        dao.markCompleted(nextTask.id, exportResult.contentUri, exportResult.displayPath, actualBytes)

        if (exportResult.displayPath != downloadedFile.absolutePath) {
            MediaStoreExporter.cleanupTaskWorkDir(appContext, nextTask.id)
        }

        DownloadNotificationManager.postCompletionNotification(appContext, exportTitle, nextTask.isAudioOnly)
        DownloadNotificationManager.cancelProgressNotification(appContext, nextTask.id)
        Timber.i("Completed queue task: %s", nextTask.title)
    }
}
