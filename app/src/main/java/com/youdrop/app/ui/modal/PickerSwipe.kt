package com.youdrop.app.ui.modal

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Adds a horizontal left/right swipe detector without stealing taps, vertical scrolling, or
 * horizontal chip scrolling. Children that consume drag changes (vertical scroll, horizontal
 * scroll rows, drag handles) win automatically because the gesture cancels on consumed changes.
 */
@Composable
internal fun Modifier.pickerHorizontalSwipe(
    enabled: Boolean = true,
    threshold: Dp = 64.dp,
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit
): Modifier {
    val thresholdPx = with(LocalDensity.current) { threshold.toPx() }
    val leftCallback = rememberUpdatedState(onSwipeLeft)
    val rightCallback = rememberUpdatedState(onSwipeRight)
    return this.pointerInput(enabled, thresholdPx) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var totalX = 0f
            var totalY = 0f
            var decided = false
            var horizontal = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                if (change.isConsumed) break
                val delta = change.positionChange()
                if (delta.x == 0f && delta.y == 0f) continue
                totalX += delta.x
                totalY += delta.y
                if (!decided) {
                    val slop = viewConfiguration.touchSlop
                    if (abs(totalX) > slop || abs(totalY) > slop) {
                        decided = true
                        horizontal = abs(totalX) > abs(totalY) * 1.25f
                        if (!horizontal) break
                    }
                }
                if (decided && horizontal) {
                    change.consume()
                    if (totalX >= thresholdPx) {
                        rightCallback.value()
                        break
                    }
                    if (totalX <= -thresholdPx) {
                        leftCallback.value()
                        break
                    }
                }
            }
        }
    }
}
