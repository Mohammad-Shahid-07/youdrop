package com.youdrop.app.core.preferences

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persisted, app-wide download defaults used to preselect every quality picker (native FAB,
 * injected card chips, shared links and playlists) and to build one-tap quick downloads.
 *
 * These are defaults only: any explicit pick in the quality picker still wins for that download
 * and is stored on the task itself, so changing a default never mutates queued work.
 */
data class DownloadDefaultsData(
    /**
     * Defaults mirror the 1DM YouTube userscript v4.6.1:
     * `{ res: 360, codec: 'AV1', acodec: 'Opus', audio: 'medium' }` with English subtitles on
     * and embedded as a soft subtitle stream inside the merged media file.
     */
    /** Preferred video height; script options are 2160/1440/1080/720/480/360/240/144. */
    val resolutionHeight: Int = 360,
    /** H.264, VP9 or AV1. */
    val videoCodec: String = "AV1",
    /** Audio codec filter: "any", "AAC" or "Opus". */
    val audioCodec: String = "Opus",
    /** Audio quality selector: "high", "128", "medium", "70" or "low". */
    val audioQuality: String = "medium",
    /** OFF, EMBED (soft subtitle stream inside the media file) or SIDECAR (.vtt file). */
    val subtitleMode: String = "EMBED",
    /** EN_MANUAL_AUTO (manual English then auto fallback) or EN_MANUAL_ONLY. */
    val subtitlePreference: String = "EN_MANUAL_AUTO",
    val embedChapters: Boolean = false,
    val numberPrefix: Boolean = false,
    /** Redownload action: ASK (show dialog), SAME (same resolution/options) or PICKER (open format picker). */
    val redownloadAction: String = "ASK",
    /** Show the compact native quick-download button on video/playlist pages. */
    val showQuickButton: Boolean = true,
    /** Injected card chip action: QUICK (defaults), PANEL (quality picker) or OFF. */
    val cardActionMode: String = "QUICK",
    /** Show a Download button on channel Videos/Shorts/Live tabs opening the channel batch panel. */
    val channelDownloaderEnabled: Boolean = false,
    /** When channel downloader is enabled, reuse its full panel for playlist pages too. */
    val useChannelPanelForPlaylists: Boolean = false,
    /** Default for channel/playlist picker: skip videos that are already active or completed. */
    val skipAlreadyQueued: Boolean = true,
    /** Default for channel/playlist picker: auto-scroll to load the whole list before queuing. */
    val autoLoadPlaylist: Boolean = true,
    /** When true, use the classic picker design; when false (default), use the Modern app-theme design. */
    val classicFormatPicker: Boolean = false
) {
    /** yt-dlp `--sub-langs` value derived from the preference (exact English codes, no wildcards). */
    val subtitleLanguages: String
        get() = com.youdrop.app.core.extractor.SubtitleTracks.ENGLISH_SUB_LANGS

    /** Whether automatic captions may be used when manual English subtitles are missing. */
    val writeAutoSubtitles: Boolean
        get() = subtitlePreference != "EN_MANUAL_ONLY"

    val embedSubtitles: Boolean
        get() = subtitleMode == "EMBED"

    val saveSubtitleFile: Boolean
        get() = subtitleMode == "SIDECAR"

    val wantsSubtitles: Boolean
        get() = subtitleMode == "EMBED" || subtitleMode == "SIDECAR"
}

object DownloadDefaults {

    private const val PREFS_NAME = "youdrop_download_defaults"
    private const val KEY_RESOLUTION = "resolution_height"
    private const val KEY_VIDEO_CODEC = "video_codec"
    private const val KEY_AUDIO_CODEC = "audio_codec"
    private const val KEY_AUDIO_QUALITY = "audio_quality"
    private const val KEY_SUBTITLE_MODE = "subtitle_mode"
    private const val KEY_SUBTITLE_PREFERENCE = "subtitle_preference"
    private const val KEY_EMBED_CHAPTERS = "embed_chapters"
    private const val KEY_NUMBER_PREFIX = "number_prefix"
    private const val KEY_REDOWNLOAD_ACTION = "redownload_action"
    private const val KEY_SHOW_QUICK_BUTTON = "show_quick_button"
    private const val KEY_CARD_ACTION_MODE = "card_action_mode"
    private const val KEY_CHANNEL_DOWNLOADER_ENABLED = "channel_downloader_enabled"
    private const val KEY_USE_CHANNEL_PANEL_FOR_PLAYLISTS = "use_channel_panel_for_playlists"
    private const val KEY_SKIP_ALREADY_QUEUED = "skip_already_queued"
    private const val KEY_AUTO_LOAD_PLAYLIST = "auto_load_playlist"
    private const val KEY_CLASSIC_FORMAT_PICKER = "classic_format_picker"

    const val SUBTITLE_MODE_OFF = "OFF"
    const val SUBTITLE_MODE_EMBED = "EMBED"
    const val SUBTITLE_MODE_SIDECAR = "SIDECAR"

    const val SUBTITLE_PREF_MANUAL_AUTO = "EN_MANUAL_AUTO"
    const val SUBTITLE_PREF_MANUAL_ONLY = "EN_MANUAL_ONLY"

    const val CARD_ACTION_QUICK = "QUICK"
    const val CARD_ACTION_PANEL = "PANEL"
    const val CARD_ACTION_OFF = "OFF"

    const val REDOWNLOAD_ASK = "ASK"
    const val REDOWNLOAD_SAME = "SAME"
    const val REDOWNLOAD_PICKER = "PICKER"

    const val AUDIO_CODEC_ANY = "any"
    const val AUDIO_CODEC_AAC = "AAC"
    const val AUDIO_CODEC_OPUS = "Opus"

    const val AUDIO_QUALITY_HIGH = "high"
    const val AUDIO_QUALITY_128 = "128"
    const val AUDIO_QUALITY_MEDIUM = "medium"
    const val AUDIO_QUALITY_70 = "70"
    const val AUDIO_QUALITY_LOW = "low"

    /** Script `q.res` options, in the exact order the userscript renders them. */
    val RESOLUTION_OPTIONS: List<Pair<Int, String>> = listOf(
        2160 to "2160p",
        1440 to "1440p",
        1080 to "1080p",
        720 to "720p",
        480 to "480p",
        360 to "360p",
        240 to "240p",
        144 to "144p"
    )

    /** Script `q.codec` options. */
    val VIDEO_CODEC_OPTIONS: List<String> = listOf("H.264", "VP9", "AV1")

    /** Script `q.acodec` options. */
    val AUDIO_CODEC_OPTIONS: List<Pair<String, String>> = listOf(
        AUDIO_CODEC_ANY to "Audio Format: Best Available",
        AUDIO_CODEC_AAC to "Audio Format: AAC (M4A)",
        AUDIO_CODEC_OPUS to "Audio Format: Opus (WebM)"
    )

    /** Script `q.audio` options. */
    val AUDIO_QUALITY_OPTIONS: List<Pair<String, String>> = listOf(
        AUDIO_QUALITY_HIGH to "Audio Bitrate: Highest (~130-160 Kbps)",
        AUDIO_QUALITY_128 to "Audio Bitrate: ~128 Kbps",
        AUDIO_QUALITY_MEDIUM to "Audio Bitrate: Medium",
        AUDIO_QUALITY_70 to "Audio Bitrate: ~70 Kbps",
        AUDIO_QUALITY_LOW to "Audio Bitrate: Lowest (~48 Kbps)"
    )

    val SUBTITLE_MODE_OPTIONS: List<Pair<String, String>> = listOf(
        SUBTITLE_MODE_OFF to "Off",
        SUBTITLE_MODE_EMBED to "Embed In File",
        SUBTITLE_MODE_SIDECAR to ".vtt Sidecar File"
    )

    val SUBTITLE_PREFERENCE_OPTIONS: List<Pair<String, String>> = listOf(
        SUBTITLE_PREF_MANUAL_AUTO to "English: Manual, Then Auto Fallback",
        SUBTITLE_PREF_MANUAL_ONLY to "English: Manual Only"
    )

    val CARD_ACTION_OPTIONS: List<Pair<String, String>> = listOf(
        CARD_ACTION_QUICK to "Quick (Default Settings)",
        CARD_ACTION_PANEL to "Panel (Quality Picker)",
        CARD_ACTION_OFF to "Off (No Card Button)"
    )

    val REDOWNLOAD_ACTION_OPTIONS: List<Pair<String, String>> = listOf(
        REDOWNLOAD_SAME to "Same Resolution",
        REDOWNLOAD_PICKER to "Open Format Picker",
        REDOWNLOAD_ASK to "Always Ask"
    )

    private val _defaults = MutableStateFlow(DownloadDefaultsData())
    val defaults: StateFlow<DownloadDefaultsData> = _defaults.asStateFlow()

    /** Last loaded snapshot for synchronous use by ViewModels/coordinators. */
    val current: DownloadDefaultsData
        get() = _defaults.value

    fun init(context: Context) {
        _defaults.value = read(context.applicationContext)
    }

    fun setResolution(context: Context, height: Int) = update(context, KEY_RESOLUTION, height)
    fun setVideoCodec(context: Context, codec: String) = update(context, KEY_VIDEO_CODEC, codec)
    fun setAudioCodec(context: Context, codec: String) = update(context, KEY_AUDIO_CODEC, codec)
    fun setAudioQuality(context: Context, quality: String) = update(context, KEY_AUDIO_QUALITY, quality)
    fun setSubtitleMode(context: Context, mode: String) = update(context, KEY_SUBTITLE_MODE, mode)
    fun setSubtitlePreference(context: Context, pref: String) = update(context, KEY_SUBTITLE_PREFERENCE, pref)
    fun setEmbedChapters(context: Context, enabled: Boolean) = update(context, KEY_EMBED_CHAPTERS, enabled)
    fun setNumberPrefix(context: Context, enabled: Boolean) = update(context, KEY_NUMBER_PREFIX, enabled)
    fun setRedownloadAction(context: Context, action: String) = update(context, KEY_REDOWNLOAD_ACTION, action)
    fun setShowQuickButton(context: Context, enabled: Boolean) = update(context, KEY_SHOW_QUICK_BUTTON, enabled)
    fun setCardActionMode(context: Context, mode: String) = update(context, KEY_CARD_ACTION_MODE, mode)
    fun setChannelDownloaderEnabled(context: Context, enabled: Boolean) = update(context, KEY_CHANNEL_DOWNLOADER_ENABLED, enabled)
    fun setUseChannelPanelForPlaylists(context: Context, enabled: Boolean) = update(context, KEY_USE_CHANNEL_PANEL_FOR_PLAYLISTS, enabled)
    fun setSkipAlreadyQueued(context: Context, enabled: Boolean) = update(context, KEY_SKIP_ALREADY_QUEUED, enabled)
    fun setAutoLoadPlaylist(context: Context, enabled: Boolean) = update(context, KEY_AUTO_LOAD_PLAYLIST, enabled)
    fun setClassicFormatPicker(context: Context, enabled: Boolean) = update(context, KEY_CLASSIC_FORMAT_PICKER, enabled)

    private fun update(context: Context, key: String, value: Any) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        when (value) {
            is Int -> editor.putInt(key, value)
            is Boolean -> editor.putBoolean(key, value)
            else -> editor.putString(key, value.toString())
        }
        editor.apply()
        _defaults.value = read(appContext)
    }

    private fun read(context: Context): DownloadDefaultsData {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val d = DownloadDefaultsData()
        val resolution = prefs.getInt(KEY_RESOLUTION, d.resolutionHeight)
            .takeIf { height -> RESOLUTION_OPTIONS.any { it.first == height } } ?: d.resolutionHeight
        val videoCodec = prefs.getString(KEY_VIDEO_CODEC, d.videoCodec)
            ?.takeIf { it in VIDEO_CODEC_OPTIONS } ?: d.videoCodec
        val audioCodec = prefs.getString(KEY_AUDIO_CODEC, d.audioCodec)
            ?.takeIf { codec -> AUDIO_CODEC_OPTIONS.any { it.first == codec } } ?: d.audioCodec
        val audioQuality = prefs.getString(KEY_AUDIO_QUALITY, d.audioQuality)
            ?.takeIf { quality -> AUDIO_QUALITY_OPTIONS.any { it.first == quality } } ?: d.audioQuality
        val subtitleMode = prefs.getString(KEY_SUBTITLE_MODE, d.subtitleMode)
            ?.takeIf { mode -> SUBTITLE_MODE_OPTIONS.any { it.first == mode } } ?: d.subtitleMode
        val subtitlePreference = prefs.getString(KEY_SUBTITLE_PREFERENCE, d.subtitlePreference)
            ?.takeIf { pref -> SUBTITLE_PREFERENCE_OPTIONS.any { it.first == pref } } ?: d.subtitlePreference
        val cardActionMode = prefs.getString(KEY_CARD_ACTION_MODE, d.cardActionMode)
            ?.takeIf { mode -> CARD_ACTION_OPTIONS.any { it.first == mode } } ?: d.cardActionMode
        val redownloadAction = prefs.getString(KEY_REDOWNLOAD_ACTION, d.redownloadAction)
            ?.takeIf { action -> REDOWNLOAD_ACTION_OPTIONS.any { it.first == action } } ?: d.redownloadAction
        return DownloadDefaultsData(
            resolutionHeight = resolution,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            audioQuality = audioQuality,
            subtitleMode = subtitleMode,
            subtitlePreference = subtitlePreference,
            embedChapters = prefs.getBoolean(KEY_EMBED_CHAPTERS, d.embedChapters),
            numberPrefix = prefs.getBoolean(KEY_NUMBER_PREFIX, d.numberPrefix),
            redownloadAction = redownloadAction,
            showQuickButton = prefs.getBoolean(KEY_SHOW_QUICK_BUTTON, d.showQuickButton),
            cardActionMode = cardActionMode,
            channelDownloaderEnabled = prefs.getBoolean(KEY_CHANNEL_DOWNLOADER_ENABLED, d.channelDownloaderEnabled),
            useChannelPanelForPlaylists = prefs.getBoolean(KEY_USE_CHANNEL_PANEL_FOR_PLAYLISTS, d.useChannelPanelForPlaylists),
            skipAlreadyQueued = prefs.getBoolean(KEY_SKIP_ALREADY_QUEUED, d.skipAlreadyQueued),
            autoLoadPlaylist = prefs.getBoolean(KEY_AUTO_LOAD_PLAYLIST, d.autoLoadPlaylist),
            classicFormatPicker = prefs.getBoolean(KEY_CLASSIC_FORMAT_PICKER, d.classicFormatPicker)
        )
    }
}
