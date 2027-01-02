package com.youdrop.app.ui.modal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.youdrop.app.core.database.QueuedTaskMarker
import com.youdrop.app.core.extractor.BatchPlaylistItem
import com.youdrop.app.core.extractor.DownloadRequestSpec
import com.youdrop.app.core.extractor.DualEngineMetadataResolver
import com.youdrop.app.core.extractor.FormatSelectorBuilder
import com.youdrop.app.core.extractor.InnerTubeFastClient
import com.youdrop.app.core.extractor.SubtitleTracks
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.core.preferences.DownloadDefaultsData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class ChannelListVideoItem(
    val videoId: String,
    val url: String,
    val index: Int,
    val title: String,
    val durationSeconds: Long,
    val thumbnailUrl: String
)

enum class ChannelPickerMode {
    CHOOSE,
    SKIPPED
}

enum class ChannelPickerSort {
    PAGE,
    SHORTEST,
    LONGEST
}

enum class ChannelSkipReason {
    DURATION,
    ALREADY_QUEUED,
    UNPICKED
}

data class ChannelCtaEstimate(
    val targetTotal: Int,
    val downloadCount: Int,
    val isApproximate: Boolean,
    val queuedCount: Int,
    val unloadedCount: Int,
    val scaledVideoBytes: Long,
    val scaledAudioBytes: Long,
    val scaledTotalBytes: Long,
    val isSizeApproximate: Boolean
)

enum class PendingScrollAction {
    NONE,
    QUEUE,
    OPEN_PICKER
}

data class ChannelPickerToast(
    val id: Long,
    val message: String
)

data class ChannelDurationLimits(
    val minSeconds: Long = 0L,
    val maxSeconds: Long = 0L
) {
    val active: Boolean get() = minSeconds > 0L || maxSeconds > 0L

    /** Live streams (`durationSeconds == 0`) are never excluded, matching the 1DM userscript. */
    fun excludes(durationSeconds: Long): Boolean {
        if (durationSeconds <= 0L) return false
        if (maxSeconds > 0L && durationSeconds > maxSeconds) return true
        if (minSeconds > 0L && durationSeconds < minSeconds) return true
        return false
    }

    fun label(): String {
        fun fmt(sec: Long): String {
            val m = sec / 60.0
            return if (m == m.toLong().toDouble()) m.toLong().toString() else String.format("%.1f", m)
        }
        return when {
            minSeconds > 0L && maxSeconds > 0L -> "Outside ${fmt(minSeconds)}-${fmt(maxSeconds)} min"
            maxSeconds > 0L -> "Over ${fmt(maxSeconds)} min"
            else -> "Under ${fmt(minSeconds)} min"
        }
    }
}

data class ChannelDownloaderState(
    val sourceUrl: String = "",
    val title: String = "",
    val isChannel: Boolean = true,
    val listKey: String = "",
    val isAudioOnlyTab: Boolean = false,
    val resolutionHeight: Int = 360,
    val videoCodec: String = "AV1",
    val audioCodec: String = DownloadDefaults.AUDIO_CODEC_OPUS,
    val audioQuality: String = DownloadDefaults.AUDIO_QUALITY_MEDIUM,
    val rangeText: String = "",
    val rangeError: String? = null,
    val minMinutesText: String = "",
    val maxMinutesText: String = "",
    val addNumberPrefix: Boolean = false,
    val autoScroll: Boolean = true,
    val skipAlreadyQueued: Boolean = true,
    val embedSubtitles: Boolean = true,
    val saveSubtitleFile: Boolean = false,
    val writeAutoSubtitles: Boolean = true,
    val subtitleLanguages: String = SubtitleTracks.ENGLISH_SUB_LANGS,
    val embedChapters: Boolean = false,
    val selectedDownloadFolder: String = "Download/YouDrop",
    val items: List<ChannelListVideoItem> = emptyList(),
    /** Total videos reported by YouTube's playlist/channel header (0 when unknown). */
    val totalAvailableCount: Int = 0,
    val unpickedIds: Set<String> = emptySet(),
    val forcedIds: Set<String> = emptySet(),
    val queuedMarkersByVid: Map<String, QueuedTaskMarker> = emptyMap(),
    val lastSkippedIds: List<String> = emptyList(),
    val lastSkippedReasons: Map<String, List<ChannelSkipReason>> = emptyMap(),
    val isScrolling: Boolean = false,
    val scrollLoadedCount: Int = 0,
    val scrollTargetCount: Int = 0,
    val pendingScrollAction: PendingScrollAction = PendingScrollAction.NONE,
    val measureSignature: String = "",
    val measuredBytesByVid: Map<String, Long> = emptyMap(),
    val isMeasuring: Boolean = false,
    val measureDone: Int = 0,
    val measureTotal: Int = 0,
    val measureUnknown: Int = 0,
    val measureError: String? = null,
    val pickerMode: ChannelPickerMode? = null,
    val pickerSearch: String = "",
    val pickerSort: ChannelPickerSort = ChannelPickerSort.PAGE,
    val skippedSelection: Set<String> = emptySet(),
    val statusMessage: String? = null
) {
    val effectiveOutputContainer: String
        get() = if (isAudioOnlyTab) {
            if (audioCodec.equals(DownloadDefaults.AUDIO_CODEC_AAC, ignoreCase = true)) "m4a" else "opus"
        } else {
            resolveBatchContainer(videoCodec, audioCodec)
        }

    val durationLimits: ChannelDurationLimits
        get() {
            val min = minMinutesText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }?.times(60.0)?.toLong() ?: 0L
            val max = maxMinutesText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }?.times(60.0)?.toLong() ?: 0L
            return ChannelDurationLimits(minSeconds = min, maxSeconds = max)
        }

    val qualitySignature: String
        get() = if (isAudioOnlyTab) {
            "A|$audioCodec|$audioQuality"
        } else {
            "V|$resolutionHeight|$videoCodec|$audioCodec|$audioQuality"
        }

    /** Items in exact YouTube DOM order filtered by the Range field (handles open-ended `5-` too). */
    fun rangedItems(): List<ChannelListVideoItem> {
        val trimmed = rangeText.trim()
        if (trimmed.isEmpty() || items.isEmpty()) return items
        if (parseBatchRangeSpec(trimmed, null).second != null) return items
        val indices = parseBatchRangeSpec(trimmed, items.size.coerceAtLeast(batchRangeNeededCount(trimmed))).first
            ?: return items
        return items.filter { it.index in indices }
    }

    /** Highest index referenced by [rangeText] (0 = blank or open-ended). */
    fun rangeNeededCount(): Int {
        if (rangeText.trim().isEmpty() || rangeError != null) return 0
        return batchRangeNeededCount(rangeText)
    }

    /** True when the user asked for videos past what is currently loaded in the DOM. */
    fun rangeNeedsAutoLoad(): Boolean {
        val need = rangeNeededCount()
        return need > 0 && items.size < need
    }

    fun isOutsideDuration(item: ChannelListVideoItem): Boolean =
        durationLimits.active && durationLimits.excludes(item.durationSeconds)

    /**
     * Items excluded unless the user explicitly re-selects them: outside the duration filter,
     * or already queued while "Skip already queued" is enabled.
     */
    fun isExcludedByDefault(item: ChannelListVideoItem): Boolean =
        isOutsideDuration(item) || (skipAlreadyQueued && isAlreadyQueued(item.videoId))

    fun isPicked(item: ChannelListVideoItem): Boolean =
        if (isExcludedByDefault(item)) item.videoId in forcedIds else item.videoId !in unpickedIds

    /** Items selected to download; already-queued items appear here only when re-selected by the user. */
    fun selectedItems(): List<ChannelListVideoItem> =
        rangedItems().filter { isPicked(it) }

    /** Actual items that will be enqueued, matching the selection shown in the Choose videos picker. */
    fun toDownloadItems(): List<ChannelListVideoItem> = selectedItems()

    fun isAlreadyQueued(videoId: String): Boolean =
        queuedMarkersByVid.containsKey(videoId)

    fun queuedInRangeCount(): Int =
        rangedItems().count { isAlreadyQueued(it.videoId) }

    /** Already-queued items that will be skipped because the user did not re-select them. */
    fun skippedQueuedItems(): List<ChannelListVideoItem> =
        if (!skipAlreadyQueued) {
            emptyList()
        } else {
            rangedItems().filter {
                isAlreadyQueued(it.videoId) && !isPicked(it) && !isOutsideDuration(it)
            }
        }

    fun skippedCountInSelection(): Int = skippedQueuedItems().size

    fun outsideDurationCountInRange(): Int =
        if (durationLimits.active) rangedItems().count { isOutsideDuration(it) && it.videoId !in forcedIds } else 0

    /** Reasons a ranged item is currently skipped (empty when the item is picked). */
    fun skipReasonsFor(item: ChannelListVideoItem): List<ChannelSkipReason> {
        if (isPicked(item)) return emptyList()
        val reasons = mutableListOf<ChannelSkipReason>()
        if (isOutsideDuration(item)) reasons.add(ChannelSkipReason.DURATION)
        if (skipAlreadyQueued && isAlreadyQueued(item.videoId)) reasons.add(ChannelSkipReason.ALREADY_QUEUED)
        if (reasons.isEmpty() && item.videoId in unpickedIds) reasons.add(ChannelSkipReason.UNPICKED)
        return reasons
    }

    /** Live preview of all ranged items that will be skipped (duration, queued, or deselected). */
    fun skippedItemsPreview(): List<ChannelListVideoItem> =
        rangedItems().filter { !isPicked(it) }

    /** Items shown in the Skipped dialog: post-queue snapshot when present, otherwise live preview. */
    fun skippedItemsForDialog(): List<ChannelListVideoItem> {
        if (lastSkippedIds.isNotEmpty()) {
            val skippedSet = lastSkippedIds.toSet()
            return items.filter { it.videoId in skippedSet }
        }
        return skippedItemsPreview()
    }

    /** Per-item reasons for the Skipped dialog (snapshot reasons after queueing, live before). */
    fun skipReasonsForDialog(item: ChannelListVideoItem): List<ChannelSkipReason> {
        if (lastSkippedIds.isNotEmpty()) {
            return lastSkippedReasons[item.videoId] ?: skipReasonsFor(item)
        }
        return skipReasonsFor(item)
    }

    /**
     * Target download count and scaled byte estimate for the Queue CTA, accounting for unloaded
     * videos when auto-scroll or an explicit range will load more rows before queueing.
     */
    fun ctaEstimate(): ChannelCtaEstimate {
        val loadedCount = items.size
        val ranged = rangedItems()
        val loadedTargets = toDownloadItems()
        val queuedLoaded = queuedInRangeCount()
        val trimmed = rangeText.trim()
        val hasValidRange = trimmed.isNotEmpty() && rangeError == null
        val targetTotal = if (!hasValidRange) {
            if (autoScroll && totalAvailableCount > loadedCount) totalAvailableCount else loadedCount
        } else {
            val need = rangeNeededCount()
            if (need > 0) {
                if (!autoScroll && loadedCount >= need) {
                    ranged.size
                } else {
                    val rawIndices = parseBatchRangeSpec(trimmed, null).first
                    when {
                        rawIndices == null -> ranged.size
                        totalAvailableCount > 0 -> rawIndices.count { it in 1..totalAvailableCount }
                        else -> rawIndices.size
                    }
                }
            } else {
                val upperBound = if (autoScroll && totalAvailableCount > loadedCount) {
                    totalAvailableCount
                } else {
                    loadedCount
                }
                if (upperBound <= 0) 0 else parseBatchRangeSpec(trimmed, upperBound).first?.size ?: ranged.size
            }
        }
        val unloadedCount = (targetTotal - ranged.size).coerceAtLeast(0)
        val downloadCount = loadedTargets.size + unloadedCount
        val loadedVideoIds = items.mapTo(HashSet()) { it.videoId }
        val hasUnmatchedQueuedMarkers = skipAlreadyQueued &&
            queuedMarkersByVid.keys.any { it !in loadedVideoIds }
        val isApproximate = unloadedCount > 0 && (durationLimits.active || hasUnmatchedQueuedMarkers)

        val knownDurations = loadedTargets.map { it.durationSeconds }.filter { it > 0L }
            .ifEmpty { items.map { it.durationSeconds }.filter { it > 0L } }
        val avgSec = if (knownDurations.isNotEmpty()) {
            (knownDurations.sum() / knownDurations.size).coerceAtLeast(1L)
        } else {
            180L
        }
        val loadedDurationSec = if (loadedTargets.isEmpty()) {
            0L
        } else {
            resolveBatchDurationSeconds(
                selectedItems = loadedTargets.map {
                    BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds)
                },
                allItems = items.map {
                    BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds)
                }
            )
        }
        val totalSec = loadedDurationSec + (avgSec * unloadedCount)
        val est = if (totalSec <= 0L) {
            BatchSizeEstimate(0L, 0L)
        } else if (isAudioOnlyTab) {
            val audioKbps = batchAudioTargetKbps(videoCodec, audioCodec, audioQuality)
            BatchSizeEstimate(videoBytes = 0L, audioBytes = (audioKbps * 1000L * totalSec) / 8L)
        } else {
            estimateBatchSize(resolutionHeight, totalSec, videoCodec, audioCodec, audioQuality)
        }
        return ChannelCtaEstimate(
            targetTotal = targetTotal,
            downloadCount = downloadCount,
            isApproximate = isApproximate,
            queuedCount = queuedLoaded,
            unloadedCount = unloadedCount,
            scaledVideoBytes = est.videoBytes,
            scaledAudioBytes = est.audioBytes,
            scaledTotalBytes = est.totalBytes,
            isSizeApproximate = unloadedCount > 0
        )
    }

    internal fun toBatchEstimate(): BatchSizeEstimate {
        val targets = toDownloadItems()
        if (targets.isEmpty()) return BatchSizeEstimate(0L, 0L)
        val totalSec = resolveBatchDurationSeconds(
            selectedItems = targets.map {
                BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds)
            },
            allItems = items.map {
                BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds)
            }
        )
        return if (isAudioOnlyTab) {
            val audioKbps = batchAudioTargetKbps(videoCodec, audioCodec, audioQuality)
            BatchSizeEstimate(videoBytes = 0L, audioBytes = (audioKbps * 1000L * totalSec) / 8L)
        } else {
            estimateBatchSize(resolutionHeight, totalSec, videoCodec, audioCodec, audioQuality)
        }
    }

    /** Returns (knownTotalBytes, measuredCount, totalToDownloadCount) for the current quality signature. */
    fun measuredSummary(): Triple<Long, Int, Int> {
        val targets = toDownloadItems()
        if (measureSignature != qualitySignature || targets.isEmpty()) return Triple(0L, 0, targets.size)
        var bytes = 0L
        var count = 0
        for (item in targets) {
            val sz = measuredBytesByVid[item.videoId]
            if (sz != null && sz > 0L) {
                bytes += sz
                count++
            }
        }
        return Triple(bytes, count, targets.size)
    }
}

/** Confirmation shown both as the picker overlay toast and (if the sheet closes) the snackbar. */
internal fun channelQueueConfirmationMessage(
    queuedCount: Int,
    skippedCount: Int,
    isRequeue: Boolean,
    isAudioOnly: Boolean,
    skippedAllQueued: Boolean = true
): String {
    val singular = if (isAudioOnly) "track" else "video"
    fun counted(count: Int): String = if (count == 1) "1 $singular" else "$count ${singular}s"
    return when {
        isRequeue -> "Re-queued $queuedCount skipped ${if (queuedCount == 1) singular else "${singular}s"}"
        queuedCount == 0 && skippedCount > 0 && skippedAllQueued ->
            if (skippedCount == 1) "1 selected $singular is already queued or completed"
            else "All $skippedCount selected ${singular}s are already queued or completed"
        queuedCount == 0 && skippedCount > 0 ->
            "No ${singular}s queued · skipped $skippedCount"
        skippedCount > 0 && skippedAllQueued -> "Queued $queuedCount · skipped $skippedCount (already queued)"
        skippedCount > 0 -> "Queued $queuedCount · skipped $skippedCount"
        queuedCount == 0 -> "No matching ${singular}s to queue"
        else -> "Queued ${counted(queuedCount)}"
    }
}

class ChannelDownloaderViewModel : ViewModel() {

    private val _state = MutableStateFlow<ChannelDownloaderState?>(null)
    val state: StateFlow<ChannelDownloaderState?> = _state.asStateFlow()

    private val _toast = MutableStateFlow<ChannelPickerToast?>(null)
    val toast: StateFlow<ChannelPickerToast?> = _toast.asStateFlow()

    /** Per-list panel drafts kept across close/reopen until the WebView page is refreshed. */
    private val draftStates = ConcurrentHashMap<String, ChannelDownloaderState>()

    /** Last defaults seen on open so Settings changes re-apply to an existing draft. */
    private var defaultsSnapshot: DownloadDefaultsData? = null

    private var measureJob: Job? = null
    private var toastJob: Job? = null
    private var toastSeq: Long = 0L

    /** Shows a short confirmation overlay above the picker, then clears it automatically. */
    fun showToast(message: String, durationMs: Long = 3000L) {
        if (message.isBlank()) return
        val id = ++toastSeq
        _toast.value = ChannelPickerToast(id, message)
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            delay(durationMs)
            if (_toast.value?.id == id) _toast.value = null
        }
    }

    fun clearToast() {
        toastJob?.cancel()
        toastJob = null
        _toast.value = null
    }

    fun open(
        url: String,
        title: String,
        isChannel: Boolean,
        listKey: String,
        initialItemsJson: String? = null,
        queuedMarkers: List<QueuedTaskMarker> = emptyList()
    ) {
        val d = DownloadDefaults.current
        val prevDefaults = defaultsSnapshot
        defaultsSnapshot = d
        val defaultsChanged = prevDefaults != null && (
            prevDefaults.numberPrefix != d.numberPrefix ||
                prevDefaults.skipAlreadyQueued != d.skipAlreadyQueued ||
                prevDefaults.autoLoadPlaylist != d.autoLoadPlaylist
            )
        val skipDefaultChanged = prevDefaults != null &&
            prevDefaults.skipAlreadyQueued != d.skipAlreadyQueued
        val prev = _state.value?.takeIf { it.listKey == listKey && listKey.isNotBlank() }
            ?: if (listKey.isNotBlank()) draftStates[listKey] else null
        val markerMap = indexMarkers(queuedMarkers)
        val parsedBundle = initialItemsJson?.let { parseCollectedItemsJson(it) }
        val parsedItems = parsedBundle?.items.orEmpty()
        val parsedTotal = parsedBundle?.totalCount ?: 0

        val base = if (prev != null) {
            prev.copy(
                sourceUrl = url,
                title = title.ifBlank { prev.title },
                isChannel = isChannel,
                items = if (parsedItems.isNotEmpty()) parsedItems else prev.items,
                totalAvailableCount = if (parsedTotal > 0) parsedTotal else prev.totalAvailableCount,
                queuedMarkersByVid = markerMap,
                addNumberPrefix = if (defaultsChanged) d.numberPrefix else prev.addNumberPrefix,
                skipAlreadyQueued = if (defaultsChanged) d.skipAlreadyQueued else prev.skipAlreadyQueued,
                autoScroll = if (defaultsChanged) d.autoLoadPlaylist else prev.autoScroll,
                forcedIds = if (skipDefaultChanged) emptySet() else prev.forcedIds,
                unpickedIds = if (skipDefaultChanged) emptySet() else prev.unpickedIds,
                lastSkippedIds = if (skipDefaultChanged) emptyList() else prev.lastSkippedIds,
                lastSkippedReasons = if (skipDefaultChanged) emptyMap() else prev.lastSkippedReasons,
                isScrolling = false,
                isMeasuring = false,
                pendingScrollAction = PendingScrollAction.NONE,
                pickerMode = null,
                statusMessage = null
            )
        } else {
            cancelMeasure()
            ChannelDownloaderState(
                sourceUrl = url,
                title = title.ifBlank { if (isChannel) "Channel Videos" else "YouTube Playlist" },
                isChannel = isChannel,
                listKey = listKey,
                resolutionHeight = d.resolutionHeight,
                videoCodec = d.videoCodec,
                audioCodec = d.audioCodec,
                audioQuality = d.audioQuality,
                addNumberPrefix = d.numberPrefix,
                skipAlreadyQueued = d.skipAlreadyQueued,
                autoScroll = d.autoLoadPlaylist,
                embedSubtitles = d.embedSubtitles,
                saveSubtitleFile = d.saveSubtitleFile,
                writeAutoSubtitles = d.writeAutoSubtitles,
                subtitleLanguages = d.subtitleLanguages,
                embedChapters = d.embedChapters,
                items = parsedItems,
                totalAvailableCount = parsedTotal,
                queuedMarkersByVid = markerMap
            )
        }
        _state.value = base
    }

    /** Clears saved channel/playlist drafts when the user refreshes/reloads the WebView page. */
    fun clearDraftsOnPageRefresh() {
        draftStates.clear()
    }

    fun applyCollectedItemsJson(json: String) {
        if (_state.value == null) return
        val bundle = parseCollectedItemsJson(json)
        applyCollectedItems(bundle.key, bundle.items, bundle.totalCount)
    }

    internal fun applyCollectedItems(
        key: String,
        parsed: List<ChannelListVideoItem>,
        totalCount: Int = 0
    ) {
        val current = _state.value ?: return
        if (parsed.isEmpty() && current.items.isNotEmpty() && key == current.listKey) return
        val listChanged = key.isNotBlank() && current.listKey.isNotBlank() && key != current.listKey
        val rangeErr = current.rangeText.trim().takeIf { it.isNotEmpty() }?.let {
            parseBatchRangeSpec(it, null).second
        }
        _state.value = current.copy(
            listKey = key.ifBlank { current.listKey },
            items = parsed,
            totalAvailableCount = when {
                totalCount > 0 -> totalCount
                listChanged -> 0
                else -> current.totalAvailableCount
            },
            rangeError = rangeErr,
            unpickedIds = if (listChanged) emptySet() else current.unpickedIds,
            forcedIds = if (listChanged) emptySet() else current.forcedIds,
            lastSkippedIds = if (listChanged) emptyList() else current.lastSkippedIds,
            lastSkippedReasons = if (listChanged) emptyMap() else current.lastSkippedReasons
        )
    }

    fun updateQueuedMarkers(markers: List<QueuedTaskMarker>) {
        val current = _state.value ?: return
        val next = indexMarkers(markers)
        if (next == current.queuedMarkersByVid) return
        _state.value = current.copy(queuedMarkersByVid = next)
    }

    fun dismiss() {
        val current = _state.value
        if (current != null && current.listKey.isNotBlank()) {
            draftStates[current.listKey] = current.copy(
                isScrolling = false,
                isMeasuring = false,
                pendingScrollAction = PendingScrollAction.NONE,
                pickerMode = null,
                statusMessage = null
            )
        }
        cancelMeasure()
        clearToast()
        _state.value = null
    }

    fun selectTab(isAudio: Boolean) {
        updateQuality { it.copy(isAudioOnlyTab = isAudio) }
    }

    fun selectResolution(height: Int) {
        updateQuality { it.copy(resolutionHeight = height) }
    }

    fun selectVideoCodec(codec: String) {
        updateQuality { it.copy(videoCodec = codec) }
    }

    fun selectAudioCodec(codec: String) {
        updateQuality { it.copy(audioCodec = codec) }
    }

    fun selectAudioQuality(quality: String) {
        updateQuality { it.copy(audioQuality = quality) }
    }

    private inline fun updateQuality(transform: (ChannelDownloaderState) -> ChannelDownloaderState) {
        val current = _state.value ?: return
        val next = transform(current)
        if (next.qualitySignature != current.qualitySignature) {
            cancelMeasure()
            _state.value = next.copy(
                measureSignature = next.qualitySignature,
                measuredBytesByVid = emptyMap(),
                measureDone = 0,
                measureTotal = 0,
                measureUnknown = 0,
                measureError = null,
                statusMessage = null
            )
        } else {
            _state.value = next
        }
    }

    fun updateRange(raw: String) {
        val current = _state.value ?: return
        val trimmed = raw.trim()
        val err = if (trimmed.isEmpty()) null else parseBatchRangeSpec(trimmed, null).second
        val changed = raw != current.rangeText
        _state.value = current.copy(
            rangeText = raw,
            rangeError = err,
            lastSkippedIds = if (changed) emptyList() else current.lastSkippedIds,
            lastSkippedReasons = if (changed) emptyMap() else current.lastSkippedReasons,
            statusMessage = null
        )
    }

    fun updateMinMinutes(raw: String) {
        val current = _state.value ?: return
        val filtered = raw.filter { it.isDigit() || it == '.' }
        val changed = filtered != current.minMinutesText
        _state.value = current.copy(
            minMinutesText = filtered,
            forcedIds = if (changed) emptySet() else current.forcedIds,
            unpickedIds = if (changed) emptySet() else current.unpickedIds,
            lastSkippedIds = if (changed) emptyList() else current.lastSkippedIds,
            lastSkippedReasons = if (changed) emptyMap() else current.lastSkippedReasons,
            statusMessage = null
        )
    }

    fun updateMaxMinutes(raw: String) {
        val current = _state.value ?: return
        val filtered = raw.filter { it.isDigit() || it == '.' }
        val changed = filtered != current.maxMinutesText
        _state.value = current.copy(
            maxMinutesText = filtered,
            forcedIds = if (changed) emptySet() else current.forcedIds,
            unpickedIds = if (changed) emptySet() else current.unpickedIds,
            lastSkippedIds = if (changed) emptyList() else current.lastSkippedIds,
            lastSkippedReasons = if (changed) emptyMap() else current.lastSkippedReasons,
            statusMessage = null
        )
    }

    fun toggleNumberPrefix(enabled: Boolean) {
        _state.value = _state.value?.copy(addNumberPrefix = enabled)
    }

    fun toggleAutoScroll(enabled: Boolean) {
        _state.value = _state.value?.copy(autoScroll = enabled)
    }

    fun toggleSkipAlreadyQueued(enabled: Boolean) {
        val current = _state.value ?: return
        val changed = enabled != current.skipAlreadyQueued
        _state.value = current.copy(
            skipAlreadyQueued = enabled,
            forcedIds = if (changed) emptySet() else current.forcedIds,
            unpickedIds = if (changed) emptySet() else current.unpickedIds,
            lastSkippedIds = if (changed) emptyList() else current.lastSkippedIds,
            lastSkippedReasons = if (changed) emptyMap() else current.lastSkippedReasons
        )
    }

    fun toggleEmbedSubtitles(enabled: Boolean) {
        val current = _state.value ?: return
        _state.value = current.copy(
            embedSubtitles = enabled,
            saveSubtitleFile = if (enabled) false else current.saveSubtitleFile
        )
    }

    fun toggleSaveSubtitleFile(enabled: Boolean) {
        val current = _state.value ?: return
        _state.value = current.copy(
            saveSubtitleFile = enabled,
            embedSubtitles = if (enabled) false else current.embedSubtitles
        )
    }

    fun toggleSubtitleAutoFallback(enabled: Boolean) {
        val current = _state.value ?: return
        _state.value = current.copy(
            writeAutoSubtitles = enabled,
            subtitleLanguages = if (enabled) SubtitleTracks.ENGLISH_SUB_LANGS else "en"
        )
    }

    fun toggleEmbedChapters(enabled: Boolean) {
        _state.value = _state.value?.copy(embedChapters = enabled)
    }

    fun selectDownloadFolder(folder: String) {
        _state.value = _state.value?.copy(selectedDownloadFolder = folder)
    }

    // ---- Auto-scroll progress from YouTubeJsBridge ----

    fun beginAutoScroll(targetCount: Int, action: PendingScrollAction) {
        val current = _state.value ?: return
        _state.value = current.copy(
            isScrolling = true,
            scrollLoadedCount = current.items.size,
            scrollTargetCount = targetCount,
            pendingScrollAction = action,
            statusMessage = null
        )
    }

    /** Returns the [PendingScrollAction] to run now when auto-scroll completes cleanly. */
    fun onAutoScrollProgress(
        loaded: Int,
        need: Int,
        done: Boolean,
        reason: String,
        itemsJson: String
    ): PendingScrollAction {
        val current = _state.value ?: return PendingScrollAction.NONE
        val bundle = if (itemsJson.isNotBlank()) parseCollectedItemsJson(itemsJson) else null
        val parsed = bundle?.items ?: current.items
        val nextTotal = bundle?.totalCount?.takeIf { it > 0 } ?: current.totalAvailableCount
        val rangeErr = current.rangeText.trim().takeIf { it.isNotEmpty() }?.let {
            parseBatchRangeSpec(it, null).second
        }
        val actionToFire = if (done && reason != "stopped" && reason != "left_page") {
            current.pendingScrollAction
        } else {
            PendingScrollAction.NONE
        }
        val status = when {
            !done -> null
            reason == "left_page" -> "Stopped — you left the page."
            reason == "stopped" -> "Stopped loading at ${parsed.size} videos."
            else -> null
        }
        _state.value = current.copy(
            items = parsed.ifEmpty { current.items },
            totalAvailableCount = nextTotal,
            rangeError = rangeErr,
            isScrolling = !done,
            scrollLoadedCount = loaded,
            scrollTargetCount = need,
            pendingScrollAction = if (done) PendingScrollAction.NONE else current.pendingScrollAction,
            statusMessage = status ?: current.statusMessage
        )
        return actionToFire
    }

    // ---- Sub-picker (Choose videos / Skipped already queued) ----

    fun openChoosePicker() {
        val current = _state.value ?: return
        _state.value = current.copy(
            pickerMode = ChannelPickerMode.CHOOSE,
            pickerSearch = "",
            pickerSort = ChannelPickerSort.PAGE
        )
    }

    fun openSkippedPicker() {
        val current = _state.value ?: return
        if (current.skippedItemsForDialog().isEmpty()) return
        _state.value = current.copy(
            pickerMode = ChannelPickerMode.SKIPPED,
            pickerSearch = "",
            pickerSort = ChannelPickerSort.PAGE,
            skippedSelection = emptySet()
        )
    }

    fun closePicker() {
        val current = _state.value ?: return
        _state.value = current.copy(pickerMode = null, pickerSearch = "")
    }

    fun updatePickerSearch(raw: String) {
        _state.value = _state.value?.copy(pickerSearch = raw)
    }

    fun selectPickerSort(sort: ChannelPickerSort) {
        _state.value = _state.value?.copy(pickerSort = sort)
    }

    fun togglePickerItem(item: ChannelListVideoItem) {
        val current = _state.value ?: return
        if (current.pickerMode == ChannelPickerMode.SKIPPED) {
            val next = current.skippedSelection.toMutableSet()
            if (!next.add(item.videoId)) next.remove(item.videoId)
            _state.value = current.copy(skippedSelection = next)
            return
        }
        if (current.isExcludedByDefault(item)) {
            val next = current.forcedIds.toMutableSet()
            if (!next.add(item.videoId)) next.remove(item.videoId)
            _state.value = current.copy(
                forcedIds = next,
                unpickedIds = current.unpickedIds - item.videoId,
                lastSkippedIds = emptyList(),
                lastSkippedReasons = emptyMap()
            )
        } else {
            val next = current.unpickedIds.toMutableSet()
            if (!next.add(item.videoId)) next.remove(item.videoId)
            _state.value = current.copy(
                unpickedIds = next,
                forcedIds = current.forcedIds - item.videoId,
                lastSkippedIds = emptyList(),
                lastSkippedReasons = emptyMap()
            )
        }
    }

    /** Matches 1DM's `pickBulk`: acts only on items matching search and passing the duration filter. */
    fun bulkPickerAction(mode: String) {
        val current = _state.value ?: return
        val term = current.pickerSearch.trim().lowercase()
        val eligible = if (current.pickerMode == ChannelPickerMode.SKIPPED) {
            current.skippedItemsForDialog().filter { term.isEmpty() || it.title.lowercase().contains(term) }
        } else {
            current.rangedItems().filter {
                !current.isOutsideDuration(it) && (term.isEmpty() || it.title.lowercase().contains(term))
            }
        }
        if (current.pickerMode == ChannelPickerMode.SKIPPED) {
            val next = current.skippedSelection.toMutableSet()
            for (it in eligible) {
                when (mode) {
                    "all" -> next.add(it.videoId)
                    "none" -> next.remove(it.videoId)
                    "invert" -> if (!next.add(it.videoId)) next.remove(it.videoId)
                }
            }
            _state.value = current.copy(skippedSelection = next)
        } else {
            val nextUnpicked = current.unpickedIds.toMutableSet()
            val nextForced = current.forcedIds.toMutableSet()
            for (it in eligible) {
                val pickedNow = current.isPicked(it)
                val targetPicked = when (mode) {
                    "all" -> true
                    "none" -> false
                    else -> !pickedNow
                }
                if (current.isExcludedByDefault(it)) {
                    if (targetPicked) nextForced.add(it.videoId) else nextForced.remove(it.videoId)
                    nextUnpicked.remove(it.videoId)
                } else {
                    if (targetPicked) nextUnpicked.remove(it.videoId) else nextUnpicked.add(it.videoId)
                    nextForced.remove(it.videoId)
                }
            }
            _state.value = current.copy(
                unpickedIds = nextUnpicked,
                forcedIds = nextForced,
                lastSkippedIds = emptyList(),
                lastSkippedReasons = emptyMap()
            )
        }
    }

    // ---- Optional exact size measurement (3 staggered VisionOS workers) ----

    fun toggleMeasureExactSizes() {
        val current = _state.value ?: return
        if (current.isMeasuring) {
            cancelMeasure()
            _state.value = _state.value?.copy(isMeasuring = false, measureError = "Stopped measuring.")
            return
        }
        val targets = current.toDownloadItems()
        if (targets.isEmpty()) return
        val sig = current.qualitySignature
        val isAudio = current.isAudioOnlyTab
        val res = current.resolutionHeight
        val vCodec = current.videoCodec
        val aCodec = current.audioCodec
        val aQual = current.audioQuality
        val existingCache = if (current.measureSignature == sig) current.measuredBytesByVid else emptyMap()
        val toFetch = targets.filterNot { existingCache.containsKey(it.videoId) }

        if (toFetch.isEmpty()) {
            _state.value = current.copy(
                measureSignature = sig,
                isMeasuring = false,
                measureDone = targets.size,
                measureTotal = targets.size,
                measureError = null
            )
            return
        }

        _state.value = current.copy(
            measureSignature = sig,
            measuredBytesByVid = existingCache,
            isMeasuring = true,
            measureDone = targets.size - toFetch.size,
            measureTotal = targets.size,
            measureUnknown = 0,
            measureError = null
        )

        measureJob = viewModelScope.launch {
            val cacheMutex = Mutex()
            val results = existingCache.toMutableMap()
            val unknown = AtomicInteger(0)
            val done = AtomicInteger(targets.size - toFetch.size)
            val nextIdx = AtomicInteger(0)
            val failures = AtomicInteger(0)
            var activeVd: String? = InnerTubeFastClient.getCachedGoodVisionOsVisitorData()

            try {
                suspend fun ensureVisitorData(sampleVid: String): String? {
                    activeVd?.let { return it }
                    val fresh = InnerTubeFastClient.fetchFreshAnonymousVisitorData(sampleVid)
                    if (!fresh.isNullOrBlank()) activeVd = fresh
                    return activeVd
                }

                coroutineScope {
                    val workers = (0 until 3).map { workerIdx ->
                        async(Dispatchers.IO) {
                            if (workerIdx > 0) delay(workerIdx * 450L)
                            while (true) {
                                val idx = nextIdx.getAndIncrement()
                                if (idx >= toFetch.size) break
                                val item = toFetch[idx]
                                val vd = ensureVisitorData(item.videoId)
                                val bytes = if (!vd.isNullOrBlank()) {
                                    val outcome = InnerTubeFastClient.fetchVisionOsWithVisitorData(item.videoId, vd)
                                    val json = outcome.json
                                    if (json != null) {
                                        computeExactBytesFromPlayerJson(json, isAudio, res, vCodec, aCodec, aQual)
                                    } else {
                                        failures.incrementAndGet()
                                        null
                                    }
                                } else {
                                    failures.incrementAndGet()
                                    null
                                }
                                if (bytes != null && bytes > 0L) {
                                    cacheMutex.withLock { results[item.videoId] = bytes }
                                } else {
                                    unknown.incrementAndGet()
                                }
                                val dCount = done.incrementAndGet()
                                withContext(Dispatchers.Main.immediate) {
                                    val snap = _state.value ?: return@withContext
                                    if (snap.qualitySignature == sig) {
                                        _state.value = snap.copy(
                                            measuredBytesByVid = cacheMutex.withLock { results.toMap() },
                                            measureDone = dCount,
                                            measureUnknown = unknown.get()
                                        )
                                    }
                                }
                                delay(250L)
                            }
                        }
                    }
                    workers.awaitAll()
                }
                val snap = _state.value
                if (snap != null && snap.qualitySignature == sig) {
                    _state.value = snap.copy(
                        isMeasuring = false,
                        measureError = if (failures.get() > 0) "${failures.get()} could not be measured" else null
                    )
                }
            } catch (_: CancellationException) {
                // User cancelled or changed settings.
            } catch (e: Exception) {
                Timber.w(e, "ChannelDownloader: exact size estimate failed")
                _state.value = _state.value?.copy(isMeasuring = false, measureError = e.message ?: "Measure failed")
            }
        }
    }

    private fun cancelMeasure() {
        measureJob?.cancel()
        measureJob = null
    }

    // ---- Queue builder ----

    /**
     * Builds the batch [DownloadRequestSpec] for either the current filtered selection
     * (`onlyVideoIds == null`) or an explicit re-queue from the "See N skipped" picker.
     */
    fun buildQueueSpec(onlyVideoIds: Set<String>? = null): DownloadRequestSpec? {
        val current = _state.value ?: return null
        val isRequeue = onlyVideoIds != null
        val finalItems = if (isRequeue) {
            current.items.filter { it.videoId in onlyVideoIds }
        } else {
            current.selectedItems()
        }
        val skippedItems = if (!isRequeue) current.skippedItemsPreview() else emptyList()
        val skippedIds = skippedItems.map { it.videoId }
        val skippedReasons = skippedItems.associate { it.videoId to current.skipReasonsFor(it) }
        val allSkippedAreQueuedOnly = skippedItems.isNotEmpty() && skippedReasons.values.all {
            it == listOf(ChannelSkipReason.ALREADY_QUEUED)
        }
        val confirmation = channelQueueConfirmationMessage(
            queuedCount = finalItems.size,
            skippedCount = skippedIds.size,
            isRequeue = isRequeue,
            isAudioOnly = current.isAudioOnlyTab,
            skippedAllQueued = allSkippedAreQueuedOnly
        )

        if (!isRequeue) {
            _state.value = current.copy(
                lastSkippedIds = skippedIds,
                lastSkippedReasons = skippedReasons,
                statusMessage = confirmation
            )
        } else {
            val remainingSkipped = current.lastSkippedIds.filterNot { it in onlyVideoIds }
            val remainingReasons = current.lastSkippedReasons.filterKeys { it !in onlyVideoIds }
            _state.value = current.copy(
                lastSkippedIds = remainingSkipped,
                lastSkippedReasons = remainingReasons,
                pickerMode = null,
                skippedSelection = emptySet(),
                statusMessage = confirmation
            )
        }
        showToast(confirmation)

        if (finalItems.isEmpty()) return null

        val isAudio = current.isAudioOnlyTab
        val audioCap = batchAudioQualityToBitrateCap(current.audioQuality)
        val audioBuilderCodec = scriptAudioCodecToBuilder(current.audioCodec)
        val audioExt = if (current.audioCodec.equals(DownloadDefaults.AUDIO_CODEC_AAC, ignoreCase = true)) "m4a" else "opus"
        val formatSelector = if (isAudio) {
            FormatSelectorBuilder.buildAudioSelector(audioExt, audioCap)
        } else {
            FormatSelectorBuilder.buildVideoSelector(
                current.resolutionHeight,
                current.videoCodec,
                audioBuilderCodec,
                null,
                audioCap
            )
        }
        val batchItems = finalItems.mapIndexed { idx, item ->
            val rawTitle = item.title
            val title = if (current.addNumberPrefix) {
                val prefix = String.format("%02d - ", idx + 1)
                val stripped = rawTitle.replace(Regex("""^\d{1,3}\s*[-.]\s*"""), "")
                "$prefix$stripped"
            } else {
                rawTitle
            }
            BatchPlaylistItem(
                url = item.url,
                title = title,
                author = current.title,
                durationSeconds = item.durationSeconds,
                thumbnailUrl = item.thumbnailUrl,
                isSelected = true
            )
        }
        val mergeAudioExt = when {
            isAudio -> null
            current.audioCodec.equals(DownloadDefaults.AUDIO_CODEC_OPUS, ignoreCase = true) -> "opus"
            current.audioCodec.equals(DownloadDefaults.AUDIO_CODEC_AAC, ignoreCase = true) -> "m4a"
            else -> null
        }
        val wantsSubs = !isAudio && (current.embedSubtitles || current.saveSubtitleFile)
        val estimateTotal = current.toBatchEstimate().totalBytes

        return DownloadRequestSpec(
            url = current.sourceUrl,
            title = current.title,
            author = current.title,
            thumbnailUrl = finalItems.firstOrNull()?.thumbnailUrl,
            mediaType = if (isAudio) "AUDIO" else "VIDEO",
            targetHeight = if (isAudio) null else current.resolutionHeight,
            formatSelector = formatSelector,
            outputExtension = current.effectiveOutputContainer,
            expectedSizeBytes = estimateTotal,
            durationSeconds = 0L,
            isBatch = true,
            batchUrls = batchItems.map { it.url },
            batchItems = batchItems,
            embedSubtitles = if (isAudio) false else current.embedSubtitles,
            embedChapters = if (isAudio) false else current.embedChapters,
            subtitleLanguages = if (wantsSubs) SubtitleTracks.sanitizeYtDlpSubLanguages(current.subtitleLanguages) else null,
            writeAutoSubtitles = current.writeAutoSubtitles,
            saveSubtitleFile = if (isAudio) false else current.saveSubtitleFile,
            downloadFolder = current.selectedDownloadFolder,
            videoCodecPreference = if (isAudio) null else current.videoCodec,
            mergeAudioExtension = mergeAudioExt,
            mergeAudioBitrateKbps = audioCap,
            allowDuplicates = isRequeue || finalItems.any { current.isAlreadyQueued(it.videoId) }
        )
    }

    override fun onCleared() {
        cancelMeasure()
        clearToast()
        super.onCleared()
    }

    private fun indexMarkers(markers: List<QueuedTaskMarker>): Map<String, QueuedTaskMarker> {
        val map = LinkedHashMap<String, QueuedTaskMarker>(markers.size)
        for (m in markers) {
            val vid = m.videoId?.takeIf { it.isNotBlank() }
                ?: DualEngineMetadataResolver.extractVideoId(m.url)
            if (!vid.isNullOrBlank()) {
                val prev = map[vid]
                if (prev == null || m.createdAt > prev.createdAt) {
                    map[vid] = m
                }
            }
        }
        return map
    }

    private data class CollectedBundle(
        val key: String,
        val totalCount: Int,
        val items: List<ChannelListVideoItem>
    )

    private fun parseCollectedItemsJson(raw: String): CollectedBundle {
        return runCatching {
            val root = JSONObject(raw)
            val key = root.optString("key")
            val totalCount = root.optInt("totalCount", 0).coerceAtLeast(0)
            val arr = root.optJSONArray("items") ?: return CollectedBundle(key, totalCount, emptyList())
            val list = ArrayList<ChannelListVideoItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val vid = obj.optString("videoId").trim()
                if (vid.isEmpty()) continue
                val url = obj.optString("url").ifBlank { "https://www.youtube.com/watch?v=$vid" }
                val idx = obj.optInt("index", list.size + 1)
                val title = obj.optString("title").ifBlank { "Video $vid" }
                val dur = obj.optLong("durationSeconds", 0L).coerceAtLeast(0L)
                val thumb = obj.optString("thumbnailUrl").ifBlank { "https://i.ytimg.com/vi/$vid/default.jpg" }
                list.add(ChannelListVideoItem(vid, url, idx, title, dur, thumb))
            }
            CollectedBundle(key, totalCount, list)
        }.getOrElse { CollectedBundle("", 0, emptyList()) }
    }

    private fun computeExactBytesFromPlayerJson(
        playerJson: JSONObject,
        isAudioOnly: Boolean,
        targetHeight: Int,
        videoCodec: String,
        audioCodec: String,
        audioQuality: String
    ): Long? {
        val adaptive = playerJson.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            ?: return null
        data class RawFmt(
            val isVideo: Boolean,
            val height: Int,
            val codec: String,
            val bitrate: Long,
            val contentLength: Long,
            val defaultTrack: Boolean
        )
        val videos = mutableListOf<RawFmt>()
        val audios = mutableListOf<RawFmt>()
        for (i in 0 until adaptive.length()) {
            val f = adaptive.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType").lowercase()
            val clen = f.optString("contentLength").toLongOrNull() ?: 0L
            val bitrate = f.optLong("bitrate", 0L)
            if (mime.startsWith("video/")) {
                val vCodec = when {
                    mime.contains("av01") || mime.contains("av1") -> "AV1"
                    mime.contains("vp9") || mime.contains("vp09") -> "VP9"
                    else -> "H.264"
                }
                videos.add(RawFmt(true, f.optInt("height", 0), vCodec, bitrate, clen, false))
            } else if (mime.startsWith("audio/")) {
                val aCodec = when {
                    mime.contains("opus") || mime.contains("webm") -> "Opus"
                    else -> "AAC"
                }
                val isDefault = f.optJSONObject("audioTrack")?.optBoolean("audioIsDefault", false) ?: true
                audios.add(RawFmt(false, 0, aCodec, bitrate, clen, isDefault))
            }
        }
        fun pickAudio(): RawFmt? {
            if (audios.isEmpty()) return null
            val defaults = audios.filter { it.defaultTrack }.ifEmpty { audios }
            val wanted = audioCodec.trim().uppercase()
            val filtered = when (wanted) {
                "OPUS", "WEBM" -> defaults.filter { it.codec == "Opus" }.ifEmpty { defaults }
                "AAC", "M4A" -> defaults.filter { it.codec == "AAC" }.ifEmpty { defaults }
                else -> defaults
            }.sortedByDescending { it.bitrate }
            return when (audioQuality.trim().lowercase()) {
                "high" -> filtered.first()
                "low" -> filtered.last()
                "medium" -> filtered[filtered.size / 2]
                else -> {
                    val target = audioQuality.trim().toLongOrNull()?.times(1000L)
                    if (target != null) filtered.minByOrNull { kotlin.math.abs(it.bitrate - target) } else filtered.first()
                }
            }
        }
        val aPick = pickAudio() ?: return null
        if (isAudioOnly) return aPick.contentLength.takeIf { it > 0L }
        val exactV = videos.filter { it.height == targetHeight && it.codec.equals(videoCodec, true) }
            .maxByOrNull { it.bitrate }
            ?: videos.filter { it.height == targetHeight }.maxByOrNull { it.bitrate }
        val vPick = exactV ?: run {
            val upper = videos.filter { it.height > targetHeight }.map { it.height }.distinct().sorted()
            if (upper.isNotEmpty()) {
                val tier = videos.filter { it.height == upper.first() }
                tier.filter { it.codec.equals(videoCodec, true) }.maxByOrNull { it.bitrate }
                    ?: tier.maxByOrNull { it.bitrate }
            } else {
                videos.filter { it.height < targetHeight }.maxByOrNull { it.height } ?: videos.firstOrNull()
            }
        } ?: return null
        return if (vPick.contentLength > 0L && aPick.contentLength > 0L) {
            vPick.contentLength + aPick.contentLength
        } else null
    }
}
