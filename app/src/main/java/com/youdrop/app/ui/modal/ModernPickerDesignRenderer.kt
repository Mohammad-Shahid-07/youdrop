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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.youdrop.app.core.extractor.AudioQualityOption
import com.youdrop.app.core.extractor.FormatSelectorBuilder
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.preferences.DownloadDefaults
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Default Modern app-theme renderer implementing [PickerDesignRenderer] consistently across
 * Single Video, Standard Playlist, and Channel/Batch Playlist sheets.
 */
object ModernPickerDesignRenderer : PickerDesignRenderer {
    override val design: PickerDesign = PickerDesign.MODERN
    override val scrimAlpha: Float = 0.65f
    override val useFloatingCardChrome: Boolean = false

    @Composable
    override fun RenderSingleOrPlaylist(
        model: SingleOrPlaylistPickerModel,
        actions: SingleOrPlaylistPickerActions
    ) {
        ModernSingleAndPlaylistSheet(model = model, actions = actions)
    }

    @Composable
    override fun RenderChannel(
        model: ChannelPickerModel,
        actions: ChannelPickerActions
    ) {
        ModernChannelSheet(model = model, actions = actions)
    }
}

@Composable
private fun ModernSingleAndPlaylistSheet(
    model: SingleOrPlaylistPickerModel,
    actions: SingleOrPlaylistPickerActions
) {
    val palette = rememberModernPickerPalette()
    val state = model.state
    val info = state.mediaInfo
    val isBatch = model.isBatch
    var selectedNav by remember(isBatch) { mutableIntStateOf(0) }
    var showAllLanguages by remember { mutableStateOf(false) }

    val navTabs = if (isBatch) {
        listOf("Format", "Playlist · ${state.selectedBatchUrls.size}", "Options · ${model.activeOptionsCount}")
    } else {
        listOf("Format", "Options · ${model.activeOptionsCount}")
    }
    val safeNav = selectedNav.coerceIn(0, navTabs.lastIndex)

    ModernSheetShell(
        palette = palette,
        title = info.title,
        subtitle = if (isBatch) "Select quality & playlist videos" else "Select quality & tap download below",
        isAudioTab = state.isAudioOnlyTab,
        onMediaTabSelected = actions.onTabSelected,
        navTabs = navTabs,
        selectedNavIndex = safeNav,
        onNavSelected = { selectedNav = it },
        ctaTitle = model.ctaTitle,
        ctaSubtitle = model.ctaSubtitle,
        ctaEnabled = model.ctaEnabled,
        onCtaClick = actions.onStartDownload
    ) { mediaIsAudio, pageIndex ->
        val pageState = if (mediaIsAudio == state.isAudioOnlyTab) state else state.copy(isAudioOnlyTab = mediaIsAudio)
        when {
            pageIndex == navTabs.lastIndex -> {
                val tiles = buildStandardPickerOptionTiles(
                    isBatch = isBatch,
                    hasSponsors = model.hasSponsors,
                    includePrefixTile = true,
                    addNumberPrefix = state.addNumberPrefix,
                    cutSponsor = state.cutSponsor,
                    embedSubtitles = state.embedSubtitles,
                    saveSubtitleFile = state.saveSubtitleFile,
                    writeAutoSubtitles = state.writeAutoSubtitles,
                    embedChapters = state.embedChapters,
                    onToggleNumberPrefix = actions.onToggleNumberPrefix,
                    onToggleCutSponsor = actions.onToggleCutSponsor,
                    onToggleEmbedSubtitles = actions.onToggleEmbedSubtitles,
                    onToggleSaveSubtitleFile = actions.onToggleSaveSubtitleFile,
                    onToggleSubtitleAutoFallback = actions.onToggleSubtitleAutoFallback,
                    onToggleEmbedChapters = actions.onToggleEmbedChapters
                )
                ModernOptionsTabContent(
                    palette = palette,
                    selectedFolder = state.selectedDownloadFolder,
                    onFolderSelected = actions.onDownloadFolderSelected,
                    tiles = tiles,
                    activeCount = model.activeOptionsCount
                )
            }

            isBatch && pageIndex == 1 -> {
                ModernStandardPlaylistTab(
                    palette = palette,
                    state = state,
                    onRangeChanged = actions.onBatchRangeChanged,
                    onToggleItem = actions.onToggleBatchItem,
                    onToggleSelectAll = actions.onToggleSelectAll,
                    onMoveUp = actions.onMoveItemUp,
                    onMoveDown = actions.onMoveItemDown,
                    onMoveItem = actions.onMoveItem
                )
            }

            isBatch -> {
                val heights = remember(info.videoOptions) {
                    info.videoOptions.map { it.height }.distinct().sortedDescending()
                }
                val batchAudioLabel = if (model.effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "AAC" else "Opus"
                val audioKbps = batchAudioTargetKbps(state.batchVideoCodec, model.effectiveBatchAudioCodec, state.batchAudioQuality)
                val pageBatchVideoBytes = if (pageState.isAudioOnlyTab) 0L else model.batchVideoBytes
                val pageBatchAudioBytes = if (pageState.isAudioOnlyTab) {
                    (audioKbps * 1000L * model.selectedDurationSec) / 8L
                } else {
                    model.batchAudioBytes
                }
                val pageBatchTotalBytes = pageBatchVideoBytes + pageBatchAudioBytes
                val pageBatchContainer = if (pageState.isAudioOnlyTab) {
                    if (model.effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "m4a" else "opus"
                } else {
                    resolveBatchContainer(state.batchVideoCodec, model.effectiveBatchAudioCodec)
                }

                if (!pageState.isAudioOnlyTab) {
                    ModernFieldsetBox(
                        palette = palette,
                        label = "Video quality · ${state.selectedBatchUrls.size} videos"
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            heights.chunked(3).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    row.forEach { h ->
                                        val est = estimateBatchSize(
                                            h,
                                            model.selectedDurationSec,
                                            state.batchVideoCodec,
                                            model.effectiveBatchAudioCodec,
                                            state.batchAudioQuality
                                        ).totalBytes
                                        ModernSelectionTile(
                                            palette = palette,
                                            title = "${h}p",
                                            subtitle = if (state.selectedBatchUrls.isNotEmpty()) formatBytes(est) else "—",
                                            isSelected = h == state.selectedVideoHeight,
                                            onClick = { actions.onVideoHeightSelected(h) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                                }
                            }
                        }
                    }

                    ModernFieldsetBox(palette = palette, label = "Video format / codec") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DownloadDefaults.VIDEO_CODEC_OPTIONS.forEach { codec ->
                                ModernSelectionChip(
                                    palette = palette,
                                    label = codec,
                                    isSelected = state.batchVideoCodec.equals(codec, ignoreCase = true),
                                    showDot = true,
                                    onClick = { actions.onBatchVideoCodecSelected(codec) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(7.dp))
                        Text(
                            text = "Selected: ${state.batchVideoCodec} · ${pageBatchContainer.uppercase(Locale.ROOT)} · ${formatBytes(pageBatchVideoBytes)} video",
                            fontSize = 11.sp,
                            color = palette.textMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                ModernFieldsetBox(palette = palette, label = "Audio codec · per video") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModernSelectionChip(
                            palette = palette,
                            label = "AAC (M4A)",
                            isSelected = model.effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC,
                            showDot = true,
                            onClick = { actions.onBatchAudioCodecSelected(DownloadDefaults.AUDIO_CODEC_AAC) },
                            modifier = Modifier.weight(1f)
                        )
                        ModernSelectionChip(
                            palette = palette,
                            label = "Opus (WebM)",
                            isSelected = model.effectiveBatchAudioCodec == DownloadDefaults.AUDIO_CODEC_OPUS,
                            showDot = true,
                            onClick = { actions.onBatchAudioCodecSelected(DownloadDefaults.AUDIO_CODEC_OPUS) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Shared 2-col Audio quality box on BOTH Video & Audio tabs.
                ModernFieldsetBox(palette = palette, label = "Audio quality · per video") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BATCH_AUDIO_QUALITY_PRESETS.chunked(2).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                row.forEach { preset ->
                                    val kbps = batchAudioTargetKbps(state.batchVideoCodec, model.effectiveBatchAudioCodec, preset.key)
                                    val bytes = (kbps * 1000L * model.selectedDurationSec) / 8L
                                    ModernSelectionTile(
                                        palette = palette,
                                        title = "$batchAudioLabel ${preset.label}",
                                        subtitle = if (state.selectedBatchUrls.isNotEmpty()) formatBytes(bytes) else "—",
                                        isSelected = state.batchAudioQuality.equals(preset.key, ignoreCase = true),
                                        height = 50.dp,
                                        onClick = { actions.onBatchAudioQualitySelected(preset.key) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(2 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                ModernStackedSizeBar(
                    palette = palette,
                    videoBytes = pageBatchVideoBytes,
                    audioBytes = pageBatchAudioBytes,
                    summary = if (pageState.isAudioOnlyTab) {
                        "Total (${state.selectedBatchUrls.size} videos): $batchAudioLabel ${audioKbps}k · ${formatBytes(pageBatchAudioBytes)} · ${pageBatchContainer.uppercase(Locale.ROOT)}"
                    } else {
                        "Total (${state.selectedBatchUrls.size} videos): Video ${formatBytes(pageBatchVideoBytes)} + $batchAudioLabel ${audioKbps}k ${formatBytes(pageBatchAudioBytes)} = ${formatBytes(pageBatchTotalBytes)} · ${pageBatchContainer.uppercase(Locale.ROOT)}"
                    }
                )
            }

            // Format tab — Single Video
            else -> {
                val audioGroups = model.audioGroups
                val activeAudioStream = if (pageState.isAudioOnlyTab) pageState.effectiveAudioOnlyStream else pageState.effectiveMergeAudio
                val activeGroup = audioGroups.firstOrNull { g -> g.streams.any { it.streamKey == activeAudioStream?.streamKey } }
                    ?: audioGroups.firstOrNull()
                val applyStream: (AudioQualityOption) -> Unit = { stream ->
                    if (pageState.isAudioOnlyTab) actions.onAudioSelected(stream.streamKey)
                    else actions.onMergeAudioStreamSelected(stream.streamKey)
                }

                if (!pageState.isAudioOnlyTab) {
                    val heights = remember(info.videoOptions) {
                        info.videoOptions.map { it.height }.distinct().sortedDescending()
                    }
                    ModernFieldsetBox(palette = palette, label = "Video quality") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            heights.chunked(3).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    row.forEach { h ->
                                        val opt = if (h == state.selectedVideoHeight) state.selectedVideoOption
                                        else info.videoOptions.firstOrNull { it.height == h && it.vcodec == "H.264" }
                                            ?: info.videoOptions.firstOrNull { it.height == h }
                                        val bytes = model.mergedBytesFor(opt).takeIf { it > 0L }
                                            ?: ((FormatSelectorBuilder.estimateVideoBitrateBps(h, null) * model.selectedDurationSec) / 8L)
                                        ModernSelectionTile(
                                            palette = palette,
                                            title = "${h}p",
                                            subtitle = formatBytes(bytes),
                                            isSelected = h == state.selectedVideoHeight,
                                            onClick = { actions.onVideoHeightSelected(h) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                                }
                            }
                        }
                    }

                    val variants = remember(info.videoOptions, state.selectedVideoHeight) {
                        info.videoOptions.filter { it.height == state.selectedVideoHeight }
                    }
                    if (variants.isNotEmpty()) {
                        ModernFieldsetBox(
                            palette = palette,
                            label = "Video format / codec",
                            trailingText = "${variants.size} option${if (variants.size == 1) "" else "s"}"
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                variants.chunked(3).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        row.forEach { variant ->
                                            val isSel = state.selectedVideoOption?.let {
                                                it.vcodec == variant.vcodec && it.fps == variant.fps &&
                                                    it.container == variant.container && it.directStreamUrl == variant.directStreamUrl
                                            } ?: (variant == variants.first())
                                            val fpsTag = if (variant.fps >= 50) " 60" else ""
                                            ModernSelectionChip(
                                                palette = palette,
                                                label = "${variant.vcodec}$fpsTag",
                                                isSelected = isSel,
                                                showDot = true,
                                                onClick = { actions.onVideoVariantSelected(variant) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                                    }
                                }
                            }
                            state.selectedVideoOption?.let { sel ->
                                Spacer(modifier = Modifier.height(7.dp))
                                Text(
                                    text = "Selected: ${sel.vcodec} · ${state.effectiveOutputContainer.uppercase(Locale.ROOT)} · ${sel.fps}fps · ${formatBytes(model.mergedBytesFor(sel))}",
                                    fontSize = 11.sp,
                                    color = palette.textMuted,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                val videoIsMuxed = !pageState.isAudioOnlyTab && state.selectedVideoOption?.isMuxed == true
                if (videoIsMuxed) {
                    ModernNoticeCard(
                        palette = palette,
                        text = "Audio is already inside this format. Pick a DASH quality to choose a separate audio track."
                    )
                } else if (activeGroup != null) {
                    ModernFieldsetBox(palette = palette, label = "Audio language") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val quickGroups = if (audioGroups.size <= 3) {
                                audioGroups
                            } else {
                                val alt = audioGroups.firstOrNull { !it.isOriginal && it.label.contains("English", true) }
                                    ?: audioGroups.getOrNull(1)
                                listOfNotNull(audioGroups.firstOrNull(), alt).distinctBy { it.trackKey }
                            }
                            val activeOutside = quickGroups.none { it.trackKey == activeGroup.trackKey }
                            quickGroups.forEach { g ->
                                ModernSelectionChip(
                                    palette = palette,
                                    label = g.label,
                                    isSelected = g.trackKey == activeGroup.trackKey,
                                    onClick = {
                                        val preferOpus = activeAudioStream?.let { isOpusAudioStream(it) } ?: true
                                        pickClosestAudioStream(g.streams, preferOpus, activeAudioStream?.bitrateKbps ?: 0)?.let(applyStream)
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (audioGroups.size > quickGroups.size) {
                                if (activeOutside) {
                                    ModernSelectionChip(
                                        palette = palette,
                                        label = activeGroup.label,
                                        isSelected = true,
                                        onClick = { showAllLanguages = true },
                                        modifier = Modifier.weight(1f)
                                    )
                                } else {
                                    ModernDashedChip(
                                        palette = palette,
                                        label = "All languages",
                                        onClick = { showAllLanguages = true },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    val hasAac = activeGroup.streams.any { !isOpusAudioStream(it) }
                    val hasOpus = activeGroup.streams.any { isOpusAudioStream(it) }
                    val currentIsOpus = activeAudioStream?.let { isOpusAudioStream(it) } ?: hasOpus
                    if (hasAac || hasOpus) {
                        ModernFieldsetBox(palette = palette, label = "Audio codec") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (hasAac) {
                                    ModernSelectionChip(
                                        palette = palette,
                                        label = "AAC (M4A)",
                                        isSelected = !currentIsOpus,
                                        showDot = true,
                                        onClick = {
                                            pickClosestAudioStream(activeGroup.streams, preferOpus = false, targetBitrateKbps = activeAudioStream?.bitrateKbps ?: 0)
                                                ?.let(applyStream)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (hasOpus) {
                                    ModernSelectionChip(
                                        palette = palette,
                                        label = "Opus (WebM)",
                                        isSelected = currentIsOpus,
                                        showDot = true,
                                        onClick = {
                                            pickClosestAudioStream(activeGroup.streams, preferOpus = true, targetBitrateKbps = activeAudioStream?.bitrateKbps ?: 0)
                                                ?.let(applyStream)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    // Identical 2-column Audio quality box on both Video and Audio tabs.
                    val codecStreams = activeGroup.streams
                        .filter { isOpusAudioStream(it) == currentIsOpus }
                        .ifEmpty { activeGroup.streams }
                        .sortedByDescending { it.bitrateKbps }
                    ModernFieldsetBox(palette = palette, label = "Audio quality") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            codecStreams.chunked(2).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    row.forEach { stream ->
                                        val isSel = activeAudioStream?.streamKey == stream.streamKey
                                        val cTag = if (isOpusAudioStream(stream)) "Opus" else "AAC"
                                        ModernSelectionTile(
                                            palette = palette,
                                            title = if (stream.bitrateKbps > 0) "$cTag ${stream.bitrateKbps}k" else cTag,
                                            subtitle = stream.formattedSize,
                                            isSelected = isSel,
                                            height = 50.dp,
                                            onClick = { applyStream(stream) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(2 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                                }
                            }
                        }
                    }

                    val aLabel = activeAudioStream?.let {
                        val c = if (isOpusAudioStream(it)) "Opus" else "AAC"
                        if (it.bitrateKbps > 0) "$c ${it.bitrateKbps}k" else c
                    }.orEmpty()
                    val aBytes = activeAudioStream?.estimatedBytes ?: 0L
                    val vBytes = if (pageState.isAudioOnlyTab) 0L else (state.selectedVideoOption?.videoOnlyBytes ?: 0L)
                    ModernStackedSizeBar(
                        palette = palette,
                        videoBytes = vBytes,
                        audioBytes = aBytes,
                        summary = if (pageState.isAudioOnlyTab) {
                            "$aLabel · ${formatBytes(aBytes)} · ${(activeAudioStream?.extension ?: state.selectedAudioExtension).uppercase(Locale.ROOT)}"
                        } else {
                            "Video ${formatBytes(vBytes)} + $aLabel ${formatBytes(aBytes)} = ${formatBytes(vBytes + aBytes)} · ${state.effectiveOutputContainer.uppercase(Locale.ROOT)}"
                        }
                    )
                }

                if (showAllLanguages && mediaIsAudio == state.isAudioOnlyTab) {
                    Dialog(
                        onDismissRequest = { showAllLanguages = false },
                        properties = DialogProperties(usePlatformDefaultWidth = false)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .heightIn(max = 480.dp)
                                .clip(RoundedCornerShape(22.dp))
                                .background(palette.cardBg)
                                .border(1.dp, palette.fieldsetBorder, RoundedCornerShape(22.dp))
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Audio language", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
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
                                                val preferOpus = activeAudioStream?.let { isOpusAudioStream(it) } ?: true
                                                pickClosestAudioStream(g.streams, preferOpus, activeAudioStream?.bitrateKbps ?: 0)?.let(applyStream)
                                                showAllLanguages = false
                                            }
                                            .padding(horizontal = 8.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = g.label,
                                            fontSize = 13.sp,
                                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isSel) palette.accent else palette.textPrimary,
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
private fun ModernChannelSheet(
    model: ChannelPickerModel,
    actions: ChannelPickerActions
) {
    val palette = rememberModernPickerPalette()
    val state = model.state
    val viewModel = model.viewModel
    var selectedNav by remember { mutableIntStateOf(0) }
    val controlsEnabled = !state.isScrolling
    val navTabs = listOf(
        "Format",
        "Playlist · ${model.toDownload.size}",
        "Options · ${model.activeOptionsCount}"
    )

    ModernSheetShell(
        palette = palette,
        title = state.title,
        subtitle = if (state.isChannel) "Channel downloader · matches page sort order" else "Playlist downloader · matches page order",
        isAudioTab = state.isAudioOnlyTab,
        onMediaTabSelected = { if (controlsEnabled) viewModel.selectTab(it) },
        mediaSwitchEnabled = controlsEnabled,
        navTabs = navTabs,
        selectedNavIndex = selectedNav,
        onNavSelected = { selectedNav = it },
        ctaTitle = model.ctaTitle,
        ctaSubtitle = model.ctaSubtitle,
        ctaEnabled = state.isScrolling || model.canQueue,
        ctaDanger = state.isScrolling,
        onCtaClick = if (state.isScrolling) actions.onStopScroll else actions.onQueueRequested
    ) { mediaIsAudio, pageIndex ->
        val pageState = if (mediaIsAudio == state.isAudioOnlyTab) state else state.copy(isAudioOnlyTab = mediaIsAudio)
        val pageContainer = if (pageState.isAudioOnlyTab) {
            if (model.effectiveAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC) "m4a" else "opus"
        } else {
            resolveBatchContainer(state.videoCodec, model.effectiveAudioCodec)
        }
        val pageVideoBytes = if (pageState.isAudioOnlyTab) 0L else {
            estimateBatchSize(state.resolutionHeight, model.selectedDurationSec, state.videoCodec, model.effectiveAudioCodec, state.audioQuality).videoBytes
        }
        val pageAudioBytes = (model.audioKbps * 1000L * model.selectedDurationSec) / 8L
        val pageTotalBytes = pageVideoBytes + pageAudioBytes
        val pageHasMeasured = model.measuredCount > 0 && state.measureSignature == pageState.qualitySignature
        when (pageIndex) {
            2 -> {
                val tiles = buildStandardPickerOptionTiles(
                    isBatch = true,
                    hasSponsors = false,
                    includePrefixTile = false,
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
                ModernOptionsTabContent(
                    palette = palette,
                    selectedFolder = state.selectedDownloadFolder,
                    onFolderSelected = viewModel::selectDownloadFolder,
                    tiles = tiles,
                    activeCount = model.activeOptionsCount
                )
            }

            // Playlist / Channel filter tab matching `Playlist_panel_app_theme-project.zip` + smooth completion ring
            1 -> {
                ModernFieldsetBox(palette = palette, label = if (state.isChannel) "Channel filter" else "Playlist filter") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        ModernOutlinedField(
                            palette = palette,
                            label = "Range",
                            value = state.rangeText,
                            placeholder = "e.g. 1, 6, 1-5, blank for all",
                            onValueChange = viewModel::updateRange,
                            enabled = controlsEnabled,
                            isError = state.rangeError != null,
                            supportingText = when {
                                state.rangeError != null -> state.rangeError
                                model.rangeNeedsAutoLoad -> "${state.items.size} loaded — will auto-load up to ${model.rangeNeed} when you queue"
                                else -> null
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ModernOutlinedField(
                                palette = palette,
                                label = "Skip shorter (min)",
                                value = state.minMinutesText,
                                placeholder = "Off",
                                onValueChange = viewModel::updateMinMinutes,
                                enabled = controlsEnabled,
                                keyboardType = KeyboardType.Decimal,
                                modifier = Modifier.weight(1f)
                            )
                            ModernOutlinedField(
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
                    }
                }

                // Variation 3: smooth circular progress ring + 3 stat pills
                val loadedText = if (state.totalAvailableCount > state.items.size && state.totalAvailableCount > 0) {
                    "${state.items.size}/${state.totalAvailableCount}"
                } else {
                    "${state.items.size}"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    ModernCompletionRing(
                        palette = palette,
                        count = model.toDownload.size,
                        totalBase = state.items.size.coerceAtLeast(1)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModernStatPill(palette, palette.textPrimary, loadedText, "loaded")
                        ModernStatPill(palette, palette.accent, "${model.selected.size}", "selected")
                        ModernStatPill(palette, palette.textMuted.copy(alpha = 0.7f), "${model.queuedInSelection}", "already queued")
                    }
                }

                if (state.isScrolling) {
                    val scrollMsg = if (state.scrollTargetCount > 0) {
                        "Loading videos… ${state.scrollLoadedCount} of ${state.scrollTargetCount}"
                    } else {
                        "Loading videos… ${state.scrollLoadedCount} loaded"
                    }
                    Text(scrollMsg, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                        color = palette.accent,
                        trackColor = palette.fieldsetBorder
                    )
                }
                if (state.isMeasuring || model.hasMeasured || state.measureError != null) {
                    if (state.isMeasuring) {
                        val frac = if (state.measureTotal > 0) state.measureDone.toFloat() / state.measureTotal else 0f
                        Text(
                            text = "Measuring exact sizes… ${state.measureDone}/${state.measureTotal}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.accent
                        )
                        LinearProgressIndicator(
                            progress = { frac },
                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                            color = palette.accent,
                            trackColor = palette.fieldsetBorder
                        )
                    } else if (model.hasMeasured) {
                        val unk = if (state.measureUnknown > 0) " · ${state.measureUnknown} unknown" else ""
                        Text(
                            text = "Exact size: ~${formatBytes(model.measuredBytes)} for ${model.measuredCount}/${model.measuredTotal}$unk",
                            fontSize = 11.5.sp,
                            color = palette.textPrimary
                        )
                    }
                    state.measureError?.let { err ->
                        Text(err, fontSize = 10.5.sp, color = palette.error)
                    }
                }
                if (model.outsideDuration > 0 && !state.isScrolling) {
                    Text(
                        text = "${state.durationLimits.label()}: ${model.outsideDuration} will be skipped",
                        fontSize = 11.sp,
                        color = palette.textMuted
                    )
                }
                state.statusMessage?.let { msg ->
                    Text(msg, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = palette.accent)
                }

                // Choose videos / See skipped / Estimate exact sizes
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pickEnabled = controlsEnabled && state.rangeError == null &&
                        (state.items.isNotEmpty() || state.autoScroll || model.rangeNeedsAutoLoad)
                    val pickLabel = if (model.selected.size != model.ranged.size && model.ranged.isNotEmpty()) {
                        "Choose videos… (${model.selected.size} of ${model.ranged.size})"
                    } else "Choose videos…"
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (pickEnabled) palette.actionPrimaryBg else palette.actionSecondaryBg)
                            .border(1.dp, if (pickEnabled) palette.accent else palette.actionSecondaryBorder, RoundedCornerShape(14.dp))
                            .clickable(enabled = pickEnabled, onClick = actions.onOpenPickerRequested),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = pickLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (pickEnabled) palette.accent else palette.textMuted
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val skipEnabled = model.skippedPreviewCount > 0 && controlsEnabled
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.actionSecondaryBg)
                                .border(1.dp, palette.actionSecondaryBorder, RoundedCornerShape(14.dp))
                                .clickable(enabled = skipEnabled) { viewModel.openSkippedPicker() }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (model.skippedPreviewCount > 0) "See ${model.skippedPreviewCount} skipped…" else "No skipped",
                                fontSize = 12.5.sp,
                                color = if (skipEnabled) palette.textPrimary else palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val estEnabled = !state.isScrolling && (model.toDownload.isNotEmpty() || state.isMeasuring)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (state.isMeasuring) palette.actionPrimaryBg else palette.actionSecondaryBg)
                                .border(1.dp, if (state.isMeasuring) palette.accent else palette.actionSecondaryBorder, RoundedCornerShape(14.dp))
                                .clickable(enabled = estEnabled) { viewModel.toggleMeasureExactSizes() }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (state.isMeasuring) "Stop measuring" else "Estimate exact sizes",
                                fontSize = 12.5.sp,
                                color = if (state.isMeasuring) palette.accent else if (estEnabled) palette.textPrimary else palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 3 switch rows inside outlined frame
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, palette.fieldsetBorder, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 2.dp)
                ) {
                    ModernSwitchRow(palette, "Add number prefix (01, 02...)", state.addNumberPrefix, controlsEnabled, viewModel::toggleNumberPrefix)
                    ModernSwitchRow(palette, "Auto-scroll to load whole list (slower)", state.autoScroll, controlsEnabled, viewModel::toggleAutoScroll)
                    ModernSwitchRow(palette, "Skip already queued (active & completed)", state.skipAlreadyQueued, controlsEnabled, viewModel::toggleSkipAlreadyQueued)
                }
            }

            // Format tab (uniform fieldset boxes + dark unselected + solid accent selected!)
            else -> {
                if (!pageState.isAudioOnlyTab) {
                    val heights = remember { DownloadDefaults.RESOLUTION_OPTIONS.map { it.first } }
                    ModernFieldsetBox(
                        palette = palette,
                        label = "Video quality · ${model.toDownload.size} videos"
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            heights.chunked(3).forEach { row ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    row.forEach { h ->
                                        val est = estimateBatchSize(
                                            h,
                                            model.selectedDurationSec,
                                            state.videoCodec,
                                            model.effectiveAudioCodec,
                                            state.audioQuality
                                        ).totalBytes
                                        ModernSelectionTile(
                                            palette = palette,
                                            title = "${h}p",
                                            subtitle = if (model.toDownload.isNotEmpty()) formatBytes(est) else "—",
                                            isSelected = h == state.resolutionHeight,
                                            enabled = controlsEnabled,
                                            onClick = { viewModel.selectResolution(h) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(3 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                                }
                            }
                        }
                    }

                    ModernFieldsetBox(palette = palette, label = "Video format / codec") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DownloadDefaults.VIDEO_CODEC_OPTIONS.forEach { codec ->
                                ModernSelectionChip(
                                    palette = palette,
                                    label = codec,
                                    isSelected = state.videoCodec.equals(codec, ignoreCase = true),
                                    showDot = true,
                                    enabled = controlsEnabled,
                                    onClick = { viewModel.selectVideoCodec(codec) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(7.dp))
                        Text(
                            text = "Selected: ${state.videoCodec} · ${pageContainer.uppercase(Locale.ROOT)} · ${formatBytes(pageVideoBytes)} video",
                            fontSize = 11.sp,
                            color = palette.textMuted,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                ModernFieldsetBox(palette = palette, label = "Audio codec · per video") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ModernSelectionChip(
                            palette = palette,
                            label = "AAC (M4A)",
                            isSelected = model.effectiveAudioCodec == DownloadDefaults.AUDIO_CODEC_AAC,
                            showDot = true,
                            enabled = controlsEnabled,
                            onClick = { viewModel.selectAudioCodec(DownloadDefaults.AUDIO_CODEC_AAC) },
                            modifier = Modifier.weight(1f)
                        )
                        ModernSelectionChip(
                            palette = palette,
                            label = "Opus (WebM)",
                            isSelected = model.effectiveAudioCodec == DownloadDefaults.AUDIO_CODEC_OPUS,
                            showDot = true,
                            enabled = controlsEnabled,
                            onClick = { viewModel.selectAudioCodec(DownloadDefaults.AUDIO_CODEC_OPUS) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                ModernFieldsetBox(palette = palette, label = "Audio quality · per video") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BATCH_AUDIO_QUALITY_PRESETS.chunked(2).forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                row.forEach { preset ->
                                    val kbps = batchAudioTargetKbps(state.videoCodec, model.effectiveAudioCodec, preset.key)
                                    val bytes = (kbps * 1000L * model.selectedDurationSec) / 8L
                                    ModernSelectionTile(
                                        palette = palette,
                                        title = "${model.audioCodecLabel} ${preset.label}",
                                        subtitle = if (model.toDownload.isNotEmpty()) formatBytes(bytes) else "—",
                                        isSelected = state.audioQuality.equals(preset.key, ignoreCase = true),
                                        enabled = controlsEnabled,
                                        height = 50.dp,
                                        onClick = { viewModel.selectAudioQuality(preset.key) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                repeat(2 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
                            }
                        }
                    }
                }

                ModernStackedSizeBar(
                    palette = palette,
                    videoBytes = pageVideoBytes,
                    audioBytes = pageAudioBytes,
                    summary = when {
                        pageHasMeasured ->
                            "Exact size (${model.measuredCount}/${model.measuredTotal}): ~${formatBytes(model.measuredBytes)} · ${pageContainer.uppercase(Locale.ROOT)}"
                        pageState.isAudioOnlyTab ->
                            "Total (${model.toDownload.size} tracks): ${model.audioCodecLabel} ${model.audioKbps}k · ${formatBytes(pageAudioBytes)} · ${pageContainer.uppercase(Locale.ROOT)}"
                        else ->
                            "Total (${model.toDownload.size} videos): Video ${formatBytes(pageVideoBytes)} + ${model.audioCodecLabel} ${model.audioKbps}k ${formatBytes(pageAudioBytes)} = ${formatBytes(pageTotalBytes)} · ${pageContainer.uppercase(Locale.ROOT)}"
                    }
                )
            }
        }
    }
}

@Composable
private fun ModernStatPill(
    palette: ModernPickerPalette,
    dotColor: Color,
    value: String,
    label: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.statPillBg)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(modifier = Modifier.size(6.dp).background(dotColor, CircleShape))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary)
        Text(label, fontSize = 11.sp, color = palette.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ModernSwitchRow(
    palette: ModernPickerPalette,
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 10.dp)
        )
        ModernSwitch(palette, checked, enabled, onCheckedChange)
    }
}

@Composable
private fun ModernStandardPlaylistTab(
    palette: ModernPickerPalette,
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

    ModernFieldsetBox(palette = palette, label = "Playlist filter") {
        ModernOutlinedField(
            palette = palette,
            label = "Video range",
            value = state.batchRangeText,
            placeholder = "e.g. 1, 6, 1-5, blank for all",
            onValueChange = onRangeChanged,
            isError = state.batchRangeError != null,
            supportingText = state.batchRangeError
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Playlist Videos (${state.selectedBatchUrls.size}/${state.orderedBatchItems.size})",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary
        )
        Text(
            text = if (state.selectedBatchUrls.size == state.orderedBatchItems.size) "Deselect All" else "Select All",
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            color = palette.accent,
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
        label = "modernDropSlot"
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
                        color = palette.accent.copy(alpha = 0.14f),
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
                val animatedShift by animateFloatAsState(shiftTarget, tween(140), label = "modernRowShift")
                val epTag = remember(item.title) { extractPickerEpisodeBadge(item.title) }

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
                        .background(if (isDragging) palette.statPillBg else Color.Transparent)
                        .clickable { onToggleItem(item.url) }
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (checked) palette.selectedBg else Color.Transparent)
                            .border(1.dp, if (checked) palette.selectedBorder else palette.dashedBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = String.format("%02d", index + 1),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (checked) palette.selectedFg else palette.textMuted
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary,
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
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.accent,
                                    modifier = Modifier
                                        .border(1.dp, palette.accent.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                            if (item.durationSeconds > 0L) {
                                val h = item.durationSeconds / 3600
                                val m = (item.durationSeconds % 3600) / 60
                                val s = item.durationSeconds % 60
                                val durText = if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
                                Text(durText, fontSize = 10.5.sp, color = palette.textMuted)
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
