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
 * Sizing variants for the PlayMe episode pill:
 * - [DEFAULT]: playlist picker rows (16dp / 9sp).
 * - [COMPACT]: queue drawer rows (15dp / 8.5sp).
 * - [CARD]: Downloads tab cards, matching the original 28dp / 12sp quality pills.
 */
enum class EpisodeBadgeStyle {
    DEFAULT,
    COMPACT,
    CARD
}

/**
 * PlayMe's episode badge: the blue outlined pill (`S01E04` / `E04` / `Part 2`)
 * copied from PlayMe's `VideoBadgePill` with `BadgeVariant.BLUE`.
 */
@Composable
fun EpisodeBadge(
    title: String,
    modifier: Modifier = Modifier,
    style: EpisodeBadgeStyle = EpisodeBadgeStyle.DEFAULT
) {
    val label = remember(title) { episodeLabelFor(title) }
    EpisodeBadgeLabel(label = label, modifier = modifier, style = style)
}

/** Episode pill variant that takes an already-parsed label. Blank labels emit nothing. */
@Composable
fun EpisodeBadgeLabel(
    label: String,
    modifier: Modifier = Modifier,
    style: EpisodeBadgeStyle = EpisodeBadgeStyle.DEFAULT
) {
    if (label.isBlank()) return

    val isCompact = style == EpisodeBadgeStyle.COMPACT
    val isCard = style == EpisodeBadgeStyle.CARD
    val shape = RoundedCornerShape(if (isCard) 8.dp else 3.5.dp)
    Box(
        modifier = modifier
            .height(
                when (style) {
                    EpisodeBadgeStyle.DEFAULT -> 16.dp
                    EpisodeBadgeStyle.COMPACT -> 15.dp
                    EpisodeBadgeStyle.CARD -> 28.dp
                }
            )
            .clip(shape)
            .border(1.dp, EpisodeBadgeBorderColor, shape)
            .padding(
                horizontal = when {
                    isCard -> 4.dp
                    isCompact -> 4.5.dp
                    else -> 5.dp
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = EpisodeBadgeTextColor,
            fontSize = when {
                isCard -> 12.sp
                isCompact -> 8.5.sp
                else -> 9.sp
            },
            fontWeight = when {
                isCard -> FontWeight.Medium
                isCompact -> FontWeight.Bold
                else -> FontWeight.SemiBold
            },
            lineHeight = if (isCard) 16.sp else 10.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

private val EpisodeBadgeBorderColor = Color(0x666366F1)
private val EpisodeBadgeTextColor = Color(0xFFA5B4FC)
