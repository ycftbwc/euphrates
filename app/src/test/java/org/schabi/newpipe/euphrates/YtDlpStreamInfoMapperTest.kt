package org.schabi.newpipe.euphrates

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.platforms.EuphratesServices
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
    fun formatsProgressDetailAndParsesDumpSingleJson() {
        val mb = 1024L * 1024L
        val checking = YtDlpEngine.formatProgressDetail(
            YtDlpPhase.CHECKING_UPDATE,
            0,
            0L,
            0L
        )
        assertTrue(checking.contains("Checking"))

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

        val json = """
            {
              "id": "yt123",
              "fulltitle": "Sample Video Title",
              "webpage_url": "https://www.youtube.com/watch?v=yt123",
              "duration": 213.4,
              "description": "Desc",
              "uploader": "Creator",
              "uploader_url": "https://www.youtube.com/@Creator",
              "view_count": 9001,
              "like_count": 420,
              "is_live": false,
              "thumbnails": [{"url": "https://i.ytimg.com/vi/yt123/hqdefault.jpg"}],
              "tags": ["music", "demo"],
              "categories": ["Music"],
              "formats": [
                {
                  "format_id": "18",
                  "url": "https://example.com/v.mp4",
                  "ext": "mp4",
                  "vcodec": "avc1",
                  "acodec": "mp4a",
                  "height": 360,
                  "fps": 30
                },
                {
                  "format_id": "251",
                  "url": "https://example.com/a.webm",
                  "ext": "webm",
                  "vcodec": "none",
                  "acodec": "opus",
                  "abr": 160.2
                }
              ]
            }
        """.trimIndent()
        val parsed = YtDlpEngine.parseMediaJson("https://www.youtube.com/watch?v=yt123", json)
        assertEquals("Sample Video Title", parsed.title)
        assertEquals(213L, parsed.durationSec)
        assertEquals("Creator", parsed.uploader)
        assertEquals(9001L, parsed.viewCount)
        assertEquals(420L, parsed.likeCount)
        assertEquals(-1L, parsed.dislikeCount)
        assertEquals(listOf("https://i.ytimg.com/vi/yt123/hqdefault.jpg"), parsed.thumbnailUrls)
        assertEquals(listOf("music", "demo"), parsed.tags)
        assertEquals("Music", parsed.category)
        assertEquals(2, parsed.formats.size)
        assertEquals("360p", parsed.formats[0].resolution)
        assertEquals(160, parsed.formats[1].abr)
    }

    @Test
    fun mapsBitChuteStyleMp4WithoutCodecOrHeightAndSkipsStoryboards() {
        val json = """
            {
              "id": "TVQJPfxBHVTH",
              "title": "Sample BitChute",
              "webpage_url": "https://www.bitchute.com/video/TVQJPfxBHVTH/",
              "duration": 13,
              "uploader": "fiquesabendo",
              "is_live": false,
              "formats": [
                {
                  "format_id": "sb0",
                  "url": "https://static.example.com/storyboard.mhtml",
                  "ext": "mhtml",
                  "vcodec": "none",
                  "acodec": "none"
                },
                {
                  "format_id": "0",
                  "url": "https://zn21g5kls-n995b.bitchute.com/liRZI4OguxKY/TVQJPfxBHVTH.mp4",
                  "ext": "mp4"
                },
                {
                  "format_id": "hd",
                  "url": "https://cdn.example.com/720.mp4",
                  "ext": "mp4",
                  "vcodec": "avc1",
                  "height": 720
                }
              ]
            }
        """.trimIndent()
        val parsed = YtDlpEngine.parseMediaJson(
            "https://www.bitchute.com/video/TVQJPfxBHVTH/",
            json
        )
        val info = YtDlpStreamInfoMapper.toStreamInfo(
            EuphratesServices.BITCHUTE_ID,
            "https://www.bitchute.com/video/TVQJPfxBHVTH/",
            parsed
        )
        assertEquals(2, info.videoStreams.size)
        assertEquals(0, info.videoOnlyStreams.size)
        assertEquals("480p", info.videoStreams[0].resolution)
        assertEquals("720p", info.videoStreams[1].resolution)
    }
}
