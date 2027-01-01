package com.youdrop.app.ui.modal

import com.youdrop.app.core.extractor.AudioQualityOption
import com.youdrop.app.core.extractor.FormatSelectorBuilder
import com.youdrop.app.core.extractor.ResolutionSource
import com.youdrop.app.core.extractor.ResolvedMediaInfo
import com.youdrop.app.core.extractor.VideoQualityOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityPickerSizingTest {

    private fun videoOption(
        height: Int,
        vcodec: String,
        videoOnlyBytes: Long,
        audioStreamBytes: Long = 0L,
        isMuxed: Boolean = false,
        estimatedTotalBytes: Long = 0L
    ) = VideoQualityOption(
        height = height,
        label = "${height}p $vcodec",
        vcodec = vcodec,
        videoOnlyBytes = videoOnlyBytes,
        audioStreamBytes = audioStreamBytes,
        estimatedTotalBytes = estimatedTotalBytes,
        formatSelector = "best",
        isMuxed = isMuxed
    )

    private fun audioOption(estimatedBytes: Long) = AudioQualityOption(
        label = "AAC 128k",
        extension = "m4a",
        acodec = "mp4a",
        bitrateKbps = 128,
        estimatedBytes = estimatedBytes,
        formatSelector = "bestaudio"
    )

    private fun singleInfo(options: List<VideoQualityOption>, durationSeconds: Long = 600L) =
        ResolvedMediaInfo.SingleVideo(
            videoId = "abc",
            url = "https://www.youtube.com/watch?v=abc",
            title = "Test video",
            author = "Author",
            durationSeconds = durationSeconds,
            thumbnailUrl = null,
            videoOptions = options,
            audioOptions = listOf(audioOption(5_000_000L)),
            source = ResolutionSource.TIER_2_INNERTUBE,
            resolutionTimeMs = 1L
        )

    private val options = listOf(
        videoOption(1080, "H.264", 100_000_000L),
        videoOption(1080, "VP9", 70_000_000L),
        videoOption(1080, "AV1", 40_000_000L),
        videoOption(720, "H.264", 40_000_000L),
        videoOption(720, "VP9", 28_000_000L),
        videoOption(720, "AV1", 16_000_000L)
    )

    @Test
    fun switchingCodecUpdatesSizesForUnselectedHeightsToo() {
        val info = singleInfo(options)
        val mergeAudio = audioOption(5_000_000L)
        val selected1080 = options.first { it.height == 1080 && it.vcodec == "AV1" }

        val h264Size = estimateSingleVideoSizeBytes(
            info = info,
            height = 720,
            selectedOption = options.first { it.height == 1080 && it.vcodec == "H.264" },
            durationSeconds = info.durationSeconds,
            mergeAudio = mergeAudio
        )
        val vp9Size = estimateSingleVideoSizeBytes(
            info = info,
            height = 720,
            selectedOption = options.first { it.height == 1080 && it.vcodec == "VP9" },
            durationSeconds = info.durationSeconds,
            mergeAudio = mergeAudio
        )
        val av1Size = estimateSingleVideoSizeBytes(
            info = info,
            height = 720,
            selectedOption = selected1080,
            durationSeconds = info.durationSeconds,
            mergeAudio = mergeAudio
        )

        assertEquals(45_000_000L, h264Size)
        assertEquals(33_000_000L, vp9Size)
        assertEquals(21_000_000L, av1Size)
        assertTrue(av1Size < vp9Size && vp9Size < h264Size)
    }

    @Test
    fun selectedHeightUsesSelectedOptionDirectly() {
        val info = singleInfo(options)
        val mergeAudio = audioOption(5_000_000L)
        val selected = options.first { it.height == 1080 && it.vcodec == "AV1" }

        assertEquals(
            45_000_000L,
            estimateSingleVideoSizeBytes(info, 1080, selected, info.durationSeconds, mergeAudio)
        )
    }

    @Test
    fun modelResolutionSizesFollowSelectedCodecForAllHeights() {
        val info = singleInfo(options)
        val selectedAv1 = options.first { it.height == 1080 && it.vcodec == "AV1" }
        val selectedVp9 = options.first { it.height == 1080 && it.vcodec == "VP9" }
        val av1State = QualityPickerUiState.Success(
            mediaInfo = info,
            selectedVideoHeight = 1080,
            selectedVideoOption = selectedAv1
        )
        val vp9State = av1State.copy(selectedVideoOption = selectedVp9)
        val av1Model = buildSingleOrPlaylistModel(av1State)
        val vp9Model = buildSingleOrPlaylistModel(vp9State)

        assertEquals(21_000_000L, av1Model.resolutionSizeBytes(720))
        assertEquals(33_000_000L, vp9Model.resolutionSizeBytes(720))
        assertTrue(av1Model.resolutionSizeBytes(720) < vp9Model.resolutionSizeBytes(720))
    }

    @Test
    fun missingVariantFallsBackToCodecAwareBitrateEstimate() {
        val limited = listOf(
            videoOption(1080, "AV1", 40_000_000L),
            videoOption(720, "H.264", 40_000_000L)
        )
        val info = singleInfo(limited, durationSeconds = 600L)
        val mergeAudio = audioOption(1_000_000L)
        val selected = limited.first { it.height == 1080 && it.vcodec == "AV1" }

        val expected = (FormatSelectorBuilder.estimateVideoBitrateBps(720, "AV1") * 600L) / 8L + 1_000_000L
        val actual = estimateSingleVideoSizeBytes(info, 720, selected, 600L, mergeAudio)
        assertEquals(expected, actual)
        assertTrue(
            FormatSelectorBuilder.estimateVideoBitrateBps(720, "AV1") <
                FormatSelectorBuilder.estimateVideoBitrateBps(720, "H.264")
        )
    }

    @Test
    fun mergedVideoAudioBytesHandlesMuxedAndAdaptiveStreams() {
        val mergeAudio = audioOption(2_000_000L)
        val muxed = videoOption(360, "H.264", videoOnlyBytes = 0L, estimatedTotalBytes = 12_000_000L, isMuxed = true)
        assertEquals(12_000_000L, mergedVideoAudioBytes(muxed, mergeAudio))

        val adaptive = videoOption(1080, "VP9", videoOnlyBytes = 10_000_000L, audioStreamBytes = 1_000_000L)
        assertEquals(12_000_000L, mergedVideoAudioBytes(adaptive, mergeAudio))
        assertEquals(11_000_000L, mergedVideoAudioBytes(adaptive, null))
        assertEquals(0L, mergedVideoAudioBytes(null, mergeAudio))
    }
}
