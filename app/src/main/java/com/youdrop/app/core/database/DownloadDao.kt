package com.youdrop.app.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Lightweight marker used to detect already-queued/completed videos and populate the skipped picker. */
data class QueuedTaskMarker(
    val url: String,
    val videoId: String?,
    val title: String,
    val status: TaskStatus,
    val createdAt: Long
)

@Dao
interface DownloadDao {

    @Query("""
        SELECT * FROM download_tasks 
        WHERE status != 'CANCELLED'
        ORDER BY 
            CASE WHEN status = 'COMPLETED' THEN 1 ELSE 0 END ASC, 
            queueGroup DESC,
            queueIndex ASC,
            createdAt ASC
    """)
    fun getAllTasksFlow(): Flow<List<DownloadTaskEntity>>

    @Query("""
        SELECT * FROM download_tasks 
        WHERE status IN ('DOWNLOADING', 'MERGING', 'EXPANDING', 'PENDING') 
        ORDER BY queueGroup ASC, queueIndex ASC, createdAt ASC
    """)
    fun getActiveTasksFlow(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE status IN ('PENDING', 'DOWNLOADING', 'MERGING', 'EXPANDING', 'PAUSED') ORDER BY queueGroup ASC, queueIndex ASC, createdAt ASC")
    suspend fun getInFlightTasks(): List<DownloadTaskEntity>

    @Query("SELECT COUNT(*) FROM download_tasks WHERE status IN ('DOWNLOADING', 'MERGING')")
    suspend fun getActiveDownloadingCount(): Int

    /** URLs currently pending/downloading, used to skip duplicate queue entries. */
    @Query("SELECT url FROM download_tasks WHERE status IN ('PENDING', 'DOWNLOADING', 'MERGING', 'EXPANDING')")
    suspend fun getActiveUrls(): List<String>

    /** Active, paused, and completed tasks used by the channel/playlist duplicate check & skipped picker. */
    @Query("SELECT url, videoId, title, status, createdAt FROM download_tasks WHERE status IN ('PENDING', 'DOWNLOADING', 'MERGING', 'EXPANDING', 'PAUSED', 'COMPLETED')")
    suspend fun getQueuedMarkers(): List<QueuedTaskMarker>

    @Query("SELECT COUNT(*) FROM download_tasks WHERE url = :url AND status IN ('PENDING', 'DOWNLOADING', 'MERGING', 'EXPANDING')")
    suspend fun countActiveByUrl(url: String): Int

    @Query("SELECT * FROM download_tasks WHERE status = 'COMPLETED' ORDER BY updatedAt DESC")
    fun getCompletedTasksFlow(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE status = 'PENDING' ORDER BY queueGroup ASC, queueIndex ASC, createdAt ASC LIMIT 1")
    suspend fun getNextPendingTask(): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status = 'PENDING' ORDER BY queueGroup ASC, queueIndex ASC, createdAt ASC LIMIT :limit")
    suspend fun getNextPendingTasks(limit: Int): List<DownloadTaskEntity>

    @Query("SELECT COUNT(*) FROM download_tasks WHERE status IN ('DOWNLOADING', 'MERGING', 'EXPANDING')")
    suspend fun countInterruptedTasks(): Int

    @Query("UPDATE download_tasks SET status = 'PENDING', speedText = '', updatedAt = :updatedAt WHERE status IN ('DOWNLOADING', 'MERGING', 'EXPANDING')")
    suspend fun resetInterruptedTasks(updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE download_tasks SET status = 'PAUSED', speedText = '', etaSeconds = -1, activeConnections = 0, updatedAt = :updatedAt WHERE status IN ('PENDING', 'DOWNLOADING', 'MERGING', 'EXPANDING')")
    suspend fun pauseAllTasks(updatedAt: Long = System.currentTimeMillis()): Int

    /**
     * Pauses one active task. Scoped to active statuses so a stale pause request can never
     * overwrite a COMPLETED/FAILED row or re-pause a task that already resumed.
     */
    @Query("""
        UPDATE download_tasks
        SET status = 'PAUSED', speedText = '', etaSeconds = -1, activeConnections = 0, updatedAt = :updatedAt
        WHERE id = :id AND status IN ('PENDING', 'DOWNLOADING', 'MERGING', 'EXPANDING')
    """)
    suspend fun pauseTask(id: String, updatedAt: Long = System.currentTimeMillis()): Int

    /**
     * Used by the processor's cancellation handler: only flips a row that is still actively
     * transferring. A concurrent serialized resume may already have written PENDING; this query
     * must never regress that back to PAUSED.
     */
    @Query("""
        UPDATE download_tasks
        SET status = 'PAUSED', speedText = '', etaSeconds = -1, activeConnections = 0, updatedAt = :updatedAt
        WHERE id = :id AND status IN ('DOWNLOADING', 'MERGING', 'EXPANDING')
    """)
    suspend fun pauseTaskIfRunning(id: String, updatedAt: Long = System.currentTimeMillis()): Int

    /**
     * Resets a cancelled/interrupted in-flight row back to PENDING without touching PAUSED rows
     * (an explicit pause owns PAUSED) or PENDING rows (a resumed task already owns PENDING).
     */
    @Query("""
        UPDATE download_tasks
        SET status = 'PENDING', speedText = '', etaSeconds = -1, activeConnections = 0, updatedAt = :updatedAt
        WHERE id = :id AND status IN ('DOWNLOADING', 'MERGING', 'EXPANDING')
    """)
    suspend fun resetTaskToPendingIfRunning(id: String, updatedAt: Long = System.currentTimeMillis()): Int

    /** Resumes one PAUSED task to PENDING, preserving progress/partial-file pointers. */
    @Query("""
        UPDATE download_tasks
        SET status = 'PENDING', errorMessage = NULL, speedText = '', updatedAt = :updatedAt
        WHERE id = :id AND status = 'PAUSED'
    """)
    suspend fun resumeTask(id: String, updatedAt: Long = System.currentTimeMillis()): Int

    @Query("UPDATE download_tasks SET status = 'PENDING', updatedAt = :updatedAt WHERE status = 'PAUSED'")
    suspend fun resumeAllTasks(updatedAt: Long = System.currentTimeMillis()): Int

    @Query("SELECT * FROM download_tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentTasksForDiagnostics(limit: Int): List<DownloadTaskEntity>

    /** Appends one already-redacted diagnostic line without rewriting the whole log. */
    @Query("""
        UPDATE download_tasks
        SET diagnosticsLog = CASE
                WHEN diagnosticsLog IS NULL OR diagnosticsLog = '' THEN :line
                ELSE diagnosticsLog || char(10) || :line
            END,
            updatedAt = :updatedAt
        WHERE id = :id
    """)
    suspend fun appendDiagnostics(id: String, line: String, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE download_tasks SET diagnosticsLog = :diagnostics, updatedAt = :updatedAt WHERE id = :id")
    suspend fun replaceDiagnostics(id: String, diagnostics: String, updatedAt: Long = System.currentTimeMillis())

    /** Clears persisted per-task diagnostic timelines from the Settings "Clear Debug Logs" action. */
    @Query("UPDATE download_tasks SET diagnosticsLog = '' WHERE diagnosticsLog IS NOT NULL AND diagnosticsLog != ''")
    suspend fun clearAllDiagnostics()

    @Query("SELECT * FROM download_tasks WHERE id = :id LIMIT 1")
    fun getTaskByIdFlow(id: String): Flow<DownloadTaskEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: DownloadTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTasks(tasks: List<DownloadTaskEntity>)

    @Update
    suspend fun updateTask(task: DownloadTaskEntity)

    @Query("UPDATE download_tasks SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: TaskStatus, updatedAt: Long = System.currentTimeMillis())

    /**
     * Atomically claims a PENDING row for execution. Returns 0 when a concurrent pause/delete
     * already changed the row, so the loop never overwrites PAUSED with DOWNLOADING.
     */
    @Query("UPDATE download_tasks SET status = 'DOWNLOADING', updatedAt = :updatedAt WHERE id = :id AND status = 'PENDING'")
    suspend fun claimPendingTask(id: String, updatedAt: Long = System.currentTimeMillis()): Int

    @Query("UPDATE download_tasks SET status = :status, updatedAt = :updatedAt WHERE id = :id AND status NOT IN ('COMPLETED', 'CANCELLED')")
    suspend fun updateStatusIfNotTerminal(id: String, status: TaskStatus, updatedAt: Long = System.currentTimeMillis()): Int

    @Query("""
        UPDATE download_tasks 
        SET progressPercent = :progress, 
            downloadedBytes = :downloadedBytes, 
            totalBytes = :totalBytes, 
            videoBytes = :videoBytes,
            audioBytes = :audioBytes,
            activeConnections = :activeConnections,
            segmentProgressCsv = :segmentProgressCsv,
            speedText = :speed, 
            etaSeconds = :eta, 
            status = :status, 
            updatedAt = :updatedAt 
        WHERE id = :id AND status IN ('DOWNLOADING', 'MERGING', 'EXPANDING')
    """)
    suspend fun updateProgress(
        id: String,
        progress: Float,
        downloadedBytes: Long,
        totalBytes: Long,
        speed: String,
        eta: Long,
        status: TaskStatus,
        videoBytes: Long = 0L,
        audioBytes: Long = 0L,
        activeConnections: Int = 8,
        segmentProgressCsv: String = "",
        updatedAt: Long = System.currentTimeMillis()
    )

    @Query("""
        UPDATE download_tasks 
        SET status = 'COMPLETED', 
            progressPercent = 100.0, 
            totalBytes = CASE WHEN :realSizeBytes > 0 THEN :realSizeBytes ELSE totalBytes END,
            downloadedBytes = CASE WHEN :realSizeBytes > 0 THEN :realSizeBytes ELSE downloadedBytes END,
            videoBytes = CASE
                WHEN :realSizeBytes > 0 AND videoBytes > :realSizeBytes THEN :realSizeBytes
                ELSE videoBytes
            END,
            audioBytes = CASE
                WHEN :realSizeBytes <= 0 THEN audioBytes
                WHEN videoBytes >= :realSizeBytes THEN 0
                WHEN audioBytes > :realSizeBytes - videoBytes THEN :realSizeBytes - videoBytes
                ELSE audioBytes
            END,
            speedText = '',
            activeConnections = 0,
            segmentProgressCsv = '',
            outputFileUri = :fileUri, 
            outputFilePath = :filePath, 
            updatedAt = :updatedAt 
        WHERE id = :id
    """)
    suspend fun markCompleted(
        id: String, 
        fileUri: String, 
        filePath: String, 
        realSizeBytes: Long, 
        updatedAt: Long = System.currentTimeMillis()
    )

    /** Persists clamped per-stream bytes once the final media size is known. */
    @Query("""
        UPDATE download_tasks
        SET videoBytes = :videoBytes,
            audioBytes = :audioBytes
        WHERE id = :id AND status NOT IN ('COMPLETED', 'CANCELLED')
    """)
    suspend fun updateStreamBytes(
        id: String,
        videoBytes: Long,
        audioBytes: Long
    )

    @Query("SELECT * FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun getCompletedTasks(): List<DownloadTaskEntity>

    @Query("""
        UPDATE download_tasks
        SET totalBytes = :realSizeBytes,
            downloadedBytes = :realSizeBytes
        WHERE id = :id AND status = 'COMPLETED' AND :realSizeBytes > 0
    """)
    suspend fun correctCompletedSize(id: String, realSizeBytes: Long)

    @Query("""
        UPDATE download_tasks
        SET durationSeconds = :durationSeconds
        WHERE id = :id AND durationSeconds <= 0 AND :durationSeconds > 0
    """)
    suspend fun updateDurationSeconds(id: String, durationSeconds: Long)

    @Query("UPDATE download_tasks SET status = 'FAILED', errorMessage = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun markFailed(id: String, error: String, updatedAt: Long = System.currentTimeMillis())

    /** Records that a subtitle was actually attached (embedded or sidecar exported). */
    @Query("UPDATE download_tasks SET subtitlesAttached = :attached, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setSubtitlesAttached(id: String, attached: Boolean, updatedAt: Long = System.currentTimeMillis()): Int

    @Query("UPDATE download_tasks SET status = 'PENDING', progressPercent = 0.0, downloadedBytes = 0, speedText = '', activeConnections = 0, segmentProgressCsv = '', errorMessage = NULL, subtitlesAttached = 0, updatedAt = :updatedAt WHERE id = :id")
    suspend fun resetForRetry(id: String, updatedAt: Long = System.currentTimeMillis()): Int

    /**
     * Requeues an unfinished task after its signed media URLs were discarded so the executor
     * re-mints fresh links while keeping progress and partial-file resume state intact.
     */
    @Query("""
        UPDATE download_tasks
        SET status = 'PENDING',
            errorMessage = NULL,
            speedText = '',
            etaSeconds = -1,
            activeConnections = 0,
            resolvedVideoStreamUrl = NULL,
            resolvedAudioStreamUrl = NULL,
            directVideoUrl = NULL,
            directAudioUrl = NULL,
            directVideoClientKey = NULL,
            directAudioClientKey = NULL,
            updatedAt = :updatedAt
        WHERE id = :id AND status NOT IN ('COMPLETED', 'CANCELLED')
    """)
    suspend fun requeueForLinkRefresh(id: String, updatedAt: Long = System.currentTimeMillis()): Int

    @Query("UPDATE download_tasks SET title = :title, updatedAt = :updatedAt WHERE id = :id")
    suspend fun renameTask(id: String, title: String, updatedAt: Long = System.currentTimeMillis()): Int

    @Query("""
        UPDATE download_tasks
        SET title = :title,
            outputFileUri = :outputFileUri,
            outputFilePath = :outputFilePath,
            updatedAt = :updatedAt
        WHERE id = :id
    """)
    suspend fun renameCompletedTask(
        id: String,
        title: String,
        outputFileUri: String?,
        outputFilePath: String?,
        updatedAt: Long = System.currentTimeMillis()
    ): Int

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteTask(id: String)

    @Query("DELETE FROM download_tasks WHERE status = 'COMPLETED'")
    suspend fun clearCompleted()
}
