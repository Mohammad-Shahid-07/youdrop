package com.youdrop.app.ui.modal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.youdrop.app.core.diagnostics.DownloadDiagnostics
import com.youdrop.app.core.extractor.AudioQualityOption
import com.youdrop.app.core.extractor.BatchPlaylistItem
import com.youdrop.app.core.extractor.DownloadRequestSpec
import com.youdrop.app.core.extractor.DualEngineMetadataResolver
import com.youdrop.app.core.extractor.FormatSelectorBuilder
import com.youdrop.app.core.extractor.ResolvedMediaInfo
import com.youdrop.app.core.extractor.SubtitleTracks
import com.youdrop.app.core.extractor.sortedForPicker
import com.youdrop.app.core.extractor.VideoQualityOption
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.core.webview.DownloadTriggerPayload
import com.youdrop.app.core.webview.WebViewSessionManager
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

sealed interface QualityPickerUiState {
    data class Loading(val payload: DownloadTriggerPayload) : QualityPickerUiState
    data class Success(
        val mediaInfo: ResolvedMediaInfo,
        val isAudioOnlyTab: Boolean = false,
        val selectedVideoHeight: Int = 360,
        val selectedVideoOption: VideoQualityOption? = null,
        val selectedAudioExtension: String = "m4a",
        val selectedAudioBitrateKbps: Int = 0,
        /** Exact concrete audio-only stream (track + container + bitrate) chosen for the Audio tab. */
        val selectedAudioStreamKey: String? = null,
        /** Exact audio stream key (track + container + bitrate) to mux with video; null = automatic. */
        val selectedMergeAudioStreamKey: String? = null,
        /** Playlist-wide video codec preference: H.264, VP9 or AV1 (mirrors script q.codec). */
        val batchVideoCodec: String = "AV1",
        /** Playlist-wide audio codec preference: any, AAC or Opus (mirrors script q.acodec). */
        val batchAudioCodec: String = "Opus",
        /** Playlist-wide audio quality preference: high, 128, medium, 70 or low (script q.audio). */
        val batchAudioQuality: String = "medium",
        val enableAria2cTurbo: Boolean = false,
        val selectedBatchUrls: Set<String> = emptySet(),
        val orderedBatchItems: List<BatchPlaylistItem> = emptyList(),
        val batchRangeText: String = "",
        val batchRangeError: String? = null,
        val addNumberPrefix: Boolean = false,
        val cutSponsor: Boolean = false,
        val embedSubtitles: Boolean = true,
        /** Save validated WebVTT sidecar file(s) next to the media instead of embedding. */
        val saveSubtitleFile: Boolean = false,
        /** Allow automatic English captions when manual English subtitles are missing. */
        val writeAutoSubtitles: Boolean = true,
        /** yt-dlp `--sub-langs` filter captured from defaults (exact English codes, no wildcards). */
        val subtitleLanguages: String = SubtitleTracks.ENGLISH_SUB_LANGS,
        val embedChapters: Boolean = false,
        val selectedDownloadFolder: String = "Download/YouDrop"
    ) : QualityPickerUiState {

        /**
         * The exact audio stream that will be muxed into the output. Single source of truth for
         * both the picker's size labels and [QualityPickerViewModel.buildDownloadRequestSpec], so
         * what the user sees can never disagree with what gets queued.
         */
        val effectiveMergeAudio: AudioQualityOption?
            get() = if (isAudioOnlyTab) null else resolveMergeAudio(mediaInfo, this, selectedVideoOption)

        /** Concrete stream selected on the Audio-only tab. */
        val effectiveAudioOnlyStream: AudioQualityOption?
            get() {
                val options = mediaInfo.audioOptions
                selectedAudioStreamKey?.let { key ->
                    options.firstOrNull { it.streamKey == key }?.let { return it }
                }
                options.firstOrNull {
                    it.extension.equals(selectedAudioExtension, ignoreCase = true) &&
                        (selectedAudioBitrateKbps <= 0 || it.bitrateKbps == selectedAudioBitrateKbps)
                }?.let { return it }
                options.firstOrNull { it.bitrateKbps == selectedAudioBitrateKbps }?.let { return it }
                return options.firstOrNull()
            }

        /** Container of the finished file, derived from the video + audio pair. */
        val effectiveOutputContainer: String
            get() = when {
                isAudioOnlyTab -> effectiveAudioOnlyStream?.extension ?: selectedAudioExtension
                mediaInfo is ResolvedMediaInfo.PlaylistOrChannel ->
                    resolveBatchContainer(batchVideoCodec, batchAudioCodec)
                else -> resolveOutputContainer(selectedVideoOption, effectiveMergeAudio)
            }

        /**
         * Real size of the finished file: video stream + the audio stream the user actually picked.
         * Progressive (pre-muxed) formats already contain their audio, so they are used as-is.
         */
        val mergedSizeBytes: Long
            get() = mergedVideoAudioBytes(selectedVideoOption, effectiveMergeAudio)
    }
    data class Error(val message: String) : QualityPickerUiState
}

class QualityPickerViewModel : ViewModel() {

    private val _uiState = MutableStateFlow<QualityPickerUiState?>(null)
    val uiState: StateFlow<QualityPickerUiState?> = _uiState.asStateFlow()

    private data class CachedResolution(
        val resolved: ResolvedMediaInfo,
        val storedAtMillis: Long
    )

    private val resolutionCache = ConcurrentHashMap<String, CachedResolution>()

    /** Per-URL picker drafts preserved across close/reopen until the WebView page reloads. */
    private val draftStates = ConcurrentHashMap<String, QualityPickerUiState.Success>()

    /** Last seen number-prefix default so changes apply even when reopening a cached draft. */
    private var lastNumberPrefixDefault: Boolean? = null

    /** Bumped on every load(); stale resolve coroutines are ignored so a refresh can supersede them. */
    private var loadGeneration = 0

    /** URLs with an in-flight one-tap quick download; prevents double-enqueue from rapid taps. */
    private val quickInFlight = ConcurrentHashMap.newKeySet<String>()

    fun load(payload: DownloadTriggerPayload) {
        val generation = ++loadGeneration

        // 5-minute memoization: reopening the picker for the same URL (videos and playlists),
        // including accidental dismissals, must not re-run the resolver or re-fire its requests.
        val cached = cacheLookup(payload.url)
        if (cached != null) {
            Timber.d("QualityPickerViewModel: cache hit for %s", payload.url)
            _uiState.value = buildSuccessStateWithDraft(payload.url, cached)
            return
        }

        _uiState.value = QualityPickerUiState.Loading(payload)
        viewModelScope.launch {
            try {
                val resolved = DualEngineMetadataResolver.resolve(payload)
                if (generation != loadGeneration) return@launch // superseded by a newer load
                cacheStore(payload.url, resolved)
                _uiState.value = buildSuccessStateWithDraft(payload.url, resolved)
            } catch (e: Exception) {
                if (generation != loadGeneration) return@launch
                Timber.e(e, "Error resolving formats for %s", payload.url)
                _uiState.value = QualityPickerUiState.Error("Failed to parse quality formats: ${e.message}")
            }
        }
    }

    private fun buildSuccessStateWithDraft(
        url: String,
        resolved: ResolvedMediaInfo
    ): QualityPickerUiState.Success {
        val defaults = DownloadDefaults.current
        val prefixDefaultChanged = lastNumberPrefixDefault != null &&
            lastNumberPrefixDefault != defaults.numberPrefix
        lastNumberPrefixDefault = defaults.numberPrefix
        val draft = draftStates[url] ?: draftStates[resolved.url]
        if (draft == null) {
            val fresh = buildSuccessState(resolved)
            return if (prefixDefaultChanged) {
                fresh.copy(addNumberPrefix = defaults.numberPrefix)
            } else {
                fresh
            }
        }
        val matchedVideo = draft.selectedVideoOption?.let { prev ->
            resolved.videoOptions.firstOrNull {
                it.height == prev.height && it.vcodec == prev.vcodec && it.container == prev.container
            }
        } ?: resolved.videoOptions.firstOrNull { it.height == draft.selectedVideoHeight }
            ?: resolved.videoOptions.firstOrNull()
        val matchedAudioKey = draft.selectedAudioStreamKey?.takeIf { key ->
            resolved.audioOptions.any { it.streamKey == key }
        }
        val matchedMergeKey = draft.selectedMergeAudioStreamKey?.takeIf { key ->
            resolved.audioOptions.any { it.streamKey == key }
        }
        val isBatch = resolved is ResolvedMediaInfo.PlaylistOrChannel
        val freshBatchItems = if (isBatch) resolved.items else emptyList()
        val restoredOrder = if (isBatch && draft.orderedBatchItems.isNotEmpty()) {
            val freshByUrl = freshBatchItems.associateBy { it.url }
            val kept = draft.orderedBatchItems.mapNotNull { freshByUrl[it.url] }
            val added = freshBatchItems.filterNot { f -> kept.any { it.url == f.url } }
            kept + added
        } else freshBatchItems
        val validBatchUrls = if (isBatch) {
            draft.selectedBatchUrls.intersect(restoredOrder.map { it.url }.toSet())
        } else emptySet()
        val restored = draft.copy(
            mediaInfo = resolved,
            selectedVideoOption = matchedVideo,
            selectedAudioStreamKey = matchedAudioKey,
            selectedMergeAudioStreamKey = matchedMergeKey,
            orderedBatchItems = restoredOrder,
            selectedBatchUrls = validBatchUrls
        )
        return if (prefixDefaultChanged) {
            restored.copy(addNumberPrefix = defaults.numberPrefix)
        } else {
            restored
        }
    }

    /** Clears saved picker drafts and cached resolutions when the user refreshes/reloads the page. */
    fun clearDraftsOnPageRefresh() {
        draftStates.clear()
        resolutionCache.clear()
    }

    private fun buildSuccessState(resolved: ResolvedMediaInfo): QualityPickerUiState.Success {
        val defaults = DownloadDefaults.current

        // Mirror the userscript defaults exactly: chooseVideo prefers adaptive (video-only)
        // streams and falls back to the full list; chooseAudio filters default/original first.
        val videoOnlyCandidates = resolved.videoOptions.filter { !it.isMuxed }
        val videoPool = videoOnlyCandidates.ifEmpty { resolved.videoOptions }
        val defaultVideoOption = chooseVideo(videoPool, defaults.resolutionHeight, defaults.videoCodec)
            ?: resolved.videoOptions.firstOrNull()

        val defaultAudio = chooseAudio(resolved.audioOptions, defaults.audioCodec, defaults.audioQuality)
            ?: resolved.audioOptions.firstOrNull()

        val playlistItems = (resolved as? ResolvedMediaInfo.PlaylistOrChannel)?.items ?: emptyList()
        val allBatchUrls = playlistItems.map { it.url }.toSet()

        val embedSubs = defaults.subtitleMode == DownloadDefaults.SUBTITLE_MODE_EMBED
        val saveSubs = defaults.subtitleMode == DownloadDefaults.SUBTITLE_MODE_SIDECAR

        val fallbackAudioExt = when (defaults.audioCodec.trim().uppercase()) {
            "AAC" -> "m4a"
            "OPUS" -> "opus"
            else -> defaultAudio?.extension ?: "m4a"
        }

        return QualityPickerUiState.Success(
            mediaInfo = resolved,
            isAudioOnlyTab = false,
            selectedVideoHeight = defaultVideoOption?.height ?: defaults.resolutionHeight,
            selectedVideoOption = defaultVideoOption,
            selectedAudioExtension = defaultAudio?.extension ?: fallbackAudioExt,
            selectedAudioBitrateKbps = defaultAudio?.bitrateKbps ?: 0,
            selectedAudioStreamKey = defaultAudio?.streamKey,
            selectedMergeAudioStreamKey = defaultAudio?.streamKey,
            batchVideoCodec = defaults.videoCodec,
            batchAudioCodec = defaults.audioCodec,
            batchAudioQuality = defaults.audioQuality,
            enableAria2cTurbo = false,
            selectedBatchUrls = allBatchUrls,
            orderedBatchItems = playlistItems,
            addNumberPrefix = defaults.numberPrefix,
            cutSponsor = false,
            embedSubtitles = embedSubs,
            saveSubtitleFile = saveSubs,
            writeAutoSubtitles = defaults.writeAutoSubtitles,
            subtitleLanguages = defaults.subtitleLanguages,
            embedChapters = defaults.embedChapters
        )
    }

    /**
     * Resolves formats without opening the picker and synthesizes the request using persisted
     * defaults. Used by one-tap quick download (native FAB and injected card chips in Quick mode).
     */
    fun prepareQuickDownload(payload: DownloadTriggerPayload, onResult: (Result<DownloadRequestSpec>) -> Unit) {
        val url = payload.url
        if (!quickInFlight.add(url)) return
        fun finish(result: Result<DownloadRequestSpec>) {
            quickInFlight.remove(url)
            onResult(result)
        }
        val cached = cacheLookup(url)
        if (cached != null) {
            val spec = buildSpecFromState(buildSuccessState(cached))
            if (spec != null) finish(Result.success(spec))
            else finish(Result.failure(IllegalStateException("Could not prepare quick download")))
            return
        }
        viewModelScope.launch {
            try {
                val resolved = DualEngineMetadataResolver.resolve(payload)
                cacheStore(url, resolved)
                val spec = buildSpecFromState(buildSuccessState(resolved))
                if (spec != null) finish(Result.success(spec))
                else finish(Result.failure(IllegalStateException("Could not prepare quick download")))
            } catch (e: Exception) {
                Timber.e(e, "Quick download resolve failed for %s", url)
                finish(Result.failure(e))
            }
        }
    }

    private fun cacheLookup(url: String): ResolvedMediaInfo? {
        val entry = resolutionCache[url] ?: return null
        if (System.currentTimeMillis() - entry.storedAtMillis > CACHE_TTL_MS) {
            resolutionCache.remove(url)
            return null
        }
        return entry.resolved
    }

    private fun cacheStore(url: String, resolved: ResolvedMediaInfo) {
        val now = System.currentTimeMillis()
        resolutionCache[url] = CachedResolution(resolved, now)
        // Opportunistic prune keeps the map tiny (one entry per recently opened media URL).
        val iterator = resolutionCache.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value.storedAtMillis > CACHE_TTL_MS) iterator.remove()
        }
    }

    fun selectTab(isAudioOnly: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val updatedFolder = if (isAudioOnly && current.selectedDownloadFolder == "Download/YouDrop") {
            "Music/YouDrop"
        } else if (!isAudioOnly && current.selectedDownloadFolder == "Music/YouDrop") {
            "Download/YouDrop"
        } else {
            current.selectedDownloadFolder
        }
        _uiState.value = current.copy(
            isAudioOnlyTab = isAudioOnly,
            selectedDownloadFolder = updatedFolder
        )
    }

    fun setDownloadFolder(folder: String) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(selectedDownloadFolder = folder)
    }

    fun selectVideoHeight(height: Int) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val currentCodec = current.selectedVideoOption?.vcodec
        val defaultCodec = DownloadDefaults.current.videoCodec
        val bestOption = current.mediaInfo.videoOptions.firstOrNull {
            it.height == height && !it.isMuxed && currentCodec != null && codecMatches(it.vcodec, currentCodec)
        } ?: current.mediaInfo.videoOptions.firstOrNull {
            it.height == height && !it.isMuxed && codecMatches(it.vcodec, defaultCodec)
        } ?: current.mediaInfo.videoOptions.firstOrNull {
            it.height == height && currentCodec != null && codecMatches(it.vcodec, currentCodec)
        } ?: current.mediaInfo.videoOptions.firstOrNull { it.height == height }
        _uiState.value = current.copy(
            selectedVideoHeight = height,
            selectedVideoOption = bestOption
        )
    }

    fun selectVideoVariant(option: VideoQualityOption) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(
            selectedVideoHeight = option.height,
            selectedVideoOption = option
        )
    }

    fun selectAudio(extension: String, bitrate: Int) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val match = current.mediaInfo.audioOptions.firstOrNull {
            it.extension.equals(extension, ignoreCase = true) && it.bitrateKbps == bitrate
        }
        _uiState.value = current.copy(
            selectedAudioExtension = extension,
            selectedAudioBitrateKbps = bitrate,
            selectedAudioStreamKey = match?.streamKey
        )
    }

    fun selectAudioStream(stream: AudioQualityOption) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(
            selectedAudioExtension = stream.extension,
            selectedAudioBitrateKbps = stream.bitrateKbps,
            selectedAudioStreamKey = stream.streamKey
        )
    }

    fun selectAudioStreamByKey(streamKey: String) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val stream = current.mediaInfo.audioOptions.firstOrNull { it.streamKey == streamKey } ?: return
        selectAudioStream(stream)
    }

    fun selectMergeAudioStream(streamKey: String?) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(selectedMergeAudioStreamKey = streamKey)
    }

    fun selectBatchVideoCodec(codec: String) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(batchVideoCodec = codec)
    }

    fun selectBatchAudioCodec(codec: String) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(batchAudioCodec = codec)
    }

    /** Kept as an alias so older callers keep compiling while the UI migrates to selectBatchAudioCodec. */
    fun selectBatchMergeAudioExtension(extension: String) = selectBatchAudioCodec(extension)

    fun selectBatchAudioQuality(quality: String) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(batchAudioQuality = quality)
    }

    fun toggleAria2c(enabled: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(enableAria2cTurbo = enabled)
    }

    fun toggleBatchItem(url: String) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val updated = current.selectedBatchUrls.toMutableSet()
        if (updated.contains(url)) updated.remove(url) else updated.add(url)
        _uiState.value = current.copy(
            selectedBatchUrls = updated,
            batchRangeText = "",
            batchRangeError = null
        )
    }

    fun toggleSelectAllBatch(selectAll: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val allUrls = if (current.mediaInfo is ResolvedMediaInfo.PlaylistOrChannel) {
            current.orderedBatchItems.map { it.url }.toSet()
        } else emptySet()

        _uiState.value = current.copy(
            selectedBatchUrls = if (selectAll) allUrls else emptySet(),
            batchRangeText = "",
            batchRangeError = null
        )
    }

    /**
     * Parses playlist range syntax (`1`, `1-5`, `1, 3, 5-8`; blank = all) and applies it
     * directly to [QualityPickerUiState.Success.selectedBatchUrls].
     */
    fun updateBatchRange(raw: String) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val items = current.orderedBatchItems
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            _uiState.value = current.copy(
                selectedBatchUrls = items.map { it.url }.toSet(),
                batchRangeText = raw,
                batchRangeError = null
            )
            return
        }
        val (indices, err) = parseBatchRange(trimmed, items.size)
        if (err != null || indices == null) {
            _uiState.value = current.copy(batchRangeText = raw, batchRangeError = err)
            return
        }
        val selected = indices.mapNotNull { idx -> items.getOrNull(idx - 1)?.url }.toSet()
        _uiState.value = current.copy(
            selectedBatchUrls = selected,
            batchRangeText = raw,
            batchRangeError = null
        )
    }

    internal fun parseBatchRange(input: String, maxIndex: Int): Pair<Set<Int>?, String?> =
        parseBatchRangeSpec(input, maxIndex)

    fun toggleNumberPrefix(enabled: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(addNumberPrefix = enabled)
    }

    fun moveBatchItem(fromIndex: Int, toIndex: Int) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        val list = current.orderedBatchItems.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        _uiState.value = current.copy(
            orderedBatchItems = list,
            batchRangeText = "",
            batchRangeError = null
        )
    }

    fun moveBatchItemUp(index: Int) {
        if (index > 0) moveBatchItem(index, index - 1)
    }

    fun moveBatchItemDown(index: Int) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        if (index < current.orderedBatchItems.size - 1) moveBatchItem(index, index + 1)
    }

    fun toggleCutSponsor(enabled: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(cutSponsor = enabled)
    }

    fun toggleEmbedSubtitles(enabled: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(
            embedSubtitles = enabled,
            saveSubtitleFile = if (enabled) false else current.saveSubtitleFile
        )
    }

    fun toggleSaveSubtitleFile(enabled: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(
            saveSubtitleFile = enabled,
            embedSubtitles = if (enabled) false else current.embedSubtitles
        )
    }

    fun toggleSubtitleAutoFallback(enabled: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(
            writeAutoSubtitles = enabled,
            subtitleLanguages = if (enabled) SubtitleTracks.ENGLISH_SUB_LANGS else "en"
        )
    }

    fun toggleEmbedChapters(enabled: Boolean) {
        val current = _uiState.value as? QualityPickerUiState.Success ?: return
        _uiState.value = current.copy(embedChapters = enabled)
    }

    fun dismiss() {
        // Persist the user's current choices so reopening without a page refresh restores them.
        val current = _uiState.value as? QualityPickerUiState.Success
        if (current != null) {
            draftStates[current.mediaInfo.url] = current
        }
        // Invalidate any in-flight resolve so a late result can neither re-open the closed sheet
        // nor overwrite a newer interaction.
        loadGeneration++
        _uiState.value = null
    }

    /**
     * Synthesizes the final DownloadRequestSpec to be handed to Room DB & WorkManager.
     */
    fun buildDownloadRequestSpec(): DownloadRequestSpec? {
        val state = _uiState.value as? QualityPickerUiState.Success ?: return null
        return buildSpecFromState(state)
    }

    private fun buildSpecFromState(state: QualityPickerUiState.Success): DownloadRequestSpec? {
        val info = state.mediaInfo

        val isAudio = state.isAudioOnlyTab
        val isBatch = info is ResolvedMediaInfo.PlaylistOrChannel
        val chosenVideo = state.selectedVideoOption
            ?: info.videoOptions.firstOrNull { it.height == state.selectedVideoHeight }
            ?: info.videoOptions.firstOrNull()

        // The muxed audio stream is chosen independently from the Audio tab selection.
        val mergeAudio = if (isAudio) null else state.effectiveMergeAudio
        val explicitAudioPick = !isAudio && !isBatch && state.selectedMergeAudioStreamKey != null
        val mergeAudioLanguage = if (!isBatch && !isAudio) mergeAudio?.audioLanguage else null
        val mergeAudioBitrate = when {
            isBatch || isAudio -> null
            explicitAudioPick -> mergeAudio?.bitrateKbps
            else -> null
        }
        val mergeAudioPreference = when {
            isBatch -> scriptAudioCodecToBuilder(state.batchAudioCodec)
            else -> when (mergeAudio?.extension?.lowercase()) {
                "opus" -> "Opus"
                "m4a" -> "M4A"
                else -> "Auto"
            }
        }
        val batchAudioBitrateKbps = if (isBatch) {
            batchAudioQualityToBitrateCap(state.batchAudioQuality)
        } else null

        val formatSelector = when {
            isAudio -> FormatSelectorBuilder.buildAudioSelector(
                state.effectiveAudioOnlyStream?.extension ?: state.selectedAudioExtension,
                state.effectiveAudioOnlyStream?.bitrateKbps?.takeIf { it > 0 }
                    ?: state.selectedAudioBitrateKbps.takeIf { it > 0 }
            )
            isBatch -> FormatSelectorBuilder.buildVideoSelector(
                state.selectedVideoHeight,
                state.batchVideoCodec,
                mergeAudioPreference,
                null,
                batchAudioBitrateKbps
            )
            else -> FormatSelectorBuilder.buildVideoSelector(
                chosenVideo?.height ?: state.selectedVideoHeight,
                chosenVideo?.vcodec ?: state.batchVideoCodec,
                mergeAudioPreference,
                mergeAudioLanguage,
                mergeAudioBitrate
            )
        }

        val chosenAudio = if (isAudio) state.effectiveAudioOnlyStream else null

        val ext = when {
            isAudio -> chosenAudio?.extension ?: state.selectedAudioExtension
            isBatch -> resolveBatchContainer(state.batchVideoCodec, state.batchAudioCodec)
            else -> resolveOutputContainer(chosenVideo, mergeAudio)
        }

        if (isBatch && state.selectedBatchUrls.isEmpty()) {
            return null
        }

        val rawSelectedItems = if (isBatch) {
            state.orderedBatchItems.filter { state.selectedBatchUrls.contains(it.url) }
        } else emptyList()

        val totalSelectedDuration = if (isBatch) {
            resolveBatchDurationSeconds(rawSelectedItems, state.orderedBatchItems)
        } else {
            info.durationSeconds.takeIf { it > 0 } ?: 180L
        }

        val selectedSize = if (!isBatch) {
            if (isAudio) {
                chosenAudio?.estimatedBytes?.takeIf { it > 0L } ?: 0L
            } else {
                val videoBytes = chosenVideo?.videoOnlyBytes?.takeIf { it > 0L }
                if (chosenVideo?.isMuxed == true || videoBytes == null) {
                    chosenVideo?.estimatedTotalBytes?.takeIf { it > 0L } ?: 0L
                } else {
                    videoBytes + (mergeAudio?.estimatedBytes ?: chosenVideo.audioStreamBytes)
                }
            }
        } else {
            // Same estimate the picker shows on its CTA, so the queued task and the sheet agree.
            estimateBatchSize(
                height = state.selectedVideoHeight,
                durationSeconds = totalSelectedDuration,
                videoCodec = state.batchVideoCodec,
                audioCodec = state.batchAudioCodec,
                audioQuality = state.batchAudioQuality
            ).totalBytes
        }

        val batchItems = if (state.addNumberPrefix) {
            rawSelectedItems.mapIndexed { index, item ->
                val prefix = String.format("%02d - ", index + 1)
                val cleanTitle = if (item.title.matches(Regex("""^\d{1,3}\s*[-.]\s*.*"""))) {
                    item.title.replace(Regex("""^\d{1,3}\s*[-.]\s*"""), "")
                } else item.title
                item.copy(title = "$prefix$cleanTitle")
            }
        } else {
            rawSelectedItems
        }

        val batchUrls = batchItems.map { it.url }

        val singleSponsors = (info as? ResolvedMediaInfo.SingleVideo)?.sponsorSegments ?: emptyList()

        val vid = DualEngineMetadataResolver.extractVideoId(info.url)
        val cleanUrl = DualEngineMetadataResolver.sanitizeMediaUrl(info.url)
        val thumb = info.thumbnailUrl?.takeIf { it.isNotBlank() } ?: vid?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

        val mergeAudioUrl = mergeAudio?.directStreamUrl
            ?: chosenVideo?.matchedAudioStreamUrl

        val directVideoClientKey = if (!isAudio) chosenVideo?.clientKey else null
        val directVideoFormatId = if (!isAudio) chosenVideo?.formatId else null
        val directVideoContainer = if (!isAudio) chosenVideo?.container else null
        val directVideoCodec = if (!isAudio) chosenVideo?.vcodec else null

        val matchedAudioClientKey = mergeAudio?.clientKey ?: chosenVideo?.matchedAudioClientKey
        val matchedAudioFormatId = mergeAudio?.formatId ?: chosenVideo?.matchedAudioFormatId
        val matchedAudioContainer = mergeAudio?.container ?: chosenVideo?.matchedAudioContainer
        val matchedAudioCodec = mergeAudio?.acodec ?: chosenVideo?.matchedAudioCodec

        val directAudioClientKey = when {
            isAudio -> chosenAudio?.clientKey
            chosenVideo?.isMuxed == true -> null
            else -> matchedAudioClientKey
        }
        val directAudioFormatId = when {
            isAudio -> chosenAudio?.formatId
            chosenVideo?.isMuxed == true -> null
            else -> matchedAudioFormatId
        }
        val directAudioContainer = when {
            isAudio -> chosenAudio?.container
            chosenVideo?.isMuxed == true -> null
            else -> matchedAudioContainer
        }
        val directAudioCodec = when {
            isAudio -> chosenAudio?.acodec
            chosenVideo?.isMuxed == true -> null
            else -> matchedAudioCodec
        }

        val wantsSubtitles = !isAudio && (state.embedSubtitles || state.saveSubtitleFile)
        val pickedSubtitle = if (wantsSubtitles) {
            SubtitleTracks.pickEnglish(info.subtitleTracks, state.writeAutoSubtitles)
        } else null
        val subtitleUrl = pickedSubtitle?.baseUrl?.let { SubtitleTracks.normalizeVttUrl(it) ?: it }
        val subtitleLanguage = pickedSubtitle?.languageCode
        val subtitleIsAuto = pickedSubtitle?.isAutoGenerated ?: false

        val batchMergeAudioExtension = when {
            !isBatch -> null
            state.batchAudioCodec.equals(DownloadDefaults.AUDIO_CODEC_OPUS, ignoreCase = true) -> "opus"
            state.batchAudioCodec.equals(DownloadDefaults.AUDIO_CODEC_AAC, ignoreCase = true) -> "m4a"
            else -> null
        }

        return DownloadRequestSpec(
            url = cleanUrl,
            title = info.title,
            author = (info as? ResolvedMediaInfo.SingleVideo)?.author ?: "YouTube",
            thumbnailUrl = thumb,
            mediaType = if (isAudio) "AUDIO" else "VIDEO",
            targetHeight = if (isAudio) null else state.selectedVideoHeight,
            formatSelector = formatSelector,
            outputExtension = ext,
            expectedSizeBytes = selectedSize,
            durationSeconds = if (isBatch) 0L else info.durationSeconds.coerceAtLeast(0L),
            isBatch = isBatch,
            batchUrls = batchUrls,
            batchItems = batchItems,
            cutSponsor = state.cutSponsor,
            sponsorSegments = singleSponsors,
            embedSubtitles = if (isAudio) false else state.embedSubtitles,
            embedChapters = if (isAudio) false else state.embedChapters,
            subtitleLanguages = if (wantsSubtitles) SubtitleTracks.sanitizeYtDlpSubLanguages(state.subtitleLanguages) else null,
            writeAutoSubtitles = state.writeAutoSubtitles,
            saveSubtitleFile = if (isAudio) false else state.saveSubtitleFile,
            subtitleUrl = subtitleUrl,
            subtitleLanguage = subtitleLanguage,
            subtitleIsAuto = subtitleIsAuto,
            downloadFolder = state.selectedDownloadFolder,
            poToken = WebViewSessionManager.currentPoToken,
            visitorData = WebViewSessionManager.currentVisitorData,
            enableAria2c = state.enableAria2cTurbo,
            concurrentFragments = 8,
            resolvedVideoStreamUrl = if (!isAudio) chosenVideo?.directStreamUrl else null,
            resolvedAudioStreamUrl = if (isAudio) chosenAudio?.directStreamUrl else if (chosenVideo?.isMuxed == true) null else mergeAudioUrl,
            directVideoUrl = if (!isAudio) chosenVideo?.directStreamUrl else null,
            directAudioUrl = if (isAudio) chosenAudio?.directStreamUrl else if (chosenVideo?.isMuxed == true) null else mergeAudioUrl,
            directVideoClientKey = directVideoClientKey,
            directVideoFormatId = directVideoFormatId,
            directVideoContainer = directVideoContainer,
            directVideoCodec = directVideoCodec,
            directAudioClientKey = directAudioClientKey,
            directAudioFormatId = directAudioFormatId,
            directAudioContainer = directAudioContainer,
            directAudioCodec = directAudioCodec,
            resolutionDiagnostics = DownloadDiagnostics.trimLog(
                info.diagnostics.map { DownloadDiagnostics.redact(it) }
            ),
            isDirectMuxed = if (isAudio) true else (chosenVideo?.isMuxed ?: false),
            videoCodecPreference = if (isBatch) state.batchVideoCodec.takeIf { !it.equals("Auto", ignoreCase = true) } else chosenVideo?.vcodec,
            mergeAudioTrackId = if (isBatch || isAudio || !explicitAudioPick) null else mergeAudio?.audioTrackId,
            mergeAudioTrackName = if (isBatch || isAudio || !explicitAudioPick) null else mergeAudio?.audioTrackName,
            mergeAudioLanguage = if (isBatch || isAudio || !explicitAudioPick) null else mergeAudio?.audioLanguage,
            mergeAudioExtension = when {
                isAudio -> null
                isBatch -> batchMergeAudioExtension
                else -> mergeAudio?.extension
            },
            mergeAudioBitrateKbps = when {
                isBatch -> batchAudioBitrateKbps
                isAudio -> chosenAudio?.bitrateKbps?.takeIf { it > 0 } ?: state.selectedAudioBitrateKbps.takeIf { it > 0 }
                else -> mergeAudioBitrate
            }
        )
    }

    companion object {
        /** How long a resolved picker result stays valid for instant reopen (videos and playlists). */
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
    }
}

// ---------------------------------------------------------------------------
// Userscript-aligned selection helpers (1DM YouTube v4.6.1)
// ---------------------------------------------------------------------------

internal fun codecMatches(vcodec: String, preference: String): Boolean {
    val wanted = preference.trim().uppercase()
    if (wanted.isBlank() || wanted == "AUTO") return true
    val v = vcodec.trim().uppercase()
    return when (wanted) {
        "H.264", "H264", "AVC" -> v.contains("264") || v.contains("AVC")
        "VP9", "VP09" -> v.contains("VP9") || v.contains("VP09")
        "AV1", "AV01" -> v.contains("AV1") || v.contains("AV01")
        else -> v == wanted
    }
}

/**
 * Mirrors the userscript's `chooseVideo(list, res, codec)`:
 * exact height+codec, else exact height, else the immediate upper resolution tier (preferring
 * the requested codec inside that tier), else the nearest lower resolution, else the first entry.
 */
internal fun chooseVideo(
    list: List<VideoQualityOption>,
    res: Int,
    codec: String
): VideoQualityOption? {
    if (list.isEmpty()) return null
    val exact = list.firstOrNull { it.height == res && codecMatches(it.vcodec, codec) }
        ?: list.firstOrNull { it.height == res }
    if (exact != null) return exact
    val upperHeights = list.filter { it.height > res }.map { it.height }.distinct().sorted()
    if (upperHeights.isNotEmpty()) {
        val tier = list.filter { it.height == upperHeights.first() }
        return tier.firstOrNull { codecMatches(it.vcodec, codec) } ?: tier.firstOrNull()
    }
    return list.filter { it.height < res }
        .sortedByDescending { it.height }
        .firstOrNull()
        ?: list.firstOrNull()
}

/**
 * Whether [stream] belongs to the original/default audio track. Mirrors the script rule:
 * if any track is explicitly named/marked "original", only those tracks are considered original;
 * otherwise YouTube's default-track flag (or the legacy untracked stream) wins.
 */
internal fun isOriginalAudioStream(
    stream: AudioQualityOption,
    allStreams: List<AudioQualityOption>
): Boolean = stream.isOriginalTrackAmong(allStreams)

/**
 * Audio stream ordering requested by the user: original track(s) highest→lowest bitrate first,
 * then every other stream highest→lowest bitrate.
 */
internal fun sortAudioStreams(streams: List<AudioQualityOption>): List<AudioQualityOption> =
    streams.sortedForPicker()

/**
 * Mirrors the userscript's `chooseAudio(list, codec, quality)`:
 * filter default/original tracks first (fallback to all), prefer the exact requested codec if
 * present (`codec`: "any" | "AAC" | "Opus"), sort bitrate descending, then:
 * `high`=first, `low`=last, `medium`=`pool[floor(len/2)]`, numeric target=closest bitrate.
 */
internal fun chooseAudio(
    list: List<AudioQualityOption>,
    codec: String,
    quality: String
): AudioQualityOption? {
    if (list.isEmpty()) return null
    val defaultTracks = list.filter { isOriginalAudioStream(it, list) }
    var pool = if (defaultTracks.isNotEmpty()) defaultTracks else list
    val codecNorm = codec.trim().uppercase()
    val same = when (codecNorm) {
        "", "ANY", "AUTO" -> emptyList()
        "AAC", "M4A" -> pool.filter {
            it.extension.equals("m4a", ignoreCase = true) ||
                it.acodec.contains("AAC", ignoreCase = true) ||
                it.acodec.contains("MP4A", ignoreCase = true)
        }
        "OPUS", "WEBM" -> pool.filter {
            it.extension.equals("opus", ignoreCase = true) ||
                it.acodec.contains("OPUS", ignoreCase = true)
        }
        else -> pool.filter { it.acodec.equals(codec.trim(), ignoreCase = true) }
    }
    if (same.isNotEmpty()) pool = same
    pool = pool.sortedByDescending { it.bitrateKbps }
    if (pool.isEmpty()) return null
    return when (quality.trim().lowercase()) {
        "high" -> pool.first()
        "low" -> pool.last()
        "medium" -> pool[pool.size / 2]
        else -> {
            val target = quality.trim().toDoubleOrNull()?.times(1000.0)
                ?: return pool.first()
            pool.minByOrNull { kotlin.math.abs(it.bitrateKbps * 1000.0 - target) } ?: pool.first()
        }
    }
}

/**
 * Mirrors the userscript's `mergeExtension(video, audio)` container rules:
 *  - VP8/VP9/AV1 + Opus/Vorbis → WebM
 *  - AVC/HEVC/AV1/VP9 + AAC/MP3/AC3/EC3/ALAC → MP4
 *  - everything else → MKV
 */
internal fun resolveOutputContainer(
    video: VideoQualityOption?,
    audio: AudioQualityOption?
): String {
    if (video == null) return "mp4"
    if (video.isMuxed) return video.container.ifBlank { "mp4" }.lowercase()
    if (audio == null) return video.container.ifBlank { "mp4" }.lowercase()

    val v = video.vcodec.trim().uppercase().replace("H264", "H.264")
    val codec = audio.acodec.trim().uppercase()
    val ext = audio.extension.trim().lowercase()

    val videoWebm = v.contains("VP8") || v.contains("VP9") || v.contains("VP09") ||
        v.contains("AV1") || v.contains("AV01")
    val audioWebm = ext == "opus" || ext == "webm" ||
        codec.contains("OPUS") || codec.contains("VORBIS") ||
        codec.contains("MP4A.AD") || codec.contains("MP4A.DD")
    if (videoWebm && audioWebm) return "webm"

    val videoMp4 = v.contains("H.264") || v.contains("H264") || v.contains("AVC") ||
        v.contains("HEVC") || v.contains("HVC") || v.contains("HEV") ||
        v.contains("AV1") || v.contains("AV01") || v.contains("VP9") || v.contains("VP09") ||
        v.contains("MP4V.20")
    val audioMp4 = ext == "m4a" || ext == "aac" || codec.contains("AAC") ||
        codec.contains("MP4A") || codec.contains("MP3") || codec.contains("AC-3") ||
        codec.contains("AC3") || codec.contains("EC-3") || codec.contains("EC3") ||
        codec.contains("ALAC")
    if (videoMp4 && audioMp4) return "mp4"

    return "mkv"
}

/**
 * Selects the audio stream to mux with [video]. An exact pick always wins, even when it forces
 * a different container. Otherwise the original track is preferred, using a container that
 * matches the video output (M4A with MP4, Opus with WebM).
 */
internal fun resolveMergeAudio(
    info: ResolvedMediaInfo,
    state: QualityPickerUiState.Success,
    video: VideoQualityOption?
): AudioQualityOption? {
    if (info.audioOptions.isEmpty()) return null

    val selectedKey = state.selectedMergeAudioStreamKey
    if (selectedKey != null) {
        info.audioOptions.firstOrNull { it.streamKey == selectedKey }?.let { return it }
        // Stale key (stream list changed): fall through to automatic selection.
    }

    val preferredExt = when {
        video?.vcodec?.let { it.contains("VP9", true) || it.contains("AV1", true) } == true -> "opus"
        (video?.container ?: "mp4").equals("mp4", ignoreCase = true) -> "m4a"
        else -> "opus"
    }
    // Default audio must be the uploader's original track. Container compatibility is only a
    // tie-breaker inside the original pool; if the original is AAC and the video is VP9/AV1 the
    // merge container simply follows via mergeExtension (MP4), never a dubbed track.
    val all = info.audioOptions
    val originalPool = all.filter { it.isOriginalTrackAmong(all) }.ifEmpty { all }
    val compatible = originalPool.filter { it.extension.equals(preferredExt, ignoreCase = true) }
    val base = compatible.ifEmpty { originalPool }
    return base.maxByOrNull { it.bitrateKbps } ?: all.maxByOrNull { it.bitrateKbps }
}

internal fun scriptAudioCodecToBuilder(audioCodec: String): String {
    return when (audioCodec.trim().uppercase()) {
        "AAC", "M4A" -> "M4A"
        "OPUS", "WEBM" -> "Opus"
        else -> "Auto"
    }
}

/** Maps a script audio-quality option to a yt-dlp bitrate cap for playlist-wide selectors. */
internal fun batchAudioQualityToBitrateCap(quality: String): Int? {
    return when (quality.trim().lowercase()) {
        "high" -> null
        "128" -> 128
        "medium" -> 100
        "70" -> 70
        "low" -> 48
        else -> quality.trim().toIntOrNull()
    }
}

/** Estimated audio bitrate used by the picker's playlist size estimate. */
internal fun batchAudioTargetKbps(videoCodec: String, audioCodec: String, audioQuality: String): Int {
    val codecNorm = audioCodec.trim().uppercase()
    val videoNorm = videoCodec.trim().uppercase()
    val preferredOpus = codecNorm == "OPUS" || codecNorm == "WEBM" ||
        (codecNorm != "AAC" && codecNorm != "M4A" &&
            (videoNorm.contains("VP9") || videoNorm.contains("AV1")))
    return when (audioQuality.trim().lowercase()) {
        "high" -> if (preferredOpus) 130 else 128
        "128" -> 128
        // A <=100k cap in yt-dlp selects Opus 250 (~68-70 kbps) or AAC ~96 kbps.
        "medium" -> if (preferredOpus) 70 else 96
        "70" -> 70
        "low" -> 48
        else -> audioQuality.trim().toIntOrNull() ?: if (preferredOpus) 130 else 128
    }
}

/**
 * Total selected runtime in seconds for a playlist/channel. Fills only items whose duration is
 * missing (0) with the average known duration across the playlist (or 180s if none are known),
 * avoiding the N^2 blowup of multiplying by `PlaylistOrChannel.durationSeconds` (already a sum).
 */
internal fun resolveBatchDurationSeconds(
    selectedItems: List<BatchPlaylistItem>,
    allItems: List<BatchPlaylistItem>
): Long {
    if (selectedItems.isEmpty()) return 0L
    val knownDurations = allItems.mapNotNull { it.durationSeconds.takeIf { d -> d > 0L } }
    val avgKnown = if (knownDurations.isNotEmpty()) {
        (knownDurations.sum() / knownDurations.size).coerceAtLeast(1L)
    } else {
        180L
    }
    return selectedItems.sumOf { it.durationSeconds.takeIf { d -> d > 0L } ?: avgKnown }
}

/**
 * Chooses the output container for a playlist preference pair using the script merge rules.
 */
internal fun resolveBatchContainer(videoCodec: String, audioCodec: String): String {
    val video = videoCodec.trim().uppercase().replace("H264", "H.264")
    val audio = when (audioCodec.trim().uppercase()) {
        "OPUS", "WEBM" -> "OPUS"
        "AAC", "M4A" -> "AAC"
        else -> "ANY"
    }
    return when {
        audio == "OPUS" && (video == "VP9" || video == "AV1") -> "webm"
        audio == "OPUS" && video == "H.264" -> "mkv"
        audio == "AAC" && (video == "H.264" || video == "VP9" || video == "AV1") -> "mp4"
        audio == "OPUS" -> "webm"
        audio == "ANY" && video == "VP9" -> "webm"
        audio == "ANY" -> "mp4"
        video == "VP9" || video == "AV1" -> "webm"
        else -> "mp4"
    }
}

/**
 * Parses playlist/channel range syntax (`1`, `1-50`, `5-`, `1, 3, 5-8`).
 * When [maxIndex] is null, validates syntax only (allowing values past currently loaded DOM rows
 * so the channel/playlist panel can auto-scroll up to the requested index).
 */
internal fun parseBatchRangeSpec(input: String, maxIndex: Int?): Pair<Set<Int>?, String?> {
    if (maxIndex != null && maxIndex <= 0) return null to "No videos loaded yet"
    val out = linkedSetOf<Int>()
    val parts = input.split(',')
    for (rawPart in parts) {
        val token = rawPart.trim()
        if (token.isEmpty()) continue
        val normalized = token.replace('\u2013', '-')
        if (normalized.contains('-')) {
            val bounds = normalized.split('-')
            if (bounds.size != 2 || bounds[0].isBlank()) {
                return null to "Use 1, 1-50, 5-, or 1, 3, 5-8"
            }
            val start = bounds[0].trim().toIntOrNull()
            val end = if (bounds[1].isBlank()) {
                maxIndex ?: Int.MAX_VALUE
            } else {
                bounds[1].trim().toIntOrNull()
            }
            if (start == null || end == null || start < 1 || start > end) {
                return null to "Invalid range: $token"
            }
            if (maxIndex != null && end > maxIndex) {
                return null to "Enter numbers from 1 to $maxIndex"
            }
            if (end != Int.MAX_VALUE) {
                for (i in start..end) out.add(i)
            } else {
                out.add(start)
            }
        } else {
            val num = normalized.toIntOrNull() ?: return null to "Use 1, 1-50, 5-, or 1, 3, 5-8"
            if (num < 1) return null to "Invalid range: $token"
            if (maxIndex != null && num > maxIndex) {
                return null to "Enter numbers from 1 to $maxIndex"
            }
            out.add(num)
        }
    }
    return if (out.isEmpty()) null to "Use 1, 1-50, 5-, or 1, 3, 5-8" else out to null
}

/** How many videos must be loaded from the page to satisfy [input]; 0 = load all (blank or open-ended). */
internal fun batchRangeNeededCount(input: String): Int {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return 0
    var maxNeeded = 0
    for (rawPart in trimmed.split(',')) {
        val token = rawPart.trim().replace('\u2013', '-')
        if (token.isEmpty()) continue
        if (token.contains('-')) {
            val bounds = token.split('-')
            if (bounds.size == 2 && bounds[1].isBlank()) return 0
            val end = bounds.getOrNull(1)?.trim()?.toIntOrNull() ?: return 0
            if (end > maxNeeded) maxNeeded = end
        } else {
            val n = token.toIntOrNull() ?: return 0
            if (n > maxNeeded) maxNeeded = n
        }
    }
    return maxNeeded.coerceAtLeast(0)
}

/** Split estimate so the picker can show `video + audio = total` for a whole playlist. */
internal data class BatchSizeEstimate(val videoBytes: Long, val audioBytes: Long) {
    val totalBytes: Long get() = videoBytes + audioBytes
}

/**
 * Finished-file byte estimate for a single video stream plus the audio stream that will actually
 * be muxed. Progressive formats already contain their audio, so they are used as-is.
 */
internal fun mergedVideoAudioBytes(
    option: VideoQualityOption?,
    mergeAudio: AudioQualityOption?
): Long {
    if (option == null) return 0L
    if (option.isMuxed) {
        return option.estimatedTotalBytes.takeIf { it > 0L } ?: option.videoOnlyBytes
    }
    val audioBytes = mergeAudio?.estimatedBytes?.takeIf { it > 0L } ?: option.audioStreamBytes
    return option.videoOnlyBytes + audioBytes
}

/**
 * Size of a resolution tile shared by every picker design. Single-video tiles match the
 * currently selected codec across all heights via [estimateSingleVideoSizeBytes]; playlist
 * tiles use [estimateBatchSize].
 */
internal fun estimatePickerResolutionSizeBytes(
    state: QualityPickerUiState.Success,
    isBatch: Boolean,
    height: Int,
    durationSeconds: Long
): Long {
    if (isBatch) {
        return estimateBatchSize(
            height = height,
            durationSeconds = durationSeconds,
            videoCodec = state.batchVideoCodec,
            audioCodec = normalizeBatchAudioCodecChoice(state.batchAudioCodec, state.batchVideoCodec),
            audioQuality = state.batchAudioQuality
        ).totalBytes
    }
    return estimateSingleVideoSizeBytes(
        info = state.mediaInfo,
        height = height,
        selectedOption = state.selectedVideoOption,
        durationSeconds = durationSeconds,
        mergeAudio = state.effectiveMergeAudio
    )
}

/**
 * Size shown on each resolution tile of a single-video picker. Uses the concrete stream at
 * [height] matching the currently selected codec when available, otherwise a codec-aware bitrate
 * estimate. This keeps every tile in sync when the user switches between H.264 / VP9 / AV1.
 */
internal fun estimateSingleVideoSizeBytes(
    info: ResolvedMediaInfo,
    height: Int,
    selectedOption: VideoQualityOption?,
    durationSeconds: Long,
    mergeAudio: AudioQualityOption?
): Long {
    val tier = info.videoOptions.filter { it.height == height }
    val codec = selectedOption?.vcodec
    val option = when {
        selectedOption != null && selectedOption.height == height -> selectedOption
        codec != null -> tier.firstOrNull { !it.isMuxed && codecMatches(it.vcodec, codec) }
            ?: tier.firstOrNull { codecMatches(it.vcodec, codec) }
        else -> tier.firstOrNull { !it.isMuxed } ?: tier.firstOrNull()
    }
    if (option != null) {
        val concreteVideo = if (option.isMuxed) {
            option.estimatedTotalBytes > 0L || option.videoOnlyBytes > 0L
        } else {
            option.videoOnlyBytes > 0L
        }
        if (concreteVideo) {
            val resolved = mergedVideoAudioBytes(option, mergeAudio)
            if (resolved > 0L) return resolved
        }
    }
    if (durationSeconds <= 0L) return 0L
    val videoBytes = (FormatSelectorBuilder.estimateVideoBitrateBps(height, codec) * durationSeconds) / 8L
    val audioBytes = mergeAudio?.estimatedBytes?.takeIf { it > 0L }
        ?: option?.audioStreamBytes?.takeIf { it > 0L }
        ?: (128_000L * durationSeconds) / 8L
    return videoBytes + audioBytes
}

/**
 * Playlist items are only resolved at download time, so the picker can never know their exact
 * bitrates. This deterministic estimate uses the same height→bitrate table and audio preference
 * as the queued request, which keeps the CTA and the task card consistent.
 */
internal fun estimateBatchSize(
    height: Int,
    durationSeconds: Long,
    videoCodec: String,
    audioCodec: String,
    audioQuality: String
): BatchSizeEstimate {
    if (durationSeconds <= 0L) return BatchSizeEstimate(0L, 0L)
    val videoBps = FormatSelectorBuilder.estimateVideoBitrateBps(height, videoCodec)
    val audioKbps = batchAudioTargetKbps(videoCodec, audioCodec, audioQuality)
    return BatchSizeEstimate(
        videoBytes = (videoBps * durationSeconds) / 8L,
        audioBytes = (audioKbps * 1000L * durationSeconds) / 8L
    )
}
