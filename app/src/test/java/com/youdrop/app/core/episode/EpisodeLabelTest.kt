package com.youdrop.app.core.episode

import org.junit.Assert.assertEquals
import org.junit.Test

class EpisodeLabelTest {

    @Test
    fun formatsSeasonAndEpisode() {
        assertEquals("S01E04", episodeLabelFor("VisionQuest S01E04 Theseus"))
        assertEquals("S02E13", episodeLabelFor("Show 2x13 - Finale"))
    }

    @Test
    fun formatsEpisodeOnly() {
        assertEquals("E05", episodeLabelFor("Series Name Episode 5"))
        assertEquals("E07", episodeLabelFor("Series Name EP 07"))
        assertEquals("E03", episodeLabelFor("Series Name E3"))
    }

    @Test
    fun formatsPartOnly() {
        assertEquals("Part 2", episodeLabelFor("Movie Name Part 2"))
    }

    @Test
    fun parsesBracketPrefix() {
        assertEquals("S01E13", episodeLabelFor("[01-13] Show [720p]"))
    }

    @Test
    fun parsesEpisodeMarkerWithStreamQualityTags() {
        assertEquals("S01E04", episodeLabelFor("VisionQuest S01E04 Theseus 360p AV1 65k Opus"))
    }

    @Test
    fun ignoresGradeLabelsAndOrdinaryTitles() {
        assertEquals("", episodeLabelFor("Maths Class 10"))
        assertEquals("", episodeLabelFor("How to Cook Pasta"))
        assertEquals("", episodeLabelFor("Daily Vlog"))
    }
}
