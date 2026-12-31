package com.youdrop.app.ui.modal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.core.extractor.AudioQualityOption
import com.youdrop.app.core.extractor.DownloadRequestSpec
import com.youdrop.app.core.extractor.FormatSelectorBuilder
import com.youdrop.app.core.extractor.ResolvedMediaInfo
import com.youdrop.app.core.extractor.VideoQualityOption
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.ui.common.EpisodeBadge
import com.youdrop.app.ui.theme.AppTheme
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualityPickerBottomSheet(
    viewModel: QualityPickerViewModel,
    onConfirmDownload: (DownloadRequestSpec) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val state by viewModel.uiState.collectAsState()
    val defaults by DownloadDefaults.defaults.collectAsState()
    val useClassic = defaults.classicFormatPicker
    val theme = AppTheme.colors

    if (state != null) {
        ModalBottomSheet(
            onDismissRequest = {
                viewModel.dismiss()
                onDismiss()
            },
            sheetState = sheetState,
            containerColor = Color.Transparent,
            dragHandle = null,
            scrimColor = Color.Black.copy(alpha = if (useClassic) 0.55f else 0.72f)
        ) {
            val configuration = LocalConfiguration.current
            val maxSheetHeight = (configuration.screenHeightDp * (if (useClassic) 0.88f else 0.92f)).dp
            val uiState = state
            if (!useClassic && uiState is QualityPickerUiState.Success) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxSheetHeight)
                ) {
                    FuturisticSingleAndPlaylistSheet(
                        state = uiState,
                        onTabSelected = { isAudioOnly -> viewModel.selectTab(isAudioOnly) },
                        onVideoHeightSelected = { h -> viewModel.selectVideoHeight(h) },
                        onVideoVariantSelected = { variant -> viewModel.selectVideoVariant(variant) },
                        onMergeAudioStreamSelected = { key -> viewModel.selectMergeAudioStream(key) },
                        onBatchVideoCodecSelected = { codec -> viewModel.selectBatchVideoCodec(codec) },
                        onBatchAudioCodecSelected = { codec -> viewModel.selectBatchAudioCodec(codec) },
                        onBatchAudioQualitySelected = { quality -> viewModel.selectBatchAudioQuality(quality) },
                        onAudioSelected = { streamKey -> viewModel.selectAudioStreamByKey(streamKey) },
                        onToggleBatchItem = { url -> viewModel.toggleBatchItem(url) },
                        onToggleSelectAll = { selectAll -> viewModel.toggleSelectAllBatch(selectAll) },
                        onBatchRangeChanged = { raw -> viewModel.updateBatchRange(raw) },
                        onToggleNumberPrefix = { enabled -> viewModel.toggleNumberPrefix(enabled) },
                        onToggleCutSponsor = { enabled -> viewModel.toggleCutSponsor(enabled) },
                        onToggleEmbedSubtitles = { enabled -> viewModel.toggleEmbedSubtitles(enabled) },
                        onToggleSaveSubtitleFile = { enabled -> viewModel.toggleSaveSubtitleFile(enabled) },
                        onToggleSubtitleAutoFallback = { enabled -> viewModel.toggleSubtitleAutoFallback(enabled) },
                        onToggleEmbedChapters = { enabled -> viewModel.toggleEmbedChapters(enabled) },
                        onMoveItemUp = { index -> viewModel.moveBatchItemUp(index) },
                        onMoveItemDown = { index -> viewModel.moveBatchItemDown(index) },
                        onMoveItem = { from, to -> viewModel.moveBatchItem(from, to) },
                        onDownloadFolderSelected = { folder -> viewModel.setDownloadFolder(folder) },
                        onStartDownload = {
                            viewModel.buildDownloadRequestSpec()?.let { spec ->
                                viewModel.dismiss()
                                onConfirmDownload(spec)
                            }
                        }
                    )
                }
            } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 20.dp)
                    .heightIn(max = maxSheetHeight)
                    .animateContentSize(),
                color = theme.sheetBg,
                contentColor = theme.textPrimary,
                shape = RoundedCornerShape(26.dp),
                border = BorderStroke(1.dp, theme.dividerColor),
                shadowElevation = 8.dp
            ) {
                when (uiState) {
                    is QualityPickerUiState.Loading -> {
                        LoadingView(payloadTitle = uiState.payload.title)
                    }
                    is QualityPickerUiState.Success -> {
                        SuccessContentView(
                            state = uiState,
                            onTabSelected = { isAudioOnly -> viewModel.selectTab(isAudioOnly) },
                            onVideoHeightSelected = { h -> viewModel.selectVideoHeight(h) },
                            onVideoVariantSelected = { variant -> viewModel.selectVideoVariant(variant) },
                            onMergeAudioStreamSelected = { key -> viewModel.selectMergeAudioStream(key) },
                            onBatchVideoCodecSelected = { codec -> viewModel.selectBatchVideoCodec(codec) },
                            onBatchAudioCodecSelected = { codec -> viewModel.selectBatchAudioCodec(codec) },
                            onBatchAudioQualitySelected = { quality -> viewModel.selectBatchAudioQuality(quality) },
                            onAudioSelected = { streamKey -> viewModel.selectAudioStreamByKey(streamKey) },
                            onToggleBatchItem = { url -> viewModel.toggleBatchItem(url) },
                            onToggleSelectAll = { selectAll -> viewModel.toggleSelectAllBatch(selectAll) },
                            onBatchRangeChanged = { raw -> viewModel.updateBatchRange(raw) },
                            onToggleNumberPrefix = { enabled -> viewModel.toggleNumberPrefix(enabled) },
                            onToggleCutSponsor = { enabled -> viewModel.toggleCutSponsor(enabled) },
                            onToggleEmbedSubtitles = { enabled -> viewModel.toggleEmbedSubtitles(enabled) },
                            onToggleSaveSubtitleFile = { enabled -> viewModel.toggleSaveSubtitleFile(enabled) },
                            onToggleSubtitleAutoFallback = { enabled -> viewModel.toggleSubtitleAutoFallback(enabled) },
                            onToggleEmbedChapters = { enabled -> viewModel.toggleEmbedChapters(enabled) },
                            onMoveItemUp = { index -> viewModel.moveBatchItemUp(index) },
                            onMoveItemDown = { index -> viewModel.moveBatchItemDown(index) },
                            onMoveItem = { from, to -> viewModel.moveBatchItem(from, to) },
                            onDownloadFolderSelected = { folder -> viewModel.setDownloadFolder(folder) },
                            onStartDownload = {
                                viewModel.buildDownloadRequestSpec()?.let { spec ->
                                    viewModel.dismiss()
                                    onConfirmDownload(spec)
                                }
                            }
                        )
                    }
                    is QualityPickerUiState.Error -> {
                        ErrorView(message = uiState.message, onDismiss = onDismiss)
                    }
                    null -> {}
                }
            }
            }
        }
    }
}

/**
 * One selectable chip. [key] is the value handed back to the view model, [title] is what the user
 * reads. Keeping them as named fields makes the two impossible to swap at a call site.
 */
internal data class SelectionChip(val key: String?, val title: String)

@Composable
internal fun SelectionChipRow(
    label: String,
    options: List<SelectionChip>,
    selectedKey: String?,
    accentColor: Color,
    onSelected: (String?) -> Unit
) {
    val theme = AppTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = theme.textSecondary
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEach { chip ->
                val selected = chip.key == selectedKey
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelected(chip.key) },
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) accentColor.copy(alpha = 0.16f) else theme.pillTrackBg,
                    border = BorderStroke(
                        1.dp,
                        if (selected) accentColor else theme.dividerColor.copy(alpha = 0.5f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(accentColor)
                            )
                        }
                        Text(
                            text = chip.title,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) accentColor else theme.textPrimary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private fun audioTrackChipLabel(track: AudioQualityOption): String {
    val raw = track.audioTrackName?.takeIf { it.isNotBlank() }
        ?: track.audioLanguage?.takeIf { it.isNotBlank() }
        ?: "Default"
    val cleaned = raw
        .replace("(original)", "", ignoreCase = true)
        .replace(" original", "", ignoreCase = true)
        .replace(Regex("\\s+"), " ")
        .trim()
    return cleaned.ifBlank { "Default" }.let { if (it.length > 26) it.take(25) + "…" else it }
}

/** "og" badge for the uploader's original audio track, as requested in the picker. */
private fun audioOriginalTag(stream: AudioQualityOption, allStreams: List<AudioQualityOption>): String =
    if (stream.isOriginalTrackAmong(allStreams)) "og" else ""

/**
 * "og · English · Opus 160k · 8.1 MB" for multi-track uploads, "og · AAC 128k · 4.2 MB" for the
 * usual video. The container is intentionally omitted: the resulting container is stated once,
 * on the live summary line under the row, because it depends on the video/audio pair.
 */
private fun audioStreamChipLabel(stream: AudioQualityOption, allStreams: List<AudioQualityOption>): String {
    val multiTrack = allStreams.map { it.trackKey }.distinct().size > 1
    val parts = mutableListOf<String>()
    audioOriginalTag(stream, allStreams).takeIf { it.isNotBlank() }?.let { parts += it }
    if (multiTrack) parts += audioTrackChipLabel(stream)
    parts += buildString {
        append(stream.acodec)
        if (stream.bitrateKbps > 0) append(" ${stream.bitrateKbps}k")
    }
    stream.formattedSize.takeIf { it.isNotBlank() }?.let { parts += it }
    return parts.joinToString(" · ")
}

@Composable
fun LoadingView(payloadTitle: String) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(
            color = accent.color,
            modifier = Modifier.size(40.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Resolving Format Options...",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            color = theme.textPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = payloadTitle.take(48),
            fontSize = 12.sp,
            color = theme.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SuccessContentView(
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
    onMoveItem: (Int, Int) -> Unit = { _, _ -> },
    onDownloadFolderSelected: (String) -> Unit,
    onStartDownload: () -> Unit
) {
    val info = state.mediaInfo
    val isBatch = info is ResolvedMediaInfo.PlaylistOrChannel
    val theme = AppTheme.colors
    val accent = AppTheme.accent

    var draggingItemUrl by remember { mutableStateOf<String?>(null) }
    var draggingFromIndex by remember { mutableIntStateOf(-1) }
    var draggingTargetIndex by remember { mutableIntStateOf(-1) }
    val haptics = LocalHapticFeedback.current
    val mainScrollState = rememberScrollState()
    val pagerState = rememberSlidingTabPagerState(
        selectedPage = if (state.isAudioOnlyTab) 1 else 0,
        pageCount = 2,
        onPageSelected = { page -> onTabSelected(page == 1) }
    )
    val activeIsAudioTab by remember {
        derivedStateOf { pagerState.offset.roundToInt() == 1 }
    }

    val selectedPlaylistItems = if (isBatch) {
        state.orderedBatchItems.filter { state.selectedBatchUrls.contains(it.url) }
    } else emptyList()

    val totalSelectedDurationSec = if (isBatch) {
        resolveBatchDurationSeconds(selectedPlaylistItems, state.orderedBatchItems)
    } else {
        info.durationSeconds.takeIf { it > 0 } ?: 180L
    }

    fun calculateVideoSizeText(
        height: Int,
        s: QualityPickerUiState.Success = state
    ): String {
        if (!isBatch) {
            val bytes = estimateSingleVideoSizeBytes(
                info = info,
                height = height,
                selectedOption = s.selectedVideoOption,
                durationSeconds = totalSelectedDurationSec,
                mergeAudio = s.effectiveMergeAudio
            )
            return formatBytes(bytes)
        } else {
            return formatBytes(
                estimateBatchSize(
                    height = height,
                    durationSeconds = totalSelectedDurationSec,
                    videoCodec = s.batchVideoCodec,
                    audioCodec = normalizeBatchAudioCodecForHud(s.batchAudioCodec, s.batchVideoCodec),
                    audioQuality = s.batchAudioQuality
                ).totalBytes
            )
        }
    }

    fun calculateAudioSizeText(extension: String = "", bitrateKbps: Int): String {
        if (!isBatch) {
            val match = info.audioOptions.firstOrNull {
                (extension.isBlank() || it.extension.equals(extension, ignoreCase = true)) &&
                (bitrateKbps <= 0 || it.bitrateKbps == bitrateKbps)
            } ?: info.audioOptions.firstOrNull { it.bitrateKbps == bitrateKbps }
            if (match != null && match.estimatedBytes > 0L) {
                return match.formattedSize
            }
        }
        val targetBitrate = if (bitrateKbps > 0) bitrateKbps else 128
        val bytesPerSec = (targetBitrate * 1000L) / 8L
        val totalBytes = bytesPerSec * totalSelectedDurationSec
        return formatBytes(totalBytes)
    }

    /**
     * Size of the finished file for [option]: its video stream plus the audio stream that will
     * actually be muxed. Progressive formats already contain their audio, so they are used as-is.
     * This is what makes the number change the moment a different audio track is picked.
     */
    fun mergedSizeFor(
        option: VideoQualityOption?,
        s: QualityPickerUiState.Success = state
    ): String {
        if (option == null) return ""
        return formatBytes(mergedVideoAudioBytes(option, s.effectiveMergeAudio))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .slidingPagerDrag(state = pagerState)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // 1. Subtle top drag handle
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .background(theme.dividerColor, RoundedCornerShape(2.dp))
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 2. Header Row: Video Title + Subtitle on Left, Pill Switch (Video | Audio) on Right
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            ) {
                Text(
                    text = info.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = theme.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (isBatch) "Select quality & playlist videos" else "Select quality & tap download below",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    color = theme.textSecondary
                )
            }

            // Compact Capsule Switch: Video | Audio
            Row(
                modifier = Modifier
                    .background(theme.pillTrackBg, RoundedCornerShape(18.dp))
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (!activeIsAudioTab) theme.pillBg else Color.Transparent)
                        .clickable { pagerState.selectPage(0) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Video",
                        fontSize = 12.sp,
                        fontWeight = if (!activeIsAudioTab) FontWeight.Bold else FontWeight.Medium,
                        color = if (!activeIsAudioTab) accent.color else theme.textSecondary
                    )
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(15.dp))
                        .background(if (activeIsAudioTab) theme.pillBg else Color.Transparent)
                        .clickable { pagerState.selectPage(1) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Audio",
                        fontSize = 12.sp,
                        fontWeight = if (activeIsAudioTab) FontWeight.Bold else FontWeight.Medium,
                        color = if (activeIsAudioTab) accent.color else theme.textSecondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Middle Scrollable Body (prevents overflow and enables smooth scrolling)
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(mainScrollState, enabled = draggingItemUrl == null)
        ) {
            // 3. Video / Audio quality pager (fixed max height, drag-following)
            SlidingTabPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
                userScrollEnabled = false
            ) { pageIndex ->
                val pageIsAudio = pageIndex == 1
                val pageState = if (pageIsAudio == state.isAudioOnlyTab) {
                    state
                } else {
                    state.copy(isAudioOnlyTab = pageIsAudio)
                }
            if (!pageState.isAudioOnlyTab) {
                val distinctHeights = remember(info.videoOptions) {
                    info.videoOptions.map { it.height }.distinct().sortedDescending()
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    distinctHeights.chunked(3).forEach { rowHeights ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowHeights.forEach { height ->
                                val isSelected = height == pageState.selectedVideoHeight
                                val sizeLabel = calculateVideoSizeText(height, pageState)
                                val qualityBadge = when (height) {
                                    2160 -> "4K UHD"
                                    1440 -> "2K QHD"
                                    1080 -> "Full HD"
                                    720 -> "HD"
                                    480 -> "Standard"
                                    360 -> "Medium"
                                    240 -> "Compact"
                                    144 -> "Data Saver"
                                    else -> "${height}p"
                                }
                                val cardSubtitle = if (sizeLabel.isNotBlank()) sizeLabel else qualityBadge
                                Box(modifier = Modifier.weight(1f)) {
                                    FloatingQualityGridCard(
                                        title = "${height}p",
                                        sizeText = cardSubtitle,
                                        isSelected = isSelected,
                                        onClick = {
                                            onVideoHeightSelected(height)
                                        }
                                    )
                                }
                            }
                            val remainder = 3 - rowHeights.size
                            repeat(remainder) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Sleek Dynamic Codec Sub-Pill Row for Selected Resolution (Approach A)
                if (!isBatch) {
                    val variantsForSelected = remember(info.videoOptions, pageState.selectedVideoHeight) {
                        info.videoOptions.filter { it.height == pageState.selectedVideoHeight }
                    }
                    if (variantsForSelected.size > 1) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Video format / codec",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = theme.textSecondary
                            )
                            Text(
                                text = "${variantsForSelected.size} options available",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Normal,
                                color = theme.textMuted
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            variantsForSelected.forEach { variant ->
                                val isVariantSelected = pageState.selectedVideoOption?.let {
                                    it.vcodec == variant.vcodec && it.fps == variant.fps && it.container == variant.container && it.directStreamUrl == variant.directStreamUrl
                                } ?: (variant == variantsForSelected.first())

                                val fpsTag = if (variant.fps >= 50) " 60fps" else ""
                                val variantTitle = "${variant.vcodec}$fpsTag · ${variant.container.uppercase()}"
                                val variantSize = mergedSizeFor(variant, pageState)

                                Surface(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onVideoVariantSelected(variant) },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isVariantSelected) accent.color.copy(alpha = 0.16f) else theme.pillTrackBg,
                                    border = BorderStroke(
                                        1.dp,
                                        if (isVariantSelected) accent.color else theme.dividerColor.copy(alpha = 0.5f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (isVariantSelected) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(accent.color)
                                            )
                                        }
                                        Text(
                                            text = variantTitle,
                                            fontSize = 11.sp,
                                            fontWeight = if (isVariantSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isVariantSelected) accent.color else theme.textPrimary
                                        )
                                        if (variantSize.isNotBlank()) {
                                            Text(
                                                text = "($variantSize)",
                                                fontSize = 10.sp,
                                                fontWeight = if (isVariantSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (isVariantSelected) accent.color else theme.textSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!isBatch) {
                    val selectedFormat = pageState.selectedVideoOption
                    if (selectedFormat != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val selectedSize = mergedSizeFor(selectedFormat, pageState)
                        Text(
                            text = "Selected: ${selectedFormat.vcodec} · ${pageState.effectiveOutputContainer.uppercase()} · " +
                                "${selectedFormat.fps}fps" +
                                selectedSize.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                            fontSize = 10.sp,
                            color = theme.textMuted
                        )
                    }

                    // Audio stream selector: every concrete stream (track + codec + bitrate), so any
                    // video can be paired with any audio. Progressive formats carry their own audio.
                    val audioStreams = remember(info.audioOptions) {
                        sortAudioStreams(info.audioOptions.distinctBy { it.streamKey })
                    }
                    val videoIsMuxed = pageState.selectedVideoOption?.isMuxed == true

                    if (videoIsMuxed) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Audio is already inside this format. Pick a DASH quality to choose a separate audio track.",
                            fontSize = 10.sp,
                            color = theme.textMuted
                        )
                    } else if (audioStreams.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        if (audioStreams.size == 1) {
                            val only = audioStreams.first()
                            val detail = buildString {
                                append(only.acodec)
                                if (only.bitrateKbps > 0) append(" ${only.bitrateKbps}k")
                                only.formattedSize.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                            }
                            Text(
                                text = "Audio: $detail (included in this video)",
                                fontSize = 11.sp,
                                color = theme.textSecondary
                            )
                        } else {
                            SelectionChipRow(
                                label = "Audio track (merged)",
                                options = listOf(SelectionChip(null, "Auto (best)")) +
                                    audioStreams.map { stream ->
                                        SelectionChip(
                                            key = stream.streamKey,
                                            title = audioStreamChipLabel(stream, audioStreams)
                                        )
                                    },
                                selectedKey = pageState.selectedMergeAudioStreamKey,
                                accentColor = accent.color,
                                onSelected = onMergeAudioStreamSelected
                            )
                        }

                        // Live result line: proves the pick was applied and states the real final size.
                        val effectiveAudio = pageState.effectiveMergeAudio
                        if (effectiveAudio != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            val isAuto = pageState.selectedMergeAudioStreamKey == null
                            val audioLabel = audioStreamChipLabel(effectiveAudio, audioStreams)
                                .let { if (isAuto) "$it (auto)" else it }
                            val videoBytes = pageState.selectedVideoOption?.videoOnlyBytes ?: 0L
                            val totalBytes = pageState.mergedSizeBytes
                            Text(
                                text = buildString {
                                    if (videoBytes > 0L) append("Video ${formatBytes(videoBytes)} + ")
                                    append(audioLabel)
                                    if (totalBytes > 0L) append(" = ${formatBytes(totalBytes)}")
                                    append(" · saved as ${pageState.effectiveOutputContainer.uppercase()}")
                                },
                                fontSize = 9.5.sp,
                                color = theme.textMuted
                            )
                        }
                    }
                } else {
                    // Playlist mode cannot resolve per-item variants, so it exposes honest
                    // preferences — but with the same rows, summary and result line as a single
                    // video, so the flow never feels like a different product.
                    val batchEstimate = estimateBatchSize(
                        height = pageState.selectedVideoHeight,
                        durationSeconds = totalSelectedDurationSec,
                        videoCodec = pageState.batchVideoCodec,
                        audioCodec = pageState.batchAudioCodec,
                        audioQuality = pageState.batchAudioQuality
                    )
                    val batchAudioCodecLabel = when (pageState.batchAudioCodec) {
                        DownloadDefaults.AUDIO_CODEC_AAC -> "AAC"
                        DownloadDefaults.AUDIO_CODEC_OPUS -> "Opus"
                        else -> "Best audio"
                    }
                    val batchAudioLabel = "$batchAudioCodecLabel " +
                        "${batchAudioTargetKbps(pageState.batchVideoCodec, pageState.batchAudioCodec, pageState.batchAudioQuality)}k"

                    Spacer(modifier = Modifier.height(10.dp))
                    SelectionChipRow(
                        label = "Video format / codec",
                        options = DownloadDefaults.VIDEO_CODEC_OPTIONS.map { SelectionChip(it, it) },
                        selectedKey = pageState.batchVideoCodec,
                        accentColor = accent.color,
                        onSelected = { codec -> codec?.let(onBatchVideoCodecSelected) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    val batchSizeText = formatBytes(batchEstimate.totalBytes).takeIf { it.isNotBlank() }
                    Text(
                        text = "Selected: ${pageState.batchVideoCodec} · ${pageState.effectiveOutputContainer.uppercase()}" +
                            " · ${pageState.selectedBatchUrls.size} videos" +
                            (batchSizeText?.let { " · $it" } ?: ""),
                        fontSize = 10.sp,
                        color = theme.textMuted
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    SelectionChipRow(
                        label = "Audio format · per video",
                        options = DownloadDefaults.AUDIO_CODEC_OPTIONS.map { (key, label) ->
                            SelectionChip(key, label.removePrefix("Audio format: "))
                        },
                        selectedKey = pageState.batchAudioCodec,
                        accentColor = accent.color,
                        onSelected = { codec -> codec?.let(onBatchAudioCodecSelected) }
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    SelectionChipRow(
                        label = "Audio bitrate · per video",
                        options = DownloadDefaults.AUDIO_QUALITY_OPTIONS.map { (key, label) ->
                            SelectionChip(key, label.removePrefix("Audio bitrate: "))
                        },
                        selectedKey = pageState.batchAudioQuality,
                        accentColor = accent.color,
                        onSelected = { quality -> quality?.let(onBatchAudioQualitySelected) }
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = buildString {
                            append("Total (${pageState.selectedBatchUrls.size} videos): ")
                            if (batchEstimate.videoBytes > 0L) append("Video ${formatBytes(batchEstimate.videoBytes)} + ")
                            append("Audio ($batchAudioLabel)")
                            if (batchEstimate.audioBytes > 0L) append(" ${formatBytes(batchEstimate.audioBytes)}")
                            if (batchEstimate.totalBytes > 0L) append(" = ${formatBytes(batchEstimate.totalBytes)}")
                            append(" · saved as ${pageState.effectiveOutputContainer.uppercase()}")
                        },
                        fontSize = 9.5.sp,
                        color = theme.textMuted
                    )
                }
            } else {
            val distinctAudios = remember(info.audioOptions) {
                sortAudioStreams(info.audioOptions.distinctBy { it.streamKey })
            }
            val multiTrackAudio = distinctAudios.map { it.trackKey }.distinct().size > 1
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                distinctAudios.chunked(3).forEach { rowOptions ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowOptions.forEach { audio ->
                            val isSelected = pageState.selectedAudioStreamKey
                                ?.let { it == audio.streamKey }
                                ?: (audio.extension == pageState.selectedAudioExtension &&
                                    audio.bitrateKbps == pageState.selectedAudioBitrateKbps)
                            val sizeLabel = if (isBatch) calculateAudioSizeText(audio.extension, audio.bitrateKbps) else audio.formattedSize
                            val audioBadge = "${audio.acodec} ${if (audio.bitrateKbps > 0) "${audio.bitrateKbps}k" else ""}".trim()
                            val cardSubtitle = if (sizeLabel.isNotBlank()) {
                                if (multiTrackAudio) "$audioBadge · $sizeLabel" else sizeLabel
                            } else audioBadge
                            val audioTitle = buildString {
                                audioOriginalTag(audio, distinctAudios).takeIf { it.isNotBlank() }?.let { append("$it · ") }
                                if (multiTrackAudio) append(audioTrackChipLabel(audio) + " · ")
                                append("${audio.extension.uppercase()} ${if (audio.bitrateKbps > 0) "${audio.bitrateKbps}k" else ""}".trim())
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                FloatingQualityGridCard(
                                    title = audioTitle,
                                    sizeText = cardSubtitle,
                                    isSelected = isSelected,
                                    onClick = {
                                        onAudioSelected(audio.streamKey)
                                    }
                                )
                            }
                        }
                        val remainder = 3 - rowOptions.size
                        repeat(remainder) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
            }

        // 4. Batch Playlist Selection & Drag Reordering (if batch mode)
        if (isBatch) {
            Spacer(modifier = Modifier.height(12.dp))

            RangeInputField(
                value = state.batchRangeText,
                onValueChange = onBatchRangeChanged,
                label = "Video range",
                placeholder = "e.g. 1, 6, 1-5, blank for all",
                accentColor = accent.color,
                isError = state.batchRangeError != null,
                supportingText = state.batchRangeError,
                supportingColor = theme.errorRed,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Playlist Controls Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Playlist Videos (${state.selectedBatchUrls.size}/${state.orderedBatchItems.size})",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = theme.textPrimary
                )

                Text(
                    text = if (state.selectedBatchUrls.size == state.orderedBatchItems.size) "Deselect All" else "Select All",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent.color,
                    modifier = Modifier.clickable {
                        onToggleSelectAll(state.selectedBatchUrls.size != state.orderedBatchItems.size)
                    }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Seamless Playlist List with Stable Unique Key and Continuous Gesture Detection
            val density = LocalDensity.current
            val fallbackSlotHeightPx = with(density) { 40.dp.toPx() }
            val rowSpacingPx = with(density) { 2.dp.toPx() }
            val listVerticalPaddingPx = with(density) { 4.dp.toPx() }
            val listHorizontalPaddingPx = with(density) { 6.dp.toPx() }
            var listRowHeightPx by remember { mutableFloatStateOf(fallbackSlotHeightPx - rowSpacingPx) }
            var listSlotHeightPx by remember { mutableFloatStateOf(fallbackSlotHeightPx) }

            // Animated Y of the translucent drop placeholder (the slot the dragged video will land in).
            val animatedPlaceholderY by animateFloatAsState(
                targetValue = listVerticalPaddingPx + draggingTargetIndex.coerceAtLeast(0) * listSlotHeightPx,
                animationSpec = tween(140),
                label = "dropSlotOffset"
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.pillTrackBg, RoundedCornerShape(14.dp))
                    .drawBehind {
                        // Draw the destination slot behind the rows so the user always sees where the drop lands.
                        if (draggingItemUrl != null && draggingTargetIndex >= 0 && listRowHeightPx > 0f) {
                            val corner = CornerRadius(8.dp.toPx())
                            val left = listHorizontalPaddingPx
                            val slotWidth = size.width - listHorizontalPaddingPx * 2f
                            if (slotWidth > 0f) {
                                drawRoundRect(
                                    color = accent.color.copy(alpha = 0.10f),
                                    topLeft = Offset(left, animatedPlaceholderY),
                                    size = Size(slotWidth, listRowHeightPx),
                                    cornerRadius = corner
                                )
                                drawRoundRect(
                                    color = accent.color.copy(alpha = 0.75f),
                                    topLeft = Offset(left, animatedPlaceholderY),
                                    size = Size(slotWidth, listRowHeightPx),
                                    cornerRadius = corner,
                                    style = Stroke(width = 1.5.dp.toPx())
                                )
                            }
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                state.orderedBatchItems.forEachIndexed { index, item ->
                    key(item.url) {
                        val checked = state.selectedBatchUrls.contains(item.url)
                        val isDragging = draggingItemUrl == item.url
                        // rememberUpdatedState keeps the gesture closure from capturing a stale index
                        // after rows are reordered, so every subsequent drag targets the correct row.
                        val currentIndex by rememberUpdatedState(index)
                        val currentCount by rememberUpdatedState(state.orderedBatchItems.size)
                        var dragOffsetY by remember { mutableFloatStateOf(0f) }
                        var rowSlotHeightPx by remember { mutableFloatStateOf(fallbackSlotHeightPx) }

                        // Rows between the drag origin and the live drop target slide one slot over
                        // to physically open a gap where the dragged video will land.
                        val rowShiftTarget = if (draggingItemUrl != null && !isDragging && draggingFromIndex >= 0) {
                            when {
                                draggingFromIndex < draggingTargetIndex && index > draggingFromIndex && index <= draggingTargetIndex -> -rowSlotHeightPx
                                draggingTargetIndex < draggingFromIndex && index >= draggingTargetIndex && index < draggingFromIndex -> rowSlotHeightPx
                                else -> 0f
                            }
                        } else 0f
                        val animatedRowShift by animateFloatAsState(
                            targetValue = rowShiftTarget,
                            animationSpec = tween(140),
                            label = "rowShift"
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { size ->
                                    if (size.height > 0) {
                                        rowSlotHeightPx = size.height.toFloat() + rowSpacingPx
                                        listRowHeightPx = size.height.toFloat()
                                        listSlotHeightPx = size.height.toFloat() + rowSpacingPx
                                    }
                                }
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffsetY else animatedRowShift
                                    shadowElevation = if (isDragging) 8f else 0f
                                }
                                .background(
                                    if (isDragging) theme.pillBg.copy(alpha = 0.95f) else Color.Transparent,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { onToggleBatchItem(item.url) }
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Unified Circle Selection Pill
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(if (checked) accent.color else Color.Transparent)
                                    .then(
                                        if (!checked) Modifier.border(BorderStroke(1.5.dp, theme.dividerColor), CircleShape)
                                        else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = String.format("%02d", index + 1),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (checked) accent.text else theme.textSecondary
                                )
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = theme.textPrimary
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    EpisodeBadge(title = item.title)
                                    if (item.durationSeconds > 0) {
                                        val mins = item.durationSeconds / 60
                                        val secs = item.durationSeconds % 60
                                        Text(
                                            text = String.format("%d:%02d", mins, secs),
                                            fontSize = 10.sp,
                                            color = theme.textSecondary
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(4.dp))

                            // Micro Up/Down Arrows for One-Tap Reordering
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (index > 0) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .clickable { onMoveItemUp(index) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowUp,
                                            contentDescription = "Move Up",
                                            tint = theme.textSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                if (index < state.orderedBatchItems.size - 1) {
                                    Box(
                                        modifier = Modifier
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .clickable { onMoveItemDown(index) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Move Down",
                                            tint = theme.textSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(2.dp))

                            // Reorder Drag Handle (Keyed strictly to item.url so gestures never cancel mid-drag)
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .pointerInput(item.url) {
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                draggingItemUrl = item.url
                                                draggingFromIndex = currentIndex
                                                draggingTargetIndex = currentIndex
                                                dragOffsetY = 0f
                                            },
                                            onDragEnd = {
                                                val targetIndex = draggingTargetIndex
                                                if (targetIndex >= 0 && targetIndex != currentIndex) {
                                                    onMoveItem(currentIndex, targetIndex)
                                                }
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
                                                val slot = rowSlotHeightPx.coerceAtLeast(1f)
                                                val maxUp = -currentIndex * slot
                                                val maxDown = ((currentCount - 1 - currentIndex).coerceAtLeast(0)) * slot
                                                dragOffsetY = (dragOffsetY + dragAmount).coerceIn(maxUp, maxDown)

                                                // Track the live drop target so the placeholder and the row gap follow the finger.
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
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(16.dp)
                                            .height(2.dp)
                                            .background(
                                                if (isDragging) accent.color else theme.textSecondary.copy(alpha = 0.5f),
                                                RoundedCornerShape(1.dp)
                                            )
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(16.dp)
                                            .height(2.dp)
                                            .background(
                                                if (isDragging) accent.color else theme.textSecondary.copy(alpha = 0.5f),
                                                RoundedCornerShape(1.dp)
                                            )
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(16.dp)
                                            .height(2.dp)
                                            .background(
                                                if (isDragging) accent.color else theme.textSecondary.copy(alpha = 0.5f),
                                                RoundedCornerShape(1.dp)
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Download Location Selector Row
        DownloadLocationPickerRow(
            selectedFolder = state.selectedDownloadFolder,
            onFolderSelected = onDownloadFolderSelected,
            accentColor = accent.color,
            textColor = theme.textPrimary,
            subtextColor = theme.textSecondary,
            trackBg = theme.pillTrackBg
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 6. Advanced Options Collapsible Card
        var advancedExpanded by remember { mutableStateOf(false) }
        val singleSponsors = (info as? ResolvedMediaInfo.SingleVideo)?.sponsorSegments ?: emptyList()
        val hasSponsors = singleSponsors.isNotEmpty()

        val activeCount = (if (isBatch && state.addNumberPrefix) 1 else 0) +
                (if (!isBatch && hasSponsors && state.cutSponsor) 1 else 0) +
                (if (state.embedSubtitles) 1 else 0) +
                (if (state.saveSubtitleFile) 1 else 0) +
                (if (state.embedChapters) 1 else 0)

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            color = theme.pillTrackBg,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, theme.dividerColor),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(10.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { advancedExpanded = !advancedExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Advanced Options",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = theme.textPrimary
                        )
                        if (activeCount > 0) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .background(accent.color.copy(alpha = 0.2f), CircleShape)
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = "$activeCount active",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent.color
                                )
                            }
                        }
                    }

                    Icon(
                        imageVector = if (advancedExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = null,
                        tint = theme.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                AnimatedVisibility(visible = advancedExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Prefix Numbering (Playlist only)
                        if (isBatch) {
                            AdvancedOptionSwitchRow(
                                title = "Prefix numbering (01, 02...)",
                                subtitle = "Number tracks in playlist order",
                                checked = state.addNumberPrefix,
                                onCheckedChange = onToggleNumberPrefix,
                                accentColor = accent.color
                            )
                        }

                        // Cut Sponsor (Single video only, STRICTLY only if sponsor chapters detected!)
                        if (!isBatch && hasSponsors) {
                            AdvancedOptionSwitchRow(
                                title = "Cut sponsor segment",
                                subtitle = "Detected in chapter markers",
                                checked = state.cutSponsor,
                                onCheckedChange = onToggleCutSponsor,
                                accentColor = accent.color
                            )
                        }

                        // Embed Subtitles (validated WebVTT; forces yt-dlp when selected)
                        AdvancedOptionSwitchRow(
                            title = "Embed subtitles",
                            subtitle = "English manual → auto fallback · WebVTT",
                            checked = state.embedSubtitles,
                            onCheckedChange = onToggleEmbedSubtitles,
                            accentColor = accent.color
                        )

                        // Sidecar .vtt file next to the media
                        AdvancedOptionSwitchRow(
                            title = "Save .vtt subtitles",
                            subtitle = "Validated WebVTT sidecar next to media",
                            checked = state.saveSubtitleFile,
                            onCheckedChange = onToggleSaveSubtitleFile,
                            accentColor = accent.color
                        )

                        if (state.embedSubtitles || state.saveSubtitleFile) {
                            AdvancedOptionSwitchRow(
                                title = "Auto-caption fallback",
                                subtitle = "Use auto captions when manual English is missing",
                                checked = state.writeAutoSubtitles,
                                onCheckedChange = onToggleSubtitleAutoFallback,
                                accentColor = accent.color
                            )
                        }

                        // Embed Chapters
                        AdvancedOptionSwitchRow(
                            title = "Embed chapters",
                            subtitle = "Include chapter markers in file",
                            checked = state.embedChapters,
                            onCheckedChange = onToggleEmbedChapters,
                            accentColor = accent.color
                        )
                    }
                }
            }
        }
        } // End of scrollable middle Column

        Spacer(modifier = Modifier.height(10.dp))

        // 6. Primary Action CTA Button (Sticky at Bottom)
        if (isBatch) {
            val canQueue = state.selectedBatchUrls.isNotEmpty()
            val totalSizeText = if (!state.isAudioOnlyTab) {
                calculateVideoSizeText(state.selectedVideoHeight)
            } else {
                calculateAudioSizeText(state.selectedAudioExtension, state.selectedAudioBitrateKbps)
            }
            val subtitle = if (canQueue) {
                listOfNotNull(
                    "${state.selectedBatchUrls.size} videos",
                    totalSizeText.takeIf { it.isNotBlank() },
                    state.effectiveOutputContainer.uppercase()
                ).joinToString(" · ")
            } else {
                "Pick at least one video to continue"
            }

            DownloadCtaButton(
                title = if (canQueue) "Download Playlist" else "Select at least 1 video",
                subtitle = subtitle,
                enabled = canQueue,
                accentColor = accent.color,
                contentColor = accent.text,
                disabledContainerColor = theme.dividerColor,
                disabledContentColor = theme.textMuted,
                onClick = onStartDownload
            )
        } else {
            val ctaSize = if (!state.isAudioOnlyTab) {
                mergedSizeFor(state.selectedVideoOption).takeIf { it.isNotBlank() }
                    ?: calculateVideoSizeText(state.selectedVideoHeight)
            } else {
                calculateAudioSizeText(state.selectedAudioExtension, state.selectedAudioBitrateKbps)
            }
            val ctaTitle = if (!state.isAudioOnlyTab) {
                "Download ${state.selectedVideoHeight}p · ${state.selectedVideoOption?.vcodec ?: "Video"}"
            } else {
                val label = "${state.selectedAudioExtension.uppercase()} ${if (state.selectedAudioBitrateKbps > 0) "${state.selectedAudioBitrateKbps}k" else ""}".trim()
                "Download $label"
            }
            val ctaSubtitle = listOfNotNull(
                ctaSize.takeIf { it.isNotBlank() },
                if (!state.isAudioOnlyTab) state.effectiveOutputContainer.uppercase() else null
            ).joinToString(" · ")

            DownloadCtaButton(
                title = ctaTitle,
                subtitle = ctaSubtitle,
                enabled = true,
                accentColor = accent.color,
                contentColor = accent.text,
                disabledContainerColor = theme.dividerColor,
                disabledContentColor = theme.textMuted,
                onClick = onStartDownload
            )
        }
    }
}

/**
 * Two-line primary action. A single line of `Download Playlist (100 Videos • 17.60 GB)` cannot fit
 * a 48dp button on a 360dp screen and used to wrap mid-label, so the label is split into a title
 * and a muted subtitle that both ellipsize instead of reflowing.
 */
@Composable
internal fun DownloadCtaButton(
    title: String,
    subtitle: String,
    enabled: Boolean,
    accentColor: Color,
    contentColor: Color,
    disabledContainerColor: Color,
    disabledContentColor: Color,
    onClick: () -> Unit
) {
    val titleColor = if (enabled) contentColor else disabledContentColor
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = accentColor,
            contentColor = contentColor,
            disabledContainerColor = disabledContainerColor,
            disabledContentColor = disabledContentColor
        ),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Download,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = titleColor
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = titleColor.copy(alpha = 0.78f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun AdvancedOptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accentColor: Color
) {
    val theme = AppTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        ) {
            Text(
                text = title,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = theme.textPrimary
            )
            Text(
                text = subtitle,
                fontSize = 10.sp,
                color = theme.textSecondary
            )
        }

        Box(
            modifier = Modifier
                .width(38.dp)
                .height(22.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (checked) accentColor else theme.dividerColor)
                .padding(2.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(if (checked) AppTheme.accent.text else theme.textSecondary)
            )
        }
    }
}

@Composable
fun FloatingQualityGridCard(
    title: String,
    sizeText: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    val bgColor = if (isSelected) accent.color else theme.pillBg
    val titleColor = if (isSelected) accent.text else theme.textPrimary
    val subtitleColor = if (isSelected) accent.text.copy(alpha = 0.85f) else theme.textSecondary

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = titleColor
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = sizeText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = subtitleColor
            )
        }
    }
}

@Composable
fun ErrorView(message: String, onDismiss: () -> Unit) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Unable to resolve formats", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = theme.errorRed)
        Spacer(modifier = Modifier.height(8.dp))
        Text(message, fontSize = 12.sp, color = theme.textSecondary)
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = onDismiss,
            colors = ButtonDefaults.buttonColors(
                containerColor = accent.color,
                contentColor = accent.text
            ),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text("Close", color = accent.text)
        }
    }
}

@Composable
fun DownloadLocationPickerRow(
    selectedFolder: String,
    onFolderSelected: (String) -> Unit,
    accentColor: Color,
    textColor: Color,
    subtextColor: Color,
    trackBg: Color
) {
    var showCustomDialog by remember { mutableStateOf(false) }
    var customText by remember(selectedFolder) { mutableStateOf(selectedFolder) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Download Folder",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor
                )
            }
            Text(
                text = selectedFolder,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Quick Selector Pills: Downloads, Music, Movies, Custom
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val presets = listOf("Download/YouDrop", "Music/YouDrop", "Movies/YouDrop")
            presets.forEach { preset ->
                val isSelected = selectedFolder == preset
                val label = when (preset) {
                    "Download/YouDrop" -> "Downloads"
                    "Music/YouDrop" -> "Music"
                    "Movies/YouDrop" -> "Movies"
                    else -> preset
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) accentColor.copy(alpha = 0.15f) else trackBg)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) accentColor else Color.Transparent,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .clickable { onFolderSelected(preset) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) accentColor else subtextColor
                    )
                }
            }

            // Custom Folder Button
            val isCustom = !presets.contains(selectedFolder)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isCustom) accentColor.copy(alpha = 0.15f) else trackBg)
                    .border(
                        width = 1.dp,
                        color = if (isCustom) accentColor else Color.Transparent,
                        shape = RoundedCornerShape(8.dp)
                    )
                    .clickable { showCustomDialog = true }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Custom Folder",
                    tint = if (isCustom) accentColor else subtextColor,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }

    if (showCustomDialog) {
        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            title = { Text("Custom Download Folder", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        text = "Enter relative folder path inside public storage (e.g., Download/Podcasts):",
                        fontSize = 12.sp,
                        color = subtextColor
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customText,
                        onValueChange = { customText = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = customText.trim().trim('/')
                        if (trimmed.isNotBlank()) {
                            onFolderSelected(trimmed)
                        }
                        showCustomDialog = false
                    }
                ) {
                    Text("Save", color = accentColor, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text("Cancel", color = subtextColor)
                }
            }
        )
    }
}
