package com.youdrop.app.core.episode

import java.text.Normalizer
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Turns a raw filename/title into a comparable title stem.
 *
 * Copied from PlayMe's `TitleNormalizer` so episode detection in YouDrop
 * matches PlayMe's behavior for SxxExx, Episode/EP, Part and trailing numbers.
 */
internal object TitleNormalizer {

    private val EXTENSION = Regex("\\.[A-Za-z0-9]{2,4}$")
    private val RELEASE_GROUP = Regex("\\s*-\\s*(?=[A-Za-z0-9@]*[A-Za-z@])[A-Za-z0-9@]{2,}$")
    /** Telegram/encoder handles such as `@AnimeChidori`. */
    private val AT_HANDLE = Regex("@[\\p{L}\\p{N}_.]+")
    private val BRACKETS = Regex("[\\[\\]{}()]")
    private val SEPARATORS = Regex("[._\\-–—:;,+/\\\\|]+")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}\\s]+")
    private val MULTISPACE = Regex("\\s+")
    private val YEAR = Regex("\\b(19\\d{2}|20\\d{2})\\b")

    /** Field separators such as `___`, `_-_`, ` - ` and `|`, but not single `_`. */
    private val STRONG_SEPARATORS = Regex(
        "\\s*(?:[._\\-–—|]{2,}|[|•])\\s*|\\s+[-–—]\\s+"
    )

    /**
     * A broadcast date embedded in an episode filename, e.g.
     * `17th September, 2019`. It is removed before the year is detected:
     * episode collections often span New Year, so otherwise `2019` and `2020`
     * become different series years and split one show in two.
     */
    private val DATE_PARTS = Regex(
        "\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+" +
            "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|" +
            "jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|" +
            "dec(?:ember)?)\\s*,?\\s*((?:19|20)\\d{2})\\b",
        RegexOption.IGNORE_CASE
    )

    private val MONTH_NUMBERS = mapOf(
        "jan" to 1, "january" to 1,
        "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12
    )

    /** Audio bitrate leftovers such as `61k` or `128kbps`. */
    private val BITRATE_TOKEN = Regex("^\\d{2,4}k(?:bps)?$", RegexOption.IGNORE_CASE)

    /** Upload filler that is not part of the show's name. */
    private val DISPLAY_FILLER = Regex(
        "\\b(?:full\\s+episode|full\\s+ep)\\b",
        RegexOption.IGNORE_CASE
    )

    private val COMPOUND_TAG_REGEX = Regex(
        "\\b(?:web[-.\\s]dl|blu[-.\\s]ray|hd[-.\\s]rip|web[-.\\s]rip|dvd[-.\\s]rip|bd[-.\\s]rip|br[-.\\s]rip)\\b",
        RegexOption.IGNORE_CASE
    )

    /** Compound tags must be collapsed before separators are turned into spaces. */
    private val COMPOUND_TAGS = listOf(
        "web-dl" to "webdl",
        "web dl" to "webdl",
        "blu-ray" to "bluray",
        "blu ray" to "bluray",
        "hd-rip" to "hdrip",
        "web-rip" to "webrip",
        "dvd-rip" to "dvdrip",
        "bd-rip" to "bdrip",
        "br-rip" to "brrip"
    )

    /**
     * Release/codec noise that never belongs to a title.
     * Kept deliberately conservative: stripping real words is worse than
     * leaving one tag in place, because it can merge unrelated shows.
     */
    private val TECHNICAL_TOKENS = setOf(
        "240p", "360p", "480p", "540p", "576p", "720p", "1080p", "1440p", "2160p", "4k", "8k",
        "uhd", "fhd", "hdr", "hdr10", "hdr10plus", "dv", "dolby", "atmos", "truehd",
        "x264", "x265", "h264", "h265", "hevc", "avc", "xvid", "divx", "10bit", "8bit",
        "aac", "ac3", "eac3", "dts", "ddp", "opus", "mp3", "flac", "2ch", "6ch", "8ch",
        "av1", "vp9",
        "web", "webdl", "webrip", "bluray", "brrip", "bdrip", "dvdrip", "hdtv", "pdtv",
        "hdcam", "camrip", "hdrip", "remux", "proper", "repack", "extended", "uncut",
        "remastered", "dubbed", "subbed", "dual", "yts", "yify", "rarbg", "psa", "evo", "ntb",
        "tigole", "qxr", "fgt", "subsplease", "erai", "horriblesubs",
        "amzn", "dsnp", "atvp", "hmax", "pcok", "itunes"
    )

    fun normalize(raw: String): NormalizedText {
        val dateLabel = extractDateLabel(raw)
        val lower = toComparableText(raw)
        val year = YEAR.find(lower)?.value?.toIntOrNull()
        val yearToken = year?.toString()
        val tokens = filterTokens(lower, yearToken)
        return NormalizedText(text = lower, tokens = tokens, year = year, dateLabel = dateLabel)
    }

    /** Air date such as `17 Sep 2019`, already formatted for the episode row. */
    fun extractDateLabel(raw: String): String? {
        val match = DATE_PARTS.find(raw) ?: return null
        val day = match.groupValues[1].toIntOrNull() ?: return null
        val month = MONTH_NUMBERS[match.groupValues[2].lowercase(Locale.ROOT)] ?: return null
        val year = match.groupValues[3].toIntOrNull() ?: return null
        return runCatching {
            LocalDate.of(year, month, day)
                .format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US))
        }.getOrNull()
    }

    /** Strips technical release tags and the detected year token from comparable text. */
    fun filterTokens(comparableText: String, yearToken: String?): List<String> =
        comparableText.split(' ')
            .filter {
                it.isNotEmpty() &&
                    it !in TECHNICAL_TOKENS &&
                    it != yearToken &&
                    !BITRATE_TOKEN.matches(it)
            }

    /**
     * Lowercase, separator-free version of the filename. Episode markers are
     * still present here — the parser removes them next.
     */
    fun toComparableText(raw: String): String {
        var text = raw.trim()
        text = EXTENSION.replace(text, "")
        text = DATE_PARTS.replace(text, " ")
        text = RELEASE_GROUP.replace(text, "")
        text = AT_HANDLE.replace(text, " ")
        // Styled Unicode (e.g. mathematical bold "𝗘𝗸_𝗗𝗶𝗻") must compare
        // equal to plain "Ek Din", or shared phrases split across files.
        text = Normalizer.normalize(text, Normalizer.Form.NFKC)
        var lower = text.lowercase(Locale.ROOT)
        COMPOUND_TAGS.forEach { (from, to) -> lower = lower.replace(from, to) }
        lower = BRACKETS.replace(lower, " ")
        lower = SEPARATORS.replace(lower, " ")
        lower = NON_WORD.replace(lower, " ")
        return MULTISPACE.replace(lower, " ").trim()
    }

    /**
     * Splits a filename into strong-separator-delimited phrase segments.
     * Single `_`, `-` or `.` stay inside a segment (they join words), while
     * `___`, `_-_`, ` - ` and `|` separate title, cast and quality fields.
     */
    fun toSegments(raw: String): List<String> {
        var text = raw.trim()
        text = EXTENSION.replace(text, "")
        text = DATE_PARTS.replace(text, " ")
        text = AT_HANDLE.replace(text, " ")
        text = STRONG_SEPARATORS.replace(text, "\u0000")
        return text.split('\u0000').map { it.trim() }.filter { it.isNotBlank() }
    }

    /**
     * Human-facing title with markers and technical tags stripped.
     * Original casing is preserved unless the filename was uniformly
     * lowercase/uppercase, in which case it is title-cased.
     */
    fun displayName(raw: String, markerTokens: Set<String>): String {
        var text = raw.trim()
        text = EXTENSION.replace(text, "")
        text = DATE_PARTS.replace(text, " ")
        text = DISPLAY_FILLER.replace(text, " ")
        text = RELEASE_GROUP.replace(text, "")
        text = AT_HANDLE.replace(text, " ")
        text = COMPOUND_TAG_REGEX.replace(text, " ")
        text = BRACKETS.replace(text, " ")
        text = SEPARATORS.replace(text, " ")
        text = NON_WORD.replace(text, " ")

        val kept = text.split(' ')
            .filter { it.isNotBlank() }
            .filter { token ->
                val lower = token.lowercase(Locale.ROOT)
                lower !in TECHNICAL_TOKENS &&
                    lower !in markerTokens &&
                    !BITRATE_TOKEN.matches(lower)
            }

        if (kept.isEmpty()) return raw.substringBeforeLast('.').ifBlank { raw }

        val allLower = kept.all { it == it.lowercase(Locale.ROOT) }
        val allUpper = kept.all { it == it.uppercase(Locale.ROOT) }
        val joined = kept.joinToString(" ").trim()

        return when {
            allLower -> joined.split(' ').joinToString(" ") { word ->
                word.replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
            allUpper -> joined.split(' ').joinToString(" ") { word ->
                word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
            else -> joined
        }
    }
}

internal data class NormalizedText(
    val text: String,
    val tokens: List<String>,
    val year: Int?,
    val dateLabel: String? = null
)
