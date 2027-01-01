package com.youdrop.app.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppThemeRegistryTest {

    @Test
    fun themesExposeUniqueIdsAndPreserveLegacyFuturisticId() {
        assertEquals(10, AppThemes.ALL.size)
        assertEquals(AppThemes.ALL.size, AppThemes.ALL.map { it.id }.distinct().size)
        assertEquals(AppThemes.ALL.size, AppThemes.ALL.map { it.name }.distinct().size)
        assertTrue(AppThemes.ALL.any { it.id == "futuristic" && it.name == "Cyan" })
        assertEquals(AppThemes.Cyan, AppThemes.fromId("futuristic"))
        assertEquals(AppThemes.Cyan, AppThemes.fromId("FUTURISTIC"))
    }

    @Test
    fun accentSwatchesExposeUniqueIdsAndResolveNewTones() {
        assertEquals(14, AccentSwatches.ALL.size)
        assertEquals(AccentSwatches.ALL.size, AccentSwatches.ALL.map { it.id }.distinct().size)
        assertEquals(AccentSwatches.ALL.size, AccentSwatches.ALL.map { it.label }.distinct().size)
        assertEquals(AccentSwatches.Teal, AccentSwatches.fromId("teal"))
        assertEquals(AccentSwatches.Blue, AccentSwatches.fromId("BLUE"))
        assertEquals(AccentSwatches.Indigo, AccentSwatches.fromId("indigo"))
        assertEquals(AccentSwatches.Violet, AccentSwatches.fromId("violet"))
        assertEquals(AccentSwatches.Magenta, AccentSwatches.fromId("magenta"))
        assertEquals(AccentSwatches.Amber, AccentSwatches.fromId("amber"))
        assertEquals(AccentSwatches.Slate, AccentSwatches.fromId("slate"))
        assertNotEquals(AccentSwatches.Sky, AccentSwatches.fromId("teal"))
    }
}
