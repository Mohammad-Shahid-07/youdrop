package com.youdrop.app.ui.downloads

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.core.database.DownloadTaskEntity
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.diagnostics.DebugReportBuilder
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.format.formatEta
import com.youdrop.app.core.queue.QueueRepository
import com.youdrop.app.core.storage.MediaStoreExporter
import com.youdrop.app.ui.common.AsyncThumbnailImage
import com.youdrop.app.ui.theme.AppTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    queueRepository: QueueRepository,
    onNavigateBack: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    BackHandler { onNavigateBack() }

    val allTasks by queueRepository.allTasks.collectAsState(initial = emptyList())
    val completedTasks by queueRepository.completedTasks.collectAsState(initial = emptyList())
    var selectedTab by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val copyTaskDebug: (DownloadTaskEntity) -> Unit = { task ->
        scope.launch {
            runCatching { DebugReportBuilder.buildTask(context, task.id) }
                .onSuccess { report ->
                    clipboardManager.setText(AnnotatedString(report))
                    Toast.makeText(context, "Task debug copied", Toast.LENGTH_SHORT).show()
                }
                .onFailure { error ->
                    Toast.makeText(
                        context,
                        "Could not copy task debug: ${error.message ?: "unknown error"}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
        }
    }

    val unfinishedTasks = remember(allTasks) {
        allTasks.filter { it.status != TaskStatus.COMPLETED && it.status != TaskStatus.CANCELLED }
            .sortedWith(
                compareByDescending<DownloadTaskEntity> { it.queueGroup }
                    .thenBy { it.queueIndex }
                    .thenBy { it.createdAt }
            )
    }

    val pausedTasks = remember(allTasks) {
        allTasks.filter { it.status == TaskStatus.PAUSED }
            .sortedWith(
                compareByDescending<DownloadTaskEntity> { it.queueGroup }
                    .thenBy { it.queueIndex }
                    .thenBy { it.createdAt }
            )
    }

    val activeAndPendingTasks = remember(allTasks) {
        allTasks
            .filter { it.status in listOf(TaskStatus.DOWNLOADING, TaskStatus.MERGING, TaskStatus.EXPANDING, TaskStatus.PENDING) }
            .sortedWith(
                compareByDescending<DownloadTaskEntity> { it.queueGroup }
                    .thenBy { it.queueIndex }
                    .thenBy { it.createdAt }
            )
    }

    val theme = AppTheme.colors
    val accent = AppTheme.accent

    Scaffold(
        modifier = Modifier.navigationBarsPadding(),
        containerColor = theme.phoneBg,
        contentColor = theme.textPrimary,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Downloads",
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = theme.textPrimary
                        )
                        if (activeAndPendingTasks.isNotEmpty()) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .background(accent.color, CircleShape)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "${activeAndPendingTasks.size} active",
                                    color = accent.text,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = theme.textPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = theme.phoneBg)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .animateContentSize()
        ) {
            // Action Pills Bar: "Pause All" & "Resume All"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = theme.cardBg,
                    border = BorderStroke(1.dp, theme.dividerColor),
                    modifier = Modifier.clickable { queueRepository.pauseAll() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Pause,
                            contentDescription = null,
                            tint = theme.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Pause All",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = theme.textPrimary
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = theme.cardBg,
                    border = BorderStroke(1.dp, theme.dividerColor),
                    modifier = Modifier.clickable { queueRepository.resumeAll() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = accent.color,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Resume All",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = theme.textPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                Text(
                    text = "${allTasks.size} tasks",
                    fontSize = 12.sp,
                    color = theme.textSecondary
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Segmented Scrollable Tabs: All (Default), Downloading, Completed, Paused (Zero text wrapping)
            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                containerColor = theme.pillTrackBg,
                contentColor = accent.color,
                edgePadding = 0.dp,
                indicator = { tabPositions ->
                    TabRowDefaults.SecondaryIndicator(
                        modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                        color = accent.color,
                        height = 3.dp
                    )
                },
                divider = {},
                modifier = Modifier.clip(RoundedCornerShape(12.dp))
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            text = "All (${allTasks.size})",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 0) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            text = "Downloading (${activeAndPendingTasks.size})",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 1) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = {
                        Text(
                            text = "Completed (${completedTasks.size})",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 2) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    text = {
                        Text(
                            text = "Paused (${pausedTasks.size})",
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 3) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 3) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Tab Content
            when (selectedTab) {
                0 -> {
                    // All Tasks: Unfinished tasks preserve order regardless of pause/resume, followed by completed
                    if (allTasks.isEmpty()) {
                        EmptyDownloadsPlaceholder("No downloads yet")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(unfinishedTasks, key = { it.id }) { task ->
                                DownloadCard(
                                    task = task,
                                    onPause = { queueRepository.pauseTask(task.id) },
                                    onResume = {
                                        if (task.status == TaskStatus.FAILED) {
                                            queueRepository.retryTask(task.id)
                                        } else {
                                            queueRepository.resumeTask(task.id)
                                        }
                                    },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onCancel = { queueRepository.cancelTask(task.id) },
                                    onCopyDebug = { copyTaskDebug(task) }
                                )
                            }
                            items(completedTasks, key = { it.id }) { task ->
                                CompletedDownloadCard(
                                    task = task,
                                    onOpen = { openMediaFile(context, task.outputFileUri, task.isAudioOnly, task.outputExt) },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onDelete = { queueRepository.deleteTask(task.id) },
                                    onCopyDebug = { copyTaskDebug(task) }
                                )
                            }
                        }
                    }
                }
                1 -> {
                    // Downloading (Active + Pending with Downloading strictly at top)
                    if (activeAndPendingTasks.isEmpty()) {
                        EmptyDownloadsPlaceholder("No active downloads")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(activeAndPendingTasks, key = { it.id }) { task ->
                                DownloadCard(
                                    task = task,
                                    onPause = { queueRepository.pauseTask(task.id) },
                                    onResume = {
                                        if (task.status == TaskStatus.FAILED) {
                                            queueRepository.retryTask(task.id)
                                        } else {
                                            queueRepository.resumeTask(task.id)
                                        }
                                    },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onCancel = { queueRepository.cancelTask(task.id) },
                                    onCopyDebug = { copyTaskDebug(task) }
                                )
                            }
                        }
                    }
                }
                2 -> {
                    // Completed
                    if (completedTasks.isEmpty()) {
                        EmptyDownloadsPlaceholder("No completed downloads yet")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(completedTasks, key = { it.id }) { task ->
                                CompletedDownloadCard(
                                    task = task,
                                    onOpen = { openMediaFile(context, task.outputFileUri, task.isAudioOnly, task.outputExt) },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onDelete = { queueRepository.deleteTask(task.id) },
                                    onCopyDebug = { copyTaskDebug(task) }
                                )
                            }
                        }
                    }
                }
                3 -> {
                    // Paused
                    if (pausedTasks.isEmpty()) {
                        EmptyDownloadsPlaceholder("No paused downloads")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(pausedTasks, key = { it.id }) { task ->
                                DownloadCard(
                                    task = task,
                                    onPause = { },
                                    onResume = { queueRepository.resumeTask(task.id) },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onCancel = { queueRepository.cancelTask(task.id) },
                                    onCopyDebug = { copyTaskDebug(task) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun IdmMultiConnectionProgressBar(
    progressPercent: Float,
    isConnecting: Boolean,
    activeConnections: Int,
    segmentProgressCsv: String,
    accentColor: Color,
    trackColor: Color,
    modifier: Modifier = Modifier
) {
    val barHeight = 4.dp
    val barShape = RoundedCornerShape(2.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeight)
            .clip(barShape)
            .background(trackColor)
    ) {
        if (isConnecting) {
            val infiniteTransition = rememberInfiniteTransition(label = "pulse")
            val sweepOffset by infiniteTransition.animateFloat(
                initialValue = -0.4f,
                targetValue = 1.4f,
                animationSpec = infiniteRepeatable(
                    animation = tween(1200, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "offset"
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.35f)
                    .graphicsLayer {
                        translationX = size.width * (sweepOffset / 0.35f)
                    }
                    .background(accentColor, barShape)
            )
        } else {
            val segments = remember(segmentProgressCsv) {
                if (segmentProgressCsv.isNotBlank()) {
                    segmentProgressCsv.split(",").mapNotNull { it.trim().toFloatOrNull() }
                } else emptyList()
            }
            // Segmented rendering is only meaningful while multiple sockets are actually active.
            // Single-connection / merging phases fall back to the plain determinate bar.
            val showSegments = activeConnections > 1 && segments.size > 1

            if (showSegments) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    segments.forEach { segProgress ->
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(trackColor)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(segProgress.coerceIn(0f, 1f))
                                    .background(accentColor)
                            )
                        }
                    }
                }
            } else {
                val clampedProgress = (progressPercent / 100f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(clampedProgress)
                        .background(accentColor, barShape)
                )
            }
        }
    }
}

private enum class BadgeTone { RESOLUTION, NEUTRAL, SUBTITLE }

private data class TaskBadgeItem(
    val text: String,
    val tone: BadgeTone = BadgeTone.NEUTRAL
)

private fun normalizeVideoCodecLabel(raw: String?): String? {
    val value = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        value.startsWith("av01") || value == "av1" -> "AV1"
        value.startsWith("vp09") || value.startsWith("vp9") -> "VP9"
        value.startsWith("vp08") || value.startsWith("vp8") -> "VP8"
        value.startsWith("avc") || value.contains("h264") || value.contains("h.264") -> "H.264"
        value.startsWith("hev") || value.startsWith("hvc") || value.contains("hevc") || value.contains("h265") || value.contains("h.265") -> "H.265"
        value == "auto" -> null
        else -> value.uppercase()
    }
}

private fun normalizeAudioCodecLabel(raw: String?): String? {
    val value = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        value.startsWith("opus") || value == "webm" -> "Opus"
        value.startsWith("vorbis") -> "Vorbis"
        value.startsWith("mp4a") || value == "aac" -> "AAC"
        value == "m4a" -> "M4A"
        value == "mp3" -> "MP3"
        value == "flac" -> "FLAC"
        value == "wav" -> "WAV"
        value.startsWith("ec-3") || value == "ec3" || value == "eac3" -> "EAC3"
        value.startsWith("ac-3") || value == "ac3" -> "AC3"
        value == "alac" -> "ALAC"
        value == "auto" -> null
        else -> value.uppercase()
    }
}

private fun buildTaskQualityBadges(
    task: DownloadTaskEntity,
    compactAudio: Boolean,
    includeSize: Boolean = false
): List<TaskBadgeItem> {
    val items = mutableListOf<TaskBadgeItem>()
    val selector = task.formatSelector

    val audioBitrate = task.mergeAudioBitrateKbps?.takeIf { it > 0 }?.let { "${it}k" }
    val audioCodec = normalizeAudioCodecLabel(task.directAudioCodec)
        ?: if (task.isAudioOnly) normalizeAudioCodecLabel(task.outputExt) else null
        ?: normalizeAudioCodecLabel(task.mergeAudioExtension)
        ?: when {
            selector.contains("[ext=webm]", ignoreCase = true) || selector.contains("opus", ignoreCase = true) -> "Opus"
            selector.contains("[ext=m4a]", ignoreCase = true) || selector.contains("mp4a", ignoreCase = true) -> "AAC"
            else -> null
        }

    if (task.isAudioOnly) {
        if (compactAudio && audioBitrate != null && audioCodec != null) {
            items += TaskBadgeItem("$audioBitrate $audioCodec")
        } else {
            audioBitrate?.let { items += TaskBadgeItem(it) }
            audioCodec?.let { items += TaskBadgeItem(it) }
        }
        if (items.isEmpty() && task.outputExt.isNotBlank()) {
            items += TaskBadgeItem(task.outputExt.uppercase())
        }
    } else {
        task.targetHeight?.takeIf { it > 0 }?.let {
            items += TaskBadgeItem("${it}p", BadgeTone.RESOLUTION)
        }
        val videoCodec = normalizeVideoCodecLabel(task.directVideoCodec)
            ?: normalizeVideoCodecLabel(task.videoCodecPreference)
            ?: when {
                selector.contains("vcodec^=av01", ignoreCase = true) -> "AV1"
                selector.contains("vcodec^=vp9", ignoreCase = true) || selector.contains("vcodec^=vp09", ignoreCase = true) -> "VP9"
                selector.contains("vcodec^=avc", ignoreCase = true) -> "H.264"
                selector.contains("vcodec^=hev", ignoreCase = true) || selector.contains("vcodec^=hvc", ignoreCase = true) -> "H.265"
                else -> null
            }
        videoCodec?.let { items += TaskBadgeItem(it) }

        if (compactAudio && audioBitrate != null && audioCodec != null) {
            items += TaskBadgeItem("$audioBitrate $audioCodec")
        } else {
            audioBitrate?.let { items += TaskBadgeItem(it) }
            audioCodec?.let { items += TaskBadgeItem(it) }
        }
        if (task.embedSubtitles || task.saveSubtitleFile) {
            items += TaskBadgeItem("SUB", BadgeTone.SUBTITLE)
        }
    }

    if (includeSize && task.totalBytes > 0L) {
        formatBytes(task.totalBytes).takeIf { it.isNotBlank() }?.let {
            items += TaskBadgeItem(it)
        }
    }
    return items
}

@Composable
private fun OutlinedMetaBadge(item: TaskBadgeItem) {
    val (bg, border, textColor) = when (item.tone) {
        BadgeTone.RESOLUTION -> Triple(
            Color(0xFF131626),
            Color(0xFF4A558F),
            Color(0xFFB7C4FF)
        )
        BadgeTone.SUBTITLE -> Triple(
            Color(0xFF1D170C),
            Color(0xFFD08F28),
            Color(0xFFF3C64E)
        )
        BadgeTone.NEUTRAL -> Triple(
            Color(0xFF14161D),
            Color(0xFF4E5361),
            Color(0xFFD4D8E1)
        )
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(5.dp),
        border = BorderStroke(1.dp, border)
    ) {
        Text(
            text = item.text,
            color = textColor,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskQualityBadgeRow(
    task: DownloadTaskEntity,
    statusBadge: (@Composable () -> Unit)? = null,
    includeSize: Boolean = false
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val separateBadges = remember(task, includeSize) {
            buildTaskQualityBadges(task, compactAudio = false, includeSize = includeSize)
        }
        val estimatedWidthDp = remember(separateBadges, statusBadge != null) {
            val statusWidth = if (statusBadge != null) 56f else 0f
            val badgesWidth = separateBadges.sumOf { (it.text.length * 6.2 + 12.0 + 4.0) }.toFloat()
            statusWidth + badgesWidth
        }
        val badges = remember(task, includeSize, estimatedWidthDp, maxWidth) {
            if (estimatedWidthDp > maxWidth.value && !task.isAudioOnly) {
                buildTaskQualityBadges(task, compactAudio = true, includeSize = includeSize)
            } else {
                separateBadges
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (statusBadge != null) {
                Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                    statusBadge()
                }
            }
            badges.forEach { badge ->
                Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                    OutlinedMetaBadge(badge)
                }
            }
        }
    }
}

@Composable
fun DownloadCard(
    task: DownloadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpenYouTube: () -> Unit,
    onCancel: () -> Unit,
    onCopyDebug: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val hasActualTransfer = task.progressPercent > 0.1f ||
            task.downloadedBytes > 0L ||
            task.speedText.contains("/s", ignoreCase = true) ||
            task.status == TaskStatus.MERGING

    val isConnecting = (task.status == TaskStatus.DOWNLOADING || task.status == TaskStatus.PENDING || task.status == TaskStatus.EXPANDING) &&
            !hasActualTransfer

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isConnecting) {
        if (isConnecting) {
            while (true) {
                delay(1000L)
                nowMs = System.currentTimeMillis()
            }
        }
    }
    val elapsedMs = nowMs - task.createdAt
    val downloadedStr = formatBytes(task.downloadedBytes)
    val totalStr = if (task.totalBytes > 0L) formatBytes(task.totalBytes) else ""
    val sizeProgressStr = if (totalStr.isNotEmpty() && downloadedStr.isNotEmpty()) {
        "$downloadedStr / $totalStr"
    } else if (downloadedStr.isNotEmpty()) {
        downloadedStr
    } else ""

    val sanitizedSpeed = task.speedText.let { text ->
        when {
            text.contains("ffmpeg", ignoreCase = true) ||
            text.contains("merger", ignoreCase = true) ||
            text.contains("mux", ignoreCase = true) ||
            text.contains("-c copy", ignoreCase = true) -> ""
            else -> text
        }
    }

    val statusDisplayText = when {
        task.status == TaskStatus.MERGING -> "Merging audio and video..."
        task.status == TaskStatus.PAUSED -> "Paused"
        task.status == TaskStatus.FAILED -> {
            val reason = task.errorMessage
                ?.lineSequence()
                ?.map { it.trim().replace(Regex("^ERROR:\\s*", RegexOption.IGNORE_CASE), "").trim() }
                ?.lastOrNull { it.isNotBlank() && !it.startsWith("WARNING:", ignoreCase = true) }
                ?.takeIf { !it.equals("Download failed", ignoreCase = true) }
            if (reason != null) "Failed: ${reason.take(140)}" else "Download interrupted • Tap retry"
        }
        isConnecting -> {
            val totalSuffix = if (totalStr.isNotEmpty()) " • $totalStr" else ""
            // Surface the engine's real stage and how long we've been waiting instead of flipping
            // between generic labels or a fake "Downloading 0%".
            val stage = sanitizedSpeed.trim().trimEnd('.')
            val baseLabel = when {
                task.status == TaskStatus.PENDING -> if (elapsedMs < 1_000L) "Starting queue" else "Queued"
                stage.isNotBlank() &&
                    !stage.equals("Connecting", ignoreCase = true) &&
                    !stage.equals("Downloading", ignoreCase = true) -> stage
                elapsedMs < 5000L -> "Connecting"
                else -> "Preparing download"
            }
            "$baseLabel$totalSuffix... (${formatElapsedWait(elapsedMs)})"
        }
        else -> {
            // Never print a bare "0%" once real bytes are flowing: sub-1% progress is rounded
            // with one decimal so the label cannot be mistaken for a fake "Downloading 0%".
            val pctValue = if (task.progressPercent > 0f && task.progressPercent < 1f) {
                String.format(java.util.Locale.US, "%.1f", task.progressPercent)
            } else {
                task.progressPercent.toInt().toString()
            }
            val pct = "$pctValue%"
            val parts = mutableListOf<String>()
            if (sizeProgressStr.isNotEmpty()) parts.add(sizeProgressStr)
            parts.add("($pct)")
            if (sanitizedSpeed.isNotBlank()) parts.add(sanitizedSpeed)
            parts.filter { it.isNotBlank() }.joinToString(" • ")
        }
    }

    val theme = AppTheme.colors
    val accent = AppTheme.accent

    Surface(
        color = theme.cardBg,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, theme.dividerColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                // Video thumbnail (redundant resolution overlay removed in favor of badge row)
                Box(modifier = Modifier.size(width = 68.dp, height = 46.dp)) {
                    AsyncThumbnailImage(
                        url = task.thumbnailUrl,
                        videoId = task.videoId,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp))
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    val statusColor = when (task.status) {
                        TaskStatus.DOWNLOADING -> accent.color
                        TaskStatus.MERGING -> theme.successGreen
                        TaskStatus.PAUSED -> theme.textSecondary
                        TaskStatus.FAILED -> theme.errorRed
                        else -> theme.textSecondary
                    }
                    val statusLabel = when (task.status) {
                        TaskStatus.DOWNLOADING -> if (isConnecting) "CONNECTING" else "DOWNLOADING"
                        TaskStatus.MERGING -> "MERGING"
                        TaskStatus.PAUSED -> "PAUSED"
                        TaskStatus.EXPANDING -> "EXPANDING"
                        TaskStatus.FAILED -> "FAILED"
                        else -> "QUEUED"
                    }

                    TaskQualityBadgeRow(
                        task = task,
                        statusBadge = {
                            Text(
                                text = statusLabel,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .background(statusColor.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    )

                    Spacer(modifier = Modifier.height(5.dp))

                    Text(
                        text = task.title,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = theme.textPrimary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // IDM-Style Multi-Connection Turbo Progress Bar (Zero stop dot artifact)
            IdmMultiConnectionProgressBar(
                progressPercent = task.progressPercent,
                isConnecting = isConnecting,
                activeConnections = task.activeConnections,
                segmentProgressCsv = task.segmentProgressCsv,
                accentColor = accent.color,
                trackColor = theme.pillTrackBg
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Status, Speed & ETA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = statusDisplayText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = theme.textSecondary,
                    maxLines = if (task.status == TaskStatus.FAILED) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!isConnecting && task.etaSeconds > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "ETA ${formatEta(task.etaSeconds)}",
                        fontSize = 11.sp,
                        color = theme.textSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Dedicated right-aligned action row so icons never crowd the title or status text
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (task.status == TaskStatus.DOWNLOADING || task.status == TaskStatus.MERGING) {
                    IconButton(onClick = onPause, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Pause, contentDescription = "Pause", tint = accent.color, modifier = Modifier.size(18.dp))
                    }
                } else if (task.status == TaskStatus.PAUSED || task.status == TaskStatus.FAILED) {
                    IconButton(onClick = onResume, modifier = Modifier.size(30.dp)) {
                        Icon(
                            if (task.status == TaskStatus.FAILED) Icons.Default.Refresh else Icons.Default.PlayArrow,
                            contentDescription = "Resume",
                            tint = accent.color,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(onClick = onOpenYouTube, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Default.SmartDisplay,
                        contentDescription = "Open on YouTube",
                        tint = accent.color,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onCancel, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Cancel", tint = theme.textSecondary, modifier = Modifier.size(16.dp))
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More options", tint = theme.textSecondary, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Copy debug", fontSize = 12.sp) },
                            onClick = {
                                menuExpanded = false
                                onCopyDebug()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CompletedDownloadCard(
    task: DownloadTaskEntity,
    onOpen: () -> Unit,
    onOpenYouTube: () -> Unit,
    onDelete: () -> Unit,
    onCopyDebug: () -> Unit = {}
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        color = theme.cardBg,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, theme.dividerColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Box(modifier = Modifier.size(width = 68.dp, height = 46.dp)) {
                    AsyncThumbnailImage(
                        url = task.thumbnailUrl,
                        videoId = task.videoId,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(2.dp)
                            .background(theme.successGreen, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Completed",
                            tint = Color.White,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = theme.textPrimary,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    TaskQualityBadgeRow(
                        task = task,
                        includeSize = true
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Dedicated right-aligned action row so icons never crowd the title or badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onOpen, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.FileOpen, contentDescription = "Open", tint = accent.color, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onOpenYouTube, modifier = Modifier.size(30.dp)) {
                    Icon(
                        Icons.Default.SmartDisplay,
                        contentDescription = "Open on YouTube",
                        tint = accent.color,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = theme.textSecondary, modifier = Modifier.size(16.dp))
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More options", tint = theme.textSecondary, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Copy debug", fontSize = 12.sp) },
                            onClick = {
                                menuExpanded = false
                                onCopyDebug()
                            }
                        )
                    }
                }
            }
        }
    }
}

private fun formatElapsedWait(elapsedMs: Long): String {
    val totalSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (minutes > 0L) "${minutes}m ${seconds}s" else "${seconds}s"
}

@Composable
fun EmptyDownloadsPlaceholder(message: String) {
    val theme = AppTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            color = theme.textSecondary,
            fontSize = 14.sp
        )
    }
}

private fun openMediaFile(
    context: Context,
    uriString: String?,
    isAudioOnly: Boolean,
    outputExt: String?
) {
    if (uriString.isNullOrBlank()) {
        Toast.makeText(context, "Media file path is unavailable", Toast.LENGTH_SHORT).show()
        return
    }
    val intent = MediaStoreExporter.createViewMediaIntent(
        context = context,
        uriString = uriString,
        isAudioOnly = isAudioOnly,
        fallbackExt = outputExt
    )
    if (intent == null) {
        Toast.makeText(context, "Media file is unavailable", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        timber.log.Timber.w(e, "Could not open media intent for: %s", uriString)
        Toast.makeText(context, "No app available to play this media file", Toast.LENGTH_SHORT).show()
    }
}
