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
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.ui.theme.AppTheme
import kotlin.math.roundToInt

internal data class ModernPickerPalette(
    val sheetBg: Color,
    val handleColor: Color,
    val fieldsetBorder: Color,
    val fieldsetLabel: Color,
    val mediaTrackBg: Color,
    val mediaSelectedBg: Color,
    val navTrackBg: Color,
    val navSelectedBg: Color,
    val navSelectedBorder: Color,
    val unselectedBg: Color,
    val unselectedBorder: Color,
    val selectedBg: Color,
    val selectedFg: Color,
    val selectedBorder: Color,
    val actionPrimaryBg: Color,
    val actionSecondaryBg: Color,
    val actionSecondaryBorder: Color,
    val statPillBg: Color,
    val cardBg: Color,
    val cardBorder: Color,
    val footerBorder: Color,
    val barAudio: Color,
    val switchOffBg: Color,
    val switchOffThumb: Color,
    val inputBorder: Color,
    val dashedBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val accentText: Color,
    val error: Color
)

@Composable
internal fun rememberModernPickerPalette(): ModernPickerPalette {
    val theme = AppTheme.colors
    val accent = AppTheme.accent
    return remember(theme, accent) {
        val dark = theme.isDark
        val obsidianDark = dark && theme.id == "obsidian"
        ModernPickerPalette(
            sheetBg = if (obsidianDark) Color(0xFF17161B) else theme.sheetBg,
            handleColor = if (obsidianDark) Color(0xFF4A4A54) else theme.dividerColor,
            fieldsetBorder = if (obsidianDark) Color(0xFF3A3A44) else theme.dividerColor,
            fieldsetLabel = if (obsidianDark) Color(0xFFD4D8E1) else theme.textSecondary,
            mediaTrackBg = if (obsidianDark) Color(0xFF0F0F12) else theme.pillTrackBg,
            mediaSelectedBg = accent.color.copy(alpha = if (dark) 0.22f else 0.16f),
            navTrackBg = if (obsidianDark) Color(0xFF1D1C22) else theme.pillTrackBg,
            navSelectedBg = if (obsidianDark) Color(0xFF25242B) else theme.cardBg,
            navSelectedBorder = accent.color.copy(alpha = if (dark) 0.55f else 0.45f),
            // Variation 1: Video resolution boxes share the exact same fill as Audio boxes.
            unselectedBg = if (obsidianDark) Color(0xFF101014) else theme.pillTrackBg,
            unselectedBorder = if (obsidianDark) Color(0xFF1C1C22) else theme.dividerColor,
            // Variation 2: Solid accent pill fill on ALL selected items (resolution, codec, bitrate, language, folder).
            selectedBg = accent.color,
            selectedFg = accent.text,
            selectedBorder = accent.color,
            actionPrimaryBg = accent.color.copy(alpha = if (dark) 0.20f else 0.14f),
            actionSecondaryBg = if (obsidianDark) Color(0xFF1D1C22) else theme.pillBg,
            actionSecondaryBorder = if (obsidianDark) Color(0xFF2C2C34) else theme.dividerColor,
            statPillBg = if (obsidianDark) Color(0xFF222228) else theme.pillBg,
            cardBg = if (obsidianDark) Color(0xFF1D1C22) else theme.cardBg,
            cardBorder = if (obsidianDark) Color(0xFF2C2C34) else theme.dividerColor,
            footerBorder = if (obsidianDark) Color(0xFF2A2A32) else theme.dividerColor,
            barAudio = accent.color.copy(alpha = 0.45f),
            switchOffBg = if (obsidianDark) Color(0xFF34343E) else theme.pillBg,
            switchOffThumb = if (obsidianDark) Color(0xFFC4C4CC) else theme.textMuted,
            inputBorder = accent.color.copy(alpha = if (dark) 0.60f else 0.50f),
            dashedBorder = if (obsidianDark) Color(0xFF4A4A54) else theme.textMuted.copy(alpha = 0.6f),
            textPrimary = if (obsidianDark) Color(0xFFF2F2F5) else theme.textPrimary,
            textSecondary = if (obsidianDark) Color(0xFFD4D8E1) else theme.textSecondary,
            textMuted = if (obsidianDark) Color(0xFFA4A4AE) else theme.textMuted,
            accent = accent.color,
            accentText = accent.text,
            error = theme.errorRed
        )
    }
}

/** Shared sheet chrome matching `Playlist_panel_app_theme-project.zip`. */
@Composable
internal fun ModernSheetShell(
    palette: ModernPickerPalette,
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
    val dismissZone = LocalPickerDismissZone.current
    val activeMediaIndex by remember {
        derivedStateOf { mediaPagerState.offset.roundToInt().coerceIn(0, 1) }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(palette.sheetBg, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
            .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
    ) {
        // Drag handle
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .background(palette.handleColor, RoundedCornerShape(4.dp))
            )
        }

        // Header: Title + subtitle + Video | Audio capsule. This strip above the Format/Options tabs
        // is also the only area where a vertical pull-down drags the sheet closed.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pickerDismissZone(dismissZone)
                .slidingPagerDrag(state = mediaPagerState, enabled = mediaSwitchEnabled)
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = title,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary,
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
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .width(124.dp)
                        .background(palette.mediaTrackBg, RoundedCornerShape(99.dp))
                        .padding(2.dp)
                ) {
                    val itemWidth = maxWidth / 2
                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                translationX = mediaPagerState.offset.coerceIn(0f, 1f) * size.width
                            }
                            .width(itemWidth)
                            .height(32.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(palette.mediaSelectedBg)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().height(32.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(false to "Video", true to "Audio").forEach { (audio, label) ->
                            val active = activeMediaIndex == (if (audio) 1 else 0)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .clickable(enabled = mediaSwitchEnabled) {
                                        mediaPagerState.selectPage(if (audio) 1 else 0)
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) palette.accent else palette.textMuted
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Segmented section nav (Format | [Playlist · N] | Options · N) with sliding indicator
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .slidingPagerDrag(state = sectionPagerState, enabled = navTabs.size > 1)
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .background(palette.navTrackBg, RoundedCornerShape(16.dp))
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
                    .height(36.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(palette.navSelectedBg)
                    .border(1.dp, palette.navSelectedBorder, RoundedCornerShape(13.dp))
            )
            Row(
                modifier = Modifier.fillMaxWidth().height(36.dp),
                horizontalArrangement = Arrangement.spacedBy(gap)
            ) {
                navTabs.forEachIndexed { idx, label ->
                    val active = idx == nearestPage
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .clickable { sectionPagerState.selectPage(idx) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (active) palette.accent else palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Sliding body: Video/Audio media pages wrap section pages; each page preserves scroll state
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
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    content(mediaIsAudio, pageIndex)
                }
            }
        }

        // Sticky footer CTA
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawLine(
                        color = palette.footerBorder,
                        start = Offset(0f, 0f),
                        end = Offset(size.width, 0f),
                        strokeWidth = 1.dp.toPx()
                    )
                }
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp)
        ) {
            val bg = when {
                !ctaEnabled -> palette.cardBorder
                ctaDanger -> Color(0xFFD32F2F)
                else -> palette.accent
            }
            val fg = when {
                !ctaEnabled -> palette.textMuted
                ctaDanger -> Color.White
                else -> palette.accentText
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(55.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(bg)
                    .clickable(enabled = ctaEnabled, onClick = onCtaClick)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ctaTitle,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (ctaSubtitle.isNotBlank()) {
                        Text(
                            text = ctaSubtitle,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = fg.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

/** Outlined fieldset container with floating label across the top border. */
@Composable
internal fun ModernFieldsetBox(
    palette: ModernPickerPalette,
    label: String,
    trailingText: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Box(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, palette.fieldsetBorder, RoundedCornerShape(18.dp))
                .padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 8.dp),
            content = content
        )
        Text(
            text = label,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            color = palette.fieldsetLabel,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = 12.dp, y = (-8).dp)
                .background(palette.sheetBg)
                .padding(horizontal = 6.dp)
        )
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                fontSize = 10.5.sp,
                lineHeight = 15.sp,
                color = palette.textMuted,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-12).dp, y = (-8).dp)
                    .background(palette.sheetBg)
                    .padding(horizontal = 6.dp)
            )
        }
    }
}

/** Tile used uniformly for Video resolution, Video codec variants, and Audio quality boxes. */
@Composable
internal fun ModernSelectionTile(
    palette: ModernPickerPalette,
    title: String,
    subtitle: String? = null,
    isSelected: Boolean,
    enabled: Boolean = true,
    height: Dp = 54.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (isSelected) palette.selectedBg else palette.unselectedBg
    val border = if (isSelected) palette.selectedBorder else palette.unselectedBorder
    val fg = if (isSelected) palette.selectedFg else palette.textPrimary
    val sub = if (isSelected) palette.selectedFg.copy(alpha = 0.88f) else palette.textMuted

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            fontSize = 13.5.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                color = sub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Selection pill for Video codec, Audio codec, Audio language, and Folder presets (solid accent when selected!). */
@Composable
internal fun ModernSelectionChip(
    palette: ModernPickerPalette,
    label: String,
    isSelected: Boolean,
    showDot: Boolean = false,
    enabled: Boolean = true,
    height: Dp = 42.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (isSelected) palette.selectedBg else palette.unselectedBg
    val border = if (isSelected) palette.selectedBorder else palette.unselectedBorder
    val fg = if (isSelected) palette.selectedFg else palette.textPrimary
    val display = if (isSelected && showDot) "● $label" else label

    Box(
        modifier = modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = display,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun ModernDashedChip(
    palette: ModernPickerPalette,
    label: String,
    height: Dp = 42.dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.unselectedBg)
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
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

/** Dual-color Video/Audio stacked progress bar + centered breakdown line. */
@Composable
internal fun ModernStackedSizeBar(
    palette: ModernPickerPalette,
    videoBytes: Long,
    audioBytes: Long,
    summary: String
) {
    val total = (videoBytes + audioBytes).coerceAtLeast(1L)
    val videoWeight = (videoBytes.toFloat() / total.toFloat()).coerceIn(0.05f, 0.95f)
    Column(modifier = Modifier.fillMaxWidth()) {
        if (videoBytes > 0L && audioBytes > 0L) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(videoWeight)
                        .height(5.dp)
                        .background(palette.accent, RoundedCornerShape(4.dp))
                )
                Box(
                    modifier = Modifier
                        .weight(1f - videoWeight)
                        .height(5.dp)
                        .background(palette.barAudio, RoundedCornerShape(4.dp))
                )
            }
            Spacer(modifier = Modifier.height(7.dp))
        }
        Text(
            text = summary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = palette.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Variation 3: Smooth solid circular completion ring (replaces the lined/ticked radial circle).
 * Fills proportionally to `count / totalBase` with rounded arc caps.
 */
@Composable
internal fun ModernCompletionRing(
    palette: ModernPickerPalette,
    count: Int,
    totalBase: Int,
    caption: String = "to download"
) {
    val fraction = if (totalBase <= 0 || count <= 0) 0f else (count.toFloat() / totalBase.toFloat()).coerceIn(0f, 1f)
    Box(
        modifier = Modifier.size(112.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(6.dp)) {
            val strokeWidth = 9.dp.toPx()
            val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round)
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)
            drawArc(
                color = palette.fieldsetBorder,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = stroke
            )
            if (fraction > 0f) {
                drawArc(
                    color = palette.accent,
                    startAngle = -90f,
                    sweepAngle = fraction * 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = stroke
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = count.toString(),
                fontSize = 30.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Bold,
                color = palette.accent
            )
            Text(
                text = caption,
                fontSize = 10.sp,
                color = palette.textMuted
            )
        }
    }
}

@Composable
internal fun ModernOutlinedField(
    palette: ModernPickerPalette,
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
    val borderColor = if (isError) palette.error else palette.inputBorder
    Column(modifier = modifier) {
        Box(modifier = Modifier.fillMaxWidth().padding(top = 7.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .border(1.dp, if (enabled) borderColor else palette.unselectedBorder, RoundedCornerShape(14.dp))
                    .padding(horizontal = 13.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 12.5.sp,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp, color = palette.textPrimary),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = label,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                color = if (isError) palette.error else palette.fieldsetLabel,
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
                fontSize = 10.sp,
                lineHeight = 13.sp,
                color = if (isError) palette.error else palette.textMuted,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}

@Composable
internal fun ModernSwitch(
    palette: ModernPickerPalette,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .width(40.dp)
            .height(22.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(99.dp))
            .background(if (checked) palette.accent else palette.switchOffBg)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .background(if (checked) palette.accentText else palette.switchOffThumb, CircleShape)
        )
    }
}

@Composable
internal fun ModernOptionsTabContent(
    palette: ModernPickerPalette,
    selectedFolder: String,
    onFolderSelected: (String) -> Unit,
    tiles: List<PickerOptionTile>,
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

    ModernFieldsetBox(palette = palette, label = "Download Folder") {
        Text(
            text = selectedFolder,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = palette.accent,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            presets.forEach { (path, label) ->
                ModernSelectionChip(
                    palette = palette,
                    label = label,
                    isSelected = selectedFolder == path,
                    height = 44.dp,
                    onClick = { onFolderSelected(path) },
                    modifier = Modifier.weight(1f)
                )
            }
            val isCustom = presets.none { it.first == selectedFolder }
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isCustom) palette.selectedBg else palette.statPillBg)
                    .clickable { showCustomDialog = true },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Edit folder",
                    tint = if (isCustom) palette.selectedFg else palette.fieldsetLabel,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    ModernFieldsetBox(
        palette = palette,
        label = "Advanced Options · $activeCount active"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            tiles.chunked(2).forEach { rowTiles ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowTiles.forEach { tile ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(122.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.cardBg)
                                .border(
                                    1.dp,
                                    if (tile.checked) palette.accent else palette.cardBorder,
                                    RoundedCornerShape(16.dp)
                                )
                                .clickable { tile.onCheckedChange(!tile.checked) }
                                .padding(11.dp),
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
                                    modifier = Modifier.size(22.dp)
                                )
                                ModernSwitch(
                                    palette = palette,
                                    checked = tile.checked,
                                    onCheckedChange = tile.onCheckedChange
                                )
                            }
                            Column {
                                Text(
                                    text = tile.title,
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = tile.subtitle,
                                    fontSize = 10.5.sp,
                                    lineHeight = 13.sp,
                                    color = palette.textMuted,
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
            title = { Text("Custom Download Folder", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
            text = {
                Column {
                    Text(
                        text = "Enter relative folder path inside public storage (e.g. Download/Podcasts):",
                        fontSize = 12.sp,
                        color = palette.textMuted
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
                    Text("Save", color = palette.accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) {
                    Text("Cancel", color = palette.textMuted)
                }
            }
        )
    }
}

@Composable
internal fun ModernNoticeCard(
    palette: ModernPickerPalette,
    text: String
) {
    Surface(
        color = palette.cardBg,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, palette.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = palette.textMuted,
            modifier = Modifier.padding(12.dp)
        )
    }
}
