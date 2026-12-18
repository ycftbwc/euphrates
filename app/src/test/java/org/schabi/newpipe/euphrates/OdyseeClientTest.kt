package org.schabi.newpipe.euphrates

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.network.EuphratesDataSourceFactory
import org.schabi.newpipe.euphrates.platforms.EuphratesServices
import org.schabi.newpipe.euphrates.platforms.ExternalPlatform
import org.schabi.newpipe.euphrates.platforms.OdyseeClient
import org.schabi.newpipe.euphrates.platforms.YtDlpUrlHelper
import org.schabi.newpipe.euphrates.ytdlp.YtDlpStreamInfoMapper
import org.schabi.newpipe.extractor.StreamingService

class OdyseeClientTest {
    @Test
    fun convertsUrlsBetweenLbryAndOdyseeAndRoutesLinksCorrectly() {
        assertEquals(
            "https://odysee.com/@Odysee:8/channel-roundup-may-2026:e",
            OdyseeClient.lbryUrlToOdyseeUrl("lbry://@Odysee#8/channel-roundup-may-2026#e")
        )
        assertEquals(
            "https://odysee.com/@DrJohnBergman:1",
            OdyseeClient.lbryUrlToOdyseeUrl("lbry://@DrJohnBergman#1")
        )
        assertEquals(
            "lbry://@Odysee#8/channel-roundup-may-2026#e",
            OdyseeClient.odyseeUrlToLbryUri(
                "https://odysee.com/@Odysee:8/channel-roundup-may-2026:e?r=123"
            )
        )
        assertEquals(
            "lbry://@Veritasium",
            OdyseeClient.odyseeUrlToLbryUri("https://lbry.tv/@Veritasium/")
        )

        val utf8Url = OdyseeClient.lbryUrlToOdyseeUrl("lbry://@Creator#1/Une-surprise-%C3%A0#a")
        assertTrue(utf8Url.startsWith("https://odysee.com/@Creator:1/"))
        val utf8Odysee = OdyseeClient.lbryUrlToOdyseeUrl("lbry://@Creator#1/Une-surprise-à#a")
        assertEquals(
            "https://odysee.com/@Creator:1/Une-surprise-%C3%A0:a",
            utf8Odysee
        )
        assertEquals(
            "lbry://@Creator#1/Une-surprise-à#a",
            OdyseeClient.odyseeUrlToLbryUri(utf8Odysee)
        )

        val allIds = EuphratesServices.getAllServices().map { it.serviceId }
        assertTrue(allIds.contains(EuphratesServices.ODYSEE_ID))
        assertTrue(EuphratesServices.isCustomService(EuphratesServices.ODYSEE_ID))
        assertEquals(
            EuphratesServices.ODYSEE_ID,
            EuphratesServices.getService("Odysee").serviceId
        )

        assertEquals(
            StreamingService.LinkType.CHANNEL,
            EuphratesServices.Odysee.getLinkTypeByUrl("https://odysee.com/@Odysee:8")
        )
        assertEquals(
            StreamingService.LinkType.CHANNEL,
            EuphratesServices.Odysee.getLinkTypeByUrl("https://odysee.com/@Veritasium")
        )
        assertEquals(
            StreamingService.LinkType.STREAM,
            EuphratesServices.Odysee.getLinkTypeByUrl(
                "https://odysee.com/@Odysee:8/channel-roundup-may-2026:e"
            )
        )
        assertEquals(
            StreamingService.LinkType.STREAM,
            EuphratesServices.Odysee.getLinkTypeByUrl("https://odysee.com/some-video:abc123")
        )
        assertEquals(
            StreamingService.LinkType.NONE,
            EuphratesServices.Odysee.getLinkTypeByUrl("https://odysee.com/trending")
        )
        assertEquals(
            StreamingService.LinkType.NONE,
            EuphratesServices.Odysee.getLinkTypeByUrl("https://odysee.com/\$/search?q=linux")
        )
        assertTrue(YtDlpUrlHelper.isSupportedExternalUrl("https://odysee.com/@Odysee:8/test:1"))
        assertFalse(YtDlpUrlHelper.isNativeNewPipeUrl("https://odysee.com/@Odysee:8/test:1"))
    }

    @Test
    fun parsesClaimSearchAndChannelResolveJson() {
        val searchJson = """
            {
              "items": [
                {
                  "claim_id": "c3d0a26daf555e869b392ec8162bec77f9d67706",
                  "name": "immune-system",
                  "canonical_url": "lbry://@DrJohnBergman#1/immune-system#c3d0a26daf",
                  "value": {
                    "title": "How to Work With the Immune System",
                    "stream_type": "video",
                    "source": {"sd_hash": "abcdef123456"},
                    "video": {"duration": 2388, "width": 1280, "height": 720},
                    "thumbnail": {"url": "https://thumbs.odycdn.com/thumb1.webp"}
                  },
                  "signing_channel": {
                    "claim_id": "1e2ba4bfa1a1812b71bffd7ae40d4ce3a61edb4a",
                    "name": "@DrJohnBergman",
                    "canonical_url": "lbry://@DrJohnBergman#1",
                    "value": {
                      "title": "Dr Bergman DC",
                      "thumbnail": {"url": "https://thumbnails.lbry.com/avatar.jpg"}
                    }
                  }
                }
              ]
            }
        """.trimIndent()
        val items = OdyseeClient.parseClaimSearchItems(JsonParser.`object`().from(searchJson))
        assertEquals(1, items.size)
        assertEquals("How to Work With the Immune System", items[0].title)
        assertEquals(
            "https://odysee.com/@DrJohnBergman:1/immune-system:c3d0a26daf",
            items[0].url
        )
        assertEquals("Dr Bergman DC", items[0].uploader)
        assertEquals("https://odysee.com/@DrJohnBergman:1", items[0].uploaderUrl)
        assertEquals("https://thumbnails.lbry.com/avatar.jpg", items[0].uploaderAvatarUrl)
        assertEquals("2388s", items[0].durationText)
        assertEquals(ExternalPlatform.ODYSEE, items[0].platform)
        assertFalse(items[0].isLive)

        val channelJson = """
            {
              "lbry://@DrJohnBergman#1": {
                "claim_id": "1e2ba4bfa1a1812b71bffd7ae40d4ce3a61edb4a",
                "name": "@DrJohnBergman",
                "canonical_url": "lbry://@DrJohnBergman#1",
                "value": {
                  "title": "Adaptive Physiology",
                  "description": "Channel bio",
                  "thumbnail": {"url": "https://thumbnails.lbry.com/avatar.jpg"},
                  "cover": {"url": "https://thumbnails.lbry.com/banner.jpg"}
                }
              }
            }
        """.trimIndent()
        val chInfo = OdyseeClient.parseChannelResolveJson(
            JsonParser.`object`().from(channelJson),
            "https://odysee.com/@DrJohnBergman:1"
        )
        assertNotNull(chInfo)
        assertEquals("1e2ba4bfa1a1812b71bffd7ae40d4ce3a61edb4a", chInfo!!.id)
        assertEquals("Adaptive Physiology", chInfo.name)
        assertEquals("https://odysee.com/@DrJohnBergman:1", chInfo.url)
        assertEquals("Channel bio", chInfo.description)
        assertEquals("https://thumbnails.lbry.com/avatar.jpg", chInfo.avatarUrl)
        assertEquals("https://thumbnails.lbry.com/banner.jpg", chInfo.bannerUrl)
    }

    @Test
    fun parsesVodFallbackAudioLiveStreamsAndComments() {
        val vodClaimJson = """
            {
              "claim_id": "c3d0a26daf555e869b392ec8162bec77f9d67706",
              "name": "sample-video",
              "canonical_url": "lbry://@Odysee#8/sample-video#c3d0a26daf",
              "value": {
                "title": "Sample Odysee Video",
                "description": "Video description",
                "stream_type": "video",
                "tags": ["linux", "open-source"],
                "license": "CC-BY",
                "source": {"sd_hash": "1fc9dd9999", "media_type": "video/mp4"},
                "video": {"duration": 120, "width": 1920, "height": 1080},
                "thumbnail": {"url": "https://thumbs.odycdn.com/v.webp"}
              },
              "signing_channel": {
                "claim_id": "80d2590ad04e36fb1d077a9b9e3a8bba76defdf8",
                "name": "@Odysee",
                "canonical_url": "lbry://@Odysee#8",
                "value": {
                  "title": "Odysee",
                  "thumbnail": {"url": "https://thumbs.odycdn.com/ch.jpg"}
                }
              }
            }
        """.trimIndent()
        val vodClaim = JsonParser.`object`().from(vodClaimJson)
        val expectedStreamUrl =
            "https://player.odycdn.com/v6/streams/" +
                "c3d0a26daf555e869b392ec8162bec77f9d67706/1fc9dd.mp4"
        val getJson = """{"streaming_url": "$expectedStreamUrl"}"""
        val vodMedia = OdyseeClient.parseStreamResolveAndGetJson(
            "https://odysee.com/@Odysee:8/sample-video:c3d0a26daf",
            vodClaim,
            JsonParser.`object`().from(getJson)
        )
        assertNotNull(vodMedia)
        assertEquals("Sample Odysee Video", vodMedia!!.title)
        assertEquals(120L, vodMedia.durationSec)
        assertEquals("Odysee", vodMedia.uploader)
        assertEquals("https://odysee.com/@Odysee:8", vodMedia.uploaderUrl)
        assertEquals("https://thumbs.odycdn.com/ch.jpg", vodMedia.uploaderAvatarUrl)
        assertEquals(1, vodMedia.formats.size)
        assertEquals(1080, vodMedia.formats[0].height)
        val streamInfo = YtDlpStreamInfoMapper.toStreamInfo(
            EuphratesServices.ODYSEE_ID,
            vodMedia.webpageUrl,
            vodMedia
        )
        assertEquals(1, streamInfo.videoStreams.size)
        assertEquals("1080p", streamInfo.videoStreams[0].resolution)

        val sdFallbackMedia = OdyseeClient.parseStreamResolveAndGetJson(
            "https://odysee.com/@Odysee:8/sample-video:c3d0a26daf",
            vodClaim,
            null
        )
        assertNotNull(sdFallbackMedia)
        assertEquals(expectedStreamUrl, sdFallbackMedia!!.directUrl)

        val audioClaimJson = """
            {
              "claim_id": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
              "name": "sample-audio",
              "canonical_url": "lbry://@Podcast#1/sample-audio#aaaa",
              "value": {
                "title": "Sample Audio",
                "stream_type": "audio",
                "source": {"sd_hash": "abcdef12", "media_type": "audio/mpeg"},
                "audio": {"duration": 300}
              }
            }
        """.trimIndent()
        val audioMedia = OdyseeClient.parseStreamResolveAndGetJson(
            "https://odysee.com/@Podcast:1/sample-audio:aaaa",
            JsonParser.`object`().from(audioClaimJson),
            JsonParser.`object`().from("""{"streaming_url":"https://player.odycdn.com/a.mp3"}""")
        )
        assertNotNull(audioMedia)
        val audioInfo = YtDlpStreamInfoMapper.toStreamInfo(
            EuphratesServices.ODYSEE_ID,
            audioMedia!!.webpageUrl,
            audioMedia
        )
        assertEquals(1, audioInfo.audioStreams.size)
        assertEquals(0, audioInfo.videoStreams.size)

        val liveMedia = OdyseeClient.parseStreamResolveAndGetJson(
            "https://odysee.com/@Odysee:8/live:1",
            vodClaim,
            null,
            liveStreamUrl = "https://stream.odysee.live/hls/live.m3u8"
        )
        assertNotNull(liveMedia)
        assertTrue(liveMedia!!.isLive)
        assertEquals("https://stream.odysee.live/hls/live.m3u8", liveMedia.manifestUrl)

        val commentsJson = """
            {
              "page": 1,
              "total_pages": 3,
              "total_items": 55,
              "items": [
                {
                  "comment_id": "c1",
                  "comment": "Great video!",
                  "timestamp": 1780063253,
                  "channel_name": "@Odysee",
                  "channel_url": "lbry://@Odysee#8",
                  "is_pinned": true,
                  "is_creator": true,
                  "is_hidden": false
                },
                {
                  "comment_id": "c2",
                  "comment": "Hidden spam",
                  "is_hidden": true
                }
              ]
            }
        """.trimIndent()
        val commentsPage = OdyseeClient.parseCommentsJson(
            JsonParser.`object`().from(commentsJson),
            1
        )
        assertEquals(55, commentsPage.totalCount)
        assertEquals("2", commentsPage.nextPageToken)
        assertEquals(1, commentsPage.items.size)
        assertEquals("Great video!", commentsPage.items[0].text)
        assertEquals("@Odysee", commentsPage.items[0].uploaderName)
        assertEquals("https://odysee.com/@Odysee:8", commentsPage.items[0].uploaderUrl)
        assertTrue(commentsPage.items[0].isPinned)
        assertTrue(commentsPage.items[0].isCreator)
    }

    @Test
    fun checksOdyseeHeadersMasterM3u8VariantsClaimIdsAndPlusPreservation() {
        assertTrue(EuphratesDataSourceFactory.requiresOdyseeHeaders("player.odycdn.com"))
        assertTrue(EuphratesDataSourceFactory.requiresOdyseeHeaders("odysee.com"))
        assertTrue(EuphratesDataSourceFactory.requiresOdyseeHeaders("stream.odysee.live"))
        assertFalse(EuphratesDataSourceFactory.requiresOdyseeHeaders("googlevideo.com"))
        assertFalse(EuphratesDataSourceFactory.requiresOdyseeHeaders("youtube.com"))
        assertFalse(EuphratesDataSourceFactory.requiresOdyseeHeaders(null))

        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:6
            #EXT-X-STREAM-INF:BANDWIDTH=655600,RESOLUTION=640x360,CODECS="avc1.4d401f,mp4a.40.2"
            v2.m3u8

            #EXT-X-STREAM-INF:BANDWIDTH=4026000,RESOLUTION=1920x1080,CODECS="avc1.4d402a,mp4a.40.2"
            v0.m3u8

            #EXT-X-STREAM-INF:BANDWIDTH=2890800,RESOLUTION=1280x720,CODECS="avc1.4d4020,mp4a.40.2"
            v1.m3u8

            #EXT-X-STREAM-INF:BANDWIDTH=215600,RESOLUTION=256x144,CODECS="avc1.4d400b,mp4a.40.2"
            v3.m3u8
        """.trimIndent()
        val variants = OdyseeClient.parseMasterM3u8Variants(
            m3u8,
            "https://player.odycdn.com/v6/streams/abc/def/master.m3u8"
        )
        assertEquals(4, variants.size)
        assertEquals("1080p", variants[0].resolution)
        assertEquals(
            "https://player.odycdn.com/v6/streams/abc/def/v0.m3u8",
            variants[0].manifestUrl
        )
        assertEquals("720p", variants[1].resolution)
        assertEquals("360p", variants[2].resolution)
        assertEquals("144p", variants[3].resolution)

        val hex40 = "80d2590ad04e36fb1d077a9b9e3a8bba76defdf8"
        assertEquals(hex40, OdyseeClient.extractClaimIdCandidate(hex40))
        assertEquals(hex40, OdyseeClient.extractClaimIdCandidate("https://odysee.com/$hex40/"))
        assertEquals(null, OdyseeClient.extractClaimIdCandidate("https://odysee.com/@Odysee:8"))

        assertEquals(
            "lbry://@Dev#1/C++-guide#a",
            OdyseeClient.odyseeUrlToLbryUri("https://odysee.com/@Dev:1/C++-guide:a")
        )
    }
}
