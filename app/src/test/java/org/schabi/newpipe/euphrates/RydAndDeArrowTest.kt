package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.euphrates.auth.OriginalTitleResolver
import org.schabi.newpipe.euphrates.dearrow.DeArrowClient
import org.schabi.newpipe.euphrates.ryd.RydClient
import org.schabi.newpipe.euphrates.ryd.RydVotes
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType

class RydAndDeArrowTest {
    @Test
    fun parsesAndFormatsRydVotesWithOptionalPercentage() {
        val json = """{"likes":9500,"dislikes":500,"rating":4.8}"""
        val votes = RydClient.parseVotes(json)
        assertNotNull(votes)
        assertEquals(500L, votes!!.dislikes)
        assertEquals("500", RydClient.formatDislikes(votes, showPercentage = false))
        assertEquals("500 (5.0%)", RydClient.formatDislikes(votes, showPercentage = true))
        assertEquals("1.5M", RydClient.formatDislikes(RydVotes(0L, 1_500_000L, 1.0), false))
    }

    @Test
    fun deArrowPicksLockedOrHighestVotedTitleAndTimestamp() {
        val json = """
            {
              "abc12345678": {
                "titles": [
                  {"title": "Low Vote", "votes": 1, "locked": false},
                  {"title": "Clear Descriptive Title", "votes": 12, "locked": false}
                ],
                "thumbnails": [{"timestamp": 34.5, "original": false}]
              }
            }
        """.trimIndent()
        val branding = DeArrowClient.parseBrandingResponse(json, "abc12345678")
        assertNotNull(branding)
        assertEquals("Clear Descriptive Title", branding!!.title)
        assertEquals(34.5, branding.thumbnailTimestampSec!!, 0.01)
        assertNull(DeArrowClient.parseBrandingResponse("{}", "missing"))
    }

    @Test
    fun parsesOembedTitleAndExtractsYouTubeIds() {
        assertEquals(
            "Original Creator Title",
            OriginalTitleResolver.parseOembedTitle("""{"title":"Original Creator Title"}""")
        )
        assertEquals("dQw4w9WgXcQ", OriginalTitleResolver.extractYouTubeId("https://youtu.be/dQw4w9WgXcQ?t=5"))
        assertEquals("dQw4w9WgXcQ", OriginalTitleResolver.extractYouTubeId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
    }

    @Test
    fun overridesImmutableStreamInfoNameForOriginalTitleAndDeArrow() {
        val info = StreamInfo(
            0,
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            StreamType.VIDEO_STREAM,
            "dQw4w9WgXcQ",
            "Localized Title",
            0
        )
        OriginalTitleResolver.setInfoName(info, "Original Creator Title")
        assertEquals("Original Creator Title", info.name)
    }
}
