package com.youdrop.app.ui.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsSelectionTest {

    @Test
    fun enterAndSelectActivatesOnlyTheGivenTab() {
        val tabs = MutableList(4) { DownloadsTabSelection() }
        tabs[1] = DownloadsSelection.enterAndSelect(tabs[1], "active-1")

        assertTrue(tabs[1].active)
        assertEquals(setOf("active-1"), tabs[1].selectedIds)
        assertEquals(DownloadsTabSelection(), tabs[0])
        assertEquals(DownloadsTabSelection(), tabs[2])
        assertEquals(DownloadsTabSelection(), tabs[3])
    }

    @Test
    fun toggleAddsAndRemovesIdsWithoutLeavingSelectionMode() {
        var state = DownloadsSelection.enterAndSelect(DownloadsTabSelection(), "a")
        state = DownloadsSelection.toggle(state, "b")
        assertEquals(setOf("a", "b"), state.selectedIds)

        state = DownloadsSelection.toggle(state, "a")
        assertTrue(state.active)
        assertEquals(setOf("b"), state.selectedIds)
    }

    @Test
    fun selectAllAndDeselectAllApplyOnlyToVisibleTabTasks() {
        var state = DownloadsTabSelection()
        state = DownloadsSelection.selectAll(state, listOf("a", "b", "c"))
        assertTrue(state.active)
        assertEquals(setOf("a", "b", "c"), state.selectedIds)
        assertEquals("3/3", DownloadsSelection.countLabel(state, setOf("a", "b", "c")))

        state = DownloadsSelection.deselectAll(state)
        assertTrue(state.active)
        assertEquals(emptySet<String>(), state.selectedIds)
        assertEquals("0/3", DownloadsSelection.countLabel(state, setOf("a", "b", "c")))
    }

    @Test
    fun countLabelMatchesSelectedOverTotalFormat() {
        val visibleIds = (1..22).map { "task-$it" }.toSet()
        val selected = visibleIds.take(12).toSet()
        val state = DownloadsTabSelection(active = true, selectedIds = selected)

        assertEquals("12/22", DownloadsSelection.countLabel(state, visibleIds))
    }

    @Test
    fun pruneDropsStaleIdsButKeepsModeWhileTabStillHasTasks() {
        val state = DownloadsTabSelection(active = true, selectedIds = setOf("a", "b"))
        val pruned = DownloadsSelection.prune(state, setOf("b", "c"))

        assertTrue(pruned.active)
        assertEquals(setOf("b"), pruned.selectedIds)
        assertEquals(setOf("b"), DownloadsSelection.validSelectedIds(state, setOf("b", "c")))
    }

    @Test
    fun pruneExitsSelectionModeWhenTabBecomesEmpty() {
        val state = DownloadsTabSelection(active = true, selectedIds = setOf("a"))
        val pruned = DownloadsSelection.prune(state, emptySet())

        assertFalse(pruned.active)
        assertEquals(emptySet<String>(), pruned.selectedIds)
    }
}
