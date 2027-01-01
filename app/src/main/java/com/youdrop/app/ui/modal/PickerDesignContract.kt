package com.youdrop.app.ui.modal

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.youdrop.app.core.extractor.AudioQualityOption
import com.youdrop.app.core.extractor.BatchPlaylistItem
import com.youdrop.app.core.extractor.ResolvedMediaInfo
import com.youdrop.app.core.extractor.VideoQualityOption
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.preferences.DownloadDefaults
import java.util.Locale
import kotlin.math.abs

/**
 * Registered download picker UI designs.
 *
 * Adding a new design in the future:
 *  1. Add an enum entry here.
 *  2. Implement [PickerDesignRenderer] using [SingleOrPlaylistPickerModel] and [ChannelPickerModel].
 *  3. Register it in [PickerDesignRegistry].
 *
 * Because all feature math, track grouping, option tiles, and action callbacks live in this
 * contract, every design automatically stays 100% feature-consistent at compile time.
 */
enum class PickerDesign(
    val id: String,
    val label: String,
    val description: String
) {
    MODERN(
        id = "modern",
        label = "Modern",
        description = "Tabbed app-theme design with solid selection pills and progress ring"
    ),
    CLASSIC(
        id = "classic",
        label = "Classic",
        description = "Original compact single-scroll picker sheets"
    );

    companion object {
        fun fromClassicToggle(useClassic: Boolean): PickerDesign =
            if (useClassic) CLASSIC else MODERN

        fun fromId(id: String?): PickerDesign =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MODERN
    }
}

interface PickerDesignRenderer {
    val design: PickerDesign
    val scrimAlpha: Float
    val useFloatingCardChrome: Boolean

    @Composable
    fun RenderSingleOrPlaylist(
        model: SingleOrPlaylistPickerModel,
        actions: SingleOrPlaylistPickerActions
    )

    @Composable
    fun RenderChannel(
        model: ChannelPickerModel,
        actions: ChannelPickerActions
    )
}

object PickerDesignRegistry {
    private val renderers: Map<PickerDesign, PickerDesignRenderer> = mapOf(
        PickerDesign.MODERN to ModernPickerDesignRenderer,
        PickerDesign.CLASSIC to ClassicPickerDesignRenderer
    )

    fun rendererFor(design: PickerDesign): PickerDesignRenderer =
        renderers[design] ?: ModernPickerDesignRenderer
}

data class PickerOptionTile(
    val id: String,
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    val onCheckedChange: (Boolean) -> Unit
)

data class PickerAudioTrackGroup(
    val trackKey: String,
    val label: String,
    val isOriginal: Boolean,
    val streams: List<AudioQualityOption>
)

data class SingleOrPlaylistPickerModel(
    val state: QualityPickerUiState.Success,
    val isBatch: Boolean,
    val hasSponsors: Boolean,
    val activeOptionsCount: Int,
    val selectedDurationSec: Long,
    val effectiveBatchAudioCodec: String,
    val effectiveBatchContainer: String,
    val batchVideoBytes: Long,
    val batchAudioBytes: Long,
    val batchTotalBytes: Long,
    val audioGroups: List<PickerAudioTrackGroup>,
    val ctaTitle: String,
    val ctaSubtitle: String,
    val ctaEnabled: Boolean
) {
    fun mergedBytesFor(option: VideoQualityOption?): Long {
        if (option == null) return 0L
        if (option.isMuxed) return option.estimatedTotalBytes.takeIf { it > 0L } ?: option.videoOnlyBytes
        val aBytes = state.effectiveMergeAudio?.estimatedBytes?.takeIf { it > 0L } ?: option.audioStreamBytes
        return option.videoOnlyBytes + aBytes
    }

    /** Shared resolution-tile size used by all picker designs. */
    fun resolutionSizeBytes(
        height: Int,
        stateOverride: QualityPickerUiState.Success = state
    ): Long = estimatePickerResolutionSizeBytes(
        state = stateOverride,
        isBatch = isBatch,
        height = height,
        durationSeconds = selectedDurationSec
    )
}

data class SingleOrPlaylistPickerActions(
    val onTabSelected: (Boolean) -> Unit,
    val onVideoHeightSelected: (Int) -> Unit,
    val onVideoVariantSelected: (VideoQualityOption) -> Unit,
    val onMergeAudioStreamSelected: (String?) -> Unit,
    val onBatchVideoCodecSelected: (String) -> Unit,
    val onBatchAudioCodecSelected: (String) -> Unit,
    val onBatchAudioQualitySelected: (String) -> Unit,
    val onAudioSelected: (String) -> Unit,
    val onToggleBatchItem: (String) -> Unit,
    val onToggleSelectAll: (Boolean) -> Unit,
    val onBatchRangeChanged: (String) -> Unit,
    val onToggleNumberPrefix: (Boolean) -> Unit,
    val onToggleCutSponsor: (Boolean) -> Unit,
    val onToggleEmbedSubtitles: (Boolean) -> Unit,
    val onToggleSaveSubtitleFile: (Boolean) -> Unit,
    val onToggleSubtitleAutoFallback: (Boolean) -> Unit,
    val onToggleEmbedChapters: (Boolean) -> Unit,
    val onMoveItemUp: (Int) -> Unit,
    val onMoveItemDown: (Int) -> Unit,
    val onMoveItem: (Int, Int) -> Unit,
    val onDownloadFolderSelected: (String) -> Unit,
    val onStartDownload: () -> Unit
)

data class ChannelPickerModel(
    val state: ChannelDownloaderState,
    val viewModel: ChannelDownloaderViewModel,
    val ranged: List<ChannelListVideoItem>,
    val selected: List<ChannelListVideoItem>,
    val toDownload: List<ChannelListVideoItem>,
    val rangeNeed: Int,
    val rangeNeedsAutoLoad: Boolean,
    val queuedInRange: Int,
    val skippedPreviewCount: Int,
    val outsideDuration: Int,
    val ctaEstimate: ChannelCtaEstimate,
    val measuredBytes: Long,
    val measuredCount: Int,
    val measuredTotal: Int,
    val hasMeasured: Boolean,
    val selectedDurationSec: Long,
    val effectiveAudioCodec: String,
    val effectiveContainer: String,
    val audioCodecLabel: String,
    val audioKbps: Int,
    val videoBytes: Long,
    val audioBytes: Long,
    val totalBytes: Long,
    val activeOptionsCount: Int,
    val canQueue: Boolean,
    val ctaTitle: String,
    val ctaSubtitle: String
)

data class ChannelPickerActions(
    val onQueueRequested: () -> Unit,
    val onOpenPickerRequested: () -> Unit,
    val onStopScroll: () -> Unit
)

/** Shared option tiles builder so every design exposes the exact same Advanced Options switches. */
fun buildStandardPickerOptionTiles(
    isBatch: Boolean,
    hasSponsors: Boolean,
    includePrefixTile: Boolean,
    addNumberPrefix: Boolean,
    cutSponsor: Boolean,
    embedSubtitles: Boolean,
    saveSubtitleFile: Boolean,
    writeAutoSubtitles: Boolean,
    embedChapters: Boolean,
    onToggleNumberPrefix: ((Boolean) -> Unit)? = null,
    onToggleCutSponsor: ((Boolean) -> Unit)? = null,
    onToggleEmbedSubtitles: (Boolean) -> Unit,
    onToggleSaveSubtitleFile: (Boolean) -> Unit,
    onToggleSubtitleAutoFallback: (Boolean) -> Unit,
    onToggleEmbedChapters: (Boolean) -> Unit
): List<PickerOptionTile> = buildList {
    add(
        PickerOptionTile(
            id = "embed_subs",
            icon = Icons.Default.ClosedCaption,
            title = "Embed subtitles",
            subtitle = "English manual → auto fallback · WebVTT",
            checked = embedSubtitles,
            onCheckedChange = onToggleEmbedSubtitles
        )
    )
    add(
        PickerOptionTile(
            id = "save_vtt",
            icon = Icons.Default.Description,
            title = "Save .vtt subtitles",
            subtitle = "Validated WebVTT sidecar next to media",
            checked = saveSubtitleFile,
            onCheckedChange = onToggleSaveSubtitleFile
        )
    )
    if (embedSubtitles || saveSubtitleFile) {
        add(
            PickerOptionTile(
                id = "auto_sub_fallback",
                icon = Icons.Default.Autorenew,
                title = "Auto-caption fallback",
                subtitle = "Use auto captions when manual English is missing",
                checked = writeAutoSubtitles,
                onCheckedChange = onToggleSubtitleAutoFallback
            )
        )
    }
    add(
        PickerOptionTile(
            id = "embed_chapters",
            icon = Icons.Default.Bookmark,
            title = "Embed chapters",
            subtitle = "Include chapter markers in file",
            checked = embedChapters,
            onCheckedChange = onToggleEmbedChapters
        )
    )
    if (includePrefixTile && isBatch && onToggleNumberPrefix != null) {
        add(
            PickerOptionTile(
                id = "prefix_numbering",
                icon = Icons.Default.FormatListNumbered,
                title = "Prefix numbering",
                subtitle = "Number tracks 01, 02... in playlist order",
                checked = addNumberPrefix,
                onCheckedChange = onToggleNumberPrefix
            )
        )
    }
    if (!isBatch && hasSponsors && onToggleCutSponsor != null) {
        add(
            PickerOptionTile(
                id = "cut_sponsor",
                icon = Icons.Default.ContentCut,
                title = "Cut sponsor segment",
                subtitle = "Detected in chapter markers",
                checked = cutSponsor,
                onCheckedChange = onToggleCutSponsor
            )
        )
    }
}

fun isOpusAudioStream(stream: AudioQualityOption): Boolean =
    stream.extension.equals("opus", ignoreCase = true) ||
        stream.acodec.contains("opus", ignoreCase = true)

fun buildPickerAudioTrackGroups(allOptions: List<AudioQualityOption>): List<PickerAudioTrackGroup> {
    val distinct = sortAudioStreams(allOptions.distinctBy { it.streamKey })
    if (distinct.isEmpty()) return emptyList()
    val grouped = linkedMapOf<String, MutableList<AudioQualityOption>>()
    for (s in distinct) {
        grouped.getOrPut(s.trackKey) { mutableListOf() }.add(s)
    }
    return grouped.entries.map { (key, list) ->
        val sample = list.first()
        val isOrig = sample.isOriginalTrackAmong(distinct)
        val langName = sample.audioLanguage?.takeIf { it.isNotBlank() }?.let { tag ->
            runCatching {
                Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() }
            }.getOrNull()
        }
        val baseName = sample.audioTrackName?.takeIf { it.isNotBlank() }
            ?.replace(Regex("""\s*original\s*""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: langName
        val label = when {
            isOrig && !baseName.isNullOrBlank() -> "Original · $baseName"
            isOrig -> "Original"
            !baseName.isNullOrBlank() -> baseName
            else -> key
        }
        PickerAudioTrackGroup(key, label, isOrig, list.sortedByDescending { it.bitrateKbps })
    }.sortedWith(
        compareByDescending<PickerAudioTrackGroup> { it.isOriginal }
            .thenBy { it.label.lowercase(Locale.ROOT) }
    )
}

fun pickClosestAudioStream(
    streams: List<AudioQualityOption>,
    preferOpus: Boolean,
    targetBitrateKbps: Int
): AudioQualityOption? {
    if (streams.isEmpty()) return null
    val codecPool = streams.filter { isOpusAudioStream(it) == preferOpus }.ifEmpty { streams }
    if (targetBitrateKbps <= 0) return codecPool.maxByOrNull { it.bitrateKbps }
    return codecPool.minByOrNull { abs(it.bitrateKbps - targetBitrateKbps) } ?: codecPool.first()
}

fun normalizeBatchAudioCodecChoice(codec: String, videoCodec: String): String =
    when (codec.trim().uppercase(Locale.ROOT)) {
        "AAC", "M4A" -> DownloadDefaults.AUDIO_CODEC_AAC
        "OPUS", "WEBM" -> DownloadDefaults.AUDIO_CODEC_OPUS
        else -> if (videoCodec.equals("H.264", ignoreCase = true)) {
            DownloadDefaults.AUDIO_CODEC_AAC
        } else {
            DownloadDefaults.AUDIO_CODEC_OPUS
        }
    }

fun buildSingleOrPlaylistModel(state: QualityPickerUiState.Success): SingleOrPlaylistPickerModel {
    val info = state.mediaInfo
    val isBatch = info is ResolvedMediaInfo.PlaylistOrChannel
    val singleSponsors = (info as? ResolvedMediaInfo.SingleVideo)?.sponsorSegments ?: emptyList()
    val hasSponsors = singleSponsors.isNotEmpty()
    val activeOptionsCount = (if (isBatch && state.addNumberPrefix) 1 else 0) +
        (if (!isBatch && hasSponsors && state.cutSponsor) 1 else 0) +
        (if (state.embedSubtitles) 1 else 0) +
        (if (state.saveSubtitleFile) 1 else 0) +
        (if (state.embedChapters) 1 else 0)

    val selectedPlaylistItems = if (isBatch) {
        state.orderedBatchItems.filter { it.url in state.selectedBatchUrls }
    } else emptyList()
    val totalDurationSec = if (isBatch) {
        resolveBatchDurationSeconds(selectedPlaylistItems, state.orderedBatchItems)
    } else {
        info.durationSeconds.takeIf { it > 0L } ?: 180L
    }

    val effectiveBatchAudioCodec = normalizeBatchAudioCodecChoice(state.batchAudioCodec, state.batchVideoCodec)
    val effectiveBatchContainer = if (state.isAudioOnlyTab) {
        if (effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "m4a" else "opus"
    } else {
        resolveBatchContainer(state.batchVideoCodec, effectiveBatchAudioCodec)
    }
    val batchEst = if (!isBatch) {
        BatchSizeEstimate(0L, 0L)
    } else if (state.isAudioOnlyTab) {
        val kbps = batchAudioTargetKbps(state.batchVideoCodec, effectiveBatchAudioCodec, state.batchAudioQuality)
        BatchSizeEstimate(0L, (kbps * 1000L * totalDurationSec) / 8L)
    } else {
        estimateBatchSize(
            height = state.selectedVideoHeight,
            durationSeconds = totalDurationSec,
            videoCodec = state.batchVideoCodec,
            audioCodec = effectiveBatchAudioCodec,
            audioQuality = state.batchAudioQuality
        )
    }
    val audioGroups = if (isBatch) emptyList() else buildPickerAudioTrackGroups(info.audioOptions)

    fun mergedBytes(option: VideoQualityOption?): Long {
        if (option == null) return 0L
        if (option.isMuxed) return option.estimatedTotalBytes.takeIf { it > 0L } ?: option.videoOnlyBytes
        val aBytes = state.effectiveMergeAudio?.estimatedBytes?.takeIf { it > 0L } ?: option.audioStreamBytes
        return option.videoOnlyBytes + aBytes
    }

    val ctaTitle: String
    val ctaSubtitle: String
    val ctaEnabled: Boolean
    if (isBatch) {
        val count = state.selectedBatchUrls.size
        ctaEnabled = count > 0
        val aLabel = if (effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "AAC" else "Opus"
        val kbps = batchAudioTargetKbps(state.batchVideoCodec, effectiveBatchAudioCodec, state.batchAudioQuality)
        val qLabel = if (state.isAudioOnlyTab) "$aLabel ${kbps}k" else "${state.selectedVideoHeight}p ${state.batchVideoCodec}"
        ctaTitle = if (ctaEnabled) "Download Playlist · $qLabel" else "Select at least 1 video"
        ctaSubtitle = if (ctaEnabled) {
            listOfNotNull(
                "$count videos",
                formatBytes(batchEst.totalBytes).takeIf { it.isNotBlank() },
                effectiveBatchContainer.uppercase(Locale.ROOT)
            ).joinToString(" · ")
        } else {
            "Pick at least one video to continue"
        }
    } else if (state.isAudioOnlyTab) {
        val stream = state.effectiveAudioOnlyStream
        val aCodec = if (stream != null && isOpusAudioStream(stream)) "Opus" else "AAC"
        val kbps = stream?.bitrateKbps?.takeIf { it > 0 } ?: state.selectedAudioBitrateKbps
        val aLabel = if (kbps > 0) "$aCodec ${kbps}k" else aCodec
        val out = (stream?.extension ?: state.selectedAudioExtension).uppercase(Locale.ROOT)
        val activeGroup = audioGroups.firstOrNull { g -> g.streams.any { it.streamKey == stream?.streamKey } }
        val langSuffix = if (activeGroup != null && !activeGroup.isOriginal) " · ${activeGroup.label.replace(" (auto)", "")}" else ""
        ctaEnabled = true
        ctaTitle = "Download audio · $aLabel$langSuffix"
        ctaSubtitle = listOfNotNull(stream?.formattedSize?.takeIf { it.isNotBlank() }, out).joinToString(" · ")
    } else {
        val vOpt = state.selectedVideoOption
        val out = state.effectiveOutputContainer.uppercase(Locale.ROOT)
        val activeMerge = state.effectiveMergeAudio
        val activeGroup = audioGroups.firstOrNull { g -> g.streams.any { it.streamKey == activeMerge?.streamKey } }
        val langSuffix = if (vOpt?.isMuxed != true && activeGroup != null && !activeGroup.isOriginal) {
            " · ${activeGroup.label.replace(" (auto)", "")}"
        } else ""
        ctaEnabled = true
        ctaTitle = "Download ${state.selectedVideoHeight}p · ${vOpt?.vcodec ?: "Video"}$langSuffix"
        ctaSubtitle = listOfNotNull(formatBytes(mergedBytes(vOpt)).takeIf { it.isNotBlank() }, out).joinToString(" · ")
    }

    return SingleOrPlaylistPickerModel(
        state = state,
        isBatch = isBatch,
        hasSponsors = hasSponsors,
        activeOptionsCount = activeOptionsCount,
        selectedDurationSec = totalDurationSec,
        effectiveBatchAudioCodec = effectiveBatchAudioCodec,
        effectiveBatchContainer = effectiveBatchContainer,
        batchVideoBytes = batchEst.videoBytes,
        batchAudioBytes = batchEst.audioBytes,
        batchTotalBytes = batchEst.totalBytes,
        audioGroups = audioGroups,
        ctaTitle = ctaTitle,
        ctaSubtitle = ctaSubtitle,
        ctaEnabled = ctaEnabled
    )
}

fun buildChannelModel(
    state: ChannelDownloaderState,
    viewModel: ChannelDownloaderViewModel
): ChannelPickerModel {
    val ranged = state.rangedItems()
    val selected = state.selectedItems()
    val toDownload = state.toDownloadItems()
    val rangeNeed = state.rangeNeededCount()
    val rangeNeedsAutoLoad = state.rangeNeedsAutoLoad()
    // Count the ranged selection, not `selectedItems()`: with "Skip already queued" enabled the
    // queued videos are intentionally excluded from selection, which previously made this 0.
    val queuedInRange = state.queuedInRangeCount()
    val skippedQueuedCount = state.skippedQueuedItems().size
    val skippedPreviewCount = state.skippedItemsForDialog().size
    val outsideDuration = state.outsideDurationCountInRange()
    val ctaEstimate = state.ctaEstimate()
    val (measuredBytes, measuredCount, measuredTotal) = state.measuredSummary()
    val hasMeasured = measuredCount > 0 && state.measureSignature == state.qualitySignature
    val effectiveAudioCodec = normalizeBatchAudioCodecChoice(state.audioCodec, state.videoCodec)
    val audioCodecLabel = if (effectiveAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "AAC" else "Opus"
    val audioKbps = batchAudioTargetKbps(state.videoCodec, effectiveAudioCodec, state.audioQuality)
    val allItemsForAvg = state.items.map {
        BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds)
    }
    val selectedDurationSec = resolveBatchDurationSeconds(
        selectedItems = toDownload.map {
            BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds)
        },
        allItems = allItemsForAvg
    )
    val est = if (state.isAudioOnlyTab) {
        BatchSizeEstimate(0L, (audioKbps * 1000L * selectedDurationSec) / 8L)
    } else {
        estimateBatchSize(state.resolutionHeight, selectedDurationSec, state.videoCodec, effectiveAudioCodec, state.audioQuality)
    }
    val effectiveContainer = if (state.isAudioOnlyTab) {
        if (effectiveAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "m4a" else "opus"
    } else {
        resolveBatchContainer(state.videoCodec, effectiveAudioCodec)
    }
    val activeOptionsCount = (if (state.embedSubtitles) 1 else 0) +
        (if (state.saveSubtitleFile) 1 else 0) +
        (if (state.embedChapters) 1 else 0)
    val unit = if (state.isAudioOnlyTab) "tracks" else "videos"
    val canQueue = state.rangeError == null && (toDownload.isNotEmpty() || state.autoScroll || rangeNeedsAutoLoad)
    val displaySize = when {
        hasMeasured && ctaEstimate.unloadedCount == 0 -> "~${formatBytes(measuredBytes)}"
        ctaEstimate.scaledTotalBytes > 0L ->
            "${if (ctaEstimate.isSizeApproximate) "~" else ""}${formatBytes(ctaEstimate.scaledTotalBytes)}"
        else -> ""
    }
    val targetLabel = if (state.isAudioOnlyTab) "$audioCodecLabel ${audioKbps}k" else "${state.resolutionHeight}p ${state.videoCodec}"
    val ctaTitle = when {
        state.isScrolling -> "Stop scrolling"
        state.isChannel -> "Queue Channel · $targetLabel"
        else -> "Queue Playlist · $targetLabel"
    }
    val ctaSubtitle = when {
        state.isScrolling -> "${state.scrollLoadedCount} videos loaded so far"
        state.rangeError != null -> state.rangeError
        !canQueue && skippedQueuedCount > 0 && state.skipAlreadyQueued ->
            "$skippedQueuedCount already queued · use Choose videos to re-download"
        !canQueue -> "No matching videos loaded"
        ctaEstimate.downloadCount == 0 && (state.autoScroll || rangeNeedsAutoLoad) ->
            "Loads videos when queued · ${effectiveContainer.uppercase(Locale.ROOT)}"
        else -> listOfNotNull(
            "${if (ctaEstimate.isApproximate) "~" else ""}${ctaEstimate.downloadCount} $unit",
            if (ctaEstimate.queuedCount > 0 && state.skipAlreadyQueued) "${ctaEstimate.queuedCount} already queued" else null,
            displaySize.takeIf { it.isNotBlank() },
            effectiveContainer.uppercase(Locale.ROOT)
        ).joinToString(" · ")
    }
    return ChannelPickerModel(
        state = state,
        viewModel = viewModel,
        ranged = ranged,
        selected = selected,
        toDownload = toDownload,
        rangeNeed = rangeNeed,
        rangeNeedsAutoLoad = rangeNeedsAutoLoad,
        queuedInRange = queuedInRange,
        skippedPreviewCount = skippedPreviewCount,
        outsideDuration = outsideDuration,
        ctaEstimate = ctaEstimate,
        measuredBytes = measuredBytes,
        measuredCount = measuredCount,
        measuredTotal = measuredTotal,
        hasMeasured = hasMeasured,
        selectedDurationSec = selectedDurationSec,
        effectiveAudioCodec = effectiveAudioCodec,
        effectiveContainer = effectiveContainer,
        audioCodecLabel = audioCodecLabel,
        audioKbps = audioKbps,
        videoBytes = est.videoBytes,
        audioBytes = est.audioBytes,
        totalBytes = est.totalBytes,
        activeOptionsCount = activeOptionsCount,
        canQueue = canQueue,
        ctaTitle = ctaTitle,
        ctaSubtitle = ctaSubtitle
    )
}

/** Shared helper returning the compact episode badge (`E02`, `EP 3102`) if present in a title. */
internal fun extractPickerEpisodeBadge(title: String): String? {
    val m = Regex("""\b(?:EP|Ep|E)\s*\.?\s*(\d{1,5})\b""").find(title) ?: return null
    val num = m.groupValues[1]
    return if (num.length <= 2) "E${num.padStart(2, '0')}" else "EP $num"
}

/** Playlist/Channel audio-bitrate presets shared by every design (no hardcoded divergence). */
internal data class BatchAudioQualityPreset(val key: String, val label: String)

internal val BATCH_AUDIO_QUALITY_PRESETS: List<BatchAudioQualityPreset> = listOf(
    BatchAudioQualityPreset(DownloadDefaults.AUDIO_QUALITY_HIGH, "130-160k"),
    BatchAudioQualityPreset(DownloadDefaults.AUDIO_QUALITY_128, "128k"),
    BatchAudioQualityPreset(DownloadDefaults.AUDIO_QUALITY_MEDIUM, "Medium"),
    BatchAudioQualityPreset(DownloadDefaults.AUDIO_QUALITY_70, "70k"),
    BatchAudioQualityPreset(DownloadDefaults.AUDIO_QUALITY_LOW, "48k")
)

/** Clean reusable renderer wrapper for the Classic picker design. */
object ClassicPickerDesignRenderer : PickerDesignRenderer {
    override val design: PickerDesign = PickerDesign.CLASSIC
    override val scrimAlpha: Float = 0.55f
    override val useFloatingCardChrome: Boolean = true

    @Composable
    override fun RenderSingleOrPlaylist(
        model: SingleOrPlaylistPickerModel,
        actions: SingleOrPlaylistPickerActions
    ) {
        SuccessContentView(
            state = model.state,
            onTabSelected = actions.onTabSelected,
            onVideoHeightSelected = actions.onVideoHeightSelected,
            onVideoVariantSelected = actions.onVideoVariantSelected,
            onMergeAudioStreamSelected = actions.onMergeAudioStreamSelected,
            onBatchVideoCodecSelected = actions.onBatchVideoCodecSelected,
            onBatchAudioCodecSelected = actions.onBatchAudioCodecSelected,
            onBatchAudioQualitySelected = actions.onBatchAudioQualitySelected,
            onAudioSelected = actions.onAudioSelected,
            onToggleBatchItem = actions.onToggleBatchItem,
            onToggleSelectAll = actions.onToggleSelectAll,
            onBatchRangeChanged = actions.onBatchRangeChanged,
            onToggleNumberPrefix = actions.onToggleNumberPrefix,
            onToggleCutSponsor = actions.onToggleCutSponsor,
            onToggleEmbedSubtitles = actions.onToggleEmbedSubtitles,
            onToggleSaveSubtitleFile = actions.onToggleSaveSubtitleFile,
            onToggleSubtitleAutoFallback = actions.onToggleSubtitleAutoFallback,
            onToggleEmbedChapters = actions.onToggleEmbedChapters,
            onMoveItemUp = actions.onMoveItemUp,
            onMoveItemDown = actions.onMoveItemDown,
            onMoveItem = actions.onMoveItem,
            onDownloadFolderSelected = actions.onDownloadFolderSelected,
            onStartDownload = actions.onStartDownload
        )
    }

    @Composable
    override fun RenderChannel(
        model: ChannelPickerModel,
        actions: ChannelPickerActions
    ) {
        ChannelDownloaderContent(
            state = model.state,
            viewModel = model.viewModel,
            model = model,
            onQueueRequested = actions.onQueueRequested,
            onOpenPickerRequested = actions.onOpenPickerRequested,
            onStopScroll = actions.onStopScroll
        )
    }
}
