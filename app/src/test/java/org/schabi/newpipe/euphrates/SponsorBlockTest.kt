package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.euphrates.sponsorblock.SkipDecision
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockAction
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockCategory
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockClient
import org.schabi.newpipe.euphrates.sponsorblock.SponsorBlockController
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

    @Test
    fun highlightDisappearsWhenPressedOrIgnoredAfterTimeout() {
        val ctrl = SponsorBlockController { SponsorBlockAction.HIGHLIGHT_ONLY }
        ctrl.setSegments(
            listOf(
                SponsorBlockSegment("hl-1", SponsorBlockCategory.POI_HIGHLIGHT, 45_000L, 45_000L, "poi")
            )
        )

        val first = ctrl.evaluate(1_000L, nowMs = 1_000L)
        assertTrue(first is SkipDecision.ShowHighlight)
        assertTrue(ctrl.evaluate(2_000L, nowMs = 5_000L) is SkipDecision.ShowHighlight)

        // Ignored past HIGHLIGHT_DISPLAY_MS (8_000ms) -> auto-dismissed
        assertEquals(SkipDecision.None, ctrl.evaluate(3_000L, nowMs = 9_500L))
        assertEquals(SkipDecision.None, ctrl.evaluate(4_000L, nowMs = 11_000L))

        // Reset and simulate pressing Jump to Highlight immediately
        val ctrl2 = SponsorBlockController { SponsorBlockAction.HIGHLIGHT_ONLY }
        ctrl2.setSegments(
            listOf(
                SponsorBlockSegment("hl-2", SponsorBlockCategory.POI_HIGHLIGHT, 60_000L, 60_000L, "poi")
            )
        )
        assertTrue(ctrl2.evaluate(1_000L, nowMs = 1_000L) is SkipDecision.ShowHighlight)
        ctrl2.dismissHighlight()
        assertEquals(SkipDecision.None, ctrl2.evaluate(2_000L, nowMs = 2_000L))

        // Reset and simulate seeking past the highlight start timestamp
        val ctrl3 = SponsorBlockController { SponsorBlockAction.HIGHLIGHT_ONLY }
        ctrl3.setSegments(
            listOf(
                SponsorBlockSegment("hl-3", SponsorBlockCategory.POI_HIGHLIGHT, 20_000L, 20_000L, "poi")
            )
        )
        assertEquals(SkipDecision.None, ctrl3.evaluate(25_000L, nowMs = 1_000L))
        assertEquals(SkipDecision.None, ctrl3.evaluate(5_000L, nowMs = 2_000L))
    }
}
