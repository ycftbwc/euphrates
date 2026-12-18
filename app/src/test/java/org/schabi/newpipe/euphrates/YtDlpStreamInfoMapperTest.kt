package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.ytdlp.YtDlpFormatData
import org.schabi.newpipe.euphrates.ytdlp.YtDlpMediaData
import org.schabi.newpipe.euphrates.ytdlp.YtDlpStreamInfoMapper
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.StreamType

class YtDlpStreamInfoMapperTest {
    @Test
    fun mapsMuxedVideoOnlyAudioAndHlsStreamsCleanly() {
        val data = YtDlpMediaData(
            id = "vid123",
            title = "Test Stream",
            webpageUrl = "https://rumble.com/v123.html",
            durationSec = 320L,
            description = "Sample description",
            uploader = "Test Channel",
            viewCount = 12_345L,
            likeCount = 678L,
            manifestUrl = "https://cdn.example.com/master.m3u8",
            thumbnailUrls = listOf("https://cdn.example.com/thumb.jpg"),
            formats = listOf(
                YtDlpFormatData(
                    formatId = "18",
                    url = "https://cdn.example.com/360p.mp4",
                    ext = "mp4",
                    vcodec = "avc1.42001E",
                    acodec = "mp4a.40.2",
                    height = 360,
                    fps = 30
                ),
                YtDlpFormatData(
                    formatId = "399",
                    url = "https://cdn.example.com/1080p60.mp4",
                    ext = "mp4",
                    vcodec = "av01.0.08M.08",
                    acodec = "none",
                    height = 1080,
                    fps = 60
                ),
                YtDlpFormatData(
                    formatId = "251",
                    url = "https://cdn.example.com/audio.webm",
                    ext = "webm",
                    vcodec = "none",
                    acodec = "opus",
                    abr = 160
                )
            )
        )

        val info = YtDlpStreamInfoMapper.toStreamInfo(0, "https://rumble.com/v123.html", data)
        assertEquals("Test Stream", info.name)
        assertEquals(StreamType.VIDEO_STREAM, info.streamType)
        assertEquals(320L, info.duration)
        assertEquals(1, info.videoStreams.size)
        assertEquals("360p", info.videoStreams[0].resolution)
        assertEquals(1, info.videoOnlyStreams.size)
        assertEquals("1080p60", info.videoOnlyStreams[0].resolution)
        assertEquals(MediaFormat.WEBM, info.videoOnlyStreams[0].format)
        assertEquals(1, info.audioStreams.size)
        assertEquals(MediaFormat.WEBMA_OPUS, info.audioStreams[0].format)
        assertEquals(160, info.audioStreams[0].averageBitrate)
        assertTrue(info.hlsUrl.endsWith(".m3u8"))
    }
}
