package com.youdrop.app.core.episode

import java.util.Locale

/**
 * Episode chip text: `S01E04` when both parts are known, `E04` when only the
 * episode is, `Part 2` for split videos, empty when nothing was detected.
 */
fun formatEpisodeLabel(season: Int?, episode: Int?, part: Int?): String = when {
    season != null && episode != null -> "S%02dE%02d".format(Locale.US, season, episode)
    episode != null -> "E%02d".format(Locale.US, episode)
    part != null -> "Part %d".format(Locale.US, part)
    else -> ""
}

/** Episode chip text derived from a video title, empty when no marker is present. */
fun episodeLabelFor(title: String): String {
    val info = EpisodeParser.parse(title)
    return formatEpisodeLabel(info.season, info.episode, info.part)
}
