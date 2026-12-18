package org.schabi.newpipe.euphrates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.euphrates.danmaku.DanmakuLayoutEngine
import org.schabi.newpipe.euphrates.danmaku.DanmakuMessage
import org.schabi.newpipe.euphrates.danmaku.YouTubeLiveChatPoller

class DanmakuLayoutEngineTest {
    @Test
    fun assignsNonOverlappingLanesAndExpiresMessages() {
        val engine = DanmakuLayoutEngine(maxLines = 2, scrollDurationMs = 5_000L)
        val m1 = engine.addMessage(DanmakuMessage("1", "Hello"), 1_000L, 120f, 1_000f)
        val m2 = engine.addMessage(DanmakuMessage("2", "World"), 1_050L, 120f, 1_000f)
        val m3 = engine.addMessage(DanmakuMessage("3", "Overflow"), 1_100L, 120f, 1_000f)

        assertNotNull(m1)
        assertNotNull(m2)
        assertEquals(0, m1!!.lane)
        assertEquals(1, m2!!.lane)
        assertNull(m3)

        assertEquals(2, engine.currentItems(3_000L).size)
        assertEquals(0, engine.currentItems(7_000L).size)
    }

    @Test
    fun parsesYouTubeLiveChatAndReplayActions() {
        val json = """
            {
              "continuationContents": {
                "liveChatContinuation": {
                  "continuations": [
                    {"timedContinuationData": {"continuation": "next_tok_123", "timeoutMs": 3000}}
                  ],
                  "actions": [
                    {
                      "replayChatItemAction": {
                        "videoOffsetTimeMsec": "4500",
                        "actions": [
                          {
                            "addChatItemAction": {
                              "item": {
                                "liveChatTextMessageRenderer": {
                                  "id": "msg1",
                                  "authorName": {"simpleText": "Alice"},
                                  "message": {"runs": [{"text": "Nice "}, {"text": "stream!"}]}
                                }
                              }
                            }
                          }
                        ]
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val batch = YouTubeLiveChatPoller.parseLiveChatResponse(json)
        assertEquals("next_tok_123", batch.nextContinuation)
        assertEquals(3_000L, batch.timeoutMs)
        assertEquals(1, batch.messages.size)
        assertEquals("Nice stream!", batch.messages[0].text)
        assertEquals("Alice", batch.messages[0].author)
        assertEquals(4_500L, batch.messages[0].offsetMs)
    }
}
