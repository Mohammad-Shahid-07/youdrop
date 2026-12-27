package com.youdrop.app.core.diagnostics

import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Redacted, timestamped diagnostics for downloads.
 *
 * Everything persisted and shared from the app goes through [formatAt] / [redact] so tokens,
 * signatures, PO Tokens and cookies never leave the device even if a caller accidentally includes
 * a URL or header in an event message.
 */
object DownloadDiagnostics {

    private val formatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
            .withZone(ZoneId.systemDefault())

    private val querySecretPattern = Regex(
        "(?i)(^|[?&;])(sig|lsig|signature|signaturecipher|n|cipher|sparams|pot|potoken|po_token|visitor_data|visitordata|authorization)=([^&;\\s\"']+)"
    )
    private val inlineSecretPattern = Regex(
        "(?i)\\b(po_token|poToken|pot|visitorData|visitor_data|signatureCipher|signature|sig|lsig|cipher|authorization)\\b\\s*[:=]\\s*([^\\s,;\"']+)"
    )
    private val cookiePattern = Regex("(?i)\\b(cookie|set-cookie)\\s*[:=]\\s*[^\\n]+")
    private val bearerPattern = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+")

    /**
     * Diagnostics routinely log presence flags next to secret-named fields, e.g.
     * `poToken=yes`, `visitorData=no`, `signatureCipher=true`. Those values are NOT secrets and
     * redacting them made the debug report useless (`poToken=<redacted>`). Only opaque values
     * are redacted now.
     */
    private val safeInlineValues = setOf(
        "yes", "no", "true", "false", "none", "null", "-", "unknown", "auto",
        "present", "missing", "ok", "fail", "failed", "success", "enabled", "disabled",
        "redacted", "<redacted>", "set", "unset", "empty"
    )

    private fun isSafeInlineValue(raw: String): Boolean {
        val normalized = raw.trim().trimEnd('.', ',', ';', ')', ']').lowercase(Locale.US)
        if (normalized.isEmpty()) return true
        if (normalized in safeInlineValues) return true
        if (normalized.startsWith("<") && normalized.endsWith(">")) return true
        return false
    }

    fun nowMillis(): Long = System.currentTimeMillis()

    /** [message] first, [tag] second: matches `format("...", tag = "worker")` call sites. */
    fun format(message: String, tag: String = "diag"): String =
        formatAt(System.currentTimeMillis(), tag, message)

    fun formatAt(timestampMs: Long, tag: String, message: String): String {
        val ts = formatter.format(Instant.ofEpochMilli(timestampMs))
        return "[$ts] [$tag] ${redact(message)}"
    }

    fun redact(raw: String): String {
        var text = raw
        text = cookiePattern.replace(text) { match ->
            val value = match.value.substringAfter(':', "").ifBlank { match.value.substringAfter('=', "") }
            if (isSafeInlineValue(value)) match.value else "${match.groupValues[1]}: <redacted>"
        }
        text = bearerPattern.replace(text, "Bearer <redacted>")
        text = querySecretPattern.replace(text) { match ->
            val prefix = match.groupValues[1]
            val key = match.groupValues[2]
            val value = match.groupValues[3]
            if (isSafeInlineValue(value)) "$prefix$key=$value" else "$prefix$key=<redacted>"
        }
        text = inlineSecretPattern.replace(text) { match ->
            val key = match.groupValues[1]
            val value = match.groupValues[2]
            if (isSafeInlineValue(value)) "$key=$value" else "$key=<redacted>"
        }
        return text
    }

    /**
     * Compact URL description safe for the debug export. Never emits signatures, tokens, or
     * visitor/session identifiers; keeps only host, path shape, safe delivery parameters and
     * the remaining expiry seconds so failed URL checks stay diagnosable.
     */
    fun describeUrl(url: String?): String {
        if (url.isNullOrBlank()) return "none"
        return try {
            val uri = URI(url)
            val host = uri.host ?: "unknown-host"
            val path = uri.path.orEmpty().take(80)
            val params = parseQuery(uri.rawQuery)
            val safe = buildList {
                params["c"]?.let { add("c=${redact(it)}") }
                params["itag"]?.let { add("itag=${redact(it)}") }
                params["mime"]?.let { add("mime=${redact(it)}") }
                params["clen"]?.let { add("clen=${redact(it)}") }
                params["expire"]?.toLongOrNull()?.let { expire ->
                    val remaining = expire - (System.currentTimeMillis() / 1000L)
                    add("expireIn=${remaining}s")
                }
                if (params.containsKey("signatureCipher")) add("signatureCipher=true")
                if (params.containsKey("sig")) add("hasSig=true")
                if (params.containsKey("n")) add("hasN=true")
            }
            if (safe.isEmpty()) "https://$host$path"
            else "https://$host$path (${safe.joinToString(", ")})"
        } catch (_: Exception) {
            "unparseable-url"
        }
    }

    /** Redacts common secret query params from an arbitrary URL while keeping host and safe params. */
    fun redactUrl(url: String?): String {
        if (url.isNullOrBlank()) return "none"
        return try {
            val uri = URI(url)
            val host = uri.host ?: "unknown-host"
            val scheme = uri.scheme ?: "https"
            val path = uri.path.orEmpty()
            val params = parseQuery(uri.rawQuery)
            if (params.isEmpty()) return "$scheme://$host$path"
            val safeKeys = setOf("c", "itag", "mime", "clen", "expire", "range", "dur", "file")
            val query = params.entries.joinToString("&") { (key, value) ->
                if (key.lowercase(Locale.US) in safeKeys) "$key=${redact(value)}"
                else "$key=<redacted>"
            }
            "$scheme://$host$path?$query"
        } catch (_: Exception) {
            redact(url)
        }
    }

    fun trimLog(lines: List<String>, maxLines: Int = 400): List<String> =
        if (lines.size <= maxLines) lines else lines.takeLast(maxLines)

    fun booleanLabel(value: Boolean): String = if (value) "yes" else "no"

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split("&").mapNotNull { pair ->
            if (pair.isBlank()) return@mapNotNull null
            val idx = pair.indexOf('=')
            if (idx <= 0) null else pair.substring(0, idx) to pair.substring(idx + 1)
        }.toMap()
    }
}
