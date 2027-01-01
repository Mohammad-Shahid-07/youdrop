package com.youdrop.app.core.extractor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamSelectionFallbackTest {

    private fun videoFmt(itag: String, height: Int, codec: String, bitrate: Int, container: String = "mp4") =
        DirectStreamRefresher.ParsedFormat(
            url = "https://example.com/$itag",
            itag = itag,
            mimeType = "video/$container",
            codecFamily = codec,
            container = container,
            height = height,
            bitrateKbps = bitrate,
            hasVideo = true,
            hasAudio = false,
            progressive = false
        )

    private fun audioFmt(
        itag: String,
        codec: String,
        container: String,
        bitrate: Int,
        trackId: String? = null
    ) = DirectStreamRefresher.ParsedFormat(
        url = "https://example.com/$itag",
        itag = itag,
        mimeType = "audio/$container",
        codecFamily = codec,
        container = container,
        height = 0,
        bitrateKbps = bitrate,
        hasVideo = false,
        hasAudio = true,
        progressive = false,
        audioTrackId = trackId
    )

    @Test
    fun clientStrategiesUseIosVisionOsAndroidWithoutAndroidVr() {
        val keys = InnerTubeFastClient.resolveClientStrategyKeys()
        assertEquals(listOf("IOS", "VISIONOS", "ANDROID"), keys)
        assertFalse(keys.contains("ANDROID_VR"))
    }

    @Test
    fun medium100kOpusPicksItag250InsteadOfReturningNone() {
        val formats = listOf(
            audioFmt("249", "Opus", "webm", 55),
            audioFmt("250", "Opus", "webm", 71),
            audioFmt("251", "Opus", "webm", 137),
            audioFmt("140", "AAC", "mp4", 128)
        )
        val picked = DirectStreamRefresher.selectAudioFormat(
            formats = formats,
            preferredAudioFormatId = null,
            audioContainerConstraint = "webm",
            preferredAudioBitrateKbps = 100,
            preferredAudioTrackId = null
        )
        assertEquals("250", picked?.itag)
    }

    @Test
    fun audioContainerFallbackUsesOtherContainerWhenPreferredMissing() {
        val formats = listOf(audioFmt("140", "AAC", "mp4", 128))
        val picked = DirectStreamRefresher.selectAudioFormat(
            formats = formats,
            preferredAudioFormatId = null,
            audioContainerConstraint = "webm",
            preferredAudioBitrateKbps = 100,
            preferredAudioTrackId = null
        )
        assertEquals("140", picked?.itag)
    }

    @Test
    fun videoFallsBackToNextUpperResolutionBeforeLower() {
        val formats = listOf(
            videoFmt("133", 240, "H.264", 200),
            videoFmt("135", 480, "H.264", 650),
            videoFmt("136", 720, "H.264", 1200)
        )
        val picked = DirectStreamRefresher.selectVideoFormat(
            formats = formats,
            preferredVideoFormatId = null,
            targetHeight = 360,
            preferredVideoCodec = "H.264"
        )
        assertEquals("135", picked?.itag)
    }

    @Test
    fun videoCodecFallbackKeepsVp9LastPriorityUnlessRequested() {
        assertEquals(listOf("AV1", "H.264", "VP9"), FormatSelectorBuilder.videoCodecFallbackOrder("AV1"))
        assertEquals(listOf("H.264", "AV1", "VP9"), FormatSelectorBuilder.videoCodecFallbackOrder("H.264"))
        assertEquals(listOf("VP9", "H.264", "AV1"), FormatSelectorBuilder.videoCodecFallbackOrder("VP9"))

        // AV1 requested at 360p, only H.264 and VP9 exist -> H.264 wins over VP9
        val noAv1 = listOf(
            videoFmt("243", 360, "VP9", 400, "webm"),
            videoFmt("134", 360, "H.264", 350, "mp4")
        )
        assertEquals(
            "134",
            DirectStreamRefresher.selectVideoFormat(noAv1, null, 360, "AV1")?.itag
        )

        // AV1 requested at 360p, only VP9 exists -> VP9 used as last resort
        val onlyVp9 = listOf(videoFmt("243", 360, "VP9", 400, "webm"))
        assertEquals(
            "243",
            DirectStreamRefresher.selectVideoFormat(onlyVp9, null, 360, "AV1")?.itag
        )
    }

    @Test
    fun ytDlpVideoSelectorOrdersPreferredCodecBeforeVp9() {
        val sel = FormatSelectorBuilder.buildVideoSelector(
            height = 360,
            vcodec = "AV1",
            audioPreference = "Opus",
            audioBitrateKbps = 100
        )
        val av1Idx = sel.indexOf("bestvideo[height=360][vcodec^=av01]")
        val h264Idx = sel.indexOf("bestvideo[height=360][vcodec^=avc1]")
        val vp9Idx = sel.indexOf("bestvideo[height=360][vcodec^=vp9]")
        assertTrue(av1Idx >= 0 && av1Idx < h264Idx && h264Idx < vp9Idx)
    }

    @Test
    fun ytDlpAudioSelectorKeepsAudioFallbackBeforeGenericBest() {
        val sel = FormatSelectorBuilder.buildAudioSelector("opus", 100)
        assertEquals(
            "bestaudio[ext=webm][abr<=116]/bestaudio[acodec^=opus][abr<=116]/bestaudio[ext=webm]/bestaudio[acodec^=opus]/bestaudio[abr<=116]/bestaudio/best",
            sel
        )
    }
}
