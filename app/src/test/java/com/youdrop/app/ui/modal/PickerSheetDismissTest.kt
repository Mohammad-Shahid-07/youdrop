package com.youdrop.app.ui.modal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerSheetDismissTest {

    @Test
    fun topChromeStripIsTheOnlyDismissZone() {
        val headerBottom = 240f
        assertTrue(isInPickerDismissZone(10f, headerBottom))
        assertTrue(isInPickerDismissZone(headerBottom, headerBottom))
        assertFalse(isInPickerDismissZone(headerBottom + 0.1f, headerBottom))
    }

    @Test
    fun unmeasuredZoneNeverMatches() {
        assertFalse(isInPickerDismissZone(Float.NaN, 240f))
        assertFalse(isInPickerDismissZone(10f, Float.NaN))
    }

    @Test
    fun slopMustBeExceededBeforeBlocking() {
        assertFalse(hasPassedPickerDismissSlop(totalX = 0f, totalY = 0f, touchSlop = 8f))
        assertFalse(hasPassedPickerDismissSlop(totalX = 3f, totalY = 7f, touchSlop = 8f))
        assertFalse(hasPassedPickerDismissSlop(totalX = 8f, totalY = 0f, touchSlop = 8f))
    }

    @Test
    fun verticalDragOutsideHeaderCrossesSlop() {
        assertTrue(hasPassedPickerDismissSlop(totalX = 0f, totalY = 8.1f, touchSlop = 8f))
        assertTrue(hasPassedPickerDismissSlop(totalX = 3f, totalY = -80f, touchSlop = 8f))
    }

    @Test
    fun diagonalDragCrossesSlopBeforeEitherAxisAlone() {
        assertTrue(hasPassedPickerDismissSlop(totalX = 6f, totalY = 6f, touchSlop = 8f))
    }
}
