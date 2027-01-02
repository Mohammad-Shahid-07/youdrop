package com.youdrop.app.ui.downloads

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.core.database.DownloadTaskEntity
import com.youdrop.app.core.database.TaskStatus
import com.youdrop.app.core.diagnostics.DebugReportBuilder
import com.youdrop.app.core.episode.episodeLabelFor
import com.youdrop.app.core.extractor.formatBytes
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.core.queue.QueueRepository
import com.youdrop.app.core.storage.MediaStoreExporter
import com.youdrop.app.ui.common.AsyncThumbnailImage
import com.youdrop.app.ui.common.EpisodeBadgeLabel
import com.youdrop.app.ui.common.EpisodeBadgeStyle
import com.youdrop.app.ui.theme.AppTheme
import com.youdrop.app.ui.theme.AppThemePalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    queueRepository: QueueRepository,
    onNavigateBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenFormatPicker: (DownloadTaskEntity) -> Unit
) {
    val allTasks by queueRepository.allTasks.collectAsState(initial = emptyList())
    val completedTasks by queueRepository.completedTasks.collectAsState(initial = emptyList())
    var selectedTab by remember { mutableIntStateOf(0) }
    var renameTarget by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    var redownloadTarget by remember { mutableStateOf<DownloadTaskEntity?>(null) }
    var selectionStates by remember {
        mutableStateOf(List(4) { DownloadsTabSelection() })
    }
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val startSameRedownload: (DownloadTaskEntity) -> Unit = { task ->
        queueRepository.redownloadTask(task)
        Toast.makeText(context, "Redownload Queued", Toast.LENGTH_SHORT).show()
    }
    val handleRedownload: (DownloadTaskEntity) -> Unit = { task ->
        when (DownloadDefaults.current.redownloadAction) {
            DownloadDefaults.REDOWNLOAD_SAME -> startSameRedownload(task)
            DownloadDefaults.REDOWNLOAD_PICKER -> onOpenFormatPicker(task)
            else -> redownloadTarget = task
        }
    }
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
    val refreshTaskLink: (DownloadTaskEntity) -> Unit = { task ->
        queueRepository.refreshTaskLink(task.id)
        Toast.makeText(context, "Refreshing Link", Toast.LENGTH_SHORT).show()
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

    val tabTasks = listOf(
        unfinishedTasks + completedTasks,
        activeAndPendingTasks,
        completedTasks,
        pausedTasks
    )
    val activeTabTasks = tabTasks.getOrElse(selectedTab) { emptyList() }
    val activeTabIds = remember(activeTabTasks) {
        activeTabTasks.mapTo(LinkedHashSet()) { it.id }
    }
    val activeSelection = selectionStates.getOrElse(selectedTab) { DownloadsTabSelection() }
    val activeSelectedIds = remember(activeSelection.selectedIds, activeTabIds) {
        DownloadsSelection.validSelectedIds(activeSelection, activeTabIds)
    }

    val updateTabSelection: (Int, (DownloadsTabSelection) -> DownloadsTabSelection) -> Unit =
        { tab, transform ->
            selectionStates = selectionStates.mapIndexed { index, state ->
                if (index == tab) transform(state) else state
            }
        }
    val toggleTabSelection: (Int, String) -> Unit = { tab, taskId ->
        updateTabSelection(tab) { DownloadsSelection.toggle(it, taskId) }
    }
    val enterTabSelection: (Int, String) -> Unit = { tab, taskId ->
        updateTabSelection(tab) { DownloadsSelection.enterAndSelect(it, taskId) }
    }
    val exitTabSelection: (Int) -> Unit = { tab ->
        updateTabSelection(tab) { DownloadsSelection.exit() }
    }
    val selectAllInTab: (Int) -> Unit = { tab ->
        val ids = tabTasks.getOrElse(tab) { emptyList() }.map { it.id }
        updateTabSelection(tab) { DownloadsSelection.selectAll(it, ids) }
    }
    val deselectAllInTab: (Int) -> Unit = { tab ->
        updateTabSelection(tab) { DownloadsSelection.deselectAll(it) }
    }
    val deleteSelectedInTab: (Int) -> Unit = { tab ->
        val state = selectionStates.getOrElse(tab) { DownloadsTabSelection() }
        val visibleIds = tabTasks.getOrElse(tab) { emptyList() }.mapTo(LinkedHashSet()) { it.id }
        val ids = DownloadsSelection.validSelectedIds(state, visibleIds).toList()
        if (ids.isNotEmpty()) {
            updateTabSelection(tab) { DownloadsSelection.exit() }
            queueRepository.deleteTasks(ids)
            val message = if (ids.size == 1) {
                "Removed 1 download"
            } else {
                "Removed ${ids.size} downloads"
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(allTasks, completedTasks) {
        val visibleByTab = listOf(
            (unfinishedTasks + completedTasks).mapTo(LinkedHashSet()) { it.id },
            activeAndPendingTasks.mapTo(LinkedHashSet()) { it.id },
            completedTasks.mapTo(LinkedHashSet()) { it.id },
            pausedTasks.mapTo(LinkedHashSet()) { it.id }
        )
        val pruned = selectionStates.mapIndexed { tab, state ->
            DownloadsSelection.prune(state, visibleByTab.getOrElse(tab) { emptySet() })
        }
        if (pruned != selectionStates) {
            selectionStates = pruned
        }
    }

    BackHandler {
        if (activeSelection.active) {
            exitTabSelection(selectedTab)
        } else {
            onNavigateBack()
        }
    }

    val theme = AppTheme.colors
    val accent = AppTheme.accent

    Scaffold(
        modifier = Modifier.navigationBarsPadding(),
        containerColor = theme.phoneBg,
        contentColor = theme.textPrimary,
        topBar = {
            if (activeSelection.active) {
                SelectionTopBar(
                    countLabel = DownloadsSelection.countLabel(activeSelection, activeTabIds),
                    selectedCount = activeSelectedIds.size,
                    totalCount = activeTabIds.size,
                    onExit = { exitTabSelection(selectedTab) },
                    onDelete = { deleteSelectedInTab(selectedTab) },
                    onSelectAll = { selectAllInTab(selectedTab) },
                    onDeselectAll = { deselectAllInTab(selectedTab) }
                )
            } else {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Downloads",
                                fontWeight = FontWeight.Bold,
                                fontSize = 21.sp,
                                color = theme.textPrimary
                            )
                            if (activeAndPendingTasks.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .background(accent.color, CircleShape)
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "${activeAndPendingTasks.size} active",
                                        color = accent.text,
                                        fontSize = 12.sp,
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
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 8.dp)
                .animateContentSize()
        ) {
            // Action Pills Bar: "Pause All" & "Resume All"
            if (!activeSelection.active) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = theme.cardBg,
                        border = BorderStroke(1.dp, theme.dividerColor),
                        modifier = Modifier.clickable { queueRepository.pauseAll() }
                    ) {
                        Box(
                            modifier = Modifier
                                .height(44.dp)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Pause All",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = theme.textPrimary
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(99.dp),
                        color = theme.cardBg,
                        border = BorderStroke(1.dp, theme.dividerColor),
                        modifier = Modifier.clickable { queueRepository.resumeAll() }
                    ) {
                        Box(
                            modifier = Modifier
                                .height(44.dp)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Resume All",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = theme.textPrimary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Text(
                        text = "${allTasks.size} tasks",
                        fontSize = 13.sp,
                        color = theme.textSecondary
                    )
                }
            }

            // Scrollable segmented tabs: All, Downloading, Completed, Paused
            ScrollableTabRow(
                selectedTabIndex = selectedTab,
                containerColor = Color.Transparent,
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
                modifier = Modifier.fillMaxWidth()
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    modifier = Modifier.height(48.dp),
                    text = {
                        Text(
                            text = "All (${allTasks.size})",
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 0) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    modifier = Modifier.height(48.dp),
                    text = {
                        Text(
                            text = "Downloading (${activeAndPendingTasks.size})",
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 1) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    modifier = Modifier.height(48.dp),
                    text = {
                        Text(
                            text = "Completed (${completedTasks.size})",
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 2) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    modifier = Modifier.height(48.dp),
                    text = {
                        Text(
                            text = "Paused (${pausedTasks.size})",
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            softWrap = false,
                            color = if (selectedTab == 3) theme.textPrimary else theme.textSecondary,
                            fontWeight = if (selectedTab == 3) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Tab Content
            when (selectedTab) {
                0 -> {
                    // All Tasks: Unfinished tasks preserve order regardless of pause/resume, followed by completed
                    if (allTasks.isEmpty()) {
                        EmptyDownloadsPlaceholder("No downloads yet")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(unfinishedTasks, key = { it.id }) { task ->
                                DownloadCard(
                                    task = task,
                                    selectionMode = activeSelection.active,
                                    selected = task.id in activeSelectedIds,
                                    onToggleSelect = { toggleTabSelection(0, task.id) },
                                    onLongPressSelect = { enterTabSelection(0, task.id) },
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
                                    onRename = { renameTarget = task },
                                    onRedownload = { handleRedownload(task) },
                                    onRefreshLink = { refreshTaskLink(task) },
                                    onCopyDebug = { copyTaskDebug(task) }
                                )
                            }
                            items(completedTasks, key = { it.id }) { task ->
                                CompletedDownloadCard(
                                    task = task,
                                    selectionMode = activeSelection.active,
                                    selected = task.id in activeSelectedIds,
                                    onToggleSelect = { toggleTabSelection(0, task.id) },
                                    onLongPressSelect = { enterTabSelection(0, task.id) },
                                    onOpen = { openMediaFile(context, task.outputFileUri, task.isAudioOnly, task.outputExt) },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onDelete = { queueRepository.deleteTask(task.id) },
                                    onRename = { renameTarget = task },
                                    onRedownload = { handleRedownload(task) },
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
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(activeAndPendingTasks, key = { it.id }) { task ->
                                DownloadCard(
                                    task = task,
                                    selectionMode = activeSelection.active,
                                    selected = task.id in activeSelectedIds,
                                    onToggleSelect = { toggleTabSelection(1, task.id) },
                                    onLongPressSelect = { enterTabSelection(1, task.id) },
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
                                    onRename = { renameTarget = task },
                                    onRedownload = { handleRedownload(task) },
                                    onRefreshLink = { refreshTaskLink(task) },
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
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(completedTasks, key = { it.id }) { task ->
                                CompletedDownloadCard(
                                    task = task,
                                    selectionMode = activeSelection.active,
                                    selected = task.id in activeSelectedIds,
                                    onToggleSelect = { toggleTabSelection(2, task.id) },
                                    onLongPressSelect = { enterTabSelection(2, task.id) },
                                    onOpen = { openMediaFile(context, task.outputFileUri, task.isAudioOnly, task.outputExt) },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onDelete = { queueRepository.deleteTask(task.id) },
                                    onRename = { renameTarget = task },
                                    onRedownload = { handleRedownload(task) },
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
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 12.dp)
                        ) {
                            items(pausedTasks, key = { it.id }) { task ->
                                DownloadCard(
                                    task = task,
                                    selectionMode = activeSelection.active,
                                    selected = task.id in activeSelectedIds,
                                    onToggleSelect = { toggleTabSelection(3, task.id) },
                                    onLongPressSelect = { enterTabSelection(3, task.id) },
                                    onPause = { },
                                    onResume = { queueRepository.resumeTask(task.id) },
                                    onOpenYouTube = { onOpenUrl(task.url) },
                                    onCancel = { queueRepository.cancelTask(task.id) },
                                    onRename = { renameTarget = task },
                                    onRedownload = { handleRedownload(task) },
                                    onRefreshLink = { refreshTaskLink(task) },
                                    onCopyDebug = { copyTaskDebug(task) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    redownloadTarget?.let { task ->
        AlertDialog(
            onDismissRequest = { redownloadTarget = null },
            title = {
                Text(
                    text = "Redownload",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Download again in the same resolution with the same options?",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        redownloadTarget = null
                        startSameRedownload(task)
                    }
                ) {
                    Text("Yes")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        redownloadTarget = null
                        onOpenFormatPicker(task)
                    }
                ) {
                    Text("No, Open Format Picker")
                }
            }
        )
    }

    renameTarget?.let { task ->
        RenameTaskDialog(
            currentTitle = task.title,
            renamesSavedFile = task.status == TaskStatus.COMPLETED,
            onDismiss = { renameTarget = null },
            onConfirm = { newTitle ->
                renameTarget = null
                scope.launch {
                    val result = queueRepository.renameTask(task.id, newTitle)
                    val message = if (result.success) {
                        "Renamed"
                    } else {
                        result.errorMessage ?: "Could not rename"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}

@Composable
private fun RenameTaskDialog(
    currentTitle: String,
    renamesSavedFile: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var title by remember(currentTitle) { mutableStateOf(currentTitle) }
    val accent = AppTheme.accent
    val theme = AppTheme.colors
    val trimmed = title.trim()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Rename download",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { value ->
                        if (!value.contains('\n') && !value.contains('\r')) {
                            title = value
                        }
                    },
                    label = { Text("Title", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (renamesSavedFile) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "The saved file will also be renamed; its extension is kept.",
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = theme.textSecondary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = trimmed.isNotEmpty()
            ) {
                Text("Rename", color = accent.color, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = theme.textSecondary)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    countLabel: String,
    selectedCount: Int,
    totalCount: Int,
    onExit: () -> Unit,
    onDelete: () -> Unit,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit
) {
    val theme = AppTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.phoneBg)
    ) {
        TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = countLabel,
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp,
                        color = theme.textPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Selected",
                        fontSize = 12.sp,
                        color = theme.textSecondary
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = onExit) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Exit Selection",
                        tint = theme.textPrimary
                    )
                }
            },
            actions = {
                IconButton(
                    onClick = onDelete,
                    enabled = selectedCount > 0
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete Selected",
                        tint = if (selectedCount > 0) theme.errorRed else theme.textMuted
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = theme.phoneBg)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SelectionActionPill(
                text = "Select All",
                enabled = totalCount > 0,
                onClick = onSelectAll
            )
            SelectionActionPill(
                text = "Deselect All",
                enabled = selectedCount > 0,
                onClick = onDeselectAll
            )
        }
    }
}

@Composable
private fun SelectionActionPill(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val theme = AppTheme.colors
    Surface(
        shape = RoundedCornerShape(99.dp),
        color = theme.cardBg,
        border = BorderStroke(1.dp, theme.dividerColor),
        modifier = Modifier.clickable(enabled = enabled) { onClick() }
    ) {
        Box(
            modifier = Modifier
                .height(36.dp)
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) theme.textPrimary else theme.textMuted
            )
        }
    }
}

@Composable
private fun SelectionCheck(selected: Boolean) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(if (selected) accent.color else Color.Transparent)
            .border(
                width = 1.5.dp,
                color = if (selected) accent.color else theme.textMuted,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Selected",
                tint = accent.text,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private enum class MetaBadgeTone { RESOLUTION, NEUTRAL }

private data class TaskBadgeItem(
    val text: String,
    val tone: MetaBadgeTone = MetaBadgeTone.NEUTRAL
)

private data class CardStatusVisual(
    val overlayText: String,
    val badgeBackground: Color,
    val badgeContent: Color,
    val emphasisColor: Color,
    val progressColor: Color
)

private fun formatCardPercent(progressPercent: Float): String {
    val value = if (progressPercent > 0f && progressPercent < 1f) {
        String.format(Locale.US, "%.1f", progressPercent)
    } else {
        progressPercent.toInt().toString()
    }
    return "$value%"
}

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

private fun resolveTaskAudioCodecLabel(task: DownloadTaskEntity): String? {
    val selector = task.formatSelector
    return normalizeAudioCodecLabel(task.directAudioCodec)
        ?: if (task.isAudioOnly) normalizeAudioCodecLabel(task.outputExt) else null
        ?: normalizeAudioCodecLabel(task.mergeAudioExtension)
        ?: when {
            selector.contains("[ext=webm]", ignoreCase = true) || selector.contains("opus", ignoreCase = true) -> "Opus"
            selector.contains("[ext=m4a]", ignoreCase = true) || selector.contains("mp4a", ignoreCase = true) -> "AAC"
            else -> null
        }
}

private fun resolveTaskVideoCodecLabel(task: DownloadTaskEntity): String? {
    val selector = task.formatSelector
    return normalizeVideoCodecLabel(task.directVideoCodec)
        ?: normalizeVideoCodecLabel(task.videoCodecPreference)
        ?: when {
            selector.contains("vcodec^=av01", ignoreCase = true) -> "AV1"
            selector.contains("vcodec^=vp9", ignoreCase = true) || selector.contains("vcodec^=vp09", ignoreCase = true) -> "VP9"
            selector.contains("vcodec^=avc", ignoreCase = true) -> "H.264"
            selector.contains("vcodec^=hev", ignoreCase = true) || selector.contains("vcodec^=hvc", ignoreCase = true) -> "H.265"
            else -> null
        }
}

private fun buildCardMetaBadges(
    task: DownloadTaskEntity,
    includeVideoCodec: Boolean,
    includeAudio: Boolean
): List<TaskBadgeItem> {
    val audioBitrate = task.mergeAudioBitrateKbps?.takeIf { it > 0 }?.let { "${it}k" }
    val audioCodec = resolveTaskAudioCodecLabel(task)

    if (task.isAudioOnly) {
        val combined = when {
            audioBitrate != null && audioCodec != null -> "$audioBitrate $audioCodec"
            audioBitrate != null -> audioBitrate
            audioCodec != null -> audioCodec
            else -> task.outputExt.uppercase().takeIf { it.isNotBlank() }
        }
        return listOfNotNull(combined?.let { TaskBadgeItem(it) })
    }

    val items = mutableListOf<TaskBadgeItem>()
    task.targetHeight?.takeIf { it > 0 }?.let {
        items += TaskBadgeItem("${it}p", MetaBadgeTone.RESOLUTION)
    }
    if (includeVideoCodec) {
        resolveTaskVideoCodecLabel(task)?.let { items += TaskBadgeItem(it) }
    }
    if (includeAudio) {
        val combined = when {
            audioBitrate != null && audioCodec != null -> "$audioBitrate $audioCodec"
            audioBitrate != null -> audioBitrate
            audioCodec != null -> audioCodec
            else -> null
        }
        combined?.let { items += TaskBadgeItem(it) }
    }
    return items
}

private fun estimateBadgeRowWidthDp(
    badges: List<TaskBadgeItem>
): Float {
    if (badges.isEmpty()) return 0f
    val badgesWidth = badges.sumOf { it.text.length * 6.6 + 8.0 }
    val gaps = (badges.size - 1) * 4.0
    return (badgesWidth + gaps).toFloat()
}

private fun chooseCardMetaBadges(
    task: DownloadTaskEntity,
    maxWidthDp: Float
): List<TaskBadgeItem> {
    if (task.isAudioOnly) return buildCardMetaBadges(task, includeVideoCodec = true, includeAudio = true)
    val attempts = listOf(
        buildCardMetaBadges(task, includeVideoCodec = true, includeAudio = true),
        buildCardMetaBadges(task, includeVideoCodec = false, includeAudio = true),
        buildCardMetaBadges(task, includeVideoCodec = true, includeAudio = false),
        buildCardMetaBadges(task, includeVideoCodec = false, includeAudio = false)
    )
    return attempts.firstOrNull {
        estimateBadgeRowWidthDp(it) <= maxWidthDp
    } ?: attempts.last()
}

@Composable
private fun OutlinedMetaBadge(item: TaskBadgeItem) {
    val theme = AppTheme.colors
    val (bg, borderColor, textColor) = when (item.tone) {
        MetaBadgeTone.RESOLUTION -> if (theme.isDark) {
            Triple(Color(0xFF131626), Color(0xFF4A558F), Color(0xFFB7C4FF))
        } else {
            Triple(Color(0xFFEEF2FF), Color(0xFFB8C4F5), Color(0xFF3D4C99))
        }
        MetaBadgeTone.NEUTRAL -> if (theme.isDark) {
            Triple(Color(0xFF14161D), Color(0xFF4E5361), Color(0xFFD4D8E1))
        } else {
            Triple(Color(0xFFF3F4F8), Color(0xFFD4D8E2), Color(0xFF4B5263))
        }
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = item.text,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardMetaBadgeRow(
    task: DownloadTaskEntity,
    episodeLabel: String,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        if (episodeLabel.isBlank()) {
            val badges = remember(task, maxWidth.value) {
                chooseCardMetaBadges(task, maxWidth.value)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                badges.forEach { badge -> OutlinedMetaBadge(badge) }
            }
        } else {
            // Keep every quality detail visible. FlowRow uses actual measured text widths
            // (including font scale) and wraps the episode pill below the quality pills when
            // the row is too narrow; the clipped bounds keep it clear of the action buttons.
            val badges = remember(task) {
                buildCardMetaBadges(task, includeVideoCodec = true, includeAudio = true)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                badges.forEach { badge -> OutlinedMetaBadge(badge) }
                EpisodeBadgeLabel(label = episodeLabel, style = EpisodeBadgeStyle.CARD)
            }
        }
    }
}

@Composable
private fun CardActionButton(
    onClick: () -> Unit,
    contentDescription: String,
    tint: Color,
    iconSize: Dp,
    icon: ImageVector,
    buttonSize: Dp = 40.dp
) {
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

@Composable
private fun CardMenuItem(
    label: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(label, fontSize = 12.sp) },
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
        },
        onClick = onClick
    )
}

private val englishSubtitleLanguageRegex = Regex("^en(?:-|$)", RegexOption.IGNORE_CASE)

/**
 * Resolution confirmed a usable English caption track for this task. Prefers manual English,
 * falls back to auto-generated English only when the user allows automatic captions. Mirrors
 * the stored-track eligibility rules in SubtitleFetcher so the badge never promises a subtitle
 * that the task cannot use.
 */
private fun hasConfirmedEnglishSubtitleTrack(task: DownloadTaskEntity): Boolean {
    if (task.subtitleUrl.isNullOrBlank()) return false
    val language = task.subtitleLanguage?.trim().orEmpty()
    if (language.isNotEmpty() && !englishSubtitleLanguageRegex.containsMatchIn(language)) return false
    if (task.subtitleIsAuto && !task.writeAutoSubtitles) return false
    return true
}

/**
 * Active-task + verified SUB badge:
 * - Never shown for audio-only tasks.
 * - While the task is queued/active/paused it is shown only when subtitles were requested AND
 *   resolution already confirmed a real (manual or allowed auto-generated) English caption
 *   track (stored subtitleUrl/subtitleLanguage). Merely ticking the subtitle option on a video
 *   with no usable track does not show SUB.
 * - Once the task reaches a terminal state (completed/failed/cancelled), it is shown only when
 *   [DownloadTaskEntity.subtitlesAttached] proves a subtitle was actually embedded in the media
 *   or exported as a validated .vtt sidecar.
 */
private fun shouldShowSubtitleBadge(task: DownloadTaskEntity): Boolean {
    if (task.isAudioOnly) return false
    val isTerminal = task.status == TaskStatus.COMPLETED ||
        task.status == TaskStatus.FAILED ||
        task.status == TaskStatus.CANCELLED
    if (isTerminal) return task.subtitlesAttached
    if (task.subtitlesAttached) return true
    val wantsSubtitles = task.embedSubtitles || task.saveSubtitleFile
    return wantsSubtitles && hasConfirmedEnglishSubtitleTrack(task)
}

private fun formatThumbnailDuration(durationSeconds: Long): String {
    val total = durationSeconds.coerceAtLeast(0L)
    val hours = total / 3600L
    val minutes = (total % 3600L) / 60L
    val seconds = total % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

@Composable
private fun DownloadThumbnail(
    task: DownloadTaskEntity,
    overlayText: String,
    overlayBackground: Color,
    overlayContent: Color
) {
    Box(
        modifier = Modifier
            .size(width = 128.dp, height = 72.dp)
            .clip(RoundedCornerShape(10.dp))
    ) {
        AsyncThumbnailImage(
            url = task.thumbnailUrl,
            videoId = task.videoId,
            modifier = Modifier.fillMaxSize()
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(overlayBackground)
                .padding(horizontal = 6.dp, vertical = 1.dp)
        ) {
            Text(
                text = overlayText,
                color = overlayContent,
                fontSize = 10.5.sp,
                maxLines = 1,
                softWrap = false
            )
        }

        if (task.durationSeconds > 0L) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xCC0F0F11))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp)
            ) {
                Text(
                    text = formatThumbnailDuration(task.durationSeconds),
                    color = Color.White,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        if (shouldShowSubtitleBadge(task)) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFFF2C14E))
                    .padding(horizontal = 5.dp, vertical = 1.5.dp)
            ) {
                Text(
                    text = "SUB",
                    color = Color(0xFF0F0F11),
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun TaskTitle(
    title: String,
    modifier: Modifier = Modifier
) {
    val theme = AppTheme.colors
    Text(
        text = title,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        color = theme.textPrimary,
        modifier = modifier
    )
}

@Composable
private fun CompletedSizeChip(label: String) {
    val theme = AppTheme.colors
    val bg = if (theme.isDark) Color(0xFF14161D) else Color(0xFFF3F4F8)
    val borderColor = if (theme.isDark) Color(0xFF4E5361) else Color(0xFFD4D8E2)
    val textColor = if (theme.isDark) Color(0xFFD4D8E1) else Color(0xFF4B5263)
    Box(
        modifier = Modifier
            .height(18.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun CardProgressBar(
    progressPercent: Float,
    color: Color
) {
    val theme = AppTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .background(theme.dividerColor)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth((progressPercent / 100f).coerceIn(0f, 1f))
                .height(4.dp)
                .background(color)
        )
    }
}

private fun compactSpeedLabel(raw: String): String {
    val trimmed = raw.trim()
    val first = trimmed.substringBefore("•").trim()
    return if (first.isNotBlank()) first else trimmed
}

private fun resolveStageOverlayLabel(speedText: String, elapsedMs: Long): String {
    val cleaned = speedText.trim().trimEnd('.', '…').trim()
    val lower = cleaned.lowercase(Locale.US)
    return when {
        lower.contains("merg") -> "Merging"
        lower.contains("subtit") -> "Subtitles"
        lower.contains("retry") -> "Retrying"
        lower.contains("resum") -> "Resuming"
        lower.contains("connect") -> "Connecting"
        lower.contains("prepar") -> "Preparing"
        lower.contains("extract") -> "Extracting"
        lower.contains("finish") -> "Finishing"
        lower.contains("start") -> "Starting"
        lower.startsWith("downloading") -> if (elapsedMs < 5_000L) "Connecting" else "Preparing"
        cleaned.isBlank() || lower.startsWith("yt-dlp") -> if (elapsedMs < 5_000L) "Connecting" else "Preparing"
        else -> cleaned.take(16).replaceFirstChar { it.titlecase(Locale.US) }
    }
}

private fun taskFailureReason(errorMessage: String?): String {
    val reason = errorMessage
        ?.lineSequence()
        ?.map { it.trim().replace(Regex("^ERROR:\\s*", RegexOption.IGNORE_CASE), "").trim() }
        ?.lastOrNull { it.isNotBlank() && !it.startsWith("WARNING:", ignoreCase = true) }
        ?.takeIf { !it.equals("Download failed", ignoreCase = true) }
    return reason?.take(180) ?: "Download interrupted – tap retry"
}

private fun queuedEmphasisColor(theme: AppThemePalette): Color =
    if (theme.isDark) Color(0xFFC4C4CC) else theme.textSecondary

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadCard(
    task: DownloadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpenYouTube: () -> Unit,
    onCancel: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onLongPressSelect: () -> Unit = {},
    onRename: () -> Unit = {},
    onRedownload: () -> Unit = {},
    onRefreshLink: () -> Unit = {},
    onCopyDebug: () -> Unit = {}
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    val episodeLabel = remember(task.title) { episodeLabelFor(task.title) }

    val sanitizedSpeed = task.speedText.let { text ->
        when {
            text.contains("ffmpeg", ignoreCase = true) ||
            text.contains("merger", ignoreCase = true) ||
            text.contains("mux", ignoreCase = true) ||
            text.contains("-c copy", ignoreCase = true) -> ""
            else -> text.trim()
        }
    }
    val speedLooksLikeTransfer = sanitizedSpeed.contains("/s", ignoreCase = true)
    val speedLooksLikeStage = sanitizedSpeed.isNotBlank() && !speedLooksLikeTransfer
    val isPreparingPhase = (task.status == TaskStatus.DOWNLOADING || task.status == TaskStatus.EXPANDING) &&
        !speedLooksLikeTransfer

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isPreparingPhase) {
        if (isPreparingPhase) {
            while (true) {
                delay(1000L)
                nowMs = System.currentTimeMillis()
            }
        }
    }
    val elapsedMs = (nowMs - task.createdAt).coerceAtLeast(0L)

    val overlayText = when (task.status) {
        TaskStatus.PENDING ->
            if (task.progressPercent > 0f) "Queued ${formatCardPercent(task.progressPercent)}" else "Queued"
        TaskStatus.PAUSED ->
            if (task.progressPercent > 0f) "Paused ${formatCardPercent(task.progressPercent)}" else "Paused"
        TaskStatus.FAILED -> "Failed"
        TaskStatus.MERGING -> "Merging"
        TaskStatus.DOWNLOADING, TaskStatus.EXPANDING -> when {
            speedLooksLikeTransfer -> "↓ ${formatCardPercent(task.progressPercent)}"
            speedLooksLikeStage -> resolveStageOverlayLabel(sanitizedSpeed, elapsedMs)
            else -> resolveStageOverlayLabel("", elapsedMs)
        }
        TaskStatus.COMPLETED -> "✓ Done"
        TaskStatus.CANCELLED -> "Cancelled"
    }

    val pausedText = if (theme.isDark) Color(0xFFF2C14E) else Color(0xFF9A6A00)
    val pausedBar = if (theme.isDark) Color(0xFFF2C14E) else Color(0xFFD99A1C)

    val statusVisual = when (task.status) {
        TaskStatus.PENDING -> CardStatusVisual(
            overlayText = overlayText,
            badgeBackground = Color(0xFFC4C4CC),
            badgeContent = Color(0xFF0F0F11),
            emphasisColor = queuedEmphasisColor(theme),
            progressColor = Color(0xFF77777F)
        )
        TaskStatus.PAUSED -> CardStatusVisual(
            overlayText = overlayText,
            badgeBackground = Color(0xFFF2C14E),
            badgeContent = Color(0xFF0F0F11),
            emphasisColor = pausedText,
            progressColor = pausedBar
        )
        TaskStatus.FAILED -> CardStatusVisual(
            overlayText = overlayText,
            badgeBackground = Color(0xFFFF8A7A),
            badgeContent = Color(0xFF0F0F11),
            emphasisColor = theme.errorRed,
            progressColor = theme.errorRed
        )
        TaskStatus.COMPLETED -> CardStatusVisual(
            overlayText = overlayText,
            badgeBackground = Color(0xFF5FD6A4),
            badgeContent = Color(0xFF0F0F11),
            emphasisColor = theme.successGreen,
            progressColor = theme.successGreen
        )
        TaskStatus.CANCELLED -> CardStatusVisual(
            overlayText = overlayText,
            badgeBackground = Color(0xFFC4C4CC),
            badgeContent = Color(0xFF0F0F11),
            emphasisColor = queuedEmphasisColor(theme),
            progressColor = Color(0xFF77777F)
        )
        TaskStatus.DOWNLOADING, TaskStatus.EXPANDING, TaskStatus.MERGING -> CardStatusVisual(
            overlayText = overlayText,
            badgeBackground = accent.color,
            badgeContent = accent.text,
            emphasisColor = accent.color,
            progressColor = accent.color
        )
    }

    val isFailed = task.status == TaskStatus.FAILED
    val cardShape = RoundedCornerShape(16.dp)
    val cardBorder = when {
        selected -> accent.color
        isFailed -> if (theme.isDark) Color(0xFF5A2E2C) else theme.errorRed.copy(alpha = 0.35f)
        else -> theme.dividerColor
    }
    val cardBorderWidth = if (selected) 2.dp else 1.dp
    val failureBoxBg = if (theme.isDark) Color(0xFF33201F) else theme.errorRed.copy(alpha = 0.08f)
    val failureBoxText = if (theme.isDark) Color(0xFFFFC2BA) else Color(0xFF9B2C22)

    val downloadedStr = if (task.downloadedBytes > 0L) formatBytes(task.downloadedBytes) else "0 B"
    val totalStr = if (task.totalBytes > 0L) formatBytes(task.totalBytes) else ""
    val sizeProgressText = when {
        totalStr.isNotEmpty() -> "$downloadedStr / $totalStr"
        task.downloadedBytes > 0L -> downloadedStr
        else -> ""
    }

    val rightSideBottomText = when {
        isFailed -> ""
        speedLooksLikeTransfer && sanitizedSpeed.isNotBlank() -> compactSpeedLabel(sanitizedSpeed)
        isPreparingPhase -> formatElapsedWait(elapsedMs)
        else -> ""
    }

    Surface(
        color = theme.cardBg,
        shape = cardShape,
        border = BorderStroke(cardBorderWidth, cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelect() },
                onLongClick = {
                    if (selectionMode) onToggleSelect() else onLongPressSelect()
                }
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
        ) {
            Column(
                modifier = Modifier.padding(
                    start = 8.dp,
                    end = 8.dp,
                    top = 10.dp,
                    bottom = if (isFailed) 8.dp else 4.dp
                )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DownloadThumbnail(
                        task = task,
                        overlayText = statusVisual.overlayText,
                        overlayBackground = statusVisual.badgeBackground,
                        overlayContent = statusVisual.badgeContent
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        TaskTitle(title = task.title)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                when {
                                    isFailed -> Text(
                                        text = "Not saved",
                                        color = theme.errorRed,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    sizeProgressText.isNotEmpty() -> Text(
                                        text = sizeProgressText,
                                        color = statusVisual.emphasisColor,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (rightSideBottomText.isNotBlank()) {
                                val isTransferring = speedLooksLikeTransfer
                                Text(
                                    text = rightSideBottomText,
                                    color = if (isTransferring) theme.textPrimary else theme.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (isTransferring) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CardMetaBadgeRow(
                        task = task,
                        episodeLabel = episodeLabel,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 4.dp)
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selectionMode) {
                            SelectionCheck(selected = selected)
                        } else {
                            when (task.status) {
                                TaskStatus.PAUSED -> CardActionButton(
                                    onClick = onResume,
                                    contentDescription = "Resume",
                                    tint = pausedText,
                                    iconSize = 22.dp,
                                    icon = Icons.Default.PlayArrow
                                )
                                TaskStatus.FAILED -> CardActionButton(
                                    onClick = onResume,
                                    contentDescription = "Retry",
                                    tint = accent.color,
                                    iconSize = 21.dp,
                                    icon = Icons.Default.Refresh
                                )
                                else -> CardActionButton(
                                    onClick = onPause,
                                    contentDescription = "Pause",
                                    tint = accent.color,
                                    iconSize = 20.dp,
                                    icon = Icons.Default.Pause
                                )
                            }

                            Box {
                                CardActionButton(
                                    onClick = { menuExpanded = true },
                                    contentDescription = "More options",
                                    tint = theme.textSecondary,
                                    iconSize = 20.dp,
                                    icon = Icons.Default.MoreVert
                                )
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false }
                                ) {
                                    CardMenuItem(
                                        label = "Link",
                                        icon = Icons.Default.SmartDisplay,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onOpenYouTube()
                                    }
                                    CardMenuItem(
                                        label = "Refresh Link",
                                        icon = Icons.Default.Sync,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onRefreshLink()
                                    }
                                    CardMenuItem(
                                        label = "Rename",
                                        icon = Icons.Default.Edit,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onRename()
                                    }
                                    CardMenuItem(
                                        label = "Remove",
                                        icon = Icons.Default.Close,
                                        tint = theme.textSecondary
                                    ) {
                                        menuExpanded = false
                                        onCancel()
                                    }
                                    CardMenuItem(
                                        label = "Redownload",
                                        icon = Icons.Default.Refresh,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onRedownload()
                                    }
                                    CardMenuItem(
                                        label = "Copy Debug",
                                        icon = Icons.Default.ContentCopy,
                                        tint = theme.textSecondary
                                    ) {
                                        menuExpanded = false
                                        onCopyDebug()
                                    }
                                }
                            }
                        }
                    }
                }

                if (isFailed) {
                    val reason = taskFailureReason(task.errorMessage)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(failureBoxBg)
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = reason,
                            color = failureBoxText,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!isFailed && task.status != TaskStatus.COMPLETED) {
                Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                    CardProgressBar(
                        progressPercent = task.progressPercent,
                        color = statusVisual.progressColor
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CompletedDownloadCard(
    task: DownloadTaskEntity,
    onOpen: () -> Unit,
    onOpenYouTube: () -> Unit,
    onDelete: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onLongPressSelect: () -> Unit = {},
    onRename: () -> Unit = {},
    onRedownload: () -> Unit = {},
    onCopyDebug: () -> Unit = {}
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    var menuExpanded by remember { mutableStateOf(false) }
    val episodeLabel = remember(task.title) { episodeLabelFor(task.title) }

    val sizeLabel = when {
        task.totalBytes > 0L -> formatBytes(task.totalBytes)
        task.downloadedBytes > 0L -> formatBytes(task.downloadedBytes)
        else -> "Saved"
    }

    val cardShape = RoundedCornerShape(16.dp)

    Surface(
        color = theme.cardBg,
        shape = cardShape,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) accent.color else theme.dividerColor
        ),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (selectionMode) onToggleSelect() else onOpen() },
                onLongClick = {
                    if (selectionMode) onToggleSelect() else onLongPressSelect()
                }
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(cardShape)
        ) {
            Column(
                modifier = Modifier.padding(
                    start = 8.dp,
                    end = 8.dp,
                    top = 10.dp,
                    bottom = 0.dp
                )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    DownloadThumbnail(
                        task = task,
                        overlayText = "✓ Done",
                        overlayBackground = Color(0xFF5FD6A4),
                        overlayContent = Color(0xFF0F0F11)
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        TaskTitle(title = task.title)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CompletedSizeChip(label = sizeLabel)
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CardMetaBadgeRow(
                        task = task,
                        episodeLabel = episodeLabel,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 4.dp)
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selectionMode) {
                            SelectionCheck(selected = selected)
                        } else {
                            Box {
                                CardActionButton(
                                    onClick = { menuExpanded = true },
                                    contentDescription = "More options",
                                    tint = theme.textSecondary,
                                    iconSize = 20.dp,
                                    icon = Icons.Default.MoreVert
                                )
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false }
                                ) {
                                    CardMenuItem(
                                        label = "Open",
                                        icon = Icons.Default.FileOpen,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onOpen()
                                    }
                                    CardMenuItem(
                                        label = "Link",
                                        icon = Icons.Default.SmartDisplay,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onOpenYouTube()
                                    }
                                    CardMenuItem(
                                        label = "Rename",
                                        icon = Icons.Default.Edit,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onRename()
                                    }
                                    CardMenuItem(
                                        label = "Remove",
                                        icon = Icons.Default.Delete,
                                        tint = theme.textSecondary
                                    ) {
                                        menuExpanded = false
                                        onDelete()
                                    }
                                    CardMenuItem(
                                        label = "Redownload",
                                        icon = Icons.Default.Refresh,
                                        tint = accent.color
                                    ) {
                                        menuExpanded = false
                                        onRedownload()
                                    }
                                    CardMenuItem(
                                        label = "Copy Debug",
                                        icon = Icons.Default.ContentCopy,
                                        tint = theme.textSecondary
                                    ) {
                                        menuExpanded = false
                                        onCopyDebug()
                                    }
                                }
                            }
                        }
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
