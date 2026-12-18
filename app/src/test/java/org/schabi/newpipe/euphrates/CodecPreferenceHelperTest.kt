package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.euphrates.playback.CodecPreferenceHelper
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.VideoStream

class CodecPreferenceHelperTest {
    private fun videoWithCodec(id: String, fmt: MediaFormat, codec: String): VideoStream {
        val itag = ItagItem(id.toInt(), ItagItem.ItagType.VIDEO_ONLY, fmt, "1080p", 30).apply {
            setCodec(codec)
        }
        return VideoStream.Builder()
            .setId(id)
            .setContent("https://example.com/$id", true)
            .setIsVideoOnly(true)
            .setResolution("1080p")
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
            .setMediaFormat(fmt)
            .setItagItem(itag)
            .build()
    }

    @Test
    fun sortsVideoCodecsWithHardwareFallback() {
        val h264 = videoWithCodec("137", MediaFormat.MPEG_4, "avc1.640028")
        val vp9 = videoWithCodec("248", MediaFormat.WEBM, "vp9")
        val av1 = videoWithCodec("399", MediaFormat.WEBM, "av01.0.08M.08")

        val av1Sorted = CodecPreferenceHelper.sortVideoStreams(
            listOf(h264, vp9, av1),
            "AV1",
            av1Supported = true,
            vp9Supported = true
        )
        assertEquals("399", av1Sorted.first().id)

        val fallbackToVp9 = CodecPreferenceHelper.sortVideoStreams(
            listOf(h264, vp9, av1),
            "AV1",
            av1Supported = false,
            vp9Supported = true
        )
        assertEquals("248", fallbackToVp9.first().id)
    }

    @Test
    fun sortsAudioCodecsPuttingPreferredLastForListHelperRank() {
        val m4a = AudioStream.Builder()
            .setId("140")
            .setContent("https://example.com/140", true)
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
            .setMediaFormat(MediaFormat.M4A)
            .build()
        val opus = AudioStream.Builder()
            .setId("251")
            .setContent("https://example.com/251", true)
            .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
            .setMediaFormat(MediaFormat.WEBMA_OPUS)
            .build()

        val preferOpus = CodecPreferenceHelper.sortAudioStreams(listOf(opus, m4a), "OPUS")
        assertEquals("251", preferOpus.last().id)

        val preferM4a = CodecPreferenceHelper.sortAudioStreams(listOf(m4a, opus), "M4A")
        assertEquals("140", preferM4a.last().id)
    }
}
