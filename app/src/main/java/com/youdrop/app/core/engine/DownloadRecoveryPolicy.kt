package com.youdrop.app.core.engine

import java.io.EOFException
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException

/**
 * Pure JVM-testable recovery classification for download engines.
 *
 * - [isStallLine] detects yt-dlp's `--throttled-rate` warning so the executor can abort before
 *   yt-dlp runs its expensive URL re-extraction and instead resume from cached partial files.
 * - [isRetryableNetworkError] classifies transport/connectivity failures that should wait for
 *   network availability and resume from existing bytes rather than failing the task.
 */
object DownloadRecoveryPolicy {

    /** Maximum cached-resume attempts after stall warnings before normal yt-dlp re-extraction. */
    const val MAX_STALL_CACHED_RESUMES = 2

    /** Maximum retries while the network is reported online but requests keep failing. */
    const val MAX_ONLINE_NETWORK_RETRIES = 5

    private val retryableNetworkMarkers = listOf(
        "unknownhost",
        "name or service not known",
        "temporary failure in name resolution",
        "no address associated with hostname",
        "network is unreachable",
        "no route to host",
        "connection refused",
        "connection reset",
        "connection timed out",
        "the read operation timed out",
        "read timed out",
        "timed out",
        "failed to resolve",
        "could not resolve",
        "getaddrinfo",
        "urlopen error",
        "unable to download webpage",
        "unable to download video data",
        "unable to download json metadata",
        "remote end closed connection",
        "broken pipe",
        "errno 101",
        "errno 104",
        "errno 110",
        "errno 111",
        "errno -2",
        "errno -3",
        "errno -5",
        "network error",
        "transport error",
        "socket",
        "offline",
        "connection aborted",
        "connection closed",
        "failed to connect",
        "unexpected end of stream",
        "stream http error: 5",
        "http error 5",
        "http error: 5",
        "http 5",
        "http 429",
        "too many requests"
    )

    private val deadStreamMarkers = listOf(
        "stream url rejected (http 403)",
        "stream url rejected (http 410)",
        "http error 403",
        "http error 410",
        "403 forbidden",
        "410 gone"
    )

    /** True when yt-dlp emitted its throttle/low-speed abort warning. */
    fun isStallLine(line: String): Boolean {
        if (line.isBlank()) return false
        val lower = line.lowercase()
        if (lower.contains("below throttle limit")) return true
        return lower.contains("re-extracting data") && lower.contains("throttle")
    }

    /** True when a failed stream URL must be refreshed instead of retried on the network. */
    fun isDeadStreamErrorMessage(message: String): Boolean {
        if (message.isBlank()) return false
        val lower = message.lowercase()
        return deadStreamMarkers.any { lower.contains(it) }
    }

    /** True when [message] looks like an offline/DNS/transport failure. */
    fun isRetryableNetworkMessage(message: String): Boolean {
        if (message.isBlank()) return false
        val lower = message.lowercase()
        if (isDeadStreamErrorMessage(lower)) return false
        return retryableNetworkMarkers.any { lower.contains(it) }
    }

    /**
     * True when [error] is a transient network/connectivity failure that should be retried after
     * waiting for the network. Cancellation and dead URL/403/410 failures return false.
     */
    fun isRetryableNetworkError(error: Throwable?): Boolean {
        if (error == null) return false
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 12) {
            if (current is CancellationException || current is InterruptedException) return false
            if (current is FileNotFoundException) return false
            val message = current.message.orEmpty()
            // Check dead/expired stream URLs before generic IOException classification so an
            // IOException carrying an HTTP 403/410 message is refreshed instead of retried.
            if (isDeadStreamErrorMessage(message)) return false
            if (current is UnknownHostException ||
                current is ConnectException ||
                current is NoRouteToHostException ||
                current is SocketTimeoutException ||
                current is SocketException ||
                current is InterruptedIOException ||
                current is EOFException
            ) {
                return true
            }
            if (current is IOException) {
                val cls = current.javaClass.simpleName.lowercase()
                if (!cls.contains("ssl") && !cls.contains("protocol") && !cls.contains("malformed")) {
                    return true
                }
            }
            if (isRetryableNetworkMessage(message)) return true
            current = current.cause
            depth++
        }
        return false
    }
}
