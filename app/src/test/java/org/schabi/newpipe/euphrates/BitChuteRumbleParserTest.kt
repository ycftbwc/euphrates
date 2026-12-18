package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
