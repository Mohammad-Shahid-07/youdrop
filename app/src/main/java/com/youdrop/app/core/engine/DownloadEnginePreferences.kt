package com.youdrop.app.core.engine

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * Global app-wide selection of the yt-dlp download strategy used for every task.
 *
 * There is deliberately no per-download engine prompt: every task reads this single persisted
 * preference. FAST is the default: yt-dlp with 8 concurrent fragments (-N 8) for maximum
 * throughput. COMPATIBILITY uses a single-connection yt-dlp transfer (-N 1), which is slower
 * but avoids parallel-range throttling and edge cases on restrictive networks.
 *
 * Both modes let yt-dlp choose its own current default YouTube clients (no hardcoded player
 * client overrides). If the public attempt fails, an authenticated fallback retries with the
 * live WebView cookies, visitorData, and client-scoped PO Token.
 */
enum class DownloadEngineMode(val displayName: String) {
    FAST("Fast"),
    COMPATIBILITY("Compatibility")
}

object DownloadEnginePreferences {

    private const val PREFS_NAME = "youdrop_download_engine_prefs"
    private const val KEY_MODE = "download_engine_mode"

    private val _mode = MutableStateFlow(DownloadEngineMode.FAST)
    val mode: StateFlow<DownloadEngineMode> = _mode.asStateFlow()

    fun init(context: Context) {
        _mode.value = read(context)
    }

    fun getMode(context: Context): DownloadEngineMode = read(context)

    fun setMode(context: Context, mode: DownloadEngineMode) {
        _mode.value = mode
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, mode.name)
            .apply()
        Timber.i("DownloadEnginePreferences: primary engine set to %s", mode.name)
    }

    private fun read(context: Context): DownloadEngineMode {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MODE, DownloadEngineMode.FAST.name)
        return runCatching { DownloadEngineMode.valueOf(raw.orEmpty()) }
            .getOrDefault(DownloadEngineMode.FAST)
    }
}
