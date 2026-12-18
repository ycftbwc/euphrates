package org.schabi.newpipe.euphrates

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.ytdlp.YtDlpEngine
import org.schabi.newpipe.euphrates.ytdlp.YtDlpFormatData
import org.schabi.newpipe.euphrates.ytdlp.YtDlpMediaData
import org.schabi.newpipe.euphrates.ytdlp.YtDlpPhase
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

    @Test
    fun parsesZipAppVersionComparesVersionsAndBuildsProxyUrl() {
        val baos = ByteArrayOutputStream()
        baos.write("#!/usr/bin/env python3\n".toByteArray(Charsets.UTF_8))
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("yt_dlp/version.py"))
            zos.write("__version__ = '2026.12.12'\n".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val ver = YtDlpEngine.readVersionFromZipAppBytes(baos.toByteArray())
        assertEquals("2026.12.12", ver)

        assertTrue(YtDlpEngine.isBundledNewer("2026.12.12", "2025.11.12"))
        assertTrue(YtDlpEngine.isBundledNewer("2026.12.12", null))
        assertFalse(YtDlpEngine.isBundledNewer("2025.11.12", "2026.12.12"))
        assertFalse(YtDlpEngine.isBundledNewer("2026.12.12", "2026.12.12"))

        assertEquals("http://127.0.0.1:8080", YtDlpEngine.buildProxyUrl("HTTP", "127.0.0.1", 8080))
        assertEquals("socks5://10.0.0.2:1080", YtDlpEngine.buildProxyUrl("SOCKS", "10.0.0.2", 1080))
        assertNull(YtDlpEngine.buildProxyUrl("NONE", "127.0.0.1", 1080))
        assertNull(YtDlpEngine.buildProxyUrl("HTTP", "", 8080))
    }

    @Test
    fun formatsProgressDetailWithPercentageAndRemainingMb() {
        val mb = 1024L * 1024L
        val python = YtDlpEngine.formatProgressDetail(
            YtDlpPhase.UNPACKING_PYTHON,
            40,
            20L * mb,
            50L * mb
        )
        assertTrue(python.contains("40%"))
        assertTrue(python.contains("30.0 MB left"))

        val ffmpeg = YtDlpEngine.formatProgressDetail(
            YtDlpPhase.UNPACKING_FFMPEG,
            50,
            10L * mb,
            20L * mb
        )
        assertTrue(ffmpeg.contains("50%"))
        assertTrue(ffmpeg.contains("10.0 MB left"))

        val dl = YtDlpEngine.formatProgressDetail(
            YtDlpPhase.DOWNLOADING_UPDATE,
            75,
            3L * mb,
            4L * mb,
            version = "2026.12.12"
        )
        assertTrue(dl.contains("2026.12.12"))
        assertTrue(dl.contains("75%"))
        assertTrue(dl.contains("1.0 MB left"))

        val ready = YtDlpEngine.formatProgressDetail(
            YtDlpPhase.READY,
            100,
            1L,
            1L,
            version = "2026.12.12"
        )
        assertEquals("Ready · yt-dlp 2026.12.12", ready)
    }
}
