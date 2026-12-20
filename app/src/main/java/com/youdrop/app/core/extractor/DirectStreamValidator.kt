package com.youdrop.app.core.extractor

import org.json.JSONObject
import java.net.URI

/**
 * Eligibility checks for direct googlevideo streams.
 *
 * Native playback/download engines may only use plain HTTPS googlevideo URLs with enough
 * remaining lifetime. HLS manifests (.m3u8) and signatureCipher-only formats must go to yt-dlp.
 */
object DirectStreamValidator {

    private const val EXPIRY_BUFFER_MS = 60_000L
    private val expirePattern = Regex("[?&]expire=(\\d+)")

    fun isEligibleUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (!url.startsWith("https://", ignoreCase = true)) return false
        if (url.contains("signatureCipher", ignoreCase = true)) return false
        if (url.contains(".m3u8", ignoreCase = true)) return false
        return try {
            val uri = URI(url)
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase() ?: return false
            if (host != "googlevideo.com" && !host.endsWith(".googlevideo.com")) return false
            val path = uri.path?.lowercase().orEmpty()
            if (path.contains("m3u8") || path.contains("/manifest/hls")) return false
            isNotExpired(url)
        } catch (_: Exception) {
            false
        }
    }

    fun isNotExpired(url: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (url.isNullOrBlank()) return false
        val expireSeconds = expirePattern.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: return true
        return expireSeconds * 1000L > nowMs + EXPIRY_BUFFER_MS
    }

    fun expiryRemainingSeconds(url: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        if (url.isNullOrBlank()) return null
        val expireSeconds = expirePattern.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: return null
        return expireSeconds - (nowMs / 1000L)
    }

    fun eligibilityReason(url: String?): String {
        if (url.isNullOrBlank()) return "missing URL"
        if (!url.startsWith("https://", ignoreCase = true)) return "not https"
        if (url.contains("signatureCipher", ignoreCase = true)) return "signatureCipher present"
        if (url.contains(".m3u8", ignoreCase = true)) return "HLS manifest (.m3u8)"
        return try {
            val uri = URI(url)
            val host = uri.host?.lowercase() ?: return "missing host"
            if (host != "googlevideo.com" && !host.endsWith(".googlevideo.com")) return "non-googlevideo host=$host"
            val path = uri.path?.lowercase().orEmpty()
            if (path.contains("m3u8") || path.contains("/manifest/hls")) return "HLS manifest path"
            val expireSeconds = expirePattern.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
            if (expireSeconds != null) {
                val remainingMs = expireSeconds * 1000L - System.currentTimeMillis()
                if (remainingMs <= EXPIRY_BUFFER_MS) return "expired or <60s remaining (${remainingMs / 1000L}s)"
            }
            "eligible"
        } catch (_: Exception) {
            "unparseable URL"
        }
    }

    /** Returns the plain HTTPS URL from a player format, rejecting encrypted/HLS formats. */
    fun directFormatUrl(format: JSONObject): String? {
        val raw = format.optString("url").takeIf { it.isNotBlank() } ?: return null
        return raw.takeIf { isEligibleUrl(it) }
    }

    fun directUrl(url: String?): String? = url?.takeIf { isEligibleUrl(it) }
}
