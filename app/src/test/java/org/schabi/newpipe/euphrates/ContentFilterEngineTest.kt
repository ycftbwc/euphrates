package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Test
import org.schabi.newpipe.euphrates.filter.ContentFilterEngine
import org.schabi.newpipe.euphrates.filter.ContentFilterRules
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

class ContentFilterEngineTest {
    @Test
    fun filtersShortsPaidChannelsAndRegexKeywords() {
        val normal = StreamInfoItem(0, "https://www.youtube.com/watch?v=1", "Kotlin Tutorial", StreamType.VIDEO_STREAM).apply {
            uploaderName = "GoodChannel"
            uploaderUrl = "https://www.youtube.com/channel/UCgood"
        }
        val shorts = StreamInfoItem(0, "https://www.youtube.com/shorts/2", "Quick Clip", StreamType.VIDEO_STREAM).apply {
            isShortFormContent = true
            uploaderName = "GoodChannel"
        }
        val paid = StreamInfoItem(0, "https://www.youtube.com/watch?v=3", "Members Video", StreamType.VIDEO_STREAM).apply {
            contentAvailability = ContentAvailability.MEMBERSHIP
            uploaderName = "GoodChannel"
        }
        val blockedChan = StreamInfoItem(0, "https://www.youtube.com/watch?v=4", "Normal Title", StreamType.VIDEO_STREAM).apply {
            uploaderName = "SpamChannel"
        }
        val regexHit = StreamInfoItem(0, "https://www.youtube.com/watch?v=5", "TOP 10 SHOCKING SECRETS", StreamType.VIDEO_STREAM).apply {
            uploaderName = "GoodChannel"
        }
        val channelItem = ChannelInfoItem(0, "https://www.youtube.com/channel/UCspam", "SpamChannel")

        val rules = ContentFilterRules(
            hideShorts = true,
            hidePaid = true,
            blockedKeywords = listOf("/top\\s+\\d+/"),
            blockedChannels = setOf("spamchannel")
        )
        val kept = ContentFilterEngine.filterItems(
            listOf(normal, shorts, paid, blockedChan, regexHit, channelItem),
            rules
        )
        assertEquals(1, kept.size)
        assertEquals("Kotlin Tutorial", kept[0].name)
    }

    @Test
    fun filtersCommentsByMinLikesAndKeywords() {
        val goodComment = CommentsInfoItem(0, "https://www.youtube.com/watch?v=1", "c1").apply {
            commentText = Description.of("Very helpful explanation", Description.Type.PLAIN_TEXT)
            uploaderName = "UserA"
            likeCount = 25
        }
        val lowLikes = CommentsInfoItem(0, "https://www.youtube.com/watch?v=1", "c2").apply {
            commentText = Description.of("First!", Description.Type.PLAIN_TEXT)
            uploaderName = "UserB"
            likeCount = 1
        }
        val spamComment = CommentsInfoItem(0, "https://www.youtube.com/watch?v=1", "c3").apply {
            commentText = Description.of("Check my crypto telegram!", Description.Type.PLAIN_TEXT)
            uploaderName = "Bot"
            likeCount = 100
        }

        val rules = ContentFilterRules(
            commentBlockedKeywords = listOf("crypto", "telegram"),
            commentMinLikes = 5
        )
        val kept = ContentFilterEngine.filterItems(listOf(goodComment, lowLikes, spamComment), rules)
        assertEquals(1, kept.size)
    }
}
