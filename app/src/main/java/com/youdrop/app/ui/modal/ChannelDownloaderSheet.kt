package com.youdrop.app.ui.modal

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.youdrop.app.core.extractor.BatchPlaylistItem
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.ui.common.AsyncThumbnailImage
import com.youdrop.app.ui.common.EpisodeBadge
import com.youdrop.app.ui.theme.AppTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelDownloaderSheet(
    viewModel: ChannelDownloaderViewModel,
    onQueueRequested: (ChannelDownloaderState) -> Unit,
    onOpenPickerRequested: (ChannelDownloaderState) -> Unit,
    onQueueSkippedSelected: (Set<String>) -> Unit,
    onStopScroll: () -> Unit,
    onDismiss: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val toast by viewModel.toast.collectAsState()
    val current = state ?: return
    val defaults by DownloadDefaults.defaults.collectAsState()
    val renderer = PickerDesignRegistry.rendererFor(PickerDesign.fromClassicToggle(defaults.classicFormatPicker))
    val theme = AppTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * (if (renderer.useFloatingCardChrome) 0.9f else 0.92f)).dp

    ModalBottomSheet(
        onDismissRequest = {
            if (current.isScrolling) onStopScroll()
            viewModel.dismiss()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = if (renderer.useFloatingCardChrome) theme.cardBg else Color.Transparent,
        scrimColor = Color.Black.copy(alpha = renderer.scrimAlpha),
        dragHandle = null,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        val model = remember(current, viewModel) { buildChannelModel(current, viewModel) }
        val actions = remember(current, onQueueRequested, onOpenPickerRequested, onStopScroll) {
            ChannelPickerActions(
                onQueueRequested = { onQueueRequested(current) },
                onOpenPickerRequested = { onOpenPickerRequested(current) },
                onStopScroll = onStopScroll
            )
        }
        val dismissZone = rememberPickerDismissZone()
        CompositionLocalProvider(LocalPickerDismissZone provides dismissZone) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxSheetHeight)
                    .pickerSheetDismissGate(dismissZone)
            ) {
                renderer.RenderChannel(model = model, actions = actions)
                toast?.let { item ->
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 24.dp)
                            .zIndex(10f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xE61C1C1E))
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = item.message,
                            color = Color.White,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }

    if (current.pickerMode != null) {
        ChannelVideoPickerDialog(
            state = current,
            onSearchChanged = viewModel::updatePickerSearch,
            onSortSelected = viewModel::selectPickerSort,
            onToggleItem = viewModel::togglePickerItem,
            onBulkAction = viewModel::bulkPickerAction,
            onPrimaryAction = {
                if (current.pickerMode == ChannelPickerMode.SKIPPED) {
                    val vids = current.skippedSelection
                    if (vids.isNotEmpty()) onQueueSkippedSelected(vids) else viewModel.closePicker()
                } else {
                    viewModel.closePicker()
                }
            },
            onDismiss = viewModel::closePicker
        )
    }
}

@Composable
internal fun ChannelDownloaderContent(
    state: ChannelDownloaderState,
    viewModel: ChannelDownloaderViewModel,
    model: ChannelPickerModel = buildChannelModel(state, viewModel),
    onQueueRequested: () -> Unit,
    onOpenPickerRequested: () -> Unit,
    onStopScroll: () -> Unit
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    val dismissZone = LocalPickerDismissZone.current
    val scrollState = rememberScrollState()
    val pagerState = rememberSlidingTabPagerState(
        selectedPage = if (state.isAudioOnlyTab) 1 else 0,
        pageCount = 2,
        onPageSelected = { page -> viewModel.selectTab(page == 1) }
    )
    val activeIsAudioTab by remember {
        derivedStateOf { pagerState.offset.roundToInt() == 1 }
    }
    val ranged = state.rangedItems()
    val selected = state.selectedItems()
    val toDownload = state.toDownloadItems()
    val rangeNeed = state.rangeNeededCount()
    val rangeNeedsAutoLoad = state.rangeNeedsAutoLoad()
    val batchEstimate = state.toBatchEstimate()
    val (measuredBytes, measuredCount, measuredTotal) = state.measuredSummary()
    val queuedInRange = state.queuedInRangeCount()
    val skippedQueuedCount = state.skippedQueuedItems().size
    val skippedPreviewCount = model.skippedPreviewCount
    val outsideDuration = state.outsideDurationCountInRange()
    val hasMeasured = measuredCount > 0 && state.measureSignature == state.qualitySignature
    val controlsEnabled = !state.isScrolling
    val audioCodecLabel = when (state.audioCodec) {
        DownloadDefaults.AUDIO_CODEC_AAC -> "AAC"
        DownloadDefaults.AUDIO_CODEC_OPUS -> "Opus"
        else -> "Best audio"
    }
    val audioKbps = batchAudioTargetKbps(state.videoCodec, state.audioCodec, state.audioQuality)
    val allItemsForAvg = remember(state.items) {
        state.items.map { BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds) }
    }
    val selectedDurationSec = remember(toDownload, allItemsForAvg) {
        resolveBatchDurationSeconds(
            selectedItems = toDownload.map { BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds) },
            allItems = allItemsForAvg
        )
    }
    val textFieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = accent.color,
        unfocusedBorderColor = theme.dividerColor.copy(alpha = 0.7f),
        focusedLabelColor = accent.color,
        unfocusedLabelColor = theme.textSecondary,
        focusedTextColor = theme.textPrimary,
        unfocusedTextColor = theme.textPrimary,
        cursorColor = accent.color
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .slidingPagerDrag(state = pagerState, enabled = controlsEnabled)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Drag handle
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .width(36.dp)
                .height(4.dp)
                .background(theme.dividerColor, RoundedCornerShape(2.dp))
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Header + Video | Audio switch. Marks the bottom of the dismissable top chrome.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pickerDismissZone(dismissZone),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
            ) {
                Text(
                    text = state.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = theme.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (state.isChannel) {
                        "Channel downloader · matches page sort order"
                    } else {
                        "Playlist downloader · matches page order"
                    },
                    fontSize = 11.5.sp,
                    color = theme.textSecondary
                )
            }

            Row(
                modifier = Modifier
                    .background(theme.pillTrackBg, RoundedCornerShape(18.dp))
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(false to "Video", true to "Audio").forEach { (audioTab, label) ->
                    val active = activeIsAudioTab == audioTab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(15.dp))
                            .background(if (active) theme.pillBg else Color.Transparent)
                            .clickable(enabled = controlsEnabled) {
                                pagerState.selectPage(if (audioTab) 1 else 0)
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) accent.color else theme.textSecondary
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(scrollState)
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
                val pageBatchEstimate = pageState.toBatchEstimate()
                val pageHasMeasured = measuredCount > 0 && state.measureSignature == pageState.qualitySignature
                val pageAudioKbps = batchAudioTargetKbps(pageState.videoCodec, pageState.audioCodec, pageState.audioQuality)
                val pageAudioCodecLabel = when (pageState.audioCodec) {
                    DownloadDefaults.AUDIO_CODEC_AAC -> "AAC"
                    DownloadDefaults.AUDIO_CODEC_OPUS -> "Opus"
                    else -> "Best audio"
                }
            if (!pageState.isAudioOnlyTab) {
                // 3-column resolution grid
                val heights = DownloadDefaults.RESOLUTION_OPTIONS.map { it.first }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    heights.chunked(3).forEach { rowHeights ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowHeights.forEach { height ->
                                val estBytes = estimateBatchSize(
                                    height = height,
                                    durationSeconds = selectedDurationSec,
                                    videoCodec = pageState.videoCodec,
                                    audioCodec = pageState.audioCodec,
                                    audioQuality = pageState.audioQuality
                                ).totalBytes
                                Box(modifier = Modifier.weight(1f)) {
                                    FloatingQualityGridCard(
                                        title = "${height}p",
                                        sizeText = if (toDownload.isNotEmpty()) formatBytes(estBytes) else "",
                                        isSelected = height == pageState.resolutionHeight,
                                        onClick = { if (controlsEnabled) viewModel.selectResolution(height) }
                                    )
                                }
                            }
                            repeat(3 - rowHeights.size) { Spacer(modifier = Modifier.weight(1f)) }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                SelectionChipRow(
                    label = "Video format / codec",
                    options = DownloadDefaults.VIDEO_CODEC_OPTIONS.map { SelectionChip(it, it) },
                    selectedKey = pageState.videoCodec,
                    accentColor = accent.color,
                    onSelected = { if (controlsEnabled && it != null) viewModel.selectVideoCodec(it) }
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            SelectionChipRow(
                label = if (pageState.isAudioOnlyTab) "Audio format" else "Audio format · per video",
                options = DownloadDefaults.AUDIO_CODEC_OPTIONS.map { (key, label) ->
                    SelectionChip(key, label.removePrefix("Audio Format: "))
                },
                selectedKey = pageState.audioCodec,
                accentColor = accent.color,
                onSelected = { if (controlsEnabled && it != null) viewModel.selectAudioCodec(it) }
            )

            Spacer(modifier = Modifier.height(8.dp))
            SelectionChipRow(
                label = if (pageState.isAudioOnlyTab) "Audio bitrate" else "Audio bitrate · per video",
                options = DownloadDefaults.AUDIO_QUALITY_OPTIONS.map { (key, label) ->
                    SelectionChip(key, label.removePrefix("Audio Bitrate: "))
                },
                selectedKey = pageState.audioQuality,
                accentColor = accent.color,
                onSelected = { if (controlsEnabled && it != null) viewModel.selectAudioQuality(it) }
            )

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = buildString {
                    append("Total (${toDownload.size} ${if (pageState.isAudioOnlyTab) "tracks" else "videos"}): ")
                    if (pageHasMeasured) {
                        append("Measured ~${formatBytes(measuredBytes)} ($measuredCount/$measuredTotal)")
                    } else if (!pageState.isAudioOnlyTab && pageBatchEstimate.videoBytes > 0L) {
                        append("Video ${formatBytes(pageBatchEstimate.videoBytes)} + Audio ($pageAudioCodecLabel ${pageAudioKbps}k) ${formatBytes(pageBatchEstimate.audioBytes)} = ${formatBytes(pageBatchEstimate.totalBytes)}")
                    } else {
                        append("Audio ($pageAudioCodecLabel ${pageAudioKbps}k) ${formatBytes(pageBatchEstimate.audioBytes)}")
                    }
                    append(" · ${pageState.effectiveOutputContainer.uppercase()}")
                },
                fontSize = 10.sp,
                color = theme.textMuted
            )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Range + Duration filter
            RangeInputField(
                value = state.rangeText,
                onValueChange = viewModel::updateRange,
                enabled = controlsEnabled,
                label = "Range",
                placeholder = "e.g. 1, 6, 1-5, blank for all",
                accentColor = accent.color,
                isError = state.rangeError != null,
                supportingText = when {
                    state.rangeError != null -> state.rangeError
                    rangeNeedsAutoLoad ->
                        "${state.items.size} loaded — will auto-load up to $rangeNeed when you queue"
                    else -> null
                },
                supportingColor = if (state.rangeError != null) theme.errorRed else theme.textSecondary,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = state.minMinutesText,
                    onValueChange = viewModel::updateMinMinutes,
                    enabled = controlsEnabled,
                    singleLine = true,
                    label = { Text("Skip shorter (min)", fontSize = 10.5.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                    colors = textFieldColors,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = state.maxMinutesText,
                    onValueChange = viewModel::updateMaxMinutes,
                    enabled = controlsEnabled,
                    singleLine = true,
                    label = { Text("Skip longer (min)", fontSize = 10.5.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    shape = RoundedCornerShape(12.dp),
                    colors = textFieldColors,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Filter & queue checkboxes (1DM parity)
            ChannelCheckRow(
                label = "Add number prefix (01, 02...)",
                checked = state.addNumberPrefix,
                enabled = controlsEnabled,
                onCheckedChange = viewModel::toggleNumberPrefix
            )
            ChannelCheckRow(
                label = "Auto-scroll to load whole list (slower)",
                checked = state.autoScroll,
                enabled = controlsEnabled,
                onCheckedChange = viewModel::toggleAutoScroll
            )
            ChannelCheckRow(
                label = "Skip already queued (active & completed)",
                checked = state.skipAlreadyQueued,
                enabled = controlsEnabled,
                onCheckedChange = viewModel::toggleSkipAlreadyQueued
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Choose videos button
            OutlinedButton(
                onClick = onOpenPickerRequested,
                enabled = controlsEnabled && state.rangeError == null && (state.items.isNotEmpty() || state.autoScroll || rangeNeedsAutoLoad),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, accent.color.copy(alpha = 0.65f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                val pickLabel = if (selected.size != ranged.size && ranged.isNotEmpty()) {
                    "Choose videos… (${selected.size} of ${ranged.size} selected)"
                } else {
                    "Choose videos…"
                }
                Text(pickLabel, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = accent.color)
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Live status summary + optional Exact Size Estimator
            Surface(
                color = theme.pillTrackBg,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, theme.dividerColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (state.isScrolling) {
                        val scrollText = if (state.scrollTargetCount > 0) {
                            "Loading videos… ${state.scrollLoadedCount} of ${state.scrollTargetCount}"
                        } else {
                            "Loading videos… ${state.scrollLoadedCount} loaded"
                        }
                        Text(scrollText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = accent.color)
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = accent.color,
                            trackColor = theme.dividerColor
                        )
                    } else {
                        Text(
                            text = "${state.items.size} loaded · Selected ${toDownload.size} · Already queued $queuedInRange · To download ${toDownload.size}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = theme.textPrimary
                        )
                        if (outsideDuration > 0) {
                            Text(
                                text = "${state.durationLimits.label()}: $outsideDuration will be skipped",
                                fontSize = 11.sp,
                                color = theme.textSecondary
                            )
                        }
                        if (!state.autoScroll && state.isChannel && state.items.size >= 20) {
                            Text(
                                text = "Tick auto-scroll to load older items from the channel.",
                                fontSize = 10.5.sp,
                                color = theme.textMuted
                            )
                        }
                    }

                    if (state.isMeasuring || hasMeasured || state.measureError != null) {
                        Spacer(modifier = Modifier.height(2.dp))
                        if (state.isMeasuring) {
                            val frac = if (state.measureTotal > 0) state.measureDone.toFloat() / state.measureTotal else 0f
                            Text(
                                text = "Measuring exact sizes… ${state.measureDone}/${state.measureTotal}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent.color
                            )
                            LinearProgressIndicator(
                                progress = { frac },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                color = accent.color,
                                trackColor = theme.dividerColor
                            )
                        } else if (hasMeasured) {
                            val unknownSuffix = if (state.measureUnknown > 0) " · ${state.measureUnknown} unknown" else ""
                            Text(
                                text = "Exact size: ~${formatBytes(measuredBytes)} for $measuredCount/$measuredTotal$unknownSuffix",
                                fontSize = 11.sp,
                                color = theme.textPrimary
                            )
                        }
                        state.measureError?.let { err ->
                            Text(err, fontSize = 10.5.sp, color = Color(0xFFE57373))
                        }
                    }

                    state.statusMessage?.let { msg ->
                        Text(msg, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = accent.color)
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = viewModel::toggleMeasureExactSizes,
                            enabled = !state.isScrolling && (toDownload.isNotEmpty() || state.isMeasuring),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, theme.dividerColor),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (state.isMeasuring) "Stop measuring" else "Estimate exact sizes",
                                fontSize = 11.5.sp,
                                color = theme.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (skippedPreviewCount > 0 && !state.isScrolling) {
                        OutlinedButton(
                            onClick = viewModel::openSkippedPicker,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, accent.color.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "See $skippedPreviewCount skipped…",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accent.color
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Download folder
            DownloadLocationPickerRow(
                selectedFolder = state.selectedDownloadFolder,
                onFolderSelected = viewModel::selectDownloadFolder,
                accentColor = accent.color,
                textColor = theme.textPrimary,
                subtextColor = theme.textSecondary,
                trackBg = theme.pillTrackBg
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Advanced Options (same Subtitles & Chapters controls as QualityPickerBottomSheet)
            var advancedExpanded by remember { mutableStateOf(false) }
            val activeCount = (if (state.embedSubtitles) 1 else 0) +
                (if (state.saveSubtitleFile) 1 else 0) +
                (if (state.embedChapters) 1 else 0)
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
                            AdvancedOptionSwitchRow(
                                title = "Embed subtitles",
                                subtitle = "English manual → auto fallback · WebVTT",
                                checked = state.embedSubtitles,
                                onCheckedChange = viewModel::toggleEmbedSubtitles,
                                accentColor = accent.color
                            )
                            AdvancedOptionSwitchRow(
                                title = "Save .vtt subtitles",
                                subtitle = "Validated WebVTT sidecar next to media",
                                checked = state.saveSubtitleFile,
                                onCheckedChange = viewModel::toggleSaveSubtitleFile,
                                accentColor = accent.color
                            )
                            if (state.embedSubtitles || state.saveSubtitleFile) {
                                AdvancedOptionSwitchRow(
                                    title = "Auto-caption fallback",
                                    subtitle = "Use auto captions when manual English is missing",
                                    checked = state.writeAutoSubtitles,
                                    onCheckedChange = viewModel::toggleSubtitleAutoFallback,
                                    accentColor = accent.color
                                )
                            }
                            AdvancedOptionSwitchRow(
                                title = "Embed chapters",
                                subtitle = "Include chapter markers in file",
                                checked = state.embedChapters,
                                onCheckedChange = viewModel::toggleEmbedChapters,
                                accentColor = accent.color
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (state.isScrolling) {
            DownloadCtaButton(
                title = model.ctaTitle,
                subtitle = model.ctaSubtitle,
                enabled = true,
                accentColor = Color(0xFFD32F2F),
                contentColor = Color.White,
                disabledContainerColor = theme.dividerColor,
                disabledContentColor = theme.textMuted,
                onClick = onStopScroll
            )
        } else {
            DownloadCtaButton(
                title = if (state.isChannel) "Queue Channel" else "Queue Playlist",
                subtitle = model.ctaSubtitle,
                enabled = model.canQueue,
                accentColor = accent.color,
                contentColor = accent.text,
                disabledContainerColor = theme.dividerColor,
                disabledContentColor = theme.textMuted,
                onClick = onQueueRequested
            )
        }
    }
}

@Composable
private fun ChannelCheckRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(
                checkedColor = accent.color,
                checkmarkColor = accent.text,
                uncheckedColor = theme.textSecondary
            ),
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = if (enabled) theme.textPrimary else theme.textMuted
        )
    }
}

@Composable
private fun ChannelVideoPickerDialog(
    state: ChannelDownloaderState,
    onSearchChanged: (String) -> Unit,
    onSortSelected: (ChannelPickerSort) -> Unit,
    onToggleItem: (ChannelListVideoItem) -> Unit,
    onBulkAction: (String) -> Unit,
    onPrimaryAction: () -> Unit,
    onDismiss: () -> Unit
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    val isSkippedMode = state.pickerMode == ChannelPickerMode.SKIPPED
    val baseItems = remember(
        state.items,
        state.rangeText,
        state.lastSkippedIds,
        state.unpickedIds,
        state.forcedIds,
        state.minMinutesText,
        state.maxMinutesText,
        state.skipAlreadyQueued,
        state.queuedMarkersByVid,
        isSkippedMode
    ) {
        if (isSkippedMode) {
            state.skippedItemsForDialog()
        } else {
            state.rangedItems()
        }
    }
    val term = state.pickerSearch.trim().lowercase(Locale.ROOT)
    val ordered = remember(baseItems, term, state.pickerSort, state.minMinutesText, state.maxMinutesText, isSkippedMode) {
        val filtered = if (term.isEmpty()) baseItems else baseItems.filter { it.title.lowercase(Locale.ROOT).contains(term) }
        val innerComparator = Comparator<ChannelListVideoItem> { a, b ->
            when (state.pickerSort) {
                ChannelPickerSort.PAGE -> a.index.compareTo(b.index)
                ChannelPickerSort.SHORTEST -> {
                    val da = if (a.durationSeconds > 0L) a.durationSeconds else Long.MAX_VALUE
                    val db = if (b.durationSeconds > 0L) b.durationSeconds else Long.MAX_VALUE
                    da.compareTo(db).takeIf { it != 0 } ?: a.index.compareTo(b.index)
                }
                ChannelPickerSort.LONGEST -> {
                    val da = if (a.durationSeconds > 0L) a.durationSeconds else -1L
                    val db = if (b.durationSeconds > 0L) b.durationSeconds else -1L
                    db.compareTo(da).takeIf { it != 0 } ?: a.index.compareTo(b.index)
                }
            }
        }
        // Filtered-out items stay grouped at the top (matching 1DM's pickOrdered) so overrides are obvious.
        filtered.sortedWith { a, b ->
            if (isSkippedMode) {
                innerComparator.compare(a, b)
            } else {
                val la = if (state.isOutsideDuration(a)) 0 else 1
                val lb = if (state.isOutsideDuration(b)) 0 else 1
                la.compareTo(lb).takeIf { it != 0 } ?: innerComparator.compare(a, b)
            }
        }
    }
    val selectedCount = if (isSkippedMode) {
        baseItems.count { it.videoId in state.skippedSelection }
    } else {
        baseItems.count { state.isPicked(it) }
    }
    val dateFmt = remember { SimpleDateFormat("dd MMM", Locale.getDefault()) }
    val outlineColor = theme.textSecondary.copy(alpha = 0.28f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = theme.cardBg,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.88f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
            ) {
                // Header: title + selected pill + close
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (isSkippedMode) {
                                if (state.lastSkippedIds.isNotEmpty()) "Skipped" else "Will skip"
                            } else {
                                "Choose videos"
                            },
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = theme.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(accent.color)
                                .padding(horizontal = 9.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "$selectedCount of ${baseItems.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent.text
                            )
                        }
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(44.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close",
                            tint = theme.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // Search field (40dp)
                BasicTextField(
                    value = state.pickerSearch,
                    onValueChange = onSearchChanged,
                    singleLine = true,
                    textStyle = TextStyle(color = theme.textPrimary, fontSize = 14.sp),
                    cursorBrush = SolidColor(accent.color),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                    decorationBox = { innerTextField ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .border(1.dp, outlineColor, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                tint = theme.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (state.pickerSearch.isEmpty()) {
                                    Text("Search titles…", fontSize = 14.sp, color = theme.textSecondary)
                                }
                                innerTextField()
                            }
                        }
                    }
                )

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("all" to "Select all", "none" to "Deselect all", "invert" to "Invert").forEach { (key, label) ->
                        OutlinedButton(
                            onClick = { onBulkAction(key) },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, outlineColor),
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = theme.textPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                        ) {
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = theme.textPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                // Segmented order control (40dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .background(theme.pillTrackBg, RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(
                        ChannelPickerSort.PAGE to "Page order",
                        ChannelPickerSort.SHORTEST to "Shortest first",
                        ChannelPickerSort.LONGEST to "Longest first"
                    ).forEach { (sort, label) ->
                        val selected = state.pickerSort == sort
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) accent.color.copy(alpha = 0.16f) else Color.Transparent)
                                .border(
                                    width = 1.dp,
                                    color = if (selected) accent.color else Color.Transparent,
                                    shape = RoundedCornerShape(9.dp)
                                )
                                .clickable { onSortSelected(sort) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) accent.color else theme.textPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(theme.pillTrackBg, RoundedCornerShape(14.dp)),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    if (ordered.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(200.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("No videos match.", fontSize = 12.sp, color = theme.textMuted)
                            }
                        }
                    } else {
                        items(ordered, key = { it.videoId }) { item ->
                            val isOutside = !isSkippedMode && state.isOutsideDuration(item)
                            val isQueued = !isSkippedMode && state.isAlreadyQueued(item.videoId)
                            val isQueuedSkipped = isQueued && state.skipAlreadyQueued
                            val checked = if (isSkippedMode) {
                                item.videoId in state.skippedSelection
                            } else {
                                state.isPicked(item)
                            }
                            val marker = state.queuedMarkersByVid[item.videoId]
                            val dimmed = !isSkippedMode && (isOutside || isQueuedSkipped) && !checked
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .alpha(if (dimmed) 0.55f else 1f)
                                    .clickable { onToggleItem(item) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { onToggleItem(item) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = accent.color,
                                        checkmarkColor = accent.text,
                                        uncheckedColor = theme.textSecondary
                                    ),
                                    modifier = Modifier.size(20.dp)
                                )
                                AsyncThumbnailImage(
                                    url = item.thumbnailUrl,
                                    videoId = item.videoId,
                                    modifier = Modifier
                                        .width(80.dp)
                                        .height(45.dp)
                                        .clip(RoundedCornerShape(7.dp))
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        fontSize = 13.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        color = theme.textPrimary
                                    )
                                    val meta = buildString {
                                        append("#${item.index}")
                                        if (item.durationSeconds > 0L) {
                                            val h = item.durationSeconds / 3600
                                            val m = (item.durationSeconds % 3600) / 60
                                            val s = item.durationSeconds % 60
                                            append(" · ")
                                            append(if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s))
                                        }
                                        if (isSkippedMode) {
                                            val reasons = state.skipReasonsForDialog(item)
                                            for (reason in reasons) {
                                                when (reason) {
                                                    ChannelSkipReason.DURATION -> {
                                                        append(" · ")
                                                        append(state.durationLimits.label().lowercase(Locale.ROOT))
                                                    }
                                                    ChannelSkipReason.ALREADY_QUEUED -> {
                                                        append(" · already queued")
                                                        marker?.let {
                                                            append(" (${it.status.name.lowercase(Locale.ROOT)} ${dateFmt.format(Date(it.createdAt))})")
                                                        }
                                                    }
                                                    ChannelSkipReason.UNPICKED -> append(" · deselected")
                                                }
                                            }
                                        } else {
                                            if (isQueued) {
                                                append(" · already queued")
                                                marker?.let { append(" (${it.status.name.lowercase(Locale.ROOT)})") }
                                            }
                                            if (isOutside) {
                                                append(" · outside duration filter (tick to include)")
                                            } else if (!isQueuedSkipped && !checked) {
                                                append(" · deselected")
                                            }
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        EpisodeBadge(title = item.title)
                                        Text(
                                            text = meta,
                                            fontSize = 11.sp,
                                            lineHeight = 14.sp,
                                            color = theme.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Footer CTA (56dp row with 44dp button)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Button(
                        onClick = onPrimaryAction,
                        enabled = !isSkippedMode || selectedCount > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent.color,
                            contentColor = accent.text,
                            disabledContainerColor = theme.dividerColor,
                            disabledContentColor = theme.textMuted
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        Text(
                            text = if (isSkippedMode) "Queue selected ($selectedCount)" else "Done",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
