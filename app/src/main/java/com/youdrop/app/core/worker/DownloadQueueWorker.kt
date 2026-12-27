package com.youdrop.app.core.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.diagnostics.DebugEventLog
import kotlinx.coroutines.CancellationException
import timber.log.Timber

/**
 * WorkManager fallback runner (Android 14/15/16 User-Initiated Data Transfer compliant).
 *
 * The immediate foreground service (DownloadQueueService) owns the normal user-initiated path so
 * downloads start in under a second. WorkManager remains scheduled as the durable fallback for
 * process death, reboot, background-restricted FGS starts, and retry/resume actions.
 *
 * Both paths share DownloadQueueProcessor's mutex, so a task can never run twice concurrently.
 */
class DownloadQueueWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo {
        DownloadNotificationManager.createNotificationChannel(applicationContext)
        val initialNotif = DownloadNotificationManager.buildProgressNotification(
            context = applicationContext,
            title = "YouDrop Queue Engine",
            progressPercent = 0f,
            speedText = "Starting queue...",
            etaSeconds = -1L,
            status = TaskStatus.PENDING
        )
        return DownloadNotificationManager.createForegroundInfo(initialNotif)
    }

    override suspend fun doWork(): Result {
        // Never skip just because the foreground service is active. The processor's mutex
        // serializes both runners: this worker waits until the service's loop finishes, then
        // checks the queue itself. Previously returning success here meant a task enqueued or
        // resumed while the service was exiting could be lost until reboot.
        Timber.i("DownloadQueueWorker started execution (serviceActive=%b)", DownloadQueueService.isActiveOrStarting())
        DebugEventLog.record(
            applicationContext,
            "worker",
            "workmanager doWork started serviceActive=${DownloadQueueService.isActiveOrStarting()}"
        )
        DownloadNotificationManager.createNotificationChannel(applicationContext)

        try {
            DownloadQueueProcessor.run(
                context = applicationContext,
                runner = "workmanager",
                isStopped = { isStopped }
            ) {
                runCatching { setForeground(getForegroundInfo()) }
                    .onFailure { Timber.w(it, "Foreground promotion skipped; continuing work in background") }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Timber.e(e, "DownloadQueueWorker failed")
            DebugEventLog.record(applicationContext, "worker", "workmanager failed: ${e.javaClass.simpleName}: ${e.message}")
            return Result.failure()
        }

        DebugEventLog.record(applicationContext, "worker", "workmanager doWork finished")
        return Result.success()
    }

    companion object {
        fun cancelJob(taskId: String) {
            DownloadQueueProcessor.cancelJob(taskId)
        }

        fun cancelAllJobs() {
            DownloadQueueProcessor.cancelAllJobs()
        }
    }
}
