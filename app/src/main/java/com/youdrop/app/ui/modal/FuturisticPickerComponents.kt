package com.youdrop.app.ui.modal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.core.preferences.DownloadDefaults
import com.youdrop.app.ui.theme.AccentSwatches
import com.youdrop.app.ui.theme.AppTheme
import com.youdrop.app.ui.theme.AppThemes
import com.youdrop.app.ui.theme.OxaniumFontFamily
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class FuturisticPalette(
    val sheetBg: Color,
    val sheetTopBorder: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val navBg: Color,
    val subtleBorder: Color,
    val dashedBorder: Color,
    val selectedBg: Color,
    val selectedBorder: Color,
    val fieldsetBorder: Color,
    val accent: Color,
    val accentSecondary: Color,
    val ctaEnd: Color,
    val ctaText: Color,
    val trackBarInactive: Color,
    val trackBarActive: Color,
    val gaugeInactiveTick: Color,
    val switchOffBg: Color,
    val switchOffThumb: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val mediaActiveBg: Color,
    val mediaActiveText: Color,
    val error: Color
)

@Composable
internal fun rememberFuturisticPalette(): FuturisticPalette {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    val exactHud = theme.id == AppThemes.Futuristic.id && accent.id == AccentSwatches.Cyan.id
    return remember(theme, accent, exactHud) {
        if (exactHud) {
            FuturisticPalette(
                sheetBg = Color(0xFF090D17),
                sheetTopBorder = Color(0xFF2B4A66),
                cardBg = Color(0xFF0E1422),
                cardBorder = Color(0xFF1F2A40),
                navBg = Color(0xFF101727),
                subtleBorder = Color(0xFF25324A),
                dashedBorder = Color(0xFF3A4A6B),
                selectedBg = Color(0xFF0D2A33),
                selectedBorder = Color(0xFF5CF2E3),
                fieldsetBorder = Color(0xFF2E7F82),
                accent = Color(0xFF5CF2E3),
                accentSecondary = Color(0xFF8B7CFF),
                ctaEnd = Color(0xFF9D92FF),
                ctaText = Color(0xFF060A12),
                trackBarInactive = Color(0xFF1F2A40),
                trackBarActive = Color(0xFF1F4A52),
                gaugeInactiveTick = Color(0xFF2C3A57),
                switchOffBg = Color(0xFF25324A),
                switchOffThumb = Color(0xFFB9C6DE),
                textPrimary = Color(0xFFEAF2FF),
                textSecondary = Color(0xFFB9C6DE),
                textMuted = Color(0xFF8FA0BD),
                mediaActiveBg = Color(0xFFEAF2FF),
                mediaActiveText = Color(0xFF090D17),
                error = Color(0xFFFF6B7A)
            )
        } else {
            val dark = theme.isDark
            FuturisticPalette(
                sheetBg = theme.sheetBg,
                sheetTopBorder = accent.color.copy(alpha = if (dark) 0.48f else 0.35f),
                cardBg = theme.cardBg,
                cardBorder = theme.dividerColor,
                navBg = theme.pillTrackBg,
                subtleBorder = theme.dividerColor,
                dashedBorder = theme.textMuted.copy(alpha = 0.65f),
                selectedBg = accent.color.copy(alpha = if (dark) 0.16f else 0.14f),
                selectedBorder = accent.color,
                fieldsetBorder = accent.color.copy(alpha = if (dark) 0.55f else 0.48f),
                accent = accent.color,
                accentSecondary = if (dark) Color(0xFF8B7CFF) else theme.textSecondary.copy(alpha = 0.55f),
                ctaEnd = if (dark) accent.color.copy(alpha = 0.78f) else accent.color.copy(alpha = 0.88f),
                ctaText = accent.text,
                trackBarInactive = theme.dividerColor,
                trackBarActive = accent.color.copy(alpha = 0.28f),
                gaugeInactiveTick = theme.dividerColor,
                switchOffBg = theme.pillBg,
                switchOffThumb = theme.textMuted,
                textPrimary = theme.textPrimary,
                textSecondary = theme.textSecondary,
                textMuted = theme.textMuted,
                mediaActiveBg = theme.textPrimary,
                mediaActiveText = theme.sheetBg,
                error = theme.errorRed
            )
        }
    }
}

internal fun oxStyle(
    size: Int,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    lineHeight: Int? = null
) = TextStyle(
    fontFamily = OxaniumFontFamily,
    fontSize = size.sp,
    fontWeight = weight,
    color = color,
    lineHeight = (lineHeight ?: (size + 4)).sp
)

/** Shell frame shared by Single Video, Standard Playlist, and Channel futuristic sheets. */
@Composable
internal fun FuturisticSheetShell(
    palette: FuturisticPalette,
    title: String,
    subtitle: String,
    isAudioTab: Boolean,
    onMediaTabSelected: (Boolean) -> Unit,
    mediaSwitchEnabled: Boolean = true,
    navTabs: List<String>,
    selectedNavIndex: Int,
    onNavSelected: (Int) -> Unit,
    ctaTitle: String,
    ctaSubtitle: String,
    ctaEnabled: Boolean,
    ctaDanger: Boolean = false,
    onCtaClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (mediaIsAudio: Boolean, pageIndex: Int) -> Unit
) {
    val mediaPagerState = rememberSlidingTabPagerState(
        selectedPage = if (isAudioTab) 1 else 0,
        pageCount = 2,
        onPageSelected = { onMediaTabSelected(it == 1) }
    )
    val sectionPagerState = rememberSlidingTabPagerState(
        selectedPage = selectedNavIndex,
        pageCount = navTabs.size.coerceAtLeast(1),
        onPageSelected = onNavSelected
    )
    val activeMediaIndex by remember {
        derivedStateOf { mediaPagerState.offset.roundToInt().coerceIn(0, 1) }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.sheetBg, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .drawBehind {
                // Crisp top rim highlight matching `border-top: 1px solid #2B4A66`
                drawLine(
                    color = palette.sheetTopBorder,
                    start = Offset(28.dp.toPx(), 0.5.dp.toPx()),
                    end = Offset(size.width - 28.dp.toPx(), 0.5.dp.toPx()),
                    strokeWidth = 1.dp.toPx()
                )
            }
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
    ) {
        // Glowing drag handle
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(3.dp)
                    .shadow(6.dp, RoundedCornerShape(3.dp), ambientColor = palette.accent, spotColor = palette.accent)
                    .background(palette.accent, RoundedCornerShape(3.dp))
            )
        }

        // Header: title + subtitle + Video | Audio capsule
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .slidingPagerDrag(state = mediaPagerState, enabled = mediaSwitchEnabled)
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = title,
                style = oxStyle(17, palette.textPrimary, FontWeight.Bold, 22),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = subtitle,
                    style = TextStyle(
                        fontFamily = OxaniumFontFamily,
                        fontSize = 10.5.sp,
                        lineHeight = 15.sp,
                        color = palette.textMuted
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .width(112.dp)
                        .border(1.dp, palette.subtleBorder, RoundedCornerShape(99.dp))
                        .padding(2.dp)
                ) {
                    val itemWidth = maxWidth / 2
                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                translationX = mediaPagerState.offset.coerceIn(0f, 1f) * size.width
                            }
                            .width(itemWidth)
                            .height(30.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(palette.mediaActiveBg)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().height(30.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(false to "Video", true to "Audio").forEach { (audio, label) ->
                            val active = activeMediaIndex == (if (audio) 1 else 0)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .clickable(enabled = mediaSwitchEnabled) {
                                        mediaPagerState.selectPage(if (audio) 1 else 0)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = oxStyle(
                                        size = 12,
                                        color = if (active) palette.mediaActiveText else palette.textMuted,
                                        weight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        lineHeight = 14
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Segmented section nav (Format | [Videos · N] | Options · N) with a sliding indicator
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .slidingPagerDrag(state = sectionPagerState, enabled = navTabs.size > 1)
                .padding(horizontal = 16.dp)
                .background(palette.navBg, RoundedCornerShape(14.dp))
                .padding(3.dp)
        ) {
            val count = navTabs.size.coerceAtLeast(1)
            val gap = 4.dp
            val itemWidth = (maxWidth - gap * (count - 1)) / count
            val stepPx = with(LocalDensity.current) { (itemWidth + gap).toPx() }
            val nearestPage by remember(count) {
                derivedStateOf { sectionPagerState.offset.roundToInt().coerceIn(0, count - 1) }
            }
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = sectionPagerState.offset.coerceIn(0f, (count - 1).toFloat()) * stepPx
                    }
                    .width(itemWidth)
                    .height(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(palette.selectedBg)
                    .border(1.dp, palette.fieldsetBorder, RoundedCornerShape(11.dp))
            )
            Row(
                modifier = Modifier.fillMaxWidth().height(38.dp),
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                navTabs.forEachIndexed { idx, label ->
                    val active = idx == nearestPage
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .clickable { sectionPagerState.selectPage(idx) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = oxStyle(
                                size = 12,
                                color = if (active) palette.accent else palette.textMuted,
                                weight = if (active) FontWeight.Bold else FontWeight.Normal,
                                lineHeight = 14
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Sliding body: Video/Audio media pages wrap the section tabs (Format/Videos/Options)
        SlidingTabPager(
            state = mediaPagerState,
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth(),
            userScrollEnabled = false
        ) { mediaIndex ->
            val mediaIsAudio = mediaIndex == 1
            SlidingTabPager(
                state = sectionPagerState,
                modifier = Modifier.fillMaxWidth(),
                userScrollEnabled = true
            ) { pageIndex ->
                val pageScrollState = rememberScrollState()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(pageScrollState)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    content(mediaIsAudio, pageIndex)
                }
            }
        }

        // Sticky gradient pill CTA
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp)
        ) {
            val brush = when {
                !ctaEnabled -> Brush.horizontalGradient(listOf(palette.cardBorder, palette.cardBorder))
                ctaDanger -> Brush.horizontalGradient(listOf(Color(0xFFD32F2F), Color(0xFFFF5252)))
                else -> Brush.horizontalGradient(listOf(palette.accent, palette.ctaEnd))
            }
            val textColor = when {
                !ctaEnabled -> palette.textMuted
                ctaDanger -> Color.White
                else -> palette.ctaText
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .then(
                        if (ctaEnabled && !ctaDanger) {
                            Modifier.shadow(14.dp, RoundedCornerShape(99.dp), ambientColor = palette.accent.copy(alpha = 0.35f), spotColor = palette.accent.copy(alpha = 0.45f))
                        } else Modifier
                    )
                    .clip(RoundedCornerShape(99.dp))
                    .background(brush)
                    .clickable(enabled = ctaEnabled, onClick = onCtaClick)
                    .padding(start = 18.dp, end = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = ctaTitle,
                        style = oxStyle(15, textColor, FontWeight.Bold, 20),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (ctaSubtitle.isNotBlank()) {
                        Text(
                            text = ctaSubtitle,
                            style = oxStyle(11, textColor.copy(alpha = 0.82f), FontWeight.Normal, 14),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(if (ctaDanger) Color(0xFF3E0A0A) else if (ctaEnabled) palette.ctaText else palette.sheetBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.ArrowDownward,
                        contentDescription = null,
                        tint = if (ctaDanger) Color.White else if (ctaEnabled) palette.accent else palette.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

/** Outlined container with floating label cutting across the top border (fieldset HUD style). */
@Composable
internal fun FuturisticFieldsetBox(
    palette: FuturisticPalette,
    label: String,
    trailingText: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.5.dp, palette.fieldsetBorder, RoundedCornerShape(16.dp))
                .padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp),
            content = content
        )
        Text(
            text = label,
            style = TextStyle(
                fontFamily = OxaniumFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = palette.textPrimary
            ),
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = 12.dp, y = (-8).dp)
                .background(palette.sheetBg)
                .padding(horizontal = 6.dp)
        )
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                style = TextStyle(
                    fontFamily = OxaniumFontFamily,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = palette.textMuted
                ),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-12).dp, y = (-8).dp)
                    .background(palette.sheetBg)
                    .padding(horizontal = 6.dp)
            )
        }
    }
}

/** 3-column resolution card with proportional size bar (Single Video & Standard Playlist). */
@Composable
internal fun FuturisticQualityTile(
    palette: FuturisticPalette,
    title: String,
    sizeText: String,
    barFraction: Float,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (isSelected) palette.selectedBg else palette.cardBg
    val border = if (isSelected) palette.selectedBorder else palette.cardBorder
    val fg = if (isSelected) palette.accent else palette.textPrimary
    val sub = if (isSelected) palette.accent else palette.textMuted
    val barBg = if (isSelected) palette.trackBarActive else palette.trackBarInactive
    val barFg = if (isSelected) palette.accent else palette.accentSecondary

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(62.dp)
            .then(
                if (isSelected) Modifier.shadow(10.dp, RoundedCornerShape(14.dp), ambientColor = palette.accent.copy(alpha = 0.35f), spotColor = palette.accent.copy(alpha = 0.45f))
                else Modifier
            )
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = title, style = oxStyle(15, fg, FontWeight.Bold, 18), maxLines = 1)
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = sizeText.ifBlank { "—" },
            style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 10.5.sp, lineHeight = 14.sp, color = sub),
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(barBg)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(barFraction.coerceIn(0.08f, 1f))
                    .height(3.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(barFg)
            )
        }
    }
}

/** 2-column compact resolution row with size right-aligned and bottom bar (Channel sheet). */
@Composable
internal fun FuturisticCompactQualityTile(
    palette: FuturisticPalette,
    title: String,
    sizeText: String,
    barFraction: Float,
    isSelected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (isSelected) palette.selectedBg else palette.cardBg
    val border = if (isSelected) palette.selectedBorder else palette.cardBorder
    val fg = if (isSelected) palette.accent else palette.textPrimary
    val sub = if (isSelected) palette.accent else palette.textMuted
    val barBg = if (isSelected) palette.trackBarActive else palette.trackBarInactive
    val barFg = if (isSelected) palette.accent else palette.accentSecondary

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .then(
                if (isSelected) Modifier.shadow(10.dp, RoundedCornerShape(12.dp), ambientColor = palette.accent.copy(alpha = 0.3f), spotColor = palette.accent.copy(alpha = 0.4f))
                else Modifier
            )
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(text = title, style = oxStyle(14, fg, FontWeight.Bold, 16), maxLines = 1)
            Text(
                text = sizeText.ifBlank { "—" },
                style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 10.5.sp, lineHeight = 14.sp, color = sub),
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(barBg)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(barFraction.coerceIn(0.08f, 1f))
                    .height(3.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(barFg)
            )
        }
    }
}

/** Inline pill row with narrow left label (`Video codec`, `Audio format`). */
@Composable
internal fun FuturisticInlinePillRow(
    palette: FuturisticPalette,
    label: String,
    options: List<Pair<String, String>>,
    selectedKey: String,
    enabled: Boolean = true,
    onSelected: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = oxStyle(11, palette.textMuted, FontWeight.Normal, 13),
            modifier = Modifier.width(46.dp)
        )
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            options.forEach { (key, title) ->
                val active = selectedKey.equals(key, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(if (active) palette.selectedBg else Color.Transparent)
                        .border(
                            1.dp,
                            if (active) palette.selectedBorder else palette.subtleBorder,
                            RoundedCornerShape(99.dp)
                        )
                        .clickable(enabled = enabled) { onSelected(key) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        style = oxStyle(
                            12,
                            if (active) palette.accent else palette.textSecondary,
                            if (active) FontWeight.Bold else FontWeight.Normal,
                            14
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** 5-bar rising equalizer bitrate selector used on Playlist & Channel Video and Audio tabs. */
@Composable
internal fun FuturisticEqualizerBitrateRow(
    palette: FuturisticPalette,
    selectedQuality: String,
    enabled: Boolean = true,
    onSelected: (String) -> Unit
) {
    val items = remember {
        listOf(
            Triple(DownloadDefaults.AUDIO_QUALITY_LOW, "Lowest\n~48k", 10.dp),
            Triple(DownloadDefaults.AUDIO_QUALITY_70, "~70k", 24.dp),
            Triple(DownloadDefaults.AUDIO_QUALITY_MEDIUM, "Medium", 31.dp),
            Triple(DownloadDefaults.AUDIO_QUALITY_128, "~128k", 37.dp),
            Triple(DownloadDefaults.AUDIO_QUALITY_HIGH, "Highest\n130-160k", 43.dp)
        )
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Audio bitrate · per video",
            style = oxStyle(11, palette.textMuted, FontWeight.Normal, 14)
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            items.forEach { (key, label, barHeight) ->
                val active = selectedQuality.equals(key, ignoreCase = true)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(74.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = enabled) { onSelected(key) },
                    verticalArrangement = Arrangement.Bottom,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(barHeight)
                            .then(
                                if (active) Modifier.shadow(10.dp, RoundedCornerShape(6.dp), ambientColor = palette.accent.copy(alpha = 0.6f), spotColor = palette.accent.copy(alpha = 0.7f))
                                else Modifier
                            )
                            .background(
                                if (active) palette.accent else palette.subtleBorder,
                                RoundedCornerShape(6.dp)
                            )
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Box(
                        modifier = Modifier.height(26.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Text(
                            text = label,
                            style = TextStyle(
                                fontFamily = OxaniumFontFamily,
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) palette.accent else palette.textSecondary,
                                textAlign = TextAlign.Center
                            ),
                            maxLines = 2
                        )
                    }
                }
            }
        }
    }
}

/** Dual-color Video/Audio stacked breakdown bar. */
@Composable
internal fun FuturisticStackedSizeBar(
    palette: FuturisticPalette,
    videoBytes: Long,
    audioBytes: Long,
    leftLabel: String? = null,
    rightLabel: String? = null,
    centeredSummary: String? = null
) {
    val total = (videoBytes + audioBytes).coerceAtLeast(1L)
    val videoWeight = (videoBytes.toFloat() / total.toFloat()).coerceIn(0.05f, 0.95f)
    Column(modifier = Modifier.fillMaxWidth()) {
        if (videoBytes > 0L && audioBytes > 0L) {
            Row(
                modifier = Modifier.fillMaxWidth().height(4.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(videoWeight)
                        .height(4.dp)
                        .background(palette.accentSecondary, RoundedCornerShape(4.dp))
                )
                Box(
                    modifier = Modifier
                        .weight(1f - videoWeight)
                        .height(4.dp)
                        .background(palette.accent, RoundedCornerShape(4.dp))
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
        }
        if (leftLabel != null || rightLabel != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = leftLabel.orEmpty(),
                    style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 10.5.sp, color = palette.textMuted)
                )
                Text(
                    text = rightLabel.orEmpty(),
                    style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 10.5.sp, color = palette.textMuted)
                )
            }
        } else if (!centeredSummary.isNullOrBlank()) {
            Text(
                text = centeredSummary,
                style = TextStyle(
                    fontFamily = OxaniumFontFamily,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = palette.textMuted,
                    textAlign = TextAlign.Center
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 20-tick futuristic radial gauge matching `channel/Videos.dc.html`. */
@Composable
internal fun FuturisticRadialGauge(
    palette: FuturisticPalette,
    count: Int,
    totalBase: Int,
    caption: String = "to download"
) {
    val ticks = 20
    val litTicks = if (totalBase <= 0 || count <= 0) 0 else ceil((count.toFloat() / totalBase.toFloat()) * ticks).toInt().coerceIn(0, ticks)
    Box(
        modifier = Modifier.size(112.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val innerR = size.minDimension * 0.378f
            val outerR = size.minDimension * 0.469f
            val strokeW = size.minDimension * 0.053f
            for (i in 0 until ticks) {
                val angle = (-90.0 + i * (360.0 / ticks)) * PI / 180.0
                val p1 = Offset(
                    center.x + (cos(angle) * innerR).toFloat(),
                    center.y + (sin(angle) * innerR).toFloat()
                )
                val p2 = Offset(
                    center.x + (cos(angle) * outerR).toFloat(),
                    center.y + (sin(angle) * outerR).toFloat()
                )
                drawLine(
                    color = if (i < litTicks) palette.accent else palette.gaugeInactiveTick,
                    start = p1,
                    end = p2,
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = count.toString(),
                style = oxStyle(34, palette.accent, FontWeight.Bold, 36)
            )
            Text(
                text = caption,
                style = oxStyle(10, palette.textMuted, FontWeight.Normal, 12)
            )
        }
    }
}

/** Outlined floating-label input matching the futuristic designs. */
@Composable
internal fun FuturisticOutlinedField(
    palette: FuturisticPalette,
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    val borderColor = if (isError) palette.error else palette.selectedBorder
    Column(modifier = modifier) {
        Box(modifier = Modifier.fillMaxWidth().padding(top = 7.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .border(1.5.dp, if (enabled) borderColor else palette.subtleBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 13.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = oxStyle(12.5.toInt(), palette.textMuted, FontWeight.Normal, 16),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = oxStyle(13, palette.textPrimary, FontWeight.Normal, 16),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    cursorBrush = Brush.verticalGradient(listOf(palette.accent, palette.accent)),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = label,
                style = oxStyle(11, if (isError) palette.error else palette.textPrimary, FontWeight.Normal, 14),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .offset(x = 10.dp, y = (-7).dp)
                    .background(palette.sheetBg)
                    .padding(horizontal = 5.dp)
            )
        }
        if (!supportingText.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = supportingText,
                style = oxStyle(10, if (isError) palette.error else palette.textMuted, FontWeight.Normal, 13),
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}

/** Custom glowing cyan pill switch matching CSS `input[role=switch]`. */
@Composable
internal fun FuturisticSwitch(
    palette: FuturisticPalette,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val trackBg = if (checked) palette.accent else palette.switchOffBg
    val thumbColor = if (checked) palette.ctaText else palette.switchOffThumb
    Box(
        modifier = Modifier
            .width(40.dp)
            .height(22.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .then(
                if (checked) Modifier.shadow(8.dp, RoundedCornerShape(99.dp), ambientColor = palette.accent.copy(alpha = 0.5f), spotColor = palette.accent.copy(alpha = 0.6f))
                else Modifier
            )
            .clip(RoundedCornerShape(99.dp))
            .background(trackBg)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .background(thumbColor, CircleShape)
        )
    }
}

internal data class FuturisticOptionTileSpec(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    val onCheckedChange: (Boolean) -> Unit
)

/** Shared Options tab: quick folder tiles + custom edit dialog + 2x2 glowing switch tiles. */
@Composable
internal fun FuturisticOptionsTabContent(
    palette: FuturisticPalette,
    selectedFolder: String,
    onFolderSelected: (String) -> Unit,
    tiles: List<FuturisticOptionTileSpec>,
    activeCount: Int
) {
    var showCustomDialog by remember { mutableStateOf(false) }
    var customText by remember(selectedFolder) { mutableStateOf(selectedFolder) }
    val presets = remember {
        listOf(
            "Download/YouDrop" to "Downloads",
            "Music/YouDrop" to "Music",
            "Movies/YouDrop" to "Movies"
        )
    }

    // Download folder selector
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Download folder", style = oxStyle(11, palette.textMuted, FontWeight.Normal, 16))
            Text(
                text = selectedFolder,
                style = oxStyle(11, palette.accent, FontWeight.Bold, 16),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            presets.forEach { (path, label) ->
                val active = selectedFolder == path
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(66.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) palette.selectedBg else palette.cardBg)
                        .border(1.dp, if (active) palette.selectedBorder else palette.cardBorder, RoundedCornerShape(16.dp))
                        .clickable { onFolderSelected(path) },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = if (active) palette.accent else palette.textSecondary,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = label,
                        style = oxStyle(11, if (active) palette.accent else palette.textSecondary, if (active) FontWeight.Bold else FontWeight.Normal, 14)
                    )
                }
            }
            val isCustom = presets.none { it.first == selectedFolder }
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(66.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (isCustom) palette.selectedBg else Color.Transparent)
                    .drawBehind {
                        drawRoundRect(
                            color = if (isCustom) palette.selectedBorder else palette.dashedBorder,
                            style = Stroke(
                                width = 1.dp.toPx(),
                                pathEffect = if (isCustom) null else PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                            ),
                            cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx())
                        )
                    }
                    .clickable { showCustomDialog = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Edit folder",
                    tint = if (isCustom) palette.accent else palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    // Advanced options 2x2 tile grid
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Advanced options", style = oxStyle(11, palette.textMuted, FontWeight.Normal, 16))
            Text("$activeCount active", style = oxStyle(11, palette.accent, FontWeight.Normal, 16))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tiles.chunked(2).forEach { rowTiles ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowTiles.forEach { tile ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(128.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(palette.cardBg)
                                .border(
                                    1.dp,
                                    if (tile.checked) palette.selectedBorder else palette.cardBorder,
                                    RoundedCornerShape(18.dp)
                                )
                                .clickable { tile.onCheckedChange(!tile.checked) }
                                .padding(12.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = tile.icon,
                                    contentDescription = null,
                                    tint = if (tile.checked) palette.accent else palette.textPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                                FuturisticSwitch(
                                    palette = palette,
                                    checked = tile.checked,
                                    onCheckedChange = tile.onCheckedChange
                                )
                            }
                            Column {
                                Text(
                                    text = tile.title,
                                    style = oxStyle(12, palette.textPrimary, FontWeight.Bold, 16),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = tile.subtitle,
                                    style = TextStyle(
                                        fontFamily = OxaniumFontFamily,
                                        fontSize = 10.sp,
                                        lineHeight = 13.sp,
                                        color = palette.textMuted
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    repeat(2 - rowTiles.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }

    if (showCustomDialog) {
        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            containerColor = palette.cardBg,
            title = { Text("Custom Download Folder", style = oxStyle(16, palette.textPrimary, FontWeight.Bold)) },
            text = {
                Column {
                    Text(
                        text = "Enter relative folder path inside public storage (e.g. Download/Podcasts):",
                        style = oxStyle(12, palette.textSecondary, FontWeight.Normal, 16)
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
                        if (trimmed.isNotBlank()) onFolderSelected(trimmed)
                        showCustomDialog = false
                    }
                ) {
                    Text("Save", style = oxStyle(13, palette.accent, FontWeight.Bold))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text("Cancel", style = oxStyle(13, palette.textMuted))
                }
            }
        )
    }
}

/** Maps standard options into the FuturisticOptionsTabContent tile specs. */
internal fun buildStandardOptionTiles(
    isBatch: Boolean,
    hasSponsors: Boolean,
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
): List<FuturisticOptionTileSpec> = buildList {
    add(
        FuturisticOptionTileSpec(
            Icons.Default.ClosedCaption,
            "Embed subtitles",
            "English manual → auto fallback · WebVTT",
            embedSubtitles,
            onToggleEmbedSubtitles
        )
    )
    add(
        FuturisticOptionTileSpec(
            Icons.Default.Description,
            "Save .vtt subtitles",
            "Validated WebVTT sidecar next to media",
            saveSubtitleFile,
            onToggleSaveSubtitleFile
        )
    )
    if (embedSubtitles || saveSubtitleFile) {
        add(
            FuturisticOptionTileSpec(
                Icons.Default.Autorenew,
                "Auto-caption fallback",
                "Use auto captions when manual English is missing",
                writeAutoSubtitles,
                onToggleSubtitleAutoFallback
            )
        )
    }
    add(
        FuturisticOptionTileSpec(
            Icons.Default.Bookmark,
            "Embed chapters",
            "Include chapter markers in file",
            embedChapters,
            onToggleEmbedChapters
        )
    )
    if (isBatch && onToggleNumberPrefix != null) {
        add(
            FuturisticOptionTileSpec(
                Icons.Default.FormatListNumbered,
                "Prefix numbering",
                "Number tracks 01, 02... in playlist order",
                addNumberPrefix,
                onToggleNumberPrefix
            )
        )
    }
    if (!isBatch && hasSponsors && onToggleCutSponsor != null) {
        add(
            FuturisticOptionTileSpec(
                Icons.Default.ContentCut,
                "Cut sponsor segment",
                "Detected in chapter markers",
                cutSponsor,
                onToggleCutSponsor
            )
        )
    }
}

/** Extracts compact episode tag like `E02` / `EP 3102` when present in a video title. */
internal fun extractEpisodeBadge(title: String): String? {
    val m = Regex("""\b(?:EP|Ep|E)\s*\.?\s*(\d{1,5})\b""").find(title) ?: return null
    val num = m.groupValues[1]
    return if (num.length <= 2) "E${num.padStart(2, '0')}" else "EP $num"
}

/** Small dashed-border action button (e.g. `All languages`). */
@Composable
internal fun FuturisticDashedTileButton(
    palette: FuturisticPalette,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(12.dp))
            .drawBehind {
                drawRoundRect(
                    color = palette.dashedBorder,
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    ),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                )
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = oxStyle(11, palette.textPrimary, FontWeight.Normal, 14),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

/** Helper to keep batch audio format strictly between `AAC` and `Opus` (matches designs, per A3). */
internal fun normalizeBatchAudioCodecForHud(codec: String, videoCodec: String): String =
    when (codec.trim().uppercase()) {
        "AAC", "M4A" -> DownloadDefaults.AUDIO_CODEC_AAC
        "OPUS", "WEBM" -> DownloadDefaults.AUDIO_CODEC_OPUS
        else -> if (videoCodec.equals("H.264", ignoreCase = true)) {
            DownloadDefaults.AUDIO_CODEC_AAC
        } else {
            DownloadDefaults.AUDIO_CODEC_OPUS
        }
    }

/** Shared empty/info notice card inside the HUD sheet. */
@Composable
internal fun FuturisticNoticeCard(
    palette: FuturisticPalette,
    text: String
) {
    Surface(
        color = palette.cardBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = TextStyle(fontFamily = OxaniumFontFamily, fontSize = 11.sp, lineHeight = 15.sp, color = palette.textMuted),
            modifier = Modifier.padding(12.dp)
        )
    }
}
