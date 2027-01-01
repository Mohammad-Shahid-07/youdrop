package com.youdrop.app.ui.modal

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Snap target for a drag-following tab pager. Without a fling, the page that is more than half
 * visible wins; a fast horizontal fling advances one page in the fling direction.
 */
internal fun resolveSlidingPagerTarget(
    offset: Float,
    velocityX: Float,
    pageCount: Int,
    flingThresholdPxPerSec: Float = 900f
): Int {
    val maxPage = (pageCount - 1).coerceAtLeast(0)
    val clamped = offset.coerceIn(0f, maxPage.toFloat())
    return when {
        velocityX <= -flingThresholdPxPerSec -> (floor(clamped).toInt() + 1).coerceIn(0, maxPage)
        velocityX >= flingThresholdPxPerSec -> (ceil(clamped).toInt() - 1).coerceIn(0, maxPage)
        else -> clamped.roundToInt().coerceIn(0, maxPage)
    }
}

/**
 * Converts the unbounded drag position into the displayed page offset. Dragging past the
 * first/last page is damped (rubber-band) so the edge still feels responsive without running
 * away, while reversing the finger returns to the edge at full speed because the raw drag
 * position is tracked separately by [SlidingTabPagerState].
 */
internal fun dampSlidingPagerOffset(
    rawOffset: Float,
    pageCount: Int
): Float {
    if (pageCount <= 1) return 0f
    val maxPage = (pageCount - 1).toFloat()
    return when {
        rawOffset < 0f -> rawOffset * 0.25f
        rawOffset > maxPage -> maxPage + (rawOffset - maxPage) * 0.25f
        else -> rawOffset
    }
}

@Stable
internal class SlidingTabPagerState(
    initialPage: Int,
    initialPageCount: Int
) {
    var pageCount by mutableIntStateOf(initialPageCount.coerceAtLeast(1))
        private set

    var selectedPage by mutableIntStateOf(
        initialPage.coerceIn(0, (initialPageCount - 1).coerceAtLeast(0))
    )
        private set

    /** Continuous page position; `0.5` means page 0 and page 1 are each half visible. */
    var offset by mutableFloatStateOf(selectedPage.toFloat())
        private set

    var isDragging by mutableStateOf(false)
        private set

    internal var pageWidthPx: Float = 1f
    internal var onPageSelected: ((Int) -> Unit)? = null
    private var scope: CoroutineScope? = null
    private var animationJob: Job? = null
    private var dragRawOffset: Float = 0f

    internal fun attach(scope: CoroutineScope, onPageSelected: (Int) -> Unit) {
        this.scope = scope
        this.onPageSelected = onPageSelected
    }

    /** Keeps the pager in sync when the selected tab changes from outside a tap/swipe. */
    internal fun sync(page: Int, count: Int) {
        val newCount = count.coerceAtLeast(1)
        if (newCount != pageCount) {
            pageCount = newCount
            if (selectedPage > newCount - 1) {
                selectedPage = newCount - 1
            }
            offset = offset.coerceIn(0f, (newCount - 1).toFloat())
        }
        val target = page.coerceIn(0, newCount - 1)
        if (target != selectedPage) {
            isDragging = false
            selectedPage = target
            animateTo(target)
        }
    }

    fun selectPage(page: Int) {
        val target = page.coerceIn(0, pageCount - 1)
        isDragging = false
        if (target != selectedPage) {
            selectedPage = target
            onPageSelected?.invoke(target)
        }
        animateTo(target)
    }

    internal fun beginDrag() {
        animationJob?.cancel()
        dragRawOffset = offset
        isDragging = true
    }

    internal fun dragBy(deltaX: Float) {
        if (!isDragging || pageCount <= 1) return
        val width = pageWidthPx.coerceAtLeast(1f)
        dragRawOffset -= deltaX / width
        offset = dampSlidingPagerOffset(dragRawOffset, pageCount)
    }

    internal fun endDrag(velocityX: Float) {
        if (!isDragging) return
        isDragging = false
        val target = resolveSlidingPagerTarget(offset, velocityX, pageCount)
        if (target != selectedPage) {
            selectedPage = target
            onPageSelected?.invoke(target)
        }
        animateTo(target)
    }

    internal fun cancelDrag() {
        if (!isDragging) return
        isDragging = false
        animateTo(selectedPage)
    }

    private fun animateTo(target: Int) {
        animationJob?.cancel()
        val targetValue = target.toFloat()
        if (offset == targetValue) return
        val sc = scope
        if (sc == null) {
            offset = targetValue
            return
        }
        animationJob = sc.launch {
            animate(
                initialValue = offset,
                targetValue = targetValue,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
            ) { value, _ ->
                offset = value
            }
            offset = targetValue
        }
    }
}

@Composable
internal fun rememberSlidingTabPagerState(
    selectedPage: Int,
    pageCount: Int,
    onPageSelected: (Int) -> Unit
): SlidingTabPagerState {
    val scope = rememberCoroutineScope()
    val state = remember { SlidingTabPagerState(selectedPage, pageCount) }
    state.attach(scope, onPageSelected)
    val safePage = selectedPage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    LaunchedEffect(safePage, pageCount) {
        state.sync(safePage, pageCount)
    }
    return state
}

/**
 * Horizontal pager that keeps every page composed, lays them out side by side and sizes itself to
 * the tallest page so switching tabs never changes the sheet height. Dragging moves both pages
 * continuously under the finger; releasing snaps to the more-visible page (or advances on fling).
 */
@Composable
internal fun SlidingTabPager(
    state: SlidingTabPagerState,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    pageContent: @Composable (Int) -> Unit
) {
    val count = state.pageCount
    Layout(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { state.pageWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .then(
                if (userScrollEnabled) {
                    Modifier.slidingPagerDrag(state, enabled = count > 1)
                } else {
                    Modifier
                }
            ),
        content = {
            for (index in 0 until count) {
                key(index) {
                    // A page can emit multiple siblings (grid + chip rows + summary). Column keeps
                    // them vertically stacked instead of letting Box overlap them on top of each other.
                    Column(
                        modifier = Modifier.graphicsLayer {
                            translationX = (index - state.offset) * size.width
                        }
                    ) {
                        pageContent(index)
                    }
                }
            }
        }
    ) { measurables, constraints ->
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
        val pageConstraints = Constraints(
            minWidth = width,
            maxWidth = width,
            minHeight = 0,
            maxHeight = constraints.maxHeight
        )
        val placeables = measurables.map { it.measure(pageConstraints) }
        val contentHeight = placeables.maxOfOrNull { it.height } ?: 0
        val layoutHeight = contentHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        val layoutWidth = width.coerceIn(constraints.minWidth, constraints.maxWidth)
        layout(layoutWidth, layoutHeight) {
            placeables.forEach { placeable ->
                placeable.placeRelative(x = 0, y = 0)
            }
        }
    }
}

/**
 * Drags a [SlidingTabPagerState] horizontally without stealing taps, vertical scrolling, or
 * horizontal chip scrolling. Children that consume drag changes (vertical scroll, horizontal
 * scroll rows, drag handles) win automatically because the gesture cancels on consumed changes.
 */
@Composable
internal fun Modifier.slidingPagerDrag(
    state: SlidingTabPagerState,
    enabled: Boolean = true
): Modifier {
    return this.pointerInput(state, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var totalX = 0f
            var totalY = 0f
            var decided = false
            var dragging = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    tracker.addPosition(change.uptimeMillis, change.position)
                    if (!change.pressed) break
                    if (change.isConsumed) {
                        if (dragging) {
                            dragging = false
                            state.cancelDrag()
                        }
                        break
                    }
                    val delta = change.positionChange()
                    if (delta.x == 0f && delta.y == 0f) continue
                    totalX += delta.x
                    totalY += delta.y
                    if (!decided) {
                        val slop = viewConfiguration.touchSlop
                        if (abs(totalX) > slop || abs(totalY) > slop) {
                            decided = true
                            if (abs(totalX) > abs(totalY) * 1.15f && state.pageCount > 1) {
                                dragging = true
                                state.beginDrag()
                                state.dragBy(totalX)
                                change.consume()
                            } else {
                                break
                            }
                        }
                    } else if (dragging) {
                        state.dragBy(delta.x)
                        change.consume()
                    }
                }
                if (dragging) {
                    dragging = false
                    val velocityX = tracker.calculateVelocity().x
                    state.endDrag(velocityX)
                }
            } finally {
                if (dragging) {
                    state.cancelDrag()
                }
            }
        }
    }
}
