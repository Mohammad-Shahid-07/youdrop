package com.youdrop.app.core.engine

import java.io.File

/**
 * Single-flight gate for cold `yt-dlp` QuickJS preprocessed player cache acquisition.
 *
 * When `ytdlp_cache/challenge-solver/player*.json` already contains a valid cached player file,
 * every call bypasses locking completely (zero overhead on the warm path).
 *
 * When cold and multiple YouTube tasks are queued concurrently:
 * - One leader task proceeds immediately to run `yt-dlp` and generate the preprocessed player file.
 * - Additional YouTube tasks stay `PENDING` in the queue (not occupying download slots or spawning
 *   duplicate `56-73s` cold QuickJS runs).
 * - The leader releases the gate as soon as a valid `player*.json` file appears and stays at the
 *   same size across two polls (safe against mid-write visibility), OR in `finally` on failure,
 *   pause, cancel, or completion, OR automatically once [timeoutMs] elapses so waiters never deadlock.
 */
object PlayerCacheSingleFlightGate {

    const val DEFAULT_TIMEOUT_MS = 90_000L
    const val STABILITY_POLL_MS = 500L
    const val MIN_PLAYER_CACHE_BYTES = 1_024L

    enum class AcquireStatus {
        SKIPPED_NOT_YOUTUBE,
        WARM,
        LEADER,
        WAIT,
        TIMEOUT_PROCEED
    }

    data class AcquireResult(
        val status: AcquireStatus,
        val leaderTaskId: String? = null,
        val waitedMs: Long = 0L
    )

    data class ReleaseCheck(
        val snapshot: Map<String, Long>,
        val released: Boolean,
        val fileName: String? = null,
        val fileBytes: Long = 0L
    )

    class GateState(
        private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        private val nowMs: () -> Long = { System.currentTimeMillis() }
    ) {
        private val lock = Any()
        private var holderTaskId: String? = null
        private var holderStartedAtMs: Long = 0L

        fun currentLeader(): String? = synchronized(lock) { holderTaskId }

        fun isWarm(ytdlpCacheDir: File): Boolean = validPlayerFiles(ytdlpCacheDir).isNotEmpty()

        fun tryAcquire(
            ytdlpCacheDir: File,
            taskId: String,
            isYouTube: Boolean
        ): AcquireResult {
            if (!isYouTube) return AcquireResult(AcquireStatus.SKIPPED_NOT_YOUTUBE)
            if (isWarm(ytdlpCacheDir)) {
                synchronized(lock) {
                    if (holderTaskId != null) {
                        holderTaskId = null
                        holderStartedAtMs = 0L
                    }
                }
                return AcquireResult(AcquireStatus.WARM)
            }
            val now = nowMs()
            synchronized(lock) {
                val activeHolder = holderTaskId
                if (activeHolder == null) {
                    holderTaskId = taskId
                    holderStartedAtMs = now
                    return AcquireResult(AcquireStatus.LEADER, leaderTaskId = taskId)
                }
                if (activeHolder == taskId) {
                    return AcquireResult(AcquireStatus.LEADER, leaderTaskId = taskId)
                }
                val heldForMs = (now - holderStartedAtMs).coerceAtLeast(0L)
                if (heldForMs >= timeoutMs) {
                    holderTaskId = null
                    holderStartedAtMs = 0L
                    return AcquireResult(
                        status = AcquireStatus.TIMEOUT_PROCEED,
                        leaderTaskId = activeHolder,
                        waitedMs = heldForMs
                    )
                }
                return AcquireResult(
                    status = AcquireStatus.WAIT,
                    leaderTaskId = activeHolder,
                    waitedMs = heldForMs
                )
            }
        }

        /** Releases the gate only if [taskId] currently owns the lease. */
        fun release(taskId: String): Boolean = synchronized(lock) {
            if (holderTaskId == taskId) {
                holderTaskId = null
                holderStartedAtMs = 0L
                true
            } else {
                false
            }
        }

        /**
         * Checks whether a valid `player*.json` file has stabilized at the same byte length across
         * two consecutive polls (indicating `write_json_file` finished). Releases the gate right
         * away so waiting tasks start while the leader finishes downloading its media stream.
         */
        fun releaseIfCacheStable(
            ytdlpCacheDir: File,
            taskId: String,
            previousSnapshot: Map<String, Long>
        ): ReleaseCheck {
            val current = snapshot(ytdlpCacheDir)
            val stable = current.entries.firstOrNull { (name, bytes) ->
                bytes >= MIN_PLAYER_CACHE_BYTES && previousSnapshot[name] == bytes
            }
            if (stable != null) {
                val didRelease = release(taskId)
                return ReleaseCheck(
                    snapshot = current,
                    released = didRelease,
                    fileName = stable.key,
                    fileBytes = stable.value
                )
            }
            return ReleaseCheck(snapshot = current, released = false)
        }

        fun resetForTest() {
            synchronized(lock) {
                holderTaskId = null
                holderStartedAtMs = 0L
            }
        }
    }

    private val shared = GateState()

    fun isYouTubeUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("youtube.com") ||
            lower.contains("youtu.be") ||
            lower.contains("youtube-nocookie.com")
    }

    fun isWarm(ytdlpCacheDir: File): Boolean = shared.isWarm(ytdlpCacheDir)

    fun currentLeader(): String? = shared.currentLeader()

    fun tryAcquire(
        ytdlpCacheDir: File,
        taskId: String,
        isYouTube: Boolean
    ): AcquireResult = shared.tryAcquire(ytdlpCacheDir, taskId, isYouTube)

    fun release(taskId: String): Boolean = shared.release(taskId)

    fun releaseIfCacheStable(
        ytdlpCacheDir: File,
        taskId: String,
        previousSnapshot: Map<String, Long>
    ): ReleaseCheck = shared.releaseIfCacheStable(ytdlpCacheDir, taskId, previousSnapshot)

    fun snapshot(ytdlpCacheDir: File): Map<String, Long> {
        val files = validPlayerFiles(ytdlpCacheDir)
        return files.associate { it.name to it.length() }
    }

    fun validPlayerFiles(ytdlpCacheDir: File): List<File> {
        val solverDir = File(ytdlpCacheDir, "challenge-solver")
        if (!solverDir.isDirectory) return emptyList()
        return runCatching {
            solverDir.listFiles()
                ?.filter {
                    it.isFile &&
                        it.name.startsWith("player") &&
                        it.name.endsWith(".json") &&
                        it.length() >= MIN_PLAYER_CACHE_BYTES
                }
                .orEmpty()
        }.getOrDefault(emptyList())
    }
}
