package com.youdrop.app.ui.modal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.core.extractor.BatchPlaylistItem
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.ui.theme.OxaniumFontFamily

@Composable
internal fun FuturisticChannelSheet(
    state: ChannelDownloaderState,
    viewModel: ChannelDownloaderViewModel,
    onQueueRequested: () -> Unit,
    onOpenPickerRequested: () -> Unit,
    onStopScroll: () -> Unit
) {
    val palette = rememberFuturisticPalette()
    var selectedNav by remember { mutableIntStateOf(0) }

    val selected = state.selectedItems()
    val toDownload = state.toDownloadItems()
    val ranged = state.rangedItems()
    val rangeNeed = state.rangeNeededCount()
    val rangeNeedsAutoLoad = state.rangeNeedsAutoLoad()
    val queuedInRange = state.queuedInRangeCount()
    val skippedQueuedCount = state.skippedQueuedItems().size
    val skippedPreviewCount = if (state.lastSkippedIds.isNotEmpty()) {
        state.lastSkippedIds.size
    } else if (state.skipAlreadyQueued) {
        skippedQueuedCount
    } else 0
    val outsideDuration = state.outsideDurationCountInRange()
    val (measuredBytes, measuredCount, measuredTotal) = state.measuredSummary()
    val hasMeasured = measuredCount > 0 && state.measureSignature == state.qualitySignature
    val controlsEnabled = !state.isScrolling
    val effectiveAudioCodec = normalizeBatchAudioCodecForHud(state.audioCodec, state.videoCodec)
    val audioCodecLabel = if (effectiveAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "AAC" else "Opus"
    val audioKbps = batchAudioTargetKbps(state.videoCodec, effectiveAudioCodec, state.audioQuality)
    val allItemsForAvg = remember(state.items) {
        state.items.map { BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds) }
    }
    val selectedDurationSec = remember(toDownload, allItemsForAvg) {
        resolveBatchDurationSeconds(
            selectedItems = toDownload.map { BatchPlaylistItem(it.url, it.title, durationSeconds = it.durationSeconds) },
            allItems = allItemsForAvg
        )
    }
    val effectiveEstimate = remember(
        state.resolutionHeight,
        selectedDurationSec,
        state.videoCodec,
        effectiveAudioCodec,
        state.audioQuality,
        state.isAudioOnlyTab
    ) {
        if (state.isAudioOnlyTab) {
            BatchSizeEstimate(0L, (audioKbps * 1000L * selectedDurationSec) / 8L)
        } else {
            estimateBatchSize(state.resolutionHeight, selectedDurationSec, state.videoCodec, effectiveAudioCodec, state.audioQuality)
        }
    }
    val effectiveContainer = if (state.isAudioOnlyTab) {
        if (effectiveAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "m4a" else "opus"
    } else {
        resolveBatchContainer(state.videoCodec, effectiveAudioCodec)
    }

    val activeOptionsCount = (if (state.embedSubtitles) 1 else 0) +
        (if (state.saveSubtitleFile) 1 else 0) +
        (if (state.embedChapters) 1 else 0)
    val navTabs = listOf(
        "Format",
        "Videos · ${toDownload.size}",
        "Options · $activeOptionsCount"
    )
    val unit = if (state.isAudioOnlyTab) "tracks" else "videos"
    val canQueue = state.rangeError == null && (toDownload.isNotEmpty() || state.autoScroll || rangeNeedsAutoLoad)
    val displaySize = when {
        hasMeasured -> "~${formatBytes(measuredBytes)}"
        effectiveEstimate.totalBytes > 0L -> formatBytes(effectiveEstimate.totalBytes)
        else -> ""
    }
    val ctaTitle = when {
        state.isScrolling -> "Stop scrolling"
        state.isChannel -> "Queue Channel"
        else -> "Queue Playlist"
    }
    val ctaSubtitle = when {
        state.isScrolling -> "${state.scrollLoadedCount} videos loaded so far"
        rangeNeedsAutoLoad && state.rangeError == null ->
            "${toDownload.size} ready · loads up to $rangeNeed · ${effectiveContainer.uppercase()}"
        canQueue -> listOfNotNull(
            "${toDownload.size} $unit",
            displaySize.takeIf { it.isNotBlank() },
            effectiveContainer.uppercase()
        ).joinToString(" · ")
        state.rangeError != null -> state.rangeError
        skippedQueuedCount > 0 && state.skipAlreadyQueued ->
            "$skippedQueuedCount already queued · use Choose videos to re-download"
        else -> "No matching videos loaded"
    }

    FuturisticSheetShell(
        palette = palette,
        title = state.title,
        subtitle = if (state.isChannel) "Channel downloader · matches page sort order" else "Playlist downloader · matches page order",
        isAudioTab = state.isAudioOnlyTab,
        onMediaTabSelected = { if (controlsEnabled) viewModel.selectTab(it) },
        mediaSwitchEnabled = controlsEnabled,
        navTabs = navTabs,
        selectedNavIndex = selectedNav,
        onNavSelected = { selectedNav = it },
        ctaTitle = ctaTitle,
        ctaSubtitle = ctaSubtitle,
        ctaEnabled = state.isScrolling || canQueue,
        ctaDanger = state.isScrolling,
        onCtaClick = if (state.isScrolling) onStopScroll else onQueueRequested
    ) { mediaIsAudio, pageIndex ->
        val pageState = if (mediaIsAudio == state.isAudioOnlyTab) state else state.copy(isAudioOnlyTab = mediaIsAudio)
        when (pageIndex) {
            // Options tab
            2 -> {
                val tiles = buildStandardOptionTiles(
                    isBatch = true,
                    hasSponsors = false,
                    addNumberPrefix = state.addNumberPrefix,
                    cutSponsor = false,
                    embedSubtitles = state.embedSubtitles,
                    saveSubtitleFile = state.saveSubtitleFile,
                    writeAutoSubtitles = state.writeAutoSubtitles,
                    embedChapters = state.embedChapters,
                    onToggleEmbedSubtitles = viewModel::toggleEmbedSubtitles,
                    onToggleSaveSubtitleFile = viewModel::toggleSaveSubtitleFile,
                    onToggleSubtitleAutoFallback = viewModel::toggleSubtitleAutoFallback,
                    onToggleEmbedChapters = viewModel::toggleEmbedChapters
                )
                FuturisticOptionsTabContent(
                    palette = palette,
                    selectedFolder = state.selectedDownloadFolder,
                    onFolderSelected = viewModel::selectDownloadFolder,
                    tiles = tiles,
                    activeCount = activeOptionsCount
                )
            }

            // Videos tab: 20-tick Radial Gauge + stat pills + Choose/Skipped/Estimate + Range/Duration + Switches
            1 -> {
                val loadedLabel = if (state.totalAvailableCount > state.items.size && state.totalAvailableCount > 0) {
                    "${state.items.size}/${state.totalAvailableCount}"
                } else {
                    "${state.items.size}"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    FuturisticRadialGauge(
                        palette = palette,
                        count = toDownload.size,
                        totalBase = state.items.size.coerceAtLeast(1)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ChannelStatPill(palette, palette.textPrimary, loadedLabel, "loaded")
                        ChannelStatPill(palette, palette.accentSecondary, "${selected.size}", "selected")
                        ChannelStatPill(palette, palette.textMuted.copy(alpha = 0.7f), "$queuedInRange", "already queued")
                    }
                }

                // Live auto-scroll / measure status
                if (state.isScrolling) {
                    val scrollMsg = if (state.scrollTargetCount > 0) {
                        "Loading videos… ${state.scrollLoadedCount} of ${state.scrollTargetCount}"
                    } else {
                        "Loading videos… ${state.scrollLoadedCount} loaded"
                    }
                    Text(scrollMsg, style = oxStyle(11, palette.accent, FontWeight.Bold))
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = palette.accent,
                        trackColor = palette.trackBarInactive
                    )
                }
                if (state.isMeasuring || hasMeasured || state.measureError != null) {
                    if (state.isMeasuring) {
                        val frac = if (state.measureTotal > 0) state.measureDone.toFloat() / state.measureTotal else 0f
                        Text(
                            text = "Measuring exact sizes… ${state.measureDone}/${state.measureTotal}",
                            style = oxStyle(11, palette.accent, FontWeight.Bold)
                        )
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = palette.accent,
                            trackColor = palette.trackBarInactive
                        )
                    } else if (hasMeasured) {
                        val unk = if (state.measureUnknown > 0) " · ${state.measureUnknown} unknown" else ""
                        Text(
                            text = "Exact size: ~${formatBytes(measuredBytes)} for $measuredCount/$measuredTotal$unk",
                            style = oxStyle(11, palette.textPrimary, FontWeight.Medium)
                        )
                    }
                    state.measureError?.let { err ->
                        Text(err, style = oxStyle(10, palette.error))
                    }
                }
                if (outsideDuration > 0 && !state.isScrolling) {
                    Text(
                        text = "${state.durationLimits.label()}: $outsideDuration will be skipped",
                        style = oxStyle(11, palette.textMuted)
                    )
                }
                state.statusMessage?.let { msg ->
                    Text(msg, style = oxStyle(11, palette.accent, FontWeight.Bold))
                }

                // Action pills: Choose videos… + See skipped / Estimate exact sizes
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pickEnabled = controlsEnabled && state.rangeError == null && (state.items.isNotEmpty() || state.autoScroll || rangeNeedsAutoLoad)
                    val pickLabel = if (selected.size != ranged.size && ranged.isNotEmpty()) {
                        "Choose videos… (${selected.size} of ${ranged.size})"
                    } else {
                        "Choose videos…"
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(if (pickEnabled) palette.selectedBg else Color.Transparent)
                            .border(1.dp, if (pickEnabled) palette.selectedBorder else palette.subtleBorder, RoundedCornerShape(99.dp))
                            .clickable(enabled = pickEnabled, onClick = onOpenPickerRequested),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = pickLabel,
                            style = oxStyle(13, if (pickEnabled) palette.accent else palette.textMuted, FontWeight.Bold)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val skipEnabled = skippedPreviewCount > 0 && controlsEnabled
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .border(1.dp, palette.subtleBorder, RoundedCornerShape(99.dp))
                                .clickable(enabled = skipEnabled) { viewModel.openSkippedPicker() }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (skippedPreviewCount > 0) "See $skippedPreviewCount skipped…" else "No skipped",
                                style = oxStyle(12, if (skipEnabled) palette.textPrimary else palette.textMuted, FontWeight.Normal),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val estEnabled = !state.isScrolling && (toDownload.isNotEmpty() || state.isMeasuring)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .border(1.dp, if (state.isMeasuring) palette.selectedBorder else palette.subtleBorder, RoundedCornerShape(99.dp))
                                .clickable(enabled = estEnabled) { viewModel.toggleMeasureExactSizes() }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (state.isMeasuring) "Stop measuring" else "Estimate exact sizes",
                                style = oxStyle(12, if (state.isMeasuring) palette.accent else if (estEnabled) palette.textPrimary else palette.textMuted, FontWeight.Normal),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Filters: Range + Skip shorter / Skip longer
                FuturisticOutlinedField(
                    palette = palette,
                    label = "Range",
                    value = state.rangeText,
                    placeholder = "e.g. 1, 6, 1-5, blank for all",
                    onValueChange = viewModel::updateRange,
                    enabled = controlsEnabled,
                    isError = state.rangeError != null,
                    supportingText = when {
                        state.rangeError != null -> state.rangeError
                        rangeNeedsAutoLoad -> "${state.items.size} loaded — will auto-load up to $rangeNeed when you queue"
                        else -> null
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FuturisticOutlinedField(
                        palette = palette,
                        label = "Skip shorter (min)",
                        value = state.minMinutesText,
                        placeholder = "Off",
                        onValueChange = viewModel::updateMinMinutes,
                        enabled = controlsEnabled,
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier.weight(1f)
                    )
                    FuturisticOutlinedField(
                        palette = palette,
                        label = "Skip longer (min)",
                        value = state.maxMinutesText,
                        placeholder = "Off",
                        onValueChange = viewModel::updateMaxMinutes,
                        enabled = controlsEnabled,
                        keyboardType = KeyboardType.Decimal,
                        modifier = Modifier.weight(1f)
                    )
                }

                // Switch card (matching channel/Videos.dc.html)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.cardBg)
                        .border(1.dp, palette.cardBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                ) {
                    ChannelSwitchLine(palette, "Add number prefix (01, 02...)", state.addNumberPrefix, controlsEnabled, viewModel::toggleNumberPrefix)
                    ChannelSwitchLine(palette, "Auto-scroll to load whole list (slower)", state.autoScroll, controlsEnabled, viewModel::toggleAutoScroll)
                    ChannelSwitchLine(palette, "Skip already queued (active & completed)", state.skipAlreadyQueued, controlsEnabled, viewModel::toggleSkipAlreadyQueued)
                }
            }

            // Format tab (2-col compact resolution grid + codec/audio pills + 5-bar equalizer)
            else -> {
                val pageEstimate = remember(
                    pageState.isAudioOnlyTab,
                    state.resolutionHeight,
                    selectedDurationSec,
                    state.videoCodec,
                    effectiveAudioCodec,
                    state.audioQuality
                ) {
                    if (pageState.isAudioOnlyTab) {
                        BatchSizeEstimate(0L, (audioKbps * 1000L * selectedDurationSec) / 8L)
                    } else {
                        estimateBatchSize(state.resolutionHeight, selectedDurationSec, state.videoCodec, effectiveAudioCodec, state.audioQuality)
                    }
                }
                val pageHasMeasured = measuredCount > 0 && state.measureSignature == pageState.qualitySignature
                val pageContainer = pageState.effectiveOutputContainer
                if (!pageState.isAudioOnlyTab) {
                    val heights = remember { DownloadDefaults.RESOLUTION_OPTIONS.map { it.first } }
                    val sizes = heights.associateWith { h ->
                        estimateBatchSize(h, selectedDurationSec, pageState.videoCodec, effectiveAudioCodec, pageState.audioQuality).totalBytes
                    }
                    val maxBytes = (sizes.values.maxOrNull() ?: 1L).coerceAtLeast(1L)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        heights.chunked(2).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                row.forEach { h ->
                                    val b = sizes[h] ?: 0L
                                    FuturisticCompactQualityTile(
                                        palette = palette,
                                        title = "${h}p",
                                        sizeText = if (toDownload.isNotEmpty()) formatBytes(b) else "",
                                        barFraction = b.toFloat() / maxBytes.toFloat(),
                                        isSelected = h == pageState.resolutionHeight,
                                        enabled = controlsEnabled,
                                        onClick = { viewModel.selectResolution(h) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(2 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }

                    FuturisticInlinePillRow(
                        palette = palette,
                        label = "Video codec",
                        options = DownloadDefaults.VIDEO_CODEC_OPTIONS.map { it to it },
                        selectedKey = pageState.videoCodec,
                        enabled = controlsEnabled,
                        onSelected = viewModel::selectVideoCodec
                    )
                }

                FuturisticInlinePillRow(
                    palette = palette,
                    label = "Audio format",
                    options = listOf(
                        DownloadDefaults.AUDIO_CODEC_AAC to "AAC (M4A)",
                        DownloadDefaults.AUDIO_CODEC_OPUS to "Opus (WebM)"
                    ),
                    selectedKey = effectiveAudioCodec,
                    enabled = controlsEnabled,
                    onSelected = viewModel::selectAudioCodec
                )

                FuturisticEqualizerBitrateRow(
                    palette = palette,
                    selectedQuality = pageState.audioQuality,
                    enabled = controlsEnabled,
                    onSelected = viewModel::selectAudioQuality
                )

                if (pageState.isAudioOnlyTab) {
                    FuturisticStackedSizeBar(
                        palette = palette,
                        videoBytes = 0L,
                        audioBytes = pageEstimate.audioBytes,
                        centeredSummary = if (pageHasMeasured) {
                            "Exact size (${toDownload.size} tracks): ~${formatBytes(measuredBytes)} · saved as ${pageContainer.uppercase()}"
                        } else {
                            "Total (${toDownload.size} tracks): $audioCodecLabel ${audioKbps}k · ${formatBytes(pageEstimate.audioBytes)} · saved as ${pageContainer.uppercase()}"
                        }
                    )
                } else {
                    FuturisticStackedSizeBar(
                        palette = palette,
                        videoBytes = pageEstimate.videoBytes,
                        audioBytes = pageEstimate.audioBytes,
                        leftLabel = "Video ${formatBytes(pageEstimate.videoBytes)}",
                        rightLabel = if (pageHasMeasured) {
                            "Exact ~${formatBytes(measuredBytes)}"
                        } else {
                            "Audio ($audioCodecLabel ${audioKbps}k) ${formatBytes(pageEstimate.audioBytes)}"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChannelStatPill(
    palette: FuturisticPalette,
    dotColor: Color,
    value: String,
    label: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(palette.cardBg)
            .border(1.dp, palette.cardBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(modifier = Modifier.size(6.dp).background(dotColor, CircleShape))
        Text(value, style = oxStyle(15, palette.textPrimary, FontWeight.Bold, 17))
        Text(
            text = label,
            style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 11.sp, color = palette.textMuted),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ChannelSwitchLine(
    palette: FuturisticPalette,
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = oxStyle(12, palette.textPrimary, FontWeight.Normal, 15),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 10.dp)
        )
        FuturisticSwitch(
            palette = palette,
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}
