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
    fun channelModelCountsAlreadyQueuedInRangeAndTracksLiveMarkers() {
        val items = listOf(item("a", 1), item("b", 2), item("c", 3))
        val queued = ChannelDownloaderState(
            items = items,
            queuedMarkersByVid = mapOf("b" to marker("b"))
        )

        val model = buildChannelModel(queued, ChannelDownloaderViewModel())
        assertEquals(1, model.queuedInRange)
        assertEquals(1, model.skippedPreviewCount)
        assertEquals(listOf("a", "c"), model.selected.map { it.videoId })

        val liveUpdated = buildChannelModel(
            queued.copy(queuedMarkersByVid = mapOf("a" to marker("a"), "b" to marker("b"))),
            ChannelDownloaderViewModel()
        )
        assertEquals(2, liveUpdated.queuedInRange)
        assertEquals(2, liveUpdated.skippedPreviewCount)
        assertEquals(listOf("c"), liveUpdated.selected.map { it.videoId })

        val cleared = buildChannelModel(
            queued.copy(queuedMarkersByVid = emptyMap()),
            ChannelDownloaderViewModel()
        )
        assertEquals(0, cleared.queuedInRange)
        assertEquals(0, cleared.skippedPreviewCount)
        assertEquals(listOf("a", "b", "c"), cleared.selected.map { it.videoId })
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
        assertEquals(
            "Queued 2 · skipped 3",
            channelQueueConfirmationMessage(2, 3, isRequeue = false, isAudioOnly = false, skippedAllQueued = false)
        )
        assertEquals(
            "No videos queued · skipped 2",
            channelQueueConfirmationMessage(0, 2, isRequeue = false, isAudioOnly = false, skippedAllQueued = false)
        )
    }

    @Test
    fun skippedPreviewIncludesDurationQueuedAndDeselectedWithReasons() {
        val items = listOf(
            item("keep", 1, duration = 120L),
            item("short", 2, duration = 30L),
            item("queued", 3, duration = 120L),
            item("manual", 4, duration = 120L),
            item("both", 5, duration = 600L)
        )
        val state = ChannelDownloaderState(
            items = items,
            minMinutesText = "1",
            maxMinutesText = "5",
            queuedMarkersByVid = mapOf("queued" to marker("queued"), "both" to marker("both")),
            unpickedIds = setOf("manual")
        )

        val preview = state.skippedItemsPreview()
        assertEquals(listOf("short", "queued", "manual", "both"), preview.map { it.videoId })
        assertEquals(listOf(ChannelSkipReason.DURATION), state.skipReasonsFor(items[1]))
        assertEquals(listOf(ChannelSkipReason.ALREADY_QUEUED), state.skipReasonsFor(items[2]))
        assertEquals(listOf(ChannelSkipReason.UNPICKED), state.skipReasonsFor(items[3]))
        assertEquals(
            listOf(ChannelSkipReason.DURATION, ChannelSkipReason.ALREADY_QUEUED),
            state.skipReasonsFor(items[4])
        )
        assertEquals(4, buildChannelModel(state, ChannelDownloaderViewModel()).skippedPreviewCount)
    }

    @Test
    fun postQueueSnapshotOverridesLivePreviewUntilCleared() {
        val items = listOf(item("a", 1, duration = 120L), item("b", 2, duration = 600L))
        val state = ChannelDownloaderState(
            items = items,
            lastSkippedIds = listOf("b"),
            lastSkippedReasons = mapOf("b" to listOf(ChannelSkipReason.DURATION))
        )

        assertEquals(listOf("b"), state.skippedItemsForDialog().map { it.videoId })
        assertEquals(listOf(ChannelSkipReason.DURATION), state.skipReasonsForDialog(items[1]))
    }

    @Test
    fun filtersAndQueuedToggleClearManualOverridesAndSkippedSnapshot() {
        val items = listOf(item("a", 1, duration = 60L), item("b", 2, duration = 600L))
        val vm = ChannelDownloaderViewModel()
        vm.open(url = "https://www.youtube.com/playlist?list=PL1", title = "PL", isChannel = false, listKey = "PL1")
        vm.applyCollectedItems(key = "PL1", parsed = items, totalCount = 2)
        vm.updateQueuedMarkers(listOf(marker("a")))
        vm.openChoosePicker()
        vm.togglePickerItem(items[0]) // force queued item "a"
        vm.togglePickerItem(items[1]) // unpick "b"
        assertEquals(setOf("a"), vm.state.value?.forcedIds)
        assertEquals(setOf("b"), vm.state.value?.unpickedIds)

        vm.updateMaxMinutes("5")
        assertTrue(vm.state.value!!.forcedIds.isEmpty())
        assertTrue(vm.state.value!!.unpickedIds.isEmpty())
        assertTrue(vm.state.value!!.lastSkippedIds.isEmpty())

        vm.togglePickerItem(items[1]) // force long item "b"
        assertEquals(setOf("b"), vm.state.value?.forcedIds)
        vm.updateMinMinutes("2")
        assertTrue(vm.state.value!!.forcedIds.isEmpty())

        vm.togglePickerItem(items[0]) // force "a"
        assertEquals(setOf("a"), vm.state.value?.forcedIds)
        vm.toggleSkipAlreadyQueued(false)
        assertTrue(vm.state.value!!.forcedIds.isEmpty())
        assertTrue(vm.state.value!!.unpickedIds.isEmpty())
    }

    @Test
    fun ctaEstimateScalesForUnloadedPlaylistAndMarksApproximateOnlyWhenUnknown() {
        val loaded20 = (1..20).map { item("v$it", it, duration = 120L) }
        val vm = ChannelDownloaderViewModel()

        // 100-video playlist, 20 loaded, autoScroll on, 0 queued, no duration filter -> exact 100
        val exactFull = ChannelDownloaderState(
            items = loaded20,
            totalAvailableCount = 100,
            autoScroll = true
        )
        val exactModel = buildChannelModel(exactFull, vm)
        assertEquals(100, exactModel.ctaEstimate.downloadCount)
        assertFalse(exactModel.ctaEstimate.isApproximate)
        assertTrue(exactModel.ctaEstimate.isSizeApproximate)
        assertTrue(exactModel.ctaSubtitle.startsWith("100 videos · ~"))
        assertFalse(exactModel.ctaSubtitle.contains("(loaded)"))

        // 20 queued markers all matched in loaded -> exact 80 videos · 20 already queued
        val allMatchedQueued = loaded20.associate { it.videoId to marker(it.videoId) }
        val exactWithQueued = exactFull.copy(queuedMarkersByVid = allMatchedQueued)
        val queuedModel = buildChannelModel(exactWithQueued, vm)
        assertEquals(80, queuedModel.ctaEstimate.downloadCount)
        assertFalse(queuedModel.ctaEstimate.isApproximate)
        assertTrue(queuedModel.ctaSubtitle.startsWith("80 videos · 20 already queued · ~"))
        assertFalse(queuedModel.ctaSubtitle.contains("(loaded)"))

        // Extra unmatched queued marker -> approximate ~80 videos · 20 already queued (no "(loaded)")
        val withUnmatched = exactWithQueued.copy(
            queuedMarkersByVid = allMatchedQueued + ("other" to marker("other"))
        )
        val approxQueuedModel = buildChannelModel(withUnmatched, vm)
        assertEquals(80, approxQueuedModel.ctaEstimate.downloadCount)
        assertTrue(approxQueuedModel.ctaEstimate.isApproximate)
        assertTrue(approxQueuedModel.ctaSubtitle.startsWith("~80 videos · 20 already queued · ~"))
        assertFalse(approxQueuedModel.ctaSubtitle.contains("(loaded)"))

        // Duration filter active while rows are unloaded -> approximate
        val withDuration = exactFull.copy(maxMinutesText = "5")
        val approxDurModel = buildChannelModel(withDuration, vm)
        assertTrue(approxDurModel.ctaEstimate.isApproximate)
        assertTrue(approxDurModel.ctaSubtitle.startsWith("~100 videos · ~"))
        assertFalse(approxDurModel.ctaSubtitle.contains("(loaded)"))

        // Closed range 1-30 with autoScroll off still loads up to 30
        val closedRange = exactFull.copy(autoScroll = false, rangeText = "1-30")
        val closedModel = buildChannelModel(closedRange, vm)
        assertEquals(30, closedModel.ctaEstimate.downloadCount)
        assertEquals(10, closedModel.ctaEstimate.unloadedCount)
        assertFalse(closedModel.ctaEstimate.isApproximate)

        // Open-ended range 5- on 100-video playlist with autoScroll on -> 96
        val openRange = exactFull.copy(rangeText = "5-")
        val openModel = buildChannelModel(openRange, vm)
        assertEquals(96, openModel.ctaEstimate.downloadCount)

        // autoScroll off, blank range -> exact loaded count (20)
        val noAutoScroll = exactFull.copy(autoScroll = false)
        assertEquals(20, buildChannelModel(noAutoScroll, vm).ctaEstimate.downloadCount)
        assertFalse(buildChannelModel(noAutoScroll, vm).ctaEstimate.isSizeApproximate)

        // totalAvailableCount unknown (0) -> exact loaded count (20)
        val unknownTotal = exactFull.copy(totalAvailableCount = 0)
        assertEquals(20, buildChannelModel(unknownTotal, vm).ctaEstimate.downloadCount)
    }
}
