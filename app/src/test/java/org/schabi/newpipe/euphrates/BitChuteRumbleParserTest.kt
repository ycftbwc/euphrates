package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.platforms.BitChuteRumbleClient
import org.schabi.newpipe.euphrates.platforms.EuphratesServices
import org.schabi.newpipe.euphrates.platforms.ExternalPlatform
import org.schabi.newpipe.euphrates.platforms.YtDlpUrlHelper
import org.schabi.newpipe.extractor.StreamingService

class BitChuteRumbleParserTest {
    @Test
    fun parsesBitChuteJsonSearchResults() {
        val json = """
            {
              "videos": [
                {
                  "video_id": "abcXYZ123",
                  "video_name": "Linux Kernel Deep Dive",
                  "channel": {"channel_name": "SysTech"},
                  "thumbnail_url": "https://static.bitchute.com/t.jpg",
                  "duration": "12:34"
                }
              ]
            }
        """.trimIndent()
        val items = BitChuteRumbleClient.parseBitChuteJson(json)
        assertEquals(1, items.size)
        assertEquals("Linux Kernel Deep Dive", items[0].title)
        assertEquals("https://www.bitchute.com/video/abcXYZ123/", items[0].url)
        assertEquals("SysTech", items[0].uploader)
        assertEquals(ExternalPlatform.BITCHUTE, items[0].platform)
    }

    @Test
    fun parsesRumbleHtmlResultsAndDetectsExternalUrls() {
        val html = """
            <ol>
              <li class="video-listing-entry">
                <a class="video-item--a" href="/v4abc-sample.html">
                  <img src="https://sp.rmbl.ws/thumb.jpg" />
                </a>
                <h3 class="video-item--title">Rumble Sample Title</h3>
                <a class="video-item--by-a">CreatorOne</a>
                <span class="video-item--duration">05:10</span>
                <a class="title__link" href="/v4abc-sample.html">Rumble Sample Title</a>
              </li>
            </ol>
        """.trimIndent()
        val items = BitChuteRumbleClient.parseRumbleHtml(html)
        assertEquals(1, items.size)
        assertEquals("Rumble Sample Title", items[0].title)
        assertEquals("https://rumble.com/v4abc-sample.html", items[0].url)
        assertEquals("CreatorOne", items[0].uploader)

        assertTrue(YtDlpUrlHelper.isSupportedExternalUrl("https://www.bitchute.com/video/abc/"))
        assertTrue(YtDlpUrlHelper.isSupportedExternalUrl("https://rumble.com/v123.html"))
        assertTrue(YtDlpUrlHelper.isSupportedExternalUrl("https://www.bilibili.com/video/BV1xx411c7mD"))
        assertFalse(YtDlpUrlHelper.isNativeNewPipeUrl("https://rumble.com/v123.html"))
        assertTrue(YtDlpUrlHelper.isNativeNewPipeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun parsesDurationsAndRegistersCustomServicesWithoutMisroutingListUrls() {
        assertEquals(754L, BitChuteRumbleClient.parseDurationSeconds("12:34"))
        assertEquals(3723L, BitChuteRumbleClient.parseDurationSeconds("1:02:03"))
        assertEquals(45L, BitChuteRumbleClient.parseDurationSeconds("45s"))
        assertEquals(-1L, BitChuteRumbleClient.parseDurationSeconds(""))

        val allIds = EuphratesServices.getAllServices().map { it.serviceId }
        assertTrue(allIds.contains(EuphratesServices.BITCHUTE_ID))
        assertTrue(allIds.contains(EuphratesServices.RUMBLE_ID))

        val bcService = EuphratesServices.getServiceByUrl("https://www.bitchute.com/video/abcXYZ123/")
        assertEquals(EuphratesServices.BITCHUTE_ID, bcService.serviceId)
        val rumbleService = EuphratesServices.getServiceByUrl("https://rumble.com/v4abc-sample.html")
        assertEquals(EuphratesServices.RUMBLE_ID, rumbleService.serviceId)

        assertFalse(
            EuphratesServices.BitChute.getStreamLHFactory()
                .acceptUrl("https://www.bitchute.com/trending")
        )
        assertFalse(
            EuphratesServices.Rumble.getStreamLHFactory()
                .acceptUrl("https://rumble.com/trending")
        )
        assertFalse(
            EuphratesServices.Rumble.getStreamLHFactory()
                .acceptUrl("https://rumble.com/search/video?q=linux")
        )
        assertFalse(
            EuphratesServices.Rumble.getStreamLHFactory()
                .acceptUrl("https://rumble.com/videos?sort=views&date=today")
        )
        assertEquals(
            StreamingService.LinkType.NONE,
            EuphratesServices.Rumble.getLinkTypeByUrl("https://rumble.com/trending")
        )
    }

    @Test
    fun parsesActualRumbleListingHtmlStripsVerifiedBadgeAndDetectsLive() {
        val html = """
            <ol>
              <li class="video-listing-entry">
                <article class="video-item ">
                  <a class="video-item--a" href="/v7k4m6o-sample-live.html">
                    <div class="video-item--img-wrapper video-item--img-wrapper--live">
                      <img class="video-item--img" src="https://hugh.cdn.rumble.cloud/live.jpg" alt="Live Show" />
                    </div>
                    <span class="video-item--live" data-value="LIVE"></span>
                  </a>
                  <div class="video-item--info">
                    <h3 class="video-item--title">Live Show</h3>
                    <address class="video-item--by">
                      <a rel="author" class="video-item--by-a" href="/c/Show">
                        <div class="ellipsis-1">Channel Name<svg><title>Verified</title></svg></div>
                      </a>
                    </address>
                  </div>
                </article>
              </li>
            </ol>
        """.trimIndent()
        val items = BitChuteRumbleClient.parseRumbleHtml(html)
        assertEquals(1, items.size)
        assertEquals("Live Show", items[0].title)
        assertEquals("https://rumble.com/v7k4m6o-sample-live.html", items[0].url)
        assertEquals("Channel Name", items[0].uploader)
        assertTrue(items[0].isLive)
    }

    @Test
    fun parsesBitChuteApiStreamAndRumbleEmbedJson() {
        val bcDetail = """
            {
              "video_id": "TVQJPfxBHVTH",
              "video_name": "BitChute Test Video",
              "description": "Hello BitChute",
              "duration": "1:05",
              "view_count": 3162,
              "thumbnail_url": "https://static-3.bitchute.com/thumb.jpg",
              "channel": {"channel_name": "Creator BC", "channel_url": "/channel/creator/"},
              "hashtags": ["news", "tech"]
            }
        """.trimIndent()
        val bcMedia = """
            {
              "video_id": "TVQJPfxBHVTH",
              "media_type": "MPEG-4",
              "media_url": "https://cdn.bitchute.com/TVQJPfxBHVTH.mp4"
            }
        """.trimIndent()
        val bcData = BitChuteRumbleClient.parseBitChuteStreamJson(
            "https://www.bitchute.com/video/TVQJPfxBHVTH/",
            bcDetail,
            bcMedia
        )
        assertNotNull(bcData)
        assertEquals("BitChute Test Video", bcData!!.title)
        assertEquals(65L, bcData.durationSec)
        assertEquals("Creator BC", bcData.uploader)
        assertEquals("https://www.bitchute.com/channel/creator/", bcData.uploaderUrl)
        assertEquals(1, bcData.formats.size)
        assertEquals("https://cdn.bitchute.com/TVQJPfxBHVTH.mp4", bcData.formats[0].url)

        val rumbleHtml = """
            <html><script>Rumble("play", {"video":"v7hy996","div":"videoPlayer"});</script></html>
        """.trimIndent()
        assertEquals(
            "v7hy996",
            BitChuteRumbleClient.extractRumbleEmbedId("https://rumble.com/v7k4m6o.html", rumbleHtml)
        )

        val rumbleLiveJson = """
            {
              "title": "Rumble Live Stream",
              "fps": 60,
              "live": 2,
              "l": "/v7k4m6o-sample.html",
              "author": {"name": "RumbleHost", "url": "https://rumble.com/c/RumbleHost"},
              "i": "https://hugh.cdn.rumble.cloud/thumb.jpg",
              "u": {"hls": {"url": "https://rumble.com/live-hls-dvr/abc/playlist.m3u8"}},
              "ua": {
                "mp4": [],
                "webm": [],
                "hls": {
                  "auto": {"url": "https://rumble.com/live-hls-dvr/abc/playlist.m3u8"},
                  "720": {"url": "https://rumble.com/live-hls-dvr/abc/playlist-720.m3u8", "meta": {"w": 1280, "h": 720, "bitrate": 3500}}
                }
              }
            }
        """.trimIndent()
        val liveData = BitChuteRumbleClient.parseRumbleEmbedJson(
            "https://rumble.com/v7k4m6o-sample.html",
            "v7hy996",
            rumbleLiveJson
        )
        assertNotNull(liveData)
        assertTrue(liveData!!.isLive)
        assertEquals("RumbleHost", liveData.uploader)
        assertEquals("https://rumble.com/live-hls-dvr/abc/playlist.m3u8", liveData.manifestUrl)
        assertEquals(1, liveData.formats.size)
        assertEquals(720, liveData.formats[0].height)

        val rumbleVodJson = """
            {
              "title": "Rumble VOD",
              "duration": 185,
              "live": 0,
              "author": {"name": "VodMaker", "url": "https://rumble.com/c/VodMaker"},
              "t": [{"i": "https://sp.rmbl.ws/t1.jpg"}],
              "ua": {
                "mp4": {
                  "720": {"url": "https://1a.rmbl.ws/720.mp4", "meta": {"w": 1280, "h": 720, "bitrate": 2100}},
                  "360": {"url": "https://1a.rmbl.ws/360.mp4", "meta": {"w": 640, "h": 360, "bitrate": 800}}
                },
                "webm": []
              }
            }
        """.trimIndent()
        val vodData = BitChuteRumbleClient.parseRumbleEmbedJson(
            "https://rumble.com/v123.html",
            "v123",
            rumbleVodJson
        )
        assertNotNull(vodData)
        assertFalse(vodData!!.isLive)
        assertEquals(185L, vodData.durationSec)
        assertEquals(2, vodData.formats.size)
    }
}
