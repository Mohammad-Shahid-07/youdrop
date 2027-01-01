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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
import kotlinx.coroutines.launch
import timber.log.Timber

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.ui.text.style.TextOverflow
import com.youdrop.app.ui.theme.AppTheme
import com.youdrop.app.ui.theme.AppThemes
import com.youdrop.app.ui.theme.AccentSwatches
import com.youdrop.app.ui.theme.ThemeManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit
) {
    BackHandler { onNavigateBack() }

    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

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

    Scaffold(
        modifier = Modifier.navigationBarsPadding(),
        containerColor = currentTheme.phoneBg,
        contentColor = currentTheme.textPrimary,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Settings",
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = currentTheme.textPrimary
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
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
                .verticalScroll(rememberScrollState())
                .animateContentSize()
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // SECTION 0: THEME & APPEARANCE (Matching reference Image 3)
            Surface(
                color = currentTheme.cardBg,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, currentTheme.dividerColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp)
                ) {
                    // Header Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .background(currentAccent.color, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (currentTheme.isDark) Icons.Default.DarkMode else Icons.Default.LightMode,
                                    contentDescription = null,
                                    tint = currentAccent.text,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Theme & Appearance",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = currentTheme.textPrimary
                            )
                        }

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

                    // 2x2 Grid of Theme Cards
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
                                                // Preview Swatch circle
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

                    // Accent Tone Swatches Track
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

            // SECTION 0B: CLASSIC FORMAT PICKER TOGGLE (OFF = Modern app-theme design)
            Surface(
                color = currentTheme.cardBg,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, currentTheme.dividerColor),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Classic format picker design",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = currentTheme.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (downloadDefaults.classicFormatPicker) {
                                "On: using the classic picker sheets."
                            } else {
                                "Off (default): using the Modern picker design."
                            },
                            fontSize = 11.5.sp,
                            color = currentTheme.textSecondary
                        )
                    }
                    Switch(
                        checked = downloadDefaults.classicFormatPicker,
                        onCheckedChange = { DownloadDefaults.setClassicFormatPicker(context, it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = currentAccent.text,
                            checkedTrackColor = currentAccent.color,
                            uncheckedThumbColor = currentTheme.textMuted,
                            uncheckedTrackColor = currentTheme.pillBg
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SECTION 1: GLOBAL DOWNLOAD ENGINE (one app-wide setting, never per download)
            SettingsCard(title = "Download Engine", icon = Icons.Default.Bolt) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "One choice for every download. YouDrop never asks you to pick an engine per video.",
                        fontSize = 12.sp,
                        color = currentTheme.textSecondary
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    listOf(
                        DownloadEngineMode.FAST to (
                            "Fast" to
                                "yt-dlp with 8 parallel fragments. Recommended for almost every video."
                            ),
                        DownloadEngineMode.COMPATIBILITY to (
                            "Compatibility" to
                                "Single-connection yt-dlp. Slower, but more reliable on restrictive networks or if Fast fails."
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

                    Text(
                        text = "Fast and Compatibility both try the native VisionOS/InnerTube direct engine first (8 connections vs 1), sending your captured WebView PO Token, then fall back to yt-dlp with its current defaults and your signed-in session. Native uses only exact codec/audio matches; anything else goes straight to yt-dlp. You can switch at any time; running downloads keep their mode.",
                        fontSize = 10.sp,
                        color = currentTheme.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SECTION 2: DOWNLOAD ENGINE CONCURRENCY
            SettingsCard(title = "Download Engine Concurrency", icon = Icons.Default.Speed) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Parallel Downloads",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = currentTheme.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Controls simultaneous downloads (2-3 recommended, up to 5).",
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

            // SECTION 2B: DOWNLOAD DEFAULTS (mirrors userscript defaults)
            SettingsCard(title = "Download Defaults", icon = Icons.Default.Speed) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Preselects the quality picker and Quick downloads (card button / FAB / shared links). Explicit picks in the picker still win for that download.",
                        fontSize = 11.sp,
                        color = currentTheme.textSecondary
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    DefaultsOptionRow(
                        label = "Video resolution",
                        options = DownloadDefaults.RESOLUTION_OPTIONS.map { (height, label) ->
                            height.toString() to label
                        },
                        selectedKey = downloadDefaults.resolutionHeight.toString(),
                        onSelect = { key -> key.toIntOrNull()?.let { DownloadDefaults.setResolution(context, it) } }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    DefaultsOptionRow(
                        label = "Video format / codec",
                        options = DownloadDefaults.VIDEO_CODEC_OPTIONS.map { it to it },
                        selectedKey = downloadDefaults.videoCodec,
                        onSelect = { DownloadDefaults.setVideoCodec(context, it) }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    DefaultsOptionRow(
                        label = "Audio format",
                        options = DownloadDefaults.AUDIO_CODEC_OPTIONS.map { (key, label) ->
                            key to label.removePrefix("Audio format: ")
                        },
                        selectedKey = downloadDefaults.audioCodec,
                        onSelect = { DownloadDefaults.setAudioCodec(context, it) }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    DefaultsOptionRow(
                        label = "Audio bitrate",
                        options = DownloadDefaults.AUDIO_QUALITY_OPTIONS.map { (key, label) ->
                            key to label.removePrefix("Audio bitrate: ")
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
                            label = "English subtitle preference",
                            options = DownloadDefaults.SUBTITLE_PREFERENCE_OPTIONS.map { (key, label) ->
                                key to label.removePrefix("English: ")
                            },
                            selectedKey = downloadDefaults.subtitlePreference,
                            onSelect = { DownloadDefaults.setSubtitlePreference(context, it) }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    DefaultsSwitchRow(
                        title = "Embed chapters",
                        subtitle = "Include chapter markers when available",
                        checked = downloadDefaults.embedChapters,
                        onCheckedChange = { DownloadDefaults.setEmbedChapters(context, it) }
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    DefaultsSwitchRow(
                        title = "Prefix playlist numbers",
                        subtitle = "Number tracks 01, 02... in playlist order",
                        checked = downloadDefaults.numberPrefix,
                        onCheckedChange = { DownloadDefaults.setNumberPrefix(context, it) }
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    DefaultsSwitchRow(
                        title = "Show quick download button",
                        subtitle = "One-tap button on YouTube video and playlist pages",
                        checked = downloadDefaults.showQuickButton,
                        onCheckedChange = { DownloadDefaults.setShowQuickButton(context, it) }
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    DefaultsOptionRow(
                        label = "Video card button action",
                        options = DownloadDefaults.CARD_ACTION_OPTIONS,
                        selectedKey = downloadDefaults.cardActionMode,
                        onSelect = { DownloadDefaults.setCardActionMode(context, it) }
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    DefaultsSwitchRow(
                        title = "Channel downloader",
                        subtitle = "Show download button on channel Videos, Shorts & Live tabs with range, duration filter, video picker & auto-scroll",
                        checked = downloadDefaults.channelDownloaderEnabled,
                        onCheckedChange = { DownloadDefaults.setChannelDownloaderEnabled(context, it) }
                    )

                    if (downloadDefaults.channelDownloaderEnabled) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth().padding(start = 16.dp)) {
                            DefaultsSwitchRow(
                                title = "Use same panel for playlists",
                                subtitle = "Open the channel downloader panel on playlist pages instead of the standard playlist picker",
                                checked = downloadDefaults.useChannelPanelForPlaylists,
                                onCheckedChange = { DownloadDefaults.setUseChannelPanelForPlaylists(context, it) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Subtitle tracks are embedded as a soft subtitle stream inside the merged file. yt-dlp handles subtitles as fallback when the direct caption fetch or native merge cannot run.",
                        fontSize = 10.sp,
                        color = currentTheme.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SECTION 2: BROWSER & PRIVACY
            SettingsCard(title = "Browser & Playback", icon = Icons.Default.Block) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Brave AdBlock & Shield",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = currentTheme.textPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Blocks video pre-rolls, banner ads, and tracking telemetry.",
                                fontSize = 12.sp,
                                color = currentTheme.textSecondary
                            )
                        }
                        Switch(
                            checked = isAdBlockEnabled,
                            onCheckedChange = { AdBlockEngine.setAdBlockEnabled(context, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = currentAccent.text,
                                checkedTrackColor = currentAccent.color,
                                uncheckedThumbColor = currentTheme.textMuted,
                                uncheckedTrackColor = currentTheme.pillBg
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Background Audio Playback",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = currentTheme.textPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Maintains continuous audio when screen is turned off or app is minimized.",
                                fontSize = 12.sp,
                                color = currentTheme.textSecondary
                            )
                        }
                        Switch(
                            checked = isBackgroundPlayEnabled,
                            onCheckedChange = { AdBlockEngine.setBackgroundPlayEnabled(context, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = currentAccent.text,
                                checkedTrackColor = currentAccent.color,
                                uncheckedThumbColor = currentTheme.textMuted,
                                uncheckedTrackColor = currentTheme.pillBg
                            )
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SECTION 3: STORAGE LOCATION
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
                        text = "All downloaded files are automatically cataloged into Android's system MediaStore.",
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

            Spacer(modifier = Modifier.height(14.dp))

            // SECTION 4: ENGINE DIAGNOSTICS & OTA UPDATE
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
                            Text("Updating yt-dlp & QuickJS...", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Check for Nightly Engine OTA Update", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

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
                        text = "Copies a compact timeline: engine/fallback decisions, token state, queue pickup delay, timings and errors for recent tasks. Tokens, signatures and cookies are redacted. Clear removes saved task/queue logs.",
                        fontSize = 10.sp,
                        color = currentTheme.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // SECTION 5: BATTERY OPTIMIZATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !isBatteryIgnoring) {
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
                            text = "Disable battery optimization so large downloads are not killed by OEM power managers.",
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
                Spacer(modifier = Modifier.height(14.dp))
            }

            Spacer(modifier = Modifier.height(20.dp))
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
