package com.youdrop.app.ui.modal

import org.junit.Assert.assertEquals
import org.junit.Test

class SlidingTabPagerTest {

    @Test
    fun `without fling the more visible page wins`() {
        assertEquals(0, resolveSlidingPagerTarget(offset = 0.2f, velocityX = 0f, pageCount = 2))
        assertEquals(1, resolveSlidingPagerTarget(offset = 0.8f, velocityX = 0f, pageCount = 2))
        assertEquals(1, resolveSlidingPagerTarget(offset = 0.5f, velocityX = 0f, pageCount = 2))
        assertEquals(2, resolveSlidingPagerTarget(offset = 1.6f, velocityX = 0f, pageCount = 3))
        assertEquals(1, resolveSlidingPagerTarget(offset = 1.4f, velocityX = 0f, pageCount = 3))
    }

    @Test
    fun `fast left fling advances one page`() {
        assertEquals(1, resolveSlidingPagerTarget(offset = 0.1f, velocityX = -1200f, pageCount = 2))
        assertEquals(2, resolveSlidingPagerTarget(offset = 1.1f, velocityX = -1200f, pageCount = 3))
    }

    @Test
    fun `fast right fling retreats one page`() {
        assertEquals(0, resolveSlidingPagerTarget(offset = 0.9f, velocityX = 1200f, pageCount = 2))
        assertEquals(1, resolveSlidingPagerTarget(offset = 1.9f, velocityX = 1200f, pageCount = 3))
    }

    @Test
    fun `fling clamps at the first and last page`() {
        assertEquals(0, resolveSlidingPagerTarget(offset = 0f, velocityX = 2000f, pageCount = 2))
        assertEquals(1, resolveSlidingPagerTarget(offset = 1f, velocityX = -2000f, pageCount = 2))
    }

    @Test
    fun `slow drag below fling threshold uses visibility`() {
        assertEquals(0, resolveSlidingPagerTarget(offset = 0.3f, velocityX = -400f, pageCount = 2))
        assertEquals(1, resolveSlidingPagerTarget(offset = 0.7f, velocityX = -400f, pageCount = 2))
    }

    @Test
    fun `overdrag is damped past the first and last page`() {
        assertEquals(-0.125f, dampSlidingPagerOffset(rawOffset = -0.5f, pageCount = 2))
        assertEquals(1.125f, dampSlidingPagerOffset(rawOffset = 1.5f, pageCount = 2))
        assertEquals(0.5f, dampSlidingPagerOffset(rawOffset = 0.5f, pageCount = 2))
        assertEquals(0f, dampSlidingPagerOffset(rawOffset = 0.5f, pageCount = 1))
    }

    @Test
    fun `drag follows finger and reversing from overdrag returns to edge at full speed`() {
        val state = SlidingTabPagerState(initialPage = 0, initialPageCount = 2)
        state.pageWidthPx = 1000f
        state.beginDrag()
        state.dragBy(500f)
        assertEquals(-0.125f, state.offset, 0.0001f)
        state.dragBy(-500f)
        assertEquals(0f, state.offset, 0.0001f)
        state.dragBy(-500f)
        assertEquals(0.5f, state.offset, 0.0001f)
    }

    @Test
    fun `release selects the more visible page and notifies once`() {
        val state = SlidingTabPagerState(initialPage = 0, initialPageCount = 2)
        val selected = mutableListOf<Int>()
        state.onPageSelected = { selected += it }
        state.pageWidthPx = 1000f
        state.beginDrag()
        state.dragBy(-600f)
        assertEquals(0.6f, state.offset, 0.0001f)
        state.endDrag(velocityX = 0f)
        assertEquals(1, state.selectedPage)
        assertEquals(1f, state.offset, 0.0001f)
        assertEquals(listOf(1), selected)
    }

    @Test
    fun `cancelled drag snaps back to the previously selected page`() {
        val state = SlidingTabPagerState(initialPage = 0, initialPageCount = 2)
        state.pageWidthPx = 1000f
        state.beginDrag()
        state.dragBy(-700f)
        state.cancelDrag()
        assertEquals(0, state.selectedPage)
        assertEquals(0f, state.offset, 0.0001f)
    }
}
