package com.youdrop.app.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpProgressTrackerTest {

    private fun size(value: String, unit: String): Long =
        YtDlpProgressTracker.parseSizeToBytes(value, unit)

    private fun feed(tracker: YtDlpProgressTracker, vararg lines: String): YtDlpProgressTracker.Sample {
        var sample = tracker.snapshot()
        lines.forEach { line -> sample = tracker.onLine(line) }
        return sample
    }

    private fun percentOf(total: Long, percent: Double): Long =
        ((total.toDouble() * percent.toFloat().toDouble()) / 100.0).toLong()

    @Test
    fun singleProgressiveStreamAccountsOneVideoStream() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val total = size("10.00", "MiB")

        val start = feed(
            tracker,
            "[info] abcdefghijk: Downloading 1 format(s): 22",
            "[download] Destination: /work/Episode.mp4",
            "[download] 0.0% of 10.00MiB at 41.80KiB/s ETA 05:07"
        )
        assertEquals(1, start.expectedStreamCount)
        assertEquals(1, start.destinationLines)
        assertEquals(1, start.uniqueDestinations)
        assertEquals(total, start.unifiedTotalBytes)
        assertEquals(0L, start.unifiedDownloadedBytes)
        assertEquals(0L, start.videoBytes)
        assertEquals(0L, start.audioBytes)
        assertFalse(start.subtitlePhase)

        val mid = feed(tracker, "[download] 37.5% of 10.00MiB at 1.20MiB/s ETA 00:12")
        assertEquals(37.5f, mid.linePercent, 0.001f)
        assertEquals(percentOf(total, 37.5), mid.unifiedDownloadedBytes)
        assertEquals(percentOf(total, 37.5), mid.videoBytes)
        assertEquals(0L, mid.audioBytes)

        val done = feed(tracker, "[download] 100% of 10.00MiB in 00:05 at 2.00MiB/s")
        assertEquals(total, done.unifiedDownloadedBytes)
        assertEquals(total, done.videoBytes)
        assertEquals(0L, done.audioBytes)
        assertEquals(1, done.destinationLines)
        assertEquals(1, done.uniqueDestinations)

        val normalFinal = tracker.finalize(actualFileBytes = total + 4_096L)
        assertEquals(total, normalFinal.videoBytes)
        assertEquals(0L, normalFinal.audioBytes)

        val clampedFinal = tracker.finalize(actualFileBytes = total - 100_000L)
        assertEquals(total - 100_000L, clampedFinal.videoBytes)
        assertEquals(0L, clampedFinal.audioBytes)
        assertEquals(total - 100_000L, clampedFinal.videoBytes + clampedFinal.audioBytes)
    }

    @Test
    fun twoStream395Plus249TransitionsVideoToAudio() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val videoTotal = size("12.51", "MiB")
        val audioTotal = size("7.61", "MiB")

        val videoStart = feed(
            tracker,
            "[info] vNv6QQYsOg4: Downloading 1 format(s): 395+249",
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 0.1% of 12.51MiB at 245.85KiB/s ETA 00:52"
        )
        assertEquals(2, videoStart.expectedStreamCount)
        assertEquals(1, videoStart.uniqueDestinations)
        assertEquals(videoTotal, videoStart.unifiedTotalBytes - (videoTotal * 9L) / 100L)
        assertEquals(percentOf(videoTotal, 0.1), videoStart.videoBytes)
        assertEquals(0L, videoStart.audioBytes)

        val videoHalf = feed(tracker, "[download] 50.0% of 12.51MiB at 1.00MiB/s ETA 00:06")
        assertEquals(percentOf(videoTotal, 50.0), videoHalf.videoBytes)
        assertEquals(0L, videoHalf.audioBytes)
        assertTrue(videoHalf.videoBytes + videoHalf.audioBytes <= videoTotal)

        val audioDestination = feed(tracker, "[download] Destination: /work/episode.f249.webm")
        assertEquals(2, audioDestination.destinationLines)
        assertEquals(2, audioDestination.uniqueDestinations)
        assertEquals(videoTotal, audioDestination.videoBytes)
        assertEquals(0L, audioDestination.audioBytes)
        assertEquals(videoTotal + (videoTotal * 9L) / 100L, audioDestination.unifiedTotalBytes)

        val audioHalf = feed(tracker, "[download] 50.0% of 7.61MiB at 1.20MiB/s ETA 00:03")
        assertEquals(videoTotal, audioHalf.videoBytes)
        assertEquals(percentOf(audioTotal, 50.0), audioHalf.audioBytes)
        assertEquals(videoTotal + audioTotal, audioHalf.unifiedTotalBytes)

        val audioDone = feed(tracker, "[download] 100% of 7.61MiB in 00:06 at 1.30MiB/s")
        assertEquals(videoTotal, audioDone.videoBytes)
        assertEquals(audioTotal, audioDone.audioBytes)
        assertEquals(videoTotal + audioTotal, audioDone.unifiedDownloadedBytes)
        assertEquals(videoTotal + audioTotal, audioDone.unifiedTotalBytes)
        assertTrue(audioDone.videoBytes + audioDone.audioBytes <= audioDone.unifiedTotalBytes)

        val merged = tracker.finalize(actualFileBytes = videoTotal + audioTotal - 1_000L)
        assertEquals(videoTotal, merged.videoBytes)
        assertEquals(audioTotal - 1_000L, merged.audioBytes)
        assertEquals(videoTotal + audioTotal - 1_000L, merged.videoBytes + merged.audioBytes)
    }

    @Test
    fun freshResumeLineBeforeDestinationDoesNotCreatePhantomStream() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val videoTotal = size("18.06", "MiB")
        val audioTotal = size("6.07", "MiB")

        val beforeDestination = feed(
            tracker,
            "[info] HexfGMUtCdM: Downloading 1 format(s): 395+249",
            "[download] Resuming download at byte 5806174"
        )
        assertEquals(0, beforeDestination.uniqueDestinations)
        assertEquals(0, beforeDestination.destinationLines)
        assertEquals(0L, beforeDestination.videoBytes)
        assertEquals(-1f, beforeDestination.rawPercent, 0.001f)

        val destination = feed(
            tracker,
            "[download] Destination: /work/episode.f395.mp4"
        )
        assertEquals(1, destination.destinationLines)
        assertEquals(1, destination.uniqueDestinations)
        assertEquals("/work/episode.f395.mp4", destination.activeDestination)
        // Pending resume bytes are folded into the real destination, not an implicit stream.
        assertEquals(5_806_174L, destination.videoBytes)
        assertEquals(0L, destination.audioBytes)

        val progressed = feed(tracker, "[download] 57.1% of 18.06MiB at 500KiB/s ETA 00:16")
        assertEquals(1, progressed.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 57.1), progressed.videoBytes)
        assertEquals(0L, progressed.audioBytes)

        // A repeated Destination for the same path on re-extraction/resume stays idempotent.
        feed(tracker, "[info] HexfGMUtCdM: Downloading 1 format(s): 395+249")
        val resumed = feed(
            tracker,
            "[download] Resuming download at byte 16345317",
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 88.5% of 18.06MiB at 900KiB/s ETA 00:02"
        )
        assertEquals(2, resumed.destinationLines)
        assertEquals(1, resumed.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 88.5), resumed.videoBytes)
        assertEquals(0L, resumed.audioBytes)
        assertTrue(resumed.unifiedTotalBytes <= videoTotal + audioTotal)

        val audioStart = feed(tracker, "[download] Destination: /work/episode.f249.webm")
        assertEquals(3, audioStart.destinationLines)
        assertEquals(2, audioStart.uniqueDestinations)
        assertEquals(videoTotal, audioStart.videoBytes)
        assertEquals(0L, audioStart.audioBytes)
    }

    @Test
    fun percentDropOnRepeatedDestinationDoesNotSplitStream() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val videoTotal = size("12.51", "MiB")

        val high = feed(
            tracker,
            "[info] v: Downloading 1 format(s): 395+249",
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 95.0% of 12.51MiB at 1.00MiB/s ETA 00:01"
        )
        assertEquals(1, high.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 95.0), high.videoBytes)

        val resumed = feed(
            tracker,
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 1.0% of 12.51MiB at 200KiB/s ETA 00:50"
        )
        assertEquals(2, resumed.destinationLines)
        assertEquals(1, resumed.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 1.0), resumed.videoBytes)
        assertEquals(0L, resumed.audioBytes)
        assertTrue(resumed.videoBytes + resumed.audioBytes <= resumed.unifiedTotalBytes)
    }

    @Test
    fun explicitTimeoutAndBrokenPipeRetriesAreIgnoredForStreamAccounting() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val videoTotal = size("12.51", "MiB")
        val audioTotal = size("7.61", "MiB")

        val initial = feed(
            tracker,
            "[info] v: Downloading 1 format(s): 395+249",
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 0.1% of 12.51MiB at 200KiB/s ETA 00:50",
            "[download] 40.0% of 12.51MiB at 1.00MiB/s ETA 00:10"
        )
        assertEquals(percentOf(videoTotal, 40.0), initial.videoBytes)

        val timeoutRetry = feed(
            tracker,
            "[download] Got error: The read operation timed out. Retrying (1/3)..."
        )
        assertTrue(timeoutRetry.isRetryLine)
        assertFalse(timeoutRetry.isRetryLine.not())
        assertEquals(-1f, timeoutRetry.rawPercent, 0.001f)
        assertEquals(percentOf(videoTotal, 40.0), timeoutRetry.videoBytes)
        assertEquals(1, timeoutRetry.uniqueDestinations)

        val afterTimeout = feed(
            tracker,
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 72.0% of 12.51MiB at 1.10MiB/s ETA 00:04"
        )
        assertEquals(2, afterTimeout.destinationLines)
        assertEquals(1, afterTimeout.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 72.0), afterTimeout.videoBytes)
        assertEquals(0L, afterTimeout.audioBytes)

        val brokenPipeRetry = feed(
            tracker,
            "[download] Got error: [Errno 32] Broken pipe. Retrying (2/3)..."
        )
        assertTrue(brokenPipeRetry.isRetryLine)
        assertEquals(percentOf(videoTotal, 72.0), brokenPipeRetry.videoBytes)

        val afterBrokenPipe = feed(
            tracker,
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 95.0% of 12.51MiB at 1.20MiB/s ETA 00:01",
            "[download] Destination: /work/episode.f249.webm",
            "[download] 100% of 7.61MiB in 00:05 at 1.50MiB/s",
            "[Merger] Merging formats into \"/work/episode.mp4\""
        )
        assertEquals(4, afterBrokenPipe.destinationLines)
        assertEquals(2, afterBrokenPipe.uniqueDestinations)
        assertEquals(videoTotal, afterBrokenPipe.videoBytes)
        assertEquals(audioTotal, afterBrokenPipe.audioBytes)
        assertEquals(videoTotal + audioTotal, afterBrokenPipe.unifiedDownloadedBytes)
        assertTrue(afterBrokenPipe.videoBytes + afterBrokenPipe.audioBytes <= videoTotal + audioTotal)

        val merged = tracker.completeForMerge()
        assertEquals(videoTotal, merged.videoBytes)
        assertEquals(audioTotal, merged.audioBytes)

        val finalSample = tracker.finalize(actualFileBytes = videoTotal + audioTotal)
        assertEquals(videoTotal, finalSample.videoBytes)
        assertEquals(audioTotal, finalSample.audioBytes)
        assertEquals(4, finalSample.destinationLines)
        assertEquals(2, finalSample.uniqueDestinations)
    }

    @Test
    fun silentReExtractionsWithResumeKeepTwoStreamsAndClampFinalFile() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val videoTotal = size("18.06", "MiB")
        val audioTotal = size("6.07", "MiB")
        val actualFileBytes = 25_302_008L

        val start = feed(
            tracker,
            "[info] HexfGMUtCdM: Downloading 1 format(s): 395+249",
            "[download] Destination: /work/Episode_3025.f395.mp4",
            "[download] 0.1% of 18.06MiB at 490.37KiB/s ETA 00:37"
        )
        assertEquals(1, start.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 0.1), start.videoBytes)

        val firstReExtraction = feed(
            tracker,
            "[youtube] Extracting URL: https://www.youtube.com/watch?v=HexfGMUtCdM",
            "[info] HexfGMUtCdM: Downloading 1 format(s): 395+249",
            "[download] Resuming download at byte 5806174",
            "[download] Destination: /work/Episode_3025.f395.mp4",
            "[download] 30.7% of 18.06MiB at 600KiB/s ETA 00:22"
        )
        assertEquals(2, firstReExtraction.destinationLines)
        assertEquals(1, firstReExtraction.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 30.7), firstReExtraction.videoBytes)
        assertEquals(0L, firstReExtraction.audioBytes)

        val secondReExtraction = feed(
            tracker,
            "[youtube] Extracting URL: https://www.youtube.com/watch?v=HexfGMUtCdM",
            "[info] HexfGMUtCdM: Downloading 1 format(s): 395+249",
            "[download] Resuming download at byte 16345317",
            "[download] Destination: /work/Episode_3025.f395.mp4",
            "[download] 88.5% of 18.06MiB at 700KiB/s ETA 00:04"
        )
        assertEquals(3, secondReExtraction.destinationLines)
        assertEquals(1, secondReExtraction.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 88.5), secondReExtraction.videoBytes)
        assertEquals(0L, secondReExtraction.audioBytes)

        val thirdReExtraction = feed(
            tracker,
            "[youtube] Extracting URL: https://www.youtube.com/watch?v=HexfGMUtCdM",
            "[info] HexfGMUtCdM: Downloading 1 format(s): 395+249",
            "[download] Resuming download at byte 16773911",
            "[download] Destination: /work/Episode_3025.f395.mp4",
            "[download] 99.0% of 18.06MiB at 800KiB/s ETA 00:01"
        )
        assertEquals(4, thirdReExtraction.destinationLines)
        assertEquals(1, thirdReExtraction.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 99.0), thirdReExtraction.videoBytes)
        assertEquals(0L, thirdReExtraction.audioBytes)
        assertTrue(thirdReExtraction.videoBytes <= videoTotal)

        val audioStart = feed(
            tracker,
            "[download] Destination: /work/Episode_3025.f249.webm",
            "[download] 50.0% of 6.07MiB at 650KiB/s ETA 00:03"
        )
        assertEquals(5, audioStart.destinationLines)
        assertEquals(2, audioStart.uniqueDestinations)
        assertEquals(videoTotal, audioStart.videoBytes)
        assertEquals(percentOf(audioTotal, 50.0), audioStart.audioBytes)
        assertTrue(audioStart.videoBytes + audioStart.audioBytes <= audioStart.unifiedTotalBytes)

        val complete = feed(
            tracker,
            "[download] 100% of 6.07MiB in 00:10 at 700KiB/s",
            "[Merger] Merging formats into \"/work/Episode_3025.webm\""
        )
        assertEquals(2, complete.uniqueDestinations)
        assertEquals(videoTotal, complete.videoBytes)
        assertEquals(audioTotal, complete.audioBytes)
        assertEquals(5, complete.destinationLines)

        // The reported rounded MiB stream totals add up to slightly more than the real file;
        // finalize() trims them so the persisted breakdown can never exceed the media size.
        assertEquals(25_302_138L, videoTotal + audioTotal)
        val finalSample = tracker.finalize(actualFileBytes = actualFileBytes)
        assertEquals(videoTotal, finalSample.videoBytes)
        assertEquals(actualFileBytes - videoTotal, finalSample.audioBytes)
        assertEquals(actualFileBytes, finalSample.videoBytes + finalSample.audioBytes)
        assertTrue(finalSample.videoBytes + finalSample.audioBytes <= actualFileBytes)
    }

    @Test
    fun audioOnlyAccountsAudioBucketAndClampsToFinalFile() {
        val tracker = YtDlpProgressTracker(isAudioOnly = true)
        val total = size("3.00", "MiB")

        val start = feed(
            tracker,
            "[info] abc: Downloading 1 format(s): 251",
            "[download] Destination: /work/Song.f251.webm",
            "[download] 50.0% of 3.00MiB at 300KiB/s ETA 00:05"
        )
        assertEquals(1, start.expectedStreamCount)
        assertEquals(1, start.destinationLines)
        assertEquals(1, start.uniqueDestinations)
        assertEquals(0L, start.videoBytes)
        assertEquals(percentOf(total, 50.0), start.audioBytes)
        assertEquals(total, start.unifiedTotalBytes)

        val resumed = feed(
            tracker,
            "[download] Resuming download at byte 2000000",
            "[download] Destination: /work/Song.f251.webm",
            "[download] 100% of 3.00MiB in 00:05 at 500KiB/s"
        )
        assertEquals(2, resumed.destinationLines)
        assertEquals(1, resumed.uniqueDestinations)
        assertEquals(0L, resumed.videoBytes)
        assertEquals(total, resumed.audioBytes)

        val largerExport = tracker.finalize(actualFileBytes = total + 250_000L)
        assertEquals(0L, largerExport.videoBytes)
        assertEquals(total, largerExport.audioBytes)

        val smallerExport = tracker.finalize(actualFileBytes = total - 400_000L)
        assertEquals(0L, smallerExport.videoBytes)
        assertEquals(total - 400_000L, smallerExport.audioBytes)
        assertEquals(total - 400_000L, smallerExport.videoBytes + smallerExport.audioBytes)
    }

    @Test
    fun ignoredSubtitleDownloadLinesNeverCountAsMediaStreams() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val videoTotal = size("12.51", "MiB")
        val audioTotal = size("7.61", "MiB")

        val preMediaSubtitles = feed(
            tracker,
            "[info] v: Downloading 1 format(s): 395+249",
            "[info] Downloading subtitles: en",
            "[download] Destination: /work/episode.en.vtt.part",
            "[download] 100% of 1.23KiB in 00:00 at 50KiB/s",
            "[info] Writing video subtitles to: /work/episode.en.vtt"
        )
        assertTrue(preMediaSubtitles.subtitlePhase)
        assertEquals(0, preMediaSubtitles.destinationLines)
        assertEquals(0, preMediaSubtitles.uniqueDestinations)
        assertEquals(0L, preMediaSubtitles.unifiedDownloadedBytes)
        assertEquals(0L, preMediaSubtitles.videoBytes)
        assertEquals(0L, preMediaSubtitles.audioBytes)
        assertEquals(-1f, preMediaSubtitles.rawPercent, 0.001f)

        val videoStart = feed(
            tracker,
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 25.0% of 12.51MiB at 500KiB/s ETA 00:20"
        )
        assertFalse(videoStart.subtitlePhase)
        assertEquals(1, videoStart.destinationLines)
        assertEquals(1, videoStart.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 25.0), videoStart.videoBytes)
        assertEquals(0L, videoStart.audioBytes)

        // Subtitles written after the media must not inflate stream counts or overwrite bytes.
        val postMediaSubtitles = feed(
            tracker,
            "[info] Writing video subtitles to: /work/episode.en.vtt",
            "[download] Destination: /work/episode.en.vtt",
            "[download] 100% of 1.23KiB in 00:00 at 50KiB/s",
            "[download] Destination: /work/episode.en.srt.part",
            "[download] 50.0% of 1.23KiB at 30KiB/s ETA 00:00"
        )
        assertTrue(postMediaSubtitles.subtitlePhase)
        assertEquals(1, postMediaSubtitles.destinationLines)
        assertEquals(1, postMediaSubtitles.uniqueDestinations)
        assertEquals(percentOf(videoTotal, 25.0), postMediaSubtitles.videoBytes)
        assertEquals(0L, postMediaSubtitles.audioBytes)
        assertEquals(percentOf(videoTotal, 25.0), postMediaSubtitles.unifiedDownloadedBytes)

        val audioStart = feed(
            tracker,
            "[download] Destination: /work/episode.f249.webm",
            "[download] 100% of 7.61MiB in 00:05 at 1.50MiB/s"
        )
        assertFalse(audioStart.subtitlePhase)
        assertEquals(2, audioStart.destinationLines)
        assertEquals(2, audioStart.uniqueDestinations)
        assertEquals(videoTotal, audioStart.videoBytes)
        assertEquals(audioTotal, audioStart.audioBytes)
    }

    @Test
    fun expectedStreamCountIgnoresUnexpectedExtraDestinations() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val videoTotal = size("12.51", "MiB")
        val audioTotal = size("7.61", "MiB")

        val sample = feed(
            tracker,
            "[info] v: Downloading 1 format(s): 395+249",
            "[download] Destination: /work/episode.f395.mp4",
            "[download] 50.0% of 12.51MiB at 1.00MiB/s ETA 00:06",
            "[download] Destination: /work/episode.f249.webm",
            "[download] 50.0% of 7.61MiB at 1.00MiB/s ETA 00:03",
            "[download] Destination: /work/unexpected-aux-file.bin",
            "[download] 100% of 50.00MiB in 00:01 at 50MiB/s"
        )
        assertEquals(2, sample.expectedStreamCount)
        assertEquals(3, sample.destinationLines)
        assertEquals(2, sample.uniqueDestinations)
        assertEquals(videoTotal + audioTotal, sample.unifiedTotalBytes)
        // The audio Destination proves the video transfer finished, so it is accounted in full.
        assertEquals(videoTotal, sample.videoBytes)
        assertEquals(percentOf(audioTotal, 50.0), sample.audioBytes)
        assertTrue(sample.videoBytes + sample.audioBytes <= videoTotal + audioTotal)
        assertTrue(sample.unifiedDownloadedBytes <= sample.unifiedTotalBytes)
        assertEquals(
            videoTotal + percentOf(audioTotal, 50.0),
            sample.unifiedDownloadedBytes
        )
    }

    @Test
    fun quotedAndPartDestinationsNormalizeToTheSameStreamKey() {
        val tracker = YtDlpProgressTracker(isAudioOnly = false)
        val total = size("10.00", "MiB")

        val sample = feed(
            tracker,
            "[info] v: Downloading 1 format(s): 22",
            "[download] Destination: \"C:\\Users\\me\\clip.mp4.part\"",
            "[download] 50.0% of 10.00MiB at 1.00MiB/s ETA 00:05",
            "[download] Destination: \"C:\\Users\\me\\clip.mp4\"",
            "[download] 75.0% of 10.00MiB at 1.00MiB/s ETA 00:02"
        )
        assertEquals(2, sample.destinationLines)
        assertEquals(1, sample.uniqueDestinations)
        assertEquals("C:/Users/me/clip.mp4", sample.activeDestination)
        assertEquals(percentOf(total, 75.0), sample.videoBytes)
        assertEquals(0L, sample.audioBytes)
    }

    @Test
    fun clampStreamBytesNeverExceedsActualFile() {
        assertEquals(100L to 20L, YtDlpProgressTracker.clampStreamBytes(100L, 50L, 120L))
        assertEquals(120L to 0L, YtDlpProgressTracker.clampStreamBytes(200L, 50L, 120L))
        assertEquals(100L to 50L, YtDlpProgressTracker.clampStreamBytes(100L, 50L, 0L))
        assertEquals(0L to 0L, YtDlpProgressTracker.clampStreamBytes(-5L, -9L, 100L))
    }
}
