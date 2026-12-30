package com.youdrop.app.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException

class DownloadRecoveryPolicyTest {

    @Test
    fun stallLineDetectsYtDlpThrottleWarning() {
        assertTrue(
            DownloadRecoveryPolicy.isStallLine(
                "WARNING: The download speed is below throttle limit; Re-extracting data"
            )
        )
        assertTrue(
            DownloadRecoveryPolicy.isStallLine("The download speed is below throttle limit")
        )
        assertFalse(DownloadRecoveryPolicy.isStallLine("[download] 50.0% of 12.00MiB at 1.20MiB/s"))
        assertFalse(DownloadRecoveryPolicy.isStallLine("WARNING: Re-extracting data"))
    }

    @Test
    fun networkExceptionsAreRetryable() {
        assertTrue(DownloadRecoveryPolicy.isRetryableNetworkError(UnknownHostException("api.youtube.com")))
        assertTrue(DownloadRecoveryPolicy.isRetryableNetworkError(ConnectException("Failed to connect")))
        assertTrue(DownloadRecoveryPolicy.isRetryableNetworkError(SocketTimeoutException("timeout")))
        assertTrue(DownloadRecoveryPolicy.isRetryableNetworkError(IOException("unexpected end of stream")))
    }

    @Test
    fun ytDlpNetworkMessagesAreRetryable() {
        assertTrue(
            DownloadRecoveryPolicy.isRetryableNetworkError(
                RuntimeException("ERROR: Unable to download webpage: <urlopen error [Errno -3] Temporary failure in name resolution>")
            )
        )
        assertTrue(
            DownloadRecoveryPolicy.isRetryableNetworkError(
                RuntimeException("ERROR: Unable to download video data: The read operation timed out")
            )
        )
        assertTrue(
            DownloadRecoveryPolicy.isRetryableNetworkError(
                RuntimeException("ERROR: Unable to download webpage: [Errno 101] Network is unreachable")
            )
        )
    }

    @Test
    fun serverAndRateLimitErrorsAreRetryable() {
        assertTrue(DownloadRecoveryPolicy.isRetryableNetworkError(IllegalStateException("HTTP 503 connecting to stream")))
        assertTrue(DownloadRecoveryPolicy.isRetryableNetworkError(IllegalStateException("HTTP 429 Too Many Requests")))
        assertTrue(
            DownloadRecoveryPolicy.isRetryableNetworkError(
                RuntimeException("ERROR: Unable to download video data: HTTP Error 502: Bad Gateway")
            )
        )
    }

    @Test
    fun stallCachedResumeBudgetIsTwo() {
        assertEquals(2, DownloadRecoveryPolicy.MAX_STALL_CACHED_RESUMES)
    }

    @Test
    fun deadStreamAndCancellationAreNotRetriedAsNetworkErrors() {
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkError(CancellationException("paused")))
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkError(InterruptedException("paused")))
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkError(RuntimeException("Stream URL rejected (HTTP 403)")))
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkError(RuntimeException("ERROR: HTTP Error 403: Forbidden")))
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkError(IOException("HTTP 403 Forbidden")))
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkError(IOException("HTTP 410 Gone")))
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkError(IllegalStateException("Video unavailable")))
    }

    @Test
    fun deadStreamMessageIsDetectedBeforeNetworkMarkers() {
        assertTrue(DownloadRecoveryPolicy.isDeadStreamErrorMessage("HTTP Error 403: Forbidden"))
        assertFalse(DownloadRecoveryPolicy.isRetryableNetworkMessage("HTTP Error 403: Forbidden"))
        assertTrue(DownloadRecoveryPolicy.isRetryableNetworkMessage("Connection reset by peer"))
    }
}
