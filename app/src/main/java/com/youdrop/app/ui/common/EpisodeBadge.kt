package com.youdrop.app.ui.common

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.youdrop.app.core.episode.episodeLabelFor

/**
 * PlayMe's episode badge: the blue outlined pill (`S01E04` / `E04` / `Part 2`)
 * copied from PlayMe's `VideoBadgePill` with `BadgeVariant.BLUE`.
 */
@Composable
fun EpisodeBadge(
    title: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val label = remember(title) { episodeLabelFor(title) }
    EpisodeBadgeLabel(label = label, modifier = modifier, compact = compact)
}

/** Episode pill variant that takes an already-parsed label. Blank labels emit nothing. */
@Composable
fun EpisodeBadgeLabel(
    label: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    if (label.isBlank()) return

    val shape = RoundedCornerShape(3.5.dp)
    Box(
        modifier = modifier
            .height(if (compact) 15.dp else 16.dp)
            .clip(shape)
            .border(1.dp, EpisodeBadgeBorderColor, shape)
            .padding(horizontal = if (compact) 4.5.dp else 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = EpisodeBadgeTextColor,
            fontSize = if (compact) 8.5.sp else 9.sp,
            fontWeight = if (compact) FontWeight.Bold else FontWeight.SemiBold,
            lineHeight = 10.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

private val EpisodeBadgeBorderColor = Color(0x666366F1)
private val EpisodeBadgeTextColor = Color(0xFFA5B4FC)
