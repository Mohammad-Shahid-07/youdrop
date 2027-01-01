package com.youdrop.app.ui.modal

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Velocity

/**
 * Window-space bounds of the single area that is allowed to drag a picker sheet down to dismiss:
 * the top chrome above the Format/Options tabs (drag handle + title/subtitle + Video | Audio
 * switch). Only the bottom edge is stored because the whole strip from the top of the sheet down
 * to this line is dismissable, full width.
 */
internal class PickerDismissZone {
    var bottomInWindow: Float = Float.NaN
}

internal val LocalPickerDismissZone = compositionLocalOf { PickerDismissZone() }

@Composable
internal fun rememberPickerDismissZone(): PickerDismissZone = remember { PickerDismissZone() }

/** Marks the bottom of the top chrome that may drag the sheet down to dismiss. */
internal fun Modifier.pickerDismissZone(zone: PickerDismissZone): Modifier =
    this.onGloballyPositioned { coordinates ->
        zone.bottomInWindow = coordinates.boundsInWindow().bottom
    }

private class PickerSheetGateState {
    var originYInWindow: Float = Float.NaN
}

/**
 * Picker sheet gesture gate:
 * - Scrollable content may never drag/dismiss the parent ModalBottomSheet. The root nested scroll
 *   connection swallows leftover vertical scroll/fling after the inner scrollable has consumed
 *   what it can, before the sheet's own nested scroll connection sees it.
 * - Any raw drag outside [PickerDismissZone] (content, section tabs, footer CTA) is consumed on
 *   the Main pointer pass before the sheet's built-in draggable can start. Drags that begin inside
 *   the dismiss zone are left alone so the sheet's native drag-follow dismissal works. Consuming
 *   is deferred past touch slop so taps, long presses, horizontal paging, and nested drag handles
 *   keep working untouched.
 * - Scrim taps and system back are untouched and keep closing the sheet.
 */
@Composable
internal fun Modifier.pickerSheetDismissGate(zone: PickerDismissZone): Modifier {
    val gate = remember { PickerSheetGateState() }
    return this
        .onGloballyPositioned { coordinates ->
            gate.originYInWindow = coordinates.positionInWindow().y
        }
        .nestedScroll(PickerSheetNestedScrollBlocker)
        .pointerInput(zone) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val downWindowY = gate.originYInWindow + down.position.y
                if (isInPickerDismissZone(downWindowY, zone.bottomInWindow)) {
                    // Header area: let ModalBottomSheet's own vertical drag handle dismissal.
                    return@awaitEachGesture
                }
                var totalX = 0f
                var totalY = 0f
                var blocking = false
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    // positionChange() is zero for changes already consumed by a child. This lets
                    // nested scrollables and drag handles claim the gesture first, while keeping
                    // the gate armed for leftover movement (e.g. a scroll hitting its top edge).
                    val delta = change.positionChange()
                    if (!blocking) {
                        totalX += delta.x
                        totalY += delta.y
                        if (hasPassedPickerDismissSlop(totalX, totalY, viewConfiguration.touchSlop)) {
                            blocking = true
                        }
                    }
                    if (blocking && !change.isConsumed) {
                        change.consume()
                    }
                }
            }
        }
}

private object PickerSheetNestedScrollBlocker : NestedScrollConnection {
    override fun onPostScroll(
        consumed: Offset,
        available: Offset,
        source: NestedScrollSource
    ): Offset {
        // The child scrollable already consumed what it could; swallow the rest so the sheet's
        // ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection never drags the sheet.
        return Offset(0f, available.y)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        // Swallow leftover vertical fling velocity so the sheet cannot settle to Hidden.
        return Velocity(0f, available.y)
    }
}

internal fun isInPickerDismissZone(
    downWindowY: Float,
    dismissBottomInWindow: Float
): Boolean {
    if (downWindowY.isNaN() || dismissBottomInWindow.isNaN()) return false
    return downWindowY <= dismissBottomInWindow
}

internal fun hasPassedPickerDismissSlop(
    totalX: Float,
    totalY: Float,
    touchSlop: Float
): Boolean = totalX * totalX + totalY * totalY > touchSlop * touchSlop
