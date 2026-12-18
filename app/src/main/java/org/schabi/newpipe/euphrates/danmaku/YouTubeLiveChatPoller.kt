package org.schabi.newpipe.euphrates.danmaku

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.auth.OriginalTitleResolver

data class LiveChatBatch(
    val messages: List<DanmakuMessage>,
    val nextContinuation: String?,
    val timeoutMs: Long
)

object YouTubeLiveChatPoller {
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private const val WEB_CLIENT_VERSION = "2.20260707.00.00"

    fun fetchInitialContinuation(videoUrl: String): String? {
        val videoId = OriginalTitleResolver.extractYouTubeId(videoUrl) ?: return null
        val client = DownloaderImpl.getInstance()?.client ?: return null
        val req = Request.Builder()
            .url("https://www.youtube.com/watch?v=$videoId")
            .header("User-Agent", DownloaderImpl.USER_AGENT)
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                extractContinuationFromWatchHtml(resp.body.string())
            }
        }.getOrNull()
    }

    fun pollBatch(continuation: String, isReplay: Boolean, playerOffsetMs: Long = 0L): LiveChatBatch? {
        val client = DownloaderImpl.getInstance()?.client ?: return null
        val endpoint = if (isReplay) "get_live_chat_replay" else "get_live_chat"
        val writer = JsonWriter.string()
            .`object`()
            .`object`("context")
            .`object`("client")
            .value("clientName", "WEB")
            .value("clientVersion", WEB_CLIENT_VERSION)
            .value("hl", "en")
            .value("gl", "US")
            .end()
            .end()
            .value("continuation", continuation)
        if (isReplay) {
            writer.`object`("currentPlayerState")
                .value("playerOffsetMs", playerOffsetMs.toString())
                .end()
        }
        val bodyStr = writer.end().done()
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/live_chat/$endpoint?prettyPrint=false")
            .post(bodyStr.toRequestBody(jsonType))
            .header("User-Agent", DownloaderImpl.USER_AGENT)
            .header("Origin", "https://www.youtube.com")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                parseLiveChatResponse(resp.body.string())
            }
        }.getOrNull()
    }

    fun extractContinuationFromWatchHtml(html: String): String? {
        val m = Regex("\"liveChatRenderer\".*?\"continuation\":\"([^\"]+)\"").find(html)
        return m?.groupValues?.getOrNull(1)
    }

    fun parseLiveChatResponse(json: String): LiveChatBatch = runCatching {
        val root = JsonParser.`object`().from(json)
        val contContents = root.getObject("continuationContents")
        val liveChatCont = contContents?.getObject("liveChatContinuation")
            ?: return LiveChatBatch(emptyList(), null, 5_000L)

        var nextCont: String? = null
        var timeoutMs = 4_000L
        val contArr = liveChatCont.getArray("continuations")
        if (contArr != null) {
            for (i in 0 until contArr.size) {
                val c = contArr.getObject(i) ?: continue
                val target = c.getObject("invalidationContinuationData")
                    ?: c.getObject("timedContinuationData")
                    ?: c.getObject("liveChatReplayContinuationData")
                    ?: c.getObject("playerSeekContinuationData")
                if (target != null) {
                    nextCont = target.getString("continuation", "").takeIf { it.isNotBlank() }
                    timeoutMs = target.getLong("timeoutMs", 4_000L).coerceIn(1_500L, 15_000L)
                    if (nextCont != null) break
                }
            }
        }

        val messages = ArrayList<DanmakuMessage>()
        val actions = liveChatCont.getArray("actions")
        if (actions != null) {
            collectActions(actions, messages)
        }
        LiveChatBatch(messages, nextCont, timeoutMs)
    }.getOrElse { LiveChatBatch(emptyList(), null, 5_000L) }

    private fun collectActions(actions: JsonArray, out: MutableList<DanmakuMessage>) {
        for (i in 0 until actions.size) {
            val action = actions.getObject(i) ?: continue
            val replayAction = action.getObject("replayChatItemAction")
            if (replayAction != null) {
                val offsetMs = replayAction.getString("videoOffsetTimeMsec", "0").toLongOrNull() ?: 0L
                val subActions = replayAction.getArray("actions") ?: continue
                for (j in 0 until subActions.size) {
                    extractChatItem(subActions.getObject(j), offsetMs)?.let(out::add)
                }
            } else {
                extractChatItem(action, 0L)?.let(out::add)
            }
        }
    }

    private fun extractChatItem(action: JsonObject?, offsetMs: Long): DanmakuMessage? {
        val addItem = action?.getObject("addChatItemAction")?.getObject("item") ?: return null
        val renderer = addItem.getObject("liveChatTextMessageRenderer")
            ?: addItem.getObject("liveChatPaidMessageRenderer")
            ?: return null
        val id = renderer.getString("id", "").ifBlank { "${offsetMs}_${renderer.hashCode()}" }
        val author = renderer.getObject("authorName")?.getString("simpleText", "").orEmpty()
        val runs = renderer.getObject("message")?.getArray("runs") ?: return null
        val sb = StringBuilder()
        for (k in 0 until runs.size) {
            val r = runs.getObject(k) ?: continue
            val txt = r.getString("text", "")
            if (txt.isNotEmpty()) sb.append(txt)
        }
        val text = sb.toString().trim()
        if (text.isEmpty()) return null
        return DanmakuMessage(id = id, text = text, author = author, offsetMs = offsetMs)
    }
}
