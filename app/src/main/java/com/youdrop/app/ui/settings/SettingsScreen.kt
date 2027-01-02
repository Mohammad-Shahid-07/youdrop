package com.youdrop.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.youdrop.app.core.diagnostics.DebugReportBuilder
import com.youdrop.app.core.engine.DownloadEngineMode
import com.youdrop.app.core.engine.DownloadEnginePreferences
import com.youdrop.app.core.engine.YtDlpUpdater
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.core.webview.AdBlockEngine
import com.youdrop.app.ui.theme.AccentSwatches
import com.youdrop.app.ui.theme.AppTheme
import com.youdrop.app.ui.theme.AppThemePalette
import com.youdrop.app.ui.theme.AppThemes
import com.youdrop.app.ui.theme.ThemeManager
import kotlinx.coroutines.launch
import timber.log.Timber

private enum class SettingsPage(val title: String) {
    ROOT("Settings"),
    THEME("Theme & Appearance"),
    ENGINE("Download Engine"),
    DEFAULTS("Download Defaults"),
    BROWSER("Browser & Playback"),
    STORAGE("Storage")
}

private data class SettingsMenuItem(
    val page: SettingsPage,
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var currentPage by remember { mutableStateOf(SettingsPage.ROOT) }

    val themeManager = remember { ThemeManager.getInstance(context) }
    val currentTheme by themeManager.themeState.collectAsState()
    val currentAccent by themeManager.accentState.collectAsState()

    val updateState by YtDlpUpdater.updateState.collectAsState()
    val isAdBlockEnabled by AdBlockEngine.isAdBlockEnabled.collectAsState()
    val isBackgroundPlayEnabled by AdBlockEngine.isBackgroundPlayEnabled.collectAsState()
    val maxConcurrent by AdBlockEngine.maxConcurrentDownloads.collectAsState()
    val engineMode by DownloadEnginePreferences.mode.collectAsState()
    val downloadDefaults by DownloadDefaults.defaults.collectAsState()

    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var isBatteryIgnoring by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && powerManager != null) {
                powerManager.isIgnoringBatteryOptimizations(context.packageName)
            } else {
                true
            }
        )
    }

    val isLegacyStorageRequired = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasStoragePermission by remember {
        mutableStateOf(
            !isLegacyStorageRequired ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasRequestedStoragePermission by remember { mutableStateOf(false) }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasStoragePermission = isGranted
        hasRequestedStoragePermission = true
        if (!isGranted) {
            val canShowRationale = activity?.let {
                ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } ?: false
            if (!canShowRationale) {
                Toast.makeText(
                    context,
                    "Storage permission is blocked. Tap Open App Settings to enable it.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    if (isLegacyStorageRequired) {
        DisposableEffect(lifecycleOwner, context) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    hasStoragePermission =
                        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
    }

    val goBack: () -> Unit = {
        if (currentPage != SettingsPage.ROOT) {
            currentPage = SettingsPage.ROOT
        } else {
            onNavigateBack()
        }
    }
    BackHandler { goBack() }

    val scrollState = rememberScrollState()
    LaunchedEffect(currentPage) { scrollState.scrollTo(0) }

    Scaffold(
        modifier = Modifier.navigationBarsPadding(),
        containerColor = currentTheme.phoneBg,
        contentColor = currentTheme.textPrimary,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = currentPage.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = currentTheme.textPrimary
                    )
                },
                navigationIcon = {
                    IconButton(onClick = goBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = currentTheme.textPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = currentTheme.phoneBg)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            when (currentPage) {
                SettingsPage.ROOT -> SettingsMenuPage(
                    currentTheme = currentTheme,
                    currentAccent = currentAccent,
                    onOpen = { currentPage = it }
                )

                SettingsPage.THEME -> ThemeAndAppearancePage(
                    context = context,
                    themeManager = themeManager,
                    currentTheme = currentTheme,
                    currentAccent = currentAccent,
                    downloadDefaults = downloadDefaults
                )

                SettingsPage.ENGINE -> DownloadEnginePage(
                    context = context,
                    scope = scope,
                    clipboardManager = clipboardManager,
                    currentTheme = currentTheme,
                    currentAccent = currentAccent,
                    engineMode = engineMode,
                    updateState = updateState
                )

                SettingsPage.DEFAULTS -> DownloadDefaultsPage(
                    context = context,
                    currentTheme = currentTheme,
                    currentAccent = currentAccent,
                    maxConcurrent = maxConcurrent,
                    downloadDefaults = downloadDefaults
                )

                SettingsPage.BROWSER -> BrowserAndPlaybackPage(
                    context = context,
                    currentTheme = currentTheme,
                    currentAccent = currentAccent,
                    isAdBlockEnabled = isAdBlockEnabled,
                    isBackgroundPlayEnabled = isBackgroundPlayEnabled,
                    isBatteryIgnoring = isBatteryIgnoring
                )

                SettingsPage.STORAGE -> StorageAndDestinationPage(
                    context = context,
                    clipboardManager = clipboardManager,
                    currentTheme = currentTheme,
                    currentAccent = currentAccent,
                    activity = activity,
                    isLegacyStorageRequired = isLegacyStorageRequired,
                    hasStoragePermission = hasStoragePermission,
                    hasRequestedStoragePermission = hasRequestedStoragePermission,
                    storagePermissionLauncher = storagePermissionLauncher
                )
            }

            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SettingsMenuPage(
    currentTheme: AppThemePalette,
    currentAccent: com.youdrop.app.ui.theme.AccentSwatch,
    onOpen: (SettingsPage) -> Unit
) {
    val items = listOf(
        SettingsMenuItem(
            SettingsPage.THEME,
            "Theme & Appearance",
            "Theme, accent color and format picker design",
            Icons.Default.Palette
        ),
        SettingsMenuItem(
            SettingsPage.ENGINE,
            "Download Engine",
            "Download engine, extraction engine and diagnostics",
            Icons.Default.Bolt
        ),
        SettingsMenuItem(
            SettingsPage.DEFAULTS,
            "Download Defaults",
            "Quality, playlist, buttons and channel downloader defaults",
            Icons.Default.Download
        ),
        SettingsMenuItem(
            SettingsPage.BROWSER,
            "Browser & Playback",
            "Ad blocking, background audio and battery stability",
            Icons.Default.Block
        ),
        SettingsMenuItem(
            SettingsPage.STORAGE,
            "Storage",
            "Download folder, MediaStore and storage permission",
            Icons.Default.Folder
        )
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items.forEach { item ->
            Surface(
                color = currentTheme.cardBg,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, currentTheme.dividerColor),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onOpen(item.page) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(currentAccent.color.copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = currentAccent.color,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = currentTheme.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.subtitle,
                            fontSize = 11.5.sp,
                            color = currentTheme.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = currentTheme.textMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeAndAppearancePage(
    context: Context,
    themeManager: ThemeManager,
    currentTheme: AppThemePalette,
    currentAccent: com.youdrop.app.ui.theme.AccentSwatch,
    downloadDefaults: com.youdrop.app.core.preferences.DownloadDefaultsData
) {
    SettingsCard(
        title = "Theme & Appearance",
        icon = if (currentTheme.isDark) Icons.Default.DarkMode else Icons.Default.LightMode
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Active Theme",
                    fontSize = 11.sp,
                    color = currentTheme.textSecondary
                )
                Surface(
                    color = currentTheme.pillBg,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = currentTheme.name,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = currentTheme.textSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppThemes.ALL.chunked(2).forEach { rowThemes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowThemes.forEach { t ->
                            val isSelected = currentTheme.id == t.id
                            val cardBg = if (isSelected) currentAccent.color else currentTheme.pillBg
                            val textColor = if (isSelected) currentAccent.text else currentTheme.textPrimary
                            val subColor = if (isSelected) currentAccent.text.copy(alpha = 0.8f) else currentTheme.textSecondary

                            Surface(
                                color = cardBg,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable {
                                        themeManager.setTheme(t.id)
                                        Toast.makeText(context, "Switched to ${t.name}", Toast.LENGTH_SHORT).show()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(28.dp)
                                                .background(t.swatchBg, CircleShape)
                                                .padding(3.dp)
                                        ) {
                                            Column(
                                                modifier = Modifier.fillMaxSize(),
                                                verticalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(7.dp)
                                                        .background(t.ctaBg, CircleShape)
                                                )
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(5.dp)
                                                        .background(t.swatchCard, RoundedCornerShape(2.dp))
                                                )
                                            }
                                        }

                                        Spacer(modifier = Modifier.width(8.dp))

                                        Column {
                                            Text(
                                                text = t.name,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = textColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = t.modeLabel,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = subColor
                                            )
                                        }
                                    }

                                    if (isSelected) {
                                        Box(
                                            modifier = Modifier
                                                .size(18.dp)
                                                .background(textColor.copy(alpha = 0.2f), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = textColor,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        repeat(2 - rowThemes.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                color = currentTheme.pillTrackBg,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Palette,
                                contentDescription = null,
                                tint = currentTheme.textSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Accent Tone",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = currentTheme.textSecondary
                            )
                        }
                        Text(
                            text = currentAccent.label,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = currentTheme.textSecondary
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccentSwatches.ALL.chunked(7).forEach { rowSwatches ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                rowSwatches.forEach { sw ->
                                    val isSelected = currentAccent.id == sw.id
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(sw.color)
                                            .border(
                                                width = if (isSelected) 2.dp else 0.dp,
                                                color = if (isSelected) currentTheme.textPrimary else Color.Transparent,
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                themeManager.setAccent(sw.id)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = sw.text,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                                repeat(7 - rowSwatches.size) {
                                    Spacer(modifier = Modifier.size(28.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(title = "Format Picker Design", icon = Icons.Default.Palette) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Choose the layout used by the format picker and channel sheets.",
                fontSize = 12.sp,
                color = currentTheme.textSecondary
            )
            Spacer(modifier = Modifier.height(10.dp))
            DefaultsOptionRow(
                label = "Design",
                options = listOf("CLASSIC" to "Classic", "MODERN" to "Modern"),
                selectedKey = if (downloadDefaults.classicFormatPicker) "CLASSIC" else "MODERN",
                onSelect = { key ->
                    DownloadDefaults.setClassicFormatPicker(context, key == "CLASSIC")
                }
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (downloadDefaults.classicFormatPicker) {
                    "Classic layout is active."
                } else {
                    "Modern layout is active."
                },
                fontSize = 10.5.sp,
                color = currentTheme.textMuted
            )
        }
    }
}

@Composable
private fun DownloadEnginePage(
    context: Context,
    scope: kotlinx.coroutines.CoroutineScope,
    clipboardManager: androidx.compose.ui.platform.ClipboardManager,
    currentTheme: AppThemePalette,
    currentAccent: com.youdrop.app.ui.theme.AccentSwatch,
    engineMode: DownloadEngineMode,
    updateState: com.youdrop.app.core.engine.YtDlpUpdateState
) {
    SettingsCard(title = "Download Engine", icon = Icons.Default.Bolt) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Used for new downloads. Running downloads keep the mode they started with.",
                fontSize = 12.sp,
                color = currentTheme.textSecondary
            )
            Spacer(modifier = Modifier.height(10.dp))

            listOf(
                DownloadEngineMode.FAST to (
                    "Fast" to
                        "Parallel direct download with up to 8 connections and yt-dlp fallback."
                    ),
                DownloadEngineMode.COMPATIBILITY to (
                    "Compatibility" to
                        "Single-connection download with yt-dlp fallback for restrictive networks."
                    )
            ).forEach { (mode, labels) ->
                val selected = engineMode == mode
                val (title, subtitle) = labels
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { DownloadEnginePreferences.setMode(context, mode) },
                    color = if (selected) currentAccent.color.copy(alpha = 0.10f) else currentTheme.pillTrackBg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(
                        1.dp,
                        if (selected) currentAccent.color else currentTheme.dividerColor
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .border(
                                    BorderStroke(
                                        2.dp,
                                        if (selected) currentAccent.color else currentTheme.textMuted
                                    ),
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(currentAccent.color)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = title,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = currentTheme.textPrimary
                                )
                                if (mode == DownloadEngineMode.FAST) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "RECOMMENDED",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = currentAccent.color,
                                        modifier = Modifier
                                            .background(
                                                currentAccent.color.copy(alpha = 0.14f),
                                                RoundedCornerShape(4.dp)
                                            )
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = subtitle,
                                fontSize = 11.sp,
                                color = currentTheme.textSecondary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(title = "Extraction Engine", icon = Icons.Default.Sync) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Installed Version",
                        fontSize = 11.sp,
                        color = currentTheme.textSecondary
                    )
                    Text(
                        text = updateState.version ?: "Checking...",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = currentTheme.textPrimary
                    )
                }

                val badgeColor = if (updateState.isUpdating) currentAccent.color else currentTheme.successGreen
                Text(
                    text = if (updateState.isUpdating) "UPDATING" else "READY",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor,
                    modifier = Modifier
                        .background(badgeColor.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = updateState.statusMessage,
                fontSize = 11.sp,
                color = currentTheme.textSecondary
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = {
                    scope.launch {
                        YtDlpUpdater.ensureUpdated(context, force = true)
                    }
                },
                enabled = !updateState.isUpdating,
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentAccent.color,
                    contentColor = currentAccent.text
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(42.dp)
            ) {
                if (updateState.isUpdating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = currentAccent.text,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Updating yt-dlp...", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Update yt-dlp", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Downloads the latest yt-dlp release (nightly channel, stable fallback).",
                fontSize = 10.5.sp,
                color = currentTheme.textMuted
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(title = "Diagnostics", icon = Icons.Default.ContentCopy) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = {
                    scope.launch {
                        runCatching { DebugReportBuilder.build(context) }
                            .onSuccess { report ->
                                clipboardManager.setText(AnnotatedString(report))
                                Toast.makeText(
                                    context,
                                    "Debug diagnostics copied (secrets redacted)",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            .onFailure { error ->
                                Toast.makeText(
                                    context,
                                    "Could not build diagnostics: ${error.message ?: "unknown error"}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentTheme.pillTrackBg,
                    contentColor = currentTheme.textPrimary
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(42.dp)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Copy Debug Diagnostics", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    scope.launch {
                        runCatching { DebugReportBuilder.clear(context) }
                            .onSuccess {
                                Toast.makeText(
                                    context,
                                    "Debug logs cleared",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            .onFailure { error ->
                                Toast.makeText(
                                    context,
                                    "Could not clear debug logs: ${error.message ?: "unknown error"}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = currentTheme.pillTrackBg,
                    contentColor = currentTheme.textPrimary
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(42.dp)
            ) {
                Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Clear Debug Logs", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "Copies recent engine, queue and error details with tokens and cookies redacted. Clear removes saved debug logs.",
                fontSize = 10.sp,
                color = currentTheme.textMuted
            )
        }
    }
}

@Composable
private fun DownloadDefaultsPage(
    context: Context,
    currentTheme: AppThemePalette,
    currentAccent: com.youdrop.app.ui.theme.AccentSwatch,
    maxConcurrent: Int,
    downloadDefaults: com.youdrop.app.core.preferences.DownloadDefaultsData
) {
    // Parallel Downloads stays at the top of this page.
    SettingsCard(title = "Parallel Downloads", icon = Icons.Default.Speed) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Maximum downloads running at the same time (2–3 recommended, up to 5).",
                fontSize = 12.sp,
                color = currentTheme.textSecondary
            )
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(1, 2, 3, 4, 5).forEach { count ->
                    val isSelected = count == maxConcurrent
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) currentAccent.color else currentTheme.pillBg)
                            .clickable {
                                AdBlockEngine.setMaxConcurrentDownloads(context, count)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "$count",
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 13.sp,
                            color = if (isSelected) currentAccent.text else currentTheme.textSecondary
                        )
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(title = "Redownload", icon = Icons.Default.Refresh) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Default action when Redownload is tapped on a download.",
                fontSize = 12.sp,
                color = currentTheme.textSecondary
            )
            Spacer(modifier = Modifier.height(10.dp))
            DefaultsOptionRow(
                label = "Redownload Action",
                options = DownloadDefaults.REDOWNLOAD_ACTION_OPTIONS,
                selectedKey = downloadDefaults.redownloadAction,
                onSelect = { DownloadDefaults.setRedownloadAction(context, it) }
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = when (downloadDefaults.redownloadAction) {
                    DownloadDefaults.REDOWNLOAD_SAME -> "Downloads again with the same resolution and options."
                    DownloadDefaults.REDOWNLOAD_PICKER -> "Opens the format picker to choose new options."
                    else -> "Shows a confirmation dialog with both choices."
                },
                fontSize = 10.5.sp,
                color = currentTheme.textMuted
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(title = "Quick Download Button", icon = Icons.Default.SmartDisplay) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DefaultsSwitchRow(
                title = "Show Quick Download Button",
                subtitle = "One-tap button on YouTube video and playlist pages",
                checked = downloadDefaults.showQuickButton,
                onCheckedChange = { DownloadDefaults.setShowQuickButton(context, it) }
            )
            Spacer(modifier = Modifier.height(12.dp))
            DefaultsOptionRow(
                label = "Video Card Button Action",
                options = DownloadDefaults.CARD_ACTION_OPTIONS,
                selectedKey = downloadDefaults.cardActionMode,
                onSelect = { DownloadDefaults.setCardActionMode(context, it) }
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(title = "Download Defaults", icon = Icons.Default.Download) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Defaults for the format picker and quick downloads. Picks made in the picker override them for that download.",
                fontSize = 12.sp,
                color = currentTheme.textSecondary
            )

            Spacer(modifier = Modifier.height(12.dp))
            DefaultsOptionRow(
                label = "Video Resolution",
                options = DownloadDefaults.RESOLUTION_OPTIONS.map { (height, label) ->
                    height.toString() to label
                },
                selectedKey = downloadDefaults.resolutionHeight.toString(),
                onSelect = { key -> key.toIntOrNull()?.let { DownloadDefaults.setResolution(context, it) } }
            )

            Spacer(modifier = Modifier.height(10.dp))
            DefaultsOptionRow(
                label = "Video Format / Codec",
                options = DownloadDefaults.VIDEO_CODEC_OPTIONS.map { it to it },
                selectedKey = downloadDefaults.videoCodec,
                onSelect = { DownloadDefaults.setVideoCodec(context, it) }
            )

            Spacer(modifier = Modifier.height(10.dp))
            DefaultsOptionRow(
                label = "Audio Format",
                options = DownloadDefaults.AUDIO_CODEC_OPTIONS.map { (key, label) ->
                    key to label.removePrefix("Audio Format: ")
                },
                selectedKey = downloadDefaults.audioCodec,
                onSelect = { DownloadDefaults.setAudioCodec(context, it) }
            )

            Spacer(modifier = Modifier.height(10.dp))
            DefaultsOptionRow(
                label = "Audio Bitrate",
                options = DownloadDefaults.AUDIO_QUALITY_OPTIONS.map { (key, label) ->
                    key to label.removePrefix("Audio Bitrate: ")
                },
                selectedKey = downloadDefaults.audioQuality,
                onSelect = { DownloadDefaults.setAudioQuality(context, it) }
            )

            Spacer(modifier = Modifier.height(10.dp))
            DefaultsOptionRow(
                label = "Subtitles",
                options = DownloadDefaults.SUBTITLE_MODE_OPTIONS,
                selectedKey = downloadDefaults.subtitleMode,
                onSelect = { DownloadDefaults.setSubtitleMode(context, it) }
            )

            if (downloadDefaults.wantsSubtitles) {
                Spacer(modifier = Modifier.height(10.dp))
                DefaultsOptionRow(
                    label = "English Subtitle Preference",
                    options = DownloadDefaults.SUBTITLE_PREFERENCE_OPTIONS.map { (key, label) ->
                        key to label.removePrefix("English: ")
                    },
                    selectedKey = downloadDefaults.subtitlePreference,
                    onSelect = { DownloadDefaults.setSubtitlePreference(context, it) }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            DefaultsSwitchRow(
                title = "Embed Chapters",
                subtitle = "Include chapter markers when available",
                checked = downloadDefaults.embedChapters,
                onCheckedChange = { DownloadDefaults.setEmbedChapters(context, it) }
            )

            Spacer(modifier = Modifier.height(12.dp))
            DefaultsSwitchRow(
                title = "Prefix Playlist Numbers",
                subtitle = "Number playlist videos 01, 02, ... in order",
                checked = downloadDefaults.numberPrefix,
                onCheckedChange = { DownloadDefaults.setNumberPrefix(context, it) }
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Applies to both the standard playlist picker and the channel downloader panel.",
                fontSize = 10.5.sp,
                color = currentTheme.textMuted
            )

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Subtitles are embedded as a soft subtitle track; yt-dlp handles subtitles as fallback.",
                fontSize = 10.sp,
                color = currentTheme.textMuted
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    SettingsCard(title = "Channel Downloader", icon = Icons.Default.Sync) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DefaultsSwitchRow(
                title = "Channel Downloader",
                subtitle = "Show a download button on channel Videos, Shorts and Live tabs",
                checked = downloadDefaults.channelDownloaderEnabled,
                onCheckedChange = { DownloadDefaults.setChannelDownloaderEnabled(context, it) }
            )

            if (downloadDefaults.channelDownloaderEnabled) {
                Spacer(modifier = Modifier.height(12.dp))
                DefaultsSwitchRow(
                    title = "Use Same Panel For Playlists",
                    subtitle = "Open this panel for playlists instead of the standard playlist picker",
                    checked = downloadDefaults.useChannelPanelForPlaylists,
                    onCheckedChange = { DownloadDefaults.setUseChannelPanelForPlaylists(context, it) }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            DefaultsSwitchRow(
                title = "Skip Already Queued",
                subtitle = "Skip videos that are already active or completed",
                checked = downloadDefaults.skipAlreadyQueued,
                onCheckedChange = { DownloadDefaults.setSkipAlreadyQueued(context, it) }
            )

            Spacer(modifier = Modifier.height(12.dp))
            DefaultsSwitchRow(
                title = "Auto-Load Whole Playlist",
                subtitle = "Scroll and load the full list before queuing",
                checked = downloadDefaults.autoLoadPlaylist,
                onCheckedChange = { DownloadDefaults.setAutoLoadPlaylist(context, it) }
            )
        }
    }
}

@Composable
private fun BrowserAndPlaybackPage(
    context: Context,
    currentTheme: AppThemePalette,
    currentAccent: com.youdrop.app.ui.theme.AccentSwatch,
    isAdBlockEnabled: Boolean,
    isBackgroundPlayEnabled: Boolean,
    isBatteryIgnoring: Boolean
) {
    SettingsCard(title = "Browser & Playback", icon = Icons.Default.Block) {
        Column(modifier = Modifier.fillMaxWidth()) {
            DefaultsSwitchRow(
                title = "Ad Blocking",
                subtitle = "Blocks known ad and tracker URL patterns locally in the built-in browser",
                checked = isAdBlockEnabled,
                onCheckedChange = { AdBlockEngine.setAdBlockEnabled(context, it) }
            )
            Spacer(modifier = Modifier.height(12.dp))
            DefaultsSwitchRow(
                title = "Background Audio Playback",
                subtitle = "Keeps audio playing when the screen is off or the app is minimized",
                checked = isBackgroundPlayEnabled,
                onCheckedChange = { AdBlockEngine.setBackgroundPlayEnabled(context, it) }
            )
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !isBatteryIgnoring) {
        Spacer(modifier = Modifier.height(14.dp))
        SettingsCard(title = "Background Stability", icon = Icons.Default.BatteryChargingFull) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Unrestricted Battery",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = currentTheme.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Prevents battery optimization from stopping long downloads.",
                    fontSize = 12.sp,
                    color = currentTheme.textSecondary
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        try {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            Timber.w(e, "Could not open battery optimization intent")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = currentAccent.color,
                        contentColor = currentAccent.text
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(40.dp)
                ) {
                    Text("Allow Unrestricted Battery", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StorageAndDestinationPage(
    context: Context,
    clipboardManager: androidx.compose.ui.platform.ClipboardManager,
    currentTheme: AppThemePalette,
    currentAccent: com.youdrop.app.ui.theme.AccentSwatch,
    activity: Activity?,
    isLegacyStorageRequired: Boolean,
    hasStoragePermission: Boolean,
    hasRequestedStoragePermission: Boolean,
    storagePermissionLauncher: ManagedActivityResultLauncher<String, Boolean>
) {
    SettingsCard(title = "Storage & Destination", icon = Icons.Default.Folder) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Public Downloads Directory",
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = currentTheme.textPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = currentTheme.pillBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "/storage/emulated/0/Download/YouDrop/",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = currentTheme.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            clipboardManager.setText(AnnotatedString("/storage/emulated/0/Download/YouDrop/"))
                            Toast.makeText(context, "Download folder path copied", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy Path",
                            tint = currentAccent.color,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Files are saved to public Downloads and cataloged in Android's MediaStore.",
                fontSize = 11.sp,
                color = currentTheme.textSecondary
            )

            if (isLegacyStorageRequired) {
                val canShowRationale = activity?.let {
                    ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } ?: false
                val openSettingsFallback = hasRequestedStoragePermission && !canShowRationale

                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(currentTheme.dividerColor)
                )
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Storage Permission (Android 9)",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = currentTheme.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (hasStoragePermission) {
                                "Granted — downloads export to public Downloads."
                            } else {
                                "Required to export downloads to public Downloads instead of app-private storage."
                            },
                            fontSize = 11.sp,
                            color = currentTheme.textSecondary
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    val statusColor = if (hasStoragePermission) currentTheme.successGreen else currentTheme.errorRed
                    Text(
                        text = if (hasStoragePermission) "GRANTED" else "NOT GRANTED",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        modifier = Modifier
                            .background(statusColor.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                if (!hasStoragePermission) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            if (openSettingsFallback) {
                                openAppDetailsSettings(context)
                            } else {
                                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = currentAccent.color,
                            contentColor = currentAccent.text
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(40.dp)
                    ) {
                        Text(
                            text = if (openSettingsFallback) "Open App Settings" else "Grant Storage Permission",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DefaultsOptionRow(
    label: String,
    options: List<Pair<String, String>>,
    selectedKey: String,
    onSelect: (String) -> Unit
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontWeight = FontWeight.SemiBold,
            fontSize = 12.sp,
            color = theme.textPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            options.forEach { (key, text) ->
                val selected = key == selectedKey
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) accent.color else theme.pillBg,
                    border = BorderStroke(1.dp, if (selected) accent.color else theme.dividerColor),
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelect(key) }
                ) {
                    Text(
                        text = text,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) accent.text else theme.textSecondary,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DefaultsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = theme.textPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = theme.textSecondary
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = accent.text,
                checkedTrackColor = accent.color,
                uncheckedThumbColor = theme.textMuted,
                uncheckedTrackColor = theme.pillBg
            )
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openAppDetailsSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (e: Exception) {
        Timber.w(e, "Could not open application details settings")
        Toast.makeText(
            context,
            "Open Settings > Apps > YouDrop > Permissions to enable Storage",
            Toast.LENGTH_LONG
        ).show()
    }
}
