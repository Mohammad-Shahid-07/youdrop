package com.youdrop.app.ui.modal

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.youdrop.app.core.extractor.AudioQualityOption
import com.youdrop.app.core.extractor.FormatSelectorBuilder
import com.youdrop.app.core.extractor.ResolvedMediaInfo
import com.youdrop.app.core.extractor.VideoQualityOption
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.extractor.sortedForPicker
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.ui.theme.OxaniumFontFamily
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class AudioTrackGroup(
    val trackKey: String,
    val label: String,
    val isOriginal: Boolean,
    val streams: List<AudioQualityOption>
)

private fun buildAudioTrackGroups(allOptions: List<AudioQualityOption>): List<AudioTrackGroup> {
    val distinct = sortAudioStreams(allOptions.distinctBy { it.streamKey })
    if (distinct.isEmpty()) return emptyList()
    val grouped = linkedMapOf<String, MutableList<AudioQualityOption>>()
    for (s in distinct) {
        grouped.getOrPut(s.trackKey) { mutableListOf() }.add(s)
    }
    val groups = grouped.entries.map { (key, list) ->
        val sample = list.first()
        val isOrig = sample.isOriginalTrackAmong(distinct)
        val langName = sample.audioLanguage?.takeIf { it.isNotBlank() }?.let { tag ->
            runCatching {
                val loc = Locale.forLanguageTag(tag)
                loc.getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() }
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
        AudioTrackGroup(key, label, isOrig, list.sortedByDescending { it.bitrateKbps })
    }
    return groups.sortedWith(
        compareByDescending<AudioTrackGroup> { it.isOriginal }
            .thenBy { it.label.lowercase(Locale.ROOT) }
    )
}

private fun isOpusStream(stream: AudioQualityOption): Boolean =
    stream.extension.equals("opus", ignoreCase = true) ||
        stream.acodec.contains("opus", ignoreCase = true)

private fun pickClosestStream(
    streams: List<AudioQualityOption>,
    preferOpus: Boolean,
    targetBitrateKbps: Int
): AudioQualityOption? {
    if (streams.isEmpty()) return null
    val codecPool = streams.filter { isOpusStream(it) == preferOpus }.ifEmpty { streams }
    if (targetBitrateKbps <= 0) return codecPool.maxByOrNull { it.bitrateKbps }
    return codecPool.minByOrNull { abs(it.bitrateKbps - targetBitrateKbps) } ?: codecPool.first()
}

@Composable
internal fun FuturisticSingleAndPlaylistSheet(
    state: QualityPickerUiState.Success,
    onTabSelected: (Boolean) -> Unit,
    onVideoHeightSelected: (Int) -> Unit,
    onVideoVariantSelected: (VideoQualityOption) -> Unit,
    onMergeAudioStreamSelected: (String?) -> Unit,
    onBatchVideoCodecSelected: (String) -> Unit,
    onBatchAudioCodecSelected: (String) -> Unit,
    onBatchAudioQualitySelected: (String) -> Unit,
    onAudioSelected: (String) -> Unit,
    onToggleBatchItem: (String) -> Unit,
    onToggleSelectAll: (Boolean) -> Unit,
    onBatchRangeChanged: (String) -> Unit,
    onToggleNumberPrefix: (Boolean) -> Unit,
    onToggleCutSponsor: (Boolean) -> Unit,
    onToggleEmbedSubtitles: (Boolean) -> Unit,
    onToggleSaveSubtitleFile: (Boolean) -> Unit,
    onToggleSubtitleAutoFallback: (Boolean) -> Unit,
    onToggleEmbedChapters: (Boolean) -> Unit,
    onMoveItemUp: (Int) -> Unit,
    onMoveItemDown: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onDownloadFolderSelected: (String) -> Unit,
    onStartDownload: () -> Unit
) {
    val palette = rememberFuturisticPalette()
    val info = state.mediaInfo
    val isBatch = info is ResolvedMediaInfo.PlaylistOrChannel
    val singleSponsors = (info as? ResolvedMediaInfo.SingleVideo)?.sponsorSegments ?: emptyList()
    val hasSponsors = singleSponsors.isNotEmpty()
    val activeOptionsCount = (if (isBatch && state.addNumberPrefix) 1 else 0) +
        (if (!isBatch && hasSponsors && state.cutSponsor) 1 else 0) +
        (if (state.embedSubtitles) 1 else 0) +
        (if (state.saveSubtitleFile) 1 else 0) +
        (if (state.embedChapters) 1 else 0)

    var selectedNav by remember(isBatch) { mutableIntStateOf(0) }
    var showAllLanguages by remember { mutableStateOf(false) }

    val selectedPlaylistItems = remember(isBatch, state.orderedBatchItems, state.selectedBatchUrls) {
        if (isBatch) state.orderedBatchItems.filter { it.url in state.selectedBatchUrls } else emptyList()
    }
    val totalSelectedDurationSec = remember(isBatch, selectedPlaylistItems, state.orderedBatchItems, info.durationSeconds) {
        if (isBatch) {
            resolveBatchDurationSeconds(selectedPlaylistItems, state.orderedBatchItems)
        } else {
            info.durationSeconds.takeIf { it > 0 } ?: 180L
        }
    }

    val navTabs = if (isBatch) {
        listOf("Format", "Videos · ${state.selectedBatchUrls.size}", "Options · $activeOptionsCount")
    } else {
        listOf("Format", "Options · $activeOptionsCount")
    }
    val safeNav = selectedNav.coerceIn(0, navTabs.lastIndex)

    fun mergedBytesFor(
        option: VideoQualityOption?,
        s: QualityPickerUiState.Success = state
    ): Long = mergedVideoAudioBytes(option, s.effectiveMergeAudio)

    val effectiveBatchAudioCodec = normalizeBatchAudioCodecForHud(state.batchAudioCodec, state.batchVideoCodec)

    fun batchEstimateFor(audioOnly: Boolean): BatchSizeEstimate =
        if (!isBatch) {
            BatchSizeEstimate(0L, 0L)
        } else if (audioOnly) {
            val kbps = batchAudioTargetKbps(state.batchVideoCodec, effectiveBatchAudioCodec, state.batchAudioQuality)
            BatchSizeEstimate(0L, (kbps * 1000L * totalSelectedDurationSec) / 8L)
        } else {
            estimateBatchSize(
                height = state.selectedVideoHeight,
                durationSeconds = totalSelectedDurationSec,
                videoCodec = state.batchVideoCodec,
                audioCodec = effectiveBatchAudioCodec,
                audioQuality = state.batchAudioQuality
            )
        }

    fun batchContainerFor(audioOnly: Boolean): String =
        if (audioOnly) {
            if (effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "m4a" else "opus"
        } else {
            resolveBatchContainer(state.batchVideoCodec, effectiveBatchAudioCodec)
        }
    val batchEstimate = remember(
        isBatch,
        state.selectedVideoHeight,
        totalSelectedDurationSec,
        state.batchVideoCodec,
        effectiveBatchAudioCodec,
        state.batchAudioQuality,
        state.isAudioOnlyTab
    ) {
        batchEstimateFor(state.isAudioOnlyTab)
    }
    val effectiveBatchContainer = batchContainerFor(state.isAudioOnlyTab)

    val ctaTitle: String
    val ctaSubtitle: String
    val ctaEnabled: Boolean
    if (isBatch) {
        ctaEnabled = state.selectedBatchUrls.isNotEmpty()
        ctaTitle = if (ctaEnabled) "Download Playlist" else "Select at least 1 video"
        ctaSubtitle = if (ctaEnabled) {
            val sz = formatBytes(batchEstimate.totalBytes).takeIf { it.isNotBlank() }
            listOfNotNull("${state.selectedBatchUrls.size} videos", sz, effectiveBatchContainer.uppercase()).joinToString(" · ")
        } else {
            "Pick at least one video to continue"
        }
    } else if (state.isAudioOnlyTab) {
        val stream = state.effectiveAudioOnlyStream
        val aCodec = if (stream != null && isOpusStream(stream)) "Opus" else "AAC"
        val aOut = stream?.extension?.uppercase() ?: state.selectedAudioExtension.uppercase()
        val aLabel = if ((stream?.bitrateKbps ?: state.selectedAudioBitrateKbps) > 0) {
            "$aCodec ${stream?.bitrateKbps ?: state.selectedAudioBitrateKbps}k"
        } else aCodec
        val groups = remember(info.audioOptions) { buildAudioTrackGroups(info.audioOptions) }
        val activeGroup = groups.firstOrNull { g -> g.streams.any { it.streamKey == stream?.streamKey } }
        val langSuffix = if (activeGroup != null && !activeGroup.isOriginal) " · ${activeGroup.label.replace(" (auto)", "")}" else ""
        ctaEnabled = true
        ctaTitle = "Download audio$langSuffix"
        ctaSubtitle = listOfNotNull(aLabel, stream?.formattedSize?.takeIf { it.isNotBlank() }, aOut).joinToString(" · ")
    } else {
        val vOpt = state.selectedVideoOption
        val out = state.effectiveOutputContainer.uppercase()
        val groups = remember(info.audioOptions) { buildAudioTrackGroups(info.audioOptions) }
        val activeMerge = state.effectiveMergeAudio
        val activeGroup = groups.firstOrNull { g -> g.streams.any { it.streamKey == activeMerge?.streamKey } }
        val langSuffix = if (vOpt?.isMuxed != true && activeGroup != null && !activeGroup.isOriginal) {
            " · ${activeGroup.label.replace(" (auto)", "")}"
        } else ""
        val totalSize = formatBytes(mergedBytesFor(vOpt))
        ctaEnabled = true
        ctaTitle = "Download ${state.selectedVideoHeight}p · ${vOpt?.vcodec ?: "Video"}$langSuffix"
        ctaSubtitle = listOfNotNull(totalSize.takeIf { it.isNotBlank() }, out).joinToString(" · ")
    }

    FuturisticSheetShell(
        palette = palette,
        title = info.title,
        subtitle = if (isBatch) "Select quality & playlist videos" else "Select quality & tap download below",
        isAudioTab = state.isAudioOnlyTab,
        onMediaTabSelected = onTabSelected,
        navTabs = navTabs,
        selectedNavIndex = safeNav,
        onNavSelected = { selectedNav = it },
        ctaTitle = ctaTitle,
        ctaSubtitle = ctaSubtitle,
        ctaEnabled = ctaEnabled,
        onCtaClick = onStartDownload
    ) { mediaIsAudio, pageIndex ->
        val pageState = if (mediaIsAudio == state.isAudioOnlyTab) state else state.copy(isAudioOnlyTab = mediaIsAudio)
        val pageBatchEstimate = batchEstimateFor(pageState.isAudioOnlyTab)
        val pageBatchContainer = batchContainerFor(pageState.isAudioOnlyTab)
        when {
            // Options tab (last index on both single & playlist)
            pageIndex == navTabs.lastIndex -> {
                val tiles = buildStandardOptionTiles(
                    isBatch = isBatch,
                    hasSponsors = hasSponsors,
                    addNumberPrefix = state.addNumberPrefix,
                    cutSponsor = state.cutSponsor,
                    embedSubtitles = state.embedSubtitles,
                    saveSubtitleFile = state.saveSubtitleFile,
                    writeAutoSubtitles = state.writeAutoSubtitles,
                    embedChapters = state.embedChapters,
                    onToggleNumberPrefix = onToggleNumberPrefix,
                    onToggleCutSponsor = onToggleCutSponsor,
                    onToggleEmbedSubtitles = onToggleEmbedSubtitles,
                    onToggleSaveSubtitleFile = onToggleSaveSubtitleFile,
                    onToggleSubtitleAutoFallback = onToggleSubtitleAutoFallback,
                    onToggleEmbedChapters = onToggleEmbedChapters
                )
                FuturisticOptionsTabContent(
                    palette = palette,
                    selectedFolder = state.selectedDownloadFolder,
                    onFolderSelected = onDownloadFolderSelected,
                    tiles = tiles,
                    activeCount = activeOptionsCount
                )
            }

            // Playlist Videos tab
            isBatch && pageIndex == 1 -> {
                FuturisticPlaylistVideosTab(
                    palette = palette,
                    state = pageState,
                    onRangeChanged = onBatchRangeChanged,
                    onToggleItem = onToggleBatchItem,
                    onToggleSelectAll = onToggleSelectAll,
                    onMoveUp = onMoveItemUp,
                    onMoveDown = onMoveItemDown,
                    onMoveItem = onMoveItem
                )
            }

            // Format tab — Standard Playlist
            isBatch -> {
                val heights = remember(info.videoOptions) {
                    info.videoOptions.map { it.height }.distinct().sortedDescending()
                }
                val batchAudioLabel = if (effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "AAC" else "Opus"
                val batchKbps = batchAudioTargetKbps(state.batchVideoCodec, effectiveBatchAudioCodec, state.batchAudioQuality)

                if (!pageState.isAudioOnlyTab) {
                    val sizes = heights.associateWith { h ->
                        estimateBatchSize(h, totalSelectedDurationSec, pageState.batchVideoCodec, effectiveBatchAudioCodec, pageState.batchAudioQuality).totalBytes
                    }
                    val maxBytes = (sizes.values.maxOrNull() ?: 1L).coerceAtLeast(1L)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        heights.chunked(3).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                row.forEach { h ->
                                    val b = sizes[h] ?: 0L
                                    FuturisticQualityTile(
                                        palette = palette,
                                        title = "${h}p",
                                        sizeText = formatBytes(b),
                                        barFraction = b.toFloat() / maxBytes.toFloat(),
                                        isSelected = h == pageState.selectedVideoHeight,
                                        onClick = { onVideoHeightSelected(h) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }

                    FuturisticInlinePillRow(
                        palette = palette,
                        label = "Video codec",
                        options = DownloadDefaults.VIDEO_CODEC_OPTIONS.map { it to it },
                        selectedKey = pageState.batchVideoCodec,
                        onSelected = onBatchVideoCodecSelected
                    )

                    Text(
                        text = "Selected: ${pageState.batchVideoCodec} · ${pageBatchContainer.uppercase()} · ${pageState.selectedBatchUrls.size} videos · ${formatBytes(pageBatchEstimate.totalBytes)}",
                        style = oxStyle(10.5.toInt(), palette.textMuted, FontWeight.Normal, 14)
                    )
                }

                // Audio format (AAC | Opus only, per A3) + 5-bar equalizer (same on Video & Audio tabs, per A4)
                FuturisticInlinePillRow(
                    palette = palette,
                    label = "Audio format",
                    options = listOf(
                        DownloadDefaults.AUDIO_CODEC_AAC to "AAC (M4A)",
                        DownloadDefaults.AUDIO_CODEC_OPUS to "Opus (WebM)"
                    ),
                    selectedKey = effectiveBatchAudioCodec,
                    onSelected = onBatchAudioCodecSelected
                )

                FuturisticEqualizerBitrateRow(
                    palette = palette,
                    selectedQuality = pageState.batchAudioQuality,
                    onSelected = onBatchAudioQualitySelected
                )

                FuturisticStackedSizeBar(
                    palette = palette,
                    videoBytes = if (pageState.isAudioOnlyTab) 0L else pageBatchEstimate.videoBytes,
                    audioBytes = pageBatchEstimate.audioBytes,
                    centeredSummary = if (pageState.isAudioOnlyTab) {
                        "Total (${pageState.selectedBatchUrls.size} videos): $batchAudioLabel ${batchKbps}k · ${formatBytes(pageBatchEstimate.audioBytes)} · saved as ${pageBatchContainer.uppercase()}"
                    } else {
                        "Total (${pageState.selectedBatchUrls.size} videos): Video ${formatBytes(pageBatchEstimate.videoBytes)} + Audio ($batchAudioLabel ${batchKbps}k) ${formatBytes(pageBatchEstimate.audioBytes)} = ${formatBytes(pageBatchEstimate.totalBytes)} · saved as ${pageBatchContainer.uppercase()}"
                    }
                )
            }

            // Format tab — Single Video (Video mode & Audio mode)
            else -> {
                val audioGroups = remember(info.audioOptions) { buildAudioTrackGroups(info.audioOptions) }
                val activeAudioStream = if (pageState.isAudioOnlyTab) pageState.effectiveAudioOnlyStream else pageState.effectiveMergeAudio
                val activeGroup = audioGroups.firstOrNull { g -> g.streams.any { it.streamKey == activeAudioStream?.streamKey } }
                    ?: audioGroups.firstOrNull()
                val applyStream: (AudioQualityOption) -> Unit = { stream ->
                    if (pageState.isAudioOnlyTab) onAudioSelected(stream.streamKey)
                    else onMergeAudioStreamSelected(stream.streamKey)
                }

                if (!pageState.isAudioOnlyTab) {
                    val heights = remember(info.videoOptions) {
                        info.videoOptions.map { it.height }.distinct().sortedDescending()
                    }
                    val sizes = heights.associateWith { h ->
                        estimateSingleVideoSizeBytes(
                            info = info,
                            height = h,
                            selectedOption = pageState.selectedVideoOption,
                            durationSeconds = totalSelectedDurationSec,
                            mergeAudio = pageState.effectiveMergeAudio
                        )
                    }
                    val maxBytes = (sizes.values.maxOrNull() ?: 1L).coerceAtLeast(1L)

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        heights.chunked(3).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                row.forEach { h ->
                                    val b = sizes[h] ?: 0L
                                    FuturisticQualityTile(
                                        palette = palette,
                                        title = "${h}p",
                                        sizeText = formatBytes(b),
                                        barFraction = b.toFloat() / maxBytes.toFloat(),
                                        isSelected = h == pageState.selectedVideoHeight,
                                        onClick = { onVideoHeightSelected(h) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }

                    // Video format / codec fieldset
                    val variants = remember(info.videoOptions, pageState.selectedVideoHeight) {
                        info.videoOptions.filter { it.height == pageState.selectedVideoHeight }
                    }
                    if (variants.isNotEmpty()) {
                        FuturisticFieldsetBox(
                            palette = palette,
                            label = "Video format / codec",
                            trailingText = "${variants.size} option${if (variants.size == 1) "" else "s"} available"
                        ) {
                            variants.chunked(3).forEachIndexed { rIdx, row ->
                                if (rIdx > 0) Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    row.forEach { variant ->
                                        val isSel = pageState.selectedVideoOption?.let {
                                            it.vcodec == variant.vcodec && it.fps == variant.fps &&
                                                it.container == variant.container && it.directStreamUrl == variant.directStreamUrl
                                        } ?: (variant == variants.first())
                                        val fpsTag = if (variant.fps >= 50) " 60" else ""
                                        val sz = formatBytes(mergedBytesFor(variant, pageState))
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (isSel) palette.selectedBg else Color.Transparent)
                                                .border(
                                                    1.dp,
                                                    if (isSel) palette.selectedBorder else palette.subtleBorder,
                                                    RoundedCornerShape(12.dp)
                                                )
                                                .clickable { onVideoVariantSelected(variant) },
                                            verticalArrangement = Arrangement.Center,
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                text = "${variant.vcodec}$fpsTag · ${variant.container.uppercase()}",
                                                style = oxStyle(11, if (isSel) palette.accent else palette.textPrimary, FontWeight.Bold, 14),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (sz.isNotBlank()) {
                                                Spacer(modifier = Modifier.height(3.dp))
                                                Text(
                                                    text = sz,
                                                    style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 10.sp, color = if (isSel) palette.accent else palette.textMuted)
                                                )
                                            }
                                        }
                                    }
                                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                                }
                            }
                            pageState.selectedVideoOption?.let { sel ->
                                Spacer(modifier = Modifier.height(7.dp))
                                Text(
                                    text = "Selected: ${sel.vcodec} · ${pageState.effectiveOutputContainer.uppercase()} · ${sel.fps}fps · ${formatBytes(mergedBytesFor(sel, pageState))}",
                                    style = TextStyle(
                                        fontFamily = OxaniumFontFamily,
                                        fontSize = 10.5.sp,
                                        color = palette.textMuted,
                                        textAlign = TextAlign.Center
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                // Audio selectors (language + codec + 2-column quality box — identical box style on Video & Audio tabs per A4!)
                val videoIsMuxed = !pageState.isAudioOnlyTab && pageState.selectedVideoOption?.isMuxed == true
                if (videoIsMuxed) {
                    FuturisticNoticeCard(
                        palette = palette,
                        text = "Audio is already inside this format. Pick a DASH quality to choose a separate audio track."
                    )
                } else if (activeGroup != null) {
                    // Audio language fieldset (only shows real tracks from info.audioOptions)
                    FuturisticFieldsetBox(palette = palette, label = "Audio language") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val quickGroups = if (audioGroups.size <= 3) {
                                audioGroups
                            } else {
                                val second = audioGroups.firstOrNull { !it.isOriginal && it.label.contains("English", true) }
                                    ?: audioGroups.getOrNull(1)
                                listOfNotNull(audioGroups.firstOrNull(), second).distinctBy { it.trackKey }
                            }
                            val activeOutsideQuick = quickGroups.none { it.trackKey == activeGroup.trackKey }
                            quickGroups.forEach { g ->
                                val isSel = g.trackKey == activeGroup.trackKey
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isSel) palette.selectedBg else Color.Transparent)
                                        .border(1.dp, if (isSel) palette.selectedBorder else palette.subtleBorder, RoundedCornerShape(12.dp))
                                        .clickable {
                                            val preferOpus = activeAudioStream?.let { isOpusStream(it) } ?: true
                                            pickClosestStream(g.streams, preferOpus, activeAudioStream?.bitrateKbps ?: 0)?.let(applyStream)
                                        }
                                        .padding(horizontal = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = g.label,
                                        style = oxStyle(11, if (isSel) palette.accent else palette.textPrimary, if (isSel) FontWeight.Bold else FontWeight.Normal, 14),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            if (audioGroups.size > quickGroups.size) {
                                FuturisticDashedTileButton(
                                    palette = palette,
                                    text = if (activeOutsideQuick) activeGroup.label else "All languages",
                                    onClick = { showAllLanguages = true },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // Audio codec fieldset
                    val hasAac = activeGroup.streams.any { !isOpusStream(it) }
                    val hasOpus = activeGroup.streams.any { isOpusStream(it) }
                    val currentIsOpus = activeAudioStream?.let { isOpusStream(it) } ?: hasOpus
                    if (hasAac || hasOpus) {
                        FuturisticFieldsetBox(palette = palette, label = "Audio codec") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (hasAac) {
                                    val isSel = !currentIsOpus
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isSel) palette.selectedBg else Color.Transparent)
                                            .border(1.dp, if (isSel) palette.selectedBorder else palette.subtleBorder, RoundedCornerShape(12.dp))
                                            .clickable {
                                                pickClosestStream(activeGroup.streams, preferOpus = false, targetBitrateKbps = activeAudioStream?.bitrateKbps ?: 0)
                                                    ?.let(applyStream)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "AAC (M4A)",
                                            style = oxStyle(11, if (isSel) palette.accent else palette.textPrimary, if (isSel) FontWeight.Bold else FontWeight.Normal)
                                        )
                                    }
                                }
                                if (hasOpus) {
                                    val isSel = currentIsOpus
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isSel) palette.selectedBg else Color.Transparent)
                                            .border(1.dp, if (isSel) palette.selectedBorder else palette.subtleBorder, RoundedCornerShape(12.dp))
                                            .clickable {
                                                pickClosestStream(activeGroup.streams, preferOpus = true, targetBitrateKbps = activeAudioStream?.bitrateKbps ?: 0)
                                                    ?.let(applyStream)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Opus (WebM)",
                                            style = oxStyle(11, if (isSel) palette.accent else palette.textPrimary, if (isSel) FontWeight.Bold else FontWeight.Normal)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Audio quality 2-column compact box (used identically on BOTH Video and Audio tabs per A4!)
                    val codecStreams = activeGroup.streams
                        .filter { isOpusStream(it) == currentIsOpus }
                        .ifEmpty { activeGroup.streams }
                        .sortedByDescending { it.bitrateKbps }
                    FuturisticFieldsetBox(palette = palette, label = "Audio quality") {
                        codecStreams.chunked(2).forEachIndexed { rIdx, row ->
                            if (rIdx > 0) Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                row.forEach { stream ->
                                    val isSel = activeAudioStream?.streamKey == stream.streamKey
                                    val codecTag = if (isOpusStream(stream)) "Opus" else "AAC"
                                    val qName = if (stream.bitrateKbps > 0) "$codecTag ${stream.bitrateKbps}k" else codecTag
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(if (isSel) palette.selectedBg else Color.Transparent)
                                            .border(1.dp, if (isSel) palette.selectedBorder else palette.subtleBorder, RoundedCornerShape(12.dp))
                                            .clickable { applyStream(stream) },
                                        verticalArrangement = Arrangement.Center,
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = qName,
                                            style = oxStyle(11, if (isSel) palette.accent else palette.textPrimary, FontWeight.Bold, 15),
                                            maxLines = 1
                                        )
                                        if (stream.formattedSize.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = stream.formattedSize,
                                                style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 10.sp, color = if (isSel) palette.accent else palette.textMuted)
                                            )
                                        }
                                    }
                                }
                                repeat(2 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }

                    // Dual-color breakdown bar / summary
                    val aLabel = activeAudioStream?.let {
                        val c = if (isOpusStream(it)) "Opus" else "AAC"
                        if (it.bitrateKbps > 0) "$c ${it.bitrateKbps}k" else c
                    } ?: ""
                    val aBytes = activeAudioStream?.estimatedBytes ?: 0L
                    val vBytes = if (pageState.isAudioOnlyTab) 0L else (pageState.selectedVideoOption?.videoOnlyBytes ?: 0L)
                    FuturisticStackedSizeBar(
                        palette = palette,
                        videoBytes = vBytes,
                        audioBytes = aBytes,
                        centeredSummary = if (pageState.isAudioOnlyTab) {
                            "$aLabel · ${formatBytes(aBytes)} · saved as ${(activeAudioStream?.extension ?: pageState.selectedAudioExtension).uppercase()}"
                        } else {
                            "Video ${formatBytes(vBytes)} + $aLabel · ${formatBytes(aBytes)} = ${formatBytes(vBytes + aBytes)} · saved as ${pageState.effectiveOutputContainer.uppercase()}"
                        }
                    )
                }

                // In-sheet "All languages" picker dialog (only render once, from the active media page)
                if (showAllLanguages && mediaIsAudio == state.isAudioOnlyTab) {
                    Dialog(
                        onDismissRequest = { showAllLanguages = false },
                        properties = DialogProperties(usePlatformDefaultWidth = false)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .heightIn(max = 480.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(palette.cardBg)
                                .border(1.dp, palette.selectedBorder, RoundedCornerShape(24.dp))
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Audio language", style = oxStyle(15, palette.textPrimary, FontWeight.Bold))
                                IconButton(onClick = { showAllLanguages = false }) {
                                    Icon(Icons.Default.Close, contentDescription = "Close", tint = palette.textPrimary)
                                }
                            }
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                audioGroups.forEach { g ->
                                    val isSel = g.trackKey == activeGroup?.trackKey
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .clickable {
                                                val preferOpus = activeAudioStream?.let { isOpusStream(it) } ?: true
                                                pickClosestStream(g.streams, preferOpus, activeAudioStream?.bitrateKbps ?: 0)?.let(applyStream)
                                                showAllLanguages = false
                                            }
                                            .padding(horizontal = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = g.label,
                                            style = oxStyle(13, if (isSel) palette.accent else palette.textPrimary, if (isSel) FontWeight.Bold else FontWeight.Normal),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (isSel) {
                                            Icon(Icons.Default.Check, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.cardBorder))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FuturisticPlaylistVideosTab(
    palette: FuturisticPalette,
    state: QualityPickerUiState.Success,
    onRangeChanged: (String) -> Unit,
    onToggleItem: (String) -> Unit,
    onToggleSelectAll: (Boolean) -> Unit,
    onMoveUp: (Int) -> Unit,
    onMoveDown: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var draggingItemUrl by remember { mutableStateOf<String?>(null) }
    var draggingFromIndex by remember { mutableIntStateOf(-1) }
    var draggingTargetIndex by remember { mutableIntStateOf(-1) }

    FuturisticOutlinedField(
        palette = palette,
        label = "Video range",
        value = state.batchRangeText,
        placeholder = "e.g. 1, 6, 1-5, blank for all",
        onValueChange = onRangeChanged,
        isError = state.batchRangeError != null,
        supportingText = state.batchRangeError
    )

    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Playlist Videos (${state.selectedBatchUrls.size}/${state.orderedBatchItems.size})",
            style = oxStyle(14, palette.textPrimary, FontWeight.Bold)
        )
        Text(
            text = if (state.selectedBatchUrls.size == state.orderedBatchItems.size) "Deselect All" else "Select All",
            style = oxStyle(12, palette.accent, FontWeight.Bold),
            modifier = Modifier.clickable {
                onToggleSelectAll(state.selectedBatchUrls.size != state.orderedBatchItems.size)
            }
        )
    }

    val density = LocalDensity.current
    val fallbackSlotPx = with(density) { 52.dp.toPx() }
    var listRowHeightPx by remember { mutableFloatStateOf(fallbackSlotPx) }
    val animatedPlaceholderY by animateFloatAsState(
        targetValue = draggingTargetIndex.coerceAtLeast(0) * listRowHeightPx,
        animationSpec = tween(140),
        label = "hudDropSlot"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(palette.cardBg)
            .border(1.dp, palette.cardBorder, RoundedCornerShape(16.dp))
            .drawBehind {
                if (draggingItemUrl != null && draggingTargetIndex >= 0 && listRowHeightPx > 0f) {
                    drawRoundRect(
                        color = palette.accent.copy(alpha = 0.12f),
                        topLeft = Offset(2.dp.toPx(), animatedPlaceholderY),
                        size = Size(size.width - 4.dp.toPx(), listRowHeightPx),
                        cornerRadius = CornerRadius(10.dp.toPx())
                    )
                    drawRoundRect(
                        color = palette.accent.copy(alpha = 0.75f),
                        topLeft = Offset(2.dp.toPx(), animatedPlaceholderY),
                        size = Size(size.width - 4.dp.toPx(), listRowHeightPx),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                        style = Stroke(1.5.dp.toPx())
                    )
                }
            }
    ) {
        state.orderedBatchItems.forEachIndexed { index, item ->
            key(item.url) {
                val checked = item.url in state.selectedBatchUrls
                val isDragging = draggingItemUrl == item.url
                val currentIndex by rememberUpdatedState(index)
                val currentCount by rememberUpdatedState(state.orderedBatchItems.size)
                var dragOffsetY by remember { mutableFloatStateOf(0f) }
                var rowSlotPx by remember { mutableFloatStateOf(fallbackSlotPx) }
                val shiftTarget = if (draggingItemUrl != null && !isDragging && draggingFromIndex >= 0) {
                    when {
                        draggingFromIndex < draggingTargetIndex && index > draggingFromIndex && index <= draggingTargetIndex -> -rowSlotPx
                        draggingTargetIndex < draggingFromIndex && index >= draggingTargetIndex && index < draggingFromIndex -> rowSlotPx
                        else -> 0f
                    }
                } else 0f
                val animatedShift by animateFloatAsState(shiftTarget, tween(140), label = "hudRowShift")
                val epTag = remember(item.title) { extractEpisodeBadge(item.title) }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .onSizeChanged { s ->
                            if (s.height > 0) {
                                rowSlotPx = s.height.toFloat()
                                listRowHeightPx = s.height.toFloat()
                            }
                        }
                        .graphicsLayer {
                            translationY = if (isDragging) dragOffsetY else animatedShift
                            shadowElevation = if (isDragging) 10f else 0f
                        }
                        .background(if (isDragging) palette.selectedBg else Color.Transparent)
                        .clickable { onToggleItem(item.url) }
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (checked) palette.accent else Color.Transparent)
                            .border(1.dp, if (checked) palette.accent else palette.dashedBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = String.format("%02d", index + 1),
                            style = oxStyle(11, if (checked) palette.ctaText else palette.textMuted, FontWeight.Bold, 13)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = oxStyle(12, palette.textPrimary, FontWeight.Bold, 16),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (epTag != null) {
                                Text(
                                    text = epTag,
                                    style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = palette.accentSecondary),
                                    modifier = Modifier
                                        .border(1.dp, palette.accentSecondary.copy(alpha = 0.7f), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            if (item.durationSeconds > 0L) {
                                val h = item.durationSeconds / 3600
                                val m = (item.durationSeconds % 3600) / 60
                                val s = item.durationSeconds % 60
                                val durText = if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
                                Text(
                                    text = durText,
                                    style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 10.5.sp, color = palette.textMuted)
                                )
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(enabled = index > 0) { onMoveUp(index) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowUp,
                            contentDescription = "Move up",
                            tint = if (index > 0) palette.textPrimary else Color.Transparent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(enabled = index < state.orderedBatchItems.lastIndex) { onMoveDown(index) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Move down",
                            tint = if (index < state.orderedBatchItems.lastIndex) palette.textPrimary else Color.Transparent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .pointerInput(item.url) {
                                detectVerticalDragGestures(
                                    onDragStart = {
                                        draggingItemUrl = item.url
                                        draggingFromIndex = currentIndex
                                        draggingTargetIndex = currentIndex
                                        dragOffsetY = 0f
                                    },
                                    onDragEnd = {
                                        val target = draggingTargetIndex
                                        if (target >= 0 && target != currentIndex) onMoveItem(currentIndex, target)
                                        dragOffsetY = 0f
                                        draggingItemUrl = null
                                        draggingFromIndex = -1
                                        draggingTargetIndex = -1
                                    },
                                    onDragCancel = {
                                        dragOffsetY = 0f
                                        draggingItemUrl = null
                                        draggingFromIndex = -1
                                        draggingTargetIndex = -1
                                    },
                                    onVerticalDrag = { change, dragAmount ->
                                        change.consume()
                                        val slot = rowSlotPx.coerceAtLeast(1f)
                                        val maxUp = -currentIndex * slot
                                        val maxDown = (currentCount - 1 - currentIndex).coerceAtLeast(0) * slot
                                        dragOffsetY = (dragOffsetY + dragAmount).coerceIn(maxUp, maxDown)
                                        val newTarget = (currentIndex + (dragOffsetY / slot).roundToInt())
                                            .coerceIn(0, (currentCount - 1).coerceAtLeast(0))
                                        if (newTarget != draggingTargetIndex) {
                                            draggingTargetIndex = newTarget
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.DragHandle,
                            contentDescription = "Drag to reorder",
                            tint = if (isDragging) palette.accent else palette.textMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                if (index < state.orderedBatchItems.lastIndex) {
                    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(palette.cardBorder))
                }
            }
        }
    }
}
