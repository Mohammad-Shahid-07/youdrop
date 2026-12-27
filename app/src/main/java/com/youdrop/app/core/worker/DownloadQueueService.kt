package com.youdrop.app.core.worker

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.youdrop.app.core.database.AppDatabase
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.diagnostics.DebugEventLog
import com.youdrop.app.core.queue.QueueRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Immediate, user-initiated download queue runner.
 *
 * WorkManager's expedited jobs are still scheduled as a fallback, but on several Android 14/15
 * devices JobScheduler defers them by 2–4 minutes (OEM battery managers, expedited quota
 * exhaustion). Starting a dataSync foreground service directly from the user's enqueue action
 * begins the transfer immediately and keeps the process alive while it runs.
 */
class DownloadQueueService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runnerLock = Any()
    private var runnerJob: Job? = null
    private var runnerActive = false
    private var runnerGeneration = 0L
    private var lastStartId = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DownloadNotificationManager.createNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        active = true
        DebugEventLog.record(applicationContext, "service", "onStartCommand startId=$startId")

        val notification = DownloadNotificationManager.buildProgressNotification(
            context = applicationContext,
            title = "YouDrop Queue Engine",
            progressPercent = 0f,
            speedText = "Starting queue...",
            etaSeconds = -1L,
            status = TaskStatus.PENDING
        )
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else 0
            ServiceCompat.startForeground(
                this,
                DownloadNotificationManager.FOREGROUND_NOTIFICATION_ID,
                notification,
                type
            )
        } catch (e: Exception) {
            Timber.w(e, "Could not promote queue service to foreground")
            DebugEventLog.record(applicationContext, "service", "startForeground failed: ${e.javaClass.simpleName}")
            active = false
            // Ensure remaining pending tasks are picked up by WorkManager even if its worker
            // already observed the short-lived active flag and exited.
            QueueRepository.enqueueWorkManagerFallback(applicationContext)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureRunner(startId)
        return START_NOT_STICKY
    }

    /**
     * Ensures a runner loop is alive. Always wakes the shared processor first so a loop that is
     * inside its idle grace window notices newly enqueued/resumed work instead of exiting.
     */
    private fun ensureRunner(startId: Int) {
        synchronized(runnerLock) {
            if (startId >= 0) lastStartId = startId
            DownloadQueueProcessor.wake()
            if (runnerActive && runnerJob?.isActive == true) {
                DebugEventLog.record(applicationContext, "service", "runner already active; wake sent")
                return
            }
            val generation = ++runnerGeneration
            runnerActive = true
            DebugEventLog.record(applicationContext, "service", "launching queue runner gen=$generation")
            runnerJob = serviceScope.launch { runRunnerLoop(generation) }
        }
    }

    private suspend fun runRunnerLoop(generation: Long) {
        var failed = false
        try {
            while (true) {
                val seqBefore = DownloadQueueProcessor.wakeSequence
                failed = false
                try {
                    DownloadQueueProcessor.run(
                        context = applicationContext,
                        runner = "service",
                        isStopped = { false }
                    )
                } catch (e: CancellationException) {
                    DebugEventLog.record(applicationContext, "service", "runner cancelled gen=$generation")
                    throw e
                } catch (e: Throwable) {
                    failed = true
                    Timber.e(e, "Queue service runner failed")
                    DebugEventLog.record(
                        applicationContext,
                        "service",
                        "runner failed gen=$generation: ${e.javaClass.simpleName}: ${e.message}"
                    )
                }

                val pending = hasPendingTask()
                val exit = synchronized(runnerLock) {
                    when {
                        failed -> {
                            clearRunnerLocked(generation)
                            true
                        }
                        pending || seqBefore != DownloadQueueProcessor.wakeSequence -> false
                        else -> {
                            clearRunnerLocked(generation)
                            true
                        }
                    }
                }
                if (exit) break
            }
        } finally {
            val finishStartId: Int
            val ownsStop: Boolean
            synchronized(runnerLock) {
                ownsStop = runnerGeneration == generation
                if (ownsStop) {
                    clearRunnerLocked(generation)
                }
                finishStartId = lastStartId
            }
            if (!ownsStop) {
                DebugEventLog.record(
                    applicationContext,
                    "service",
                    "old runner gen=$generation finished after replacement"
                )
                return
            }
            active = false
            DebugEventLog.record(
                applicationContext,
                "service",
                "queue runner finished gen=$generation failed=$failed startId=$finishStartId"
            )
            val stopped = runCatching { stopSelfResult(finishStartId) }.getOrDefault(false)
            if (stopped) {
                runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            }
            if (failed && hasPendingTask()) {
                DebugEventLog.record(applicationContext, "service", "handing pending work to workmanager after failure")
                QueueRepository.enqueueWorkManagerFallback(applicationContext)
            }
            if (!stopped) {
                // A newer start command arrived while this runner was finishing. Never stop the
                // service out from under it; make sure a runner is alive (the wake may also let
                // an already-launched runner pick the work up).
                DebugEventLog.record(applicationContext, "service", "newer start arrived; ensuring runner")
                ensureRunner(-1)
            }
        }
    }

    /** Caller must hold [runnerLock]. Only clears state still owned by [generation]. */
    private fun clearRunnerLocked(generation: Long) {
        if (runnerGeneration == generation) {
            runnerActive = false
            runnerJob = null
        }
    }

    private suspend fun hasPendingTask(): Boolean =
        runCatching {
            AppDatabase.getInstance(applicationContext).downloadDao().getNextPendingTask() != null
        }.getOrDefault(false)

    override fun onDestroy() {
        val interrupted: Boolean
        synchronized(runnerLock) {
            interrupted = runnerJob?.isActive == true || runnerActive
            // Invalidate the finishing generation so its finally block cannot stop/clear a
            // future runner started after this teardown.
            runnerGeneration++
            runnerJob?.cancel()
            runnerJob = null
            runnerActive = false
        }
        active = false
        DebugEventLog.record(applicationContext, "service", "onDestroy interrupted=$interrupted")
        if (interrupted) {
            // System-initiated kill / configuration teardown: hand any remaining pending work to
            // the durable WorkManager runner once the cancellation handlers reset in-flight rows.
            CoroutineScope(Dispatchers.IO).launch {
                delay(500L)
                val hasPending = runCatching {
                    AppDatabase.getInstance(applicationContext)
                        .downloadDao()
                        .getNextPendingTask() != null
                }.getOrDefault(false)
                if (hasPending) {
                    DebugEventLog.record(applicationContext, "service", "re-enqueue workmanager after destroy")
                    QueueRepository.enqueueWorkManagerFallback(applicationContext)
                }
            }
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var active: Boolean = false

        fun isActiveOrStarting(): Boolean = active

        /**
         * Requests immediate foreground-service execution. Always delivers a start intent, even
         * when a runner is already active: the current runner may be exiting its idle loop and
         * would otherwise lose the wake-up (leaving tasks stuck on "Starting queue").
         * Returns false only when Android forbids a background FGS start.
         */
        fun requestStart(context: Context): Boolean {
            val wasActive = active
            return try {
                active = true
                val intent = Intent(context.applicationContext, DownloadQueueService::class.java)
                ContextCompat.startForegroundService(context.applicationContext, intent)
                DebugEventLog.record(
                    context.applicationContext,
                    "service",
                    "requested immediate start wasActive=$wasActive"
                )
                true
            } catch (e: Exception) {
                active = wasActive
                DebugEventLog.record(
                    context.applicationContext,
                    "service",
                    "start request failed: ${e.javaClass.simpleName}: ${e.message}"
                )
                Timber.w(e, "Immediate queue service start blocked; using WorkManager fallback")
                false
            }
        }
    }
}
