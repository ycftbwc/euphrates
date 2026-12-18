package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.sponsorblock.SkipDecision
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockAction
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockCategory
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockClient
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockSegment

class SponsorBlockTest {
    @Test
    fun sha256HashPrefixMatchesKnownFourHexChars() {
        val prefix = SponsorBlockClient.sha256Prefix4("dQw4w9WgXcQ")
        assertEquals(4, prefix.length)
        assertTrue(prefix.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun parsesHashPrefixResponseAndIgnoresOtherVideos() {
        val json = """
            [
              {
                "videoID": "other123456",
                "segments": [{"category":"sponsor","segment":[1.0,5.0],"UUID":"u0","actionType":"skip"}]
              },
              {
                "videoID": "target12345",
                "segments": [
                  {"category":"outro","segment":[90.0,100.0],"UUID":"u2","actionType":"skip"},
                  {"category":"sponsor","segment":[10.5,25.0],"UUID":"u1","actionType":"skip"},
                  {"category":"poi_highlight","segment":[42.0,42.0],"UUID":"u3","actionType":"poi"}
                ]
              }
            ]
        """.trimIndent()
        val parsed = SponsorBlockClient.parseHashPrefixResponse(json, "target12345")
        assertEquals(3, parsed.size)
        assertEquals(SponsorBlockCategory.SPONSOR, parsed[0].category)
        assertEquals(10_500L, parsed[0].startMs)
        assertEquals(25_000L, parsed[0].endMs)
        assertEquals(SponsorBlockCategory.POI_HIGHLIGHT, parsed[1].category)
        assertEquals(SponsorBlockCategory.OUTRO, parsed[2].category)
    }

    @Test
    fun autoSkipAndUnskipPreventsReSkippingSameSegment() {
        val ctrl = org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockController { cat ->
            if (cat == SponsorBlockCategory.SPONSOR) {
                SponsorBlockAction.AUTO_SKIP
            } else {
                SponsorBlockAction.MANUAL_SKIP
            }
        }
        ctrl.setSegments(
            listOf(
                SponsorBlockSegment("uuid-1", SponsorBlockCategory.SPONSOR, 10_000L, 30_000L),
                SponsorBlockSegment("uuid-2", SponsorBlockCategory.INTRO, 40_000L, 50_000L)
            )
        )

        val d1 = ctrl.evaluate(12_000L)
        assertTrue(d1 is SkipDecision.AutoSkip)
        assertEquals(30_000L, (d1 as SkipDecision.AutoSkip).targetMs)
        assertTrue(ctrl.canUnskip())

        val start = ctrl.markUnskipped()
        assertEquals(10_000L, start)
        assertFalse(ctrl.canUnskip())
        assertEquals(SkipDecision.None, ctrl.evaluate(15_000L))

        val d2 = ctrl.evaluate(42_000L)
        assertTrue(d2 is SkipDecision.ShowManualSkip)
    }
}
