package com.youdrop.app.ui.modal

import com.youdrop.app.core.database.QueuedTaskMarker
import com.youdrop.app.core.database.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelDownloaderStateTest {

    private fun item(id: String, index: Int, duration: Long = 120L) =
        ChannelListVideoItem(
            videoId = id,
            url = "https://www.youtube.com/watch?v=$id",
            index = index,
            title = "Video $id",
            durationSeconds = duration,
            thumbnailUrl = ""
        )

    private fun marker(id: String) =
        QueuedTaskMarker(
            url = "https://www.youtube.com/watch?v=$id",
            videoId = id,
            title = "Video $id",
            status = TaskStatus.PENDING,
            createdAt = 1L
        )

    @Test
    fun alreadyQueuedVideosAreUnselectedAndSkippedByDefault() {
        val items = listOf(item("a", 1), item("b", 2), item("c", 3))
        val state = ChannelDownloaderState(
            items = items,
            queuedMarkersByVid = mapOf("b" to marker("b"))
        )

        assertTrue(state.isPicked(items[0]))
        assertFalse(state.isPicked(items[1]))
        assertTrue(state.isPicked(items[2]))
        assertEquals(listOf("a", "c"), state.selectedItems().map { it.videoId })
        assertEquals(listOf("a", "c"), state.toDownloadItems().map { it.videoId })
        assertEquals(listOf("b"), state.skippedQueuedItems().map { it.videoId })
        assertEquals(1, state.queuedInRangeCount())
        assertEquals(1, state.skippedCountInSelection())
    }

    @Test
    fun explicitlyReselectingQueuedVideoMakesItDownloadable() {
        val items = listOf(item("a", 1), item("b", 2), item("c", 3))
        val state = ChannelDownloaderState(
            items = items,
            queuedMarkersByVid = mapOf("b" to marker("b")),
            forcedIds = setOf("b")
        )

        assertTrue(state.isPicked(items[1]))
        assertEquals(listOf("a", "b", "c"), state.selectedItems().map { it.videoId })
        assertEquals(listOf("a", "b", "c"), state.toDownloadItems().map { it.videoId })
        assertTrue(state.skippedQueuedItems().isEmpty())
        assertEquals(1, state.queuedInRangeCount())
    }

    @Test
    fun disablingSkipAlreadyQueuedSelectsQueuedVideosNormally() {
        val items = listOf(item("a", 1), item("b", 2))
        val state = ChannelDownloaderState(
            items = items,
            skipAlreadyQueued = false,
            queuedMarkersByVid = mapOf("b" to marker("b"))
        )

        assertTrue(state.isPicked(items[1]))
        assertEquals(listOf("a", "b"), state.toDownloadItems().map { it.videoId })
        assertTrue(state.skippedQueuedItems().isEmpty())
        assertEquals(1, state.queuedInRangeCount())
    }

    @Test
    fun queuedVideoOutsideDurationFilterStaysSkippedUntilForced() {
        val items = listOf(item("a", 1, duration = 60L), item("b", 2, duration = 600L))
        val base = ChannelDownloaderState(
            items = items,
            maxMinutesText = "5",
            queuedMarkersByVid = mapOf("b" to marker("b"))
        )

        assertTrue(base.isOutsideDuration(items[1]))
        assertFalse(base.isPicked(items[1]))
        assertEquals(listOf("a"), base.toDownloadItems().map { it.videoId })
        assertTrue(base.skippedQueuedItems().isEmpty())

        val forced = base.copy(forcedIds = setOf("b"))
        assertTrue(forced.isPicked(items[1]))
        assertEquals(listOf("a", "b"), forced.toDownloadItems().map { it.videoId })
    }

    @Test
    fun autoLoadWholeListIsOnByDefault() {
        assertTrue(ChannelDownloaderState().autoScroll)
        assertTrue(ChannelDownloaderState().skipAlreadyQueued)
    }

    @Test
    fun queueConfirmationMessagesReflectOutcome() {
        assertEquals(
            "Queued 3 videos",
            channelQueueConfirmationMessage(3, 0, isRequeue = false, isAudioOnly = false)
        )
        assertEquals(
            "Queued 2 · skipped 1 (already queued)",
            channelQueueConfirmationMessage(2, 1, isRequeue = false, isAudioOnly = false)
        )
        assertEquals(
            "All 2 selected videos are already queued or completed",
            channelQueueConfirmationMessage(0, 2, isRequeue = false, isAudioOnly = false)
        )
        assertEquals(
            "Re-queued 2 skipped videos",
            channelQueueConfirmationMessage(2, 0, isRequeue = true, isAudioOnly = false)
        )
        assertEquals(
            "Queued 1 track",
            channelQueueConfirmationMessage(1, 0, isRequeue = false, isAudioOnly = true)
        )
    }
}
