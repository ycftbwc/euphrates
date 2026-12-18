package org.schabi.newpipe.euphrates.ryd

import android.content.Context
import com.grack.nanojson.JsonParser
import java.util.Locale
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.auth.OriginalTitleResolver
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

data class RydVotes(
    val likes: Long,
    val dislikes: Long,
    val rating: Double
)

object RydClient {
    private const val API_URL = "https://returnyoutubedislikeapi.com/votes?videoId="
    private val cache = object : LinkedHashMap<String, RydVotes>(256, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, RydVotes>
        ): Boolean = size > 256
    }

    @JvmStatic
    fun fetchForUrl(context: Context, url: String): RydVotes? {
        if (!EuphratesPrefs.isRydEnabled(context)) return null
        val videoId = OriginalTitleResolver.extractYouTubeId(url) ?: return null
        synchronized(cache) { cache[videoId] }?.let { return it }

        val client = DownloaderImpl.getInstance()?.client ?: return null
        val req = Request.Builder()
            .url(API_URL + videoId)
            .header("Accept", "application/json")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                parseVotes(resp.body.string())?.also {
                    synchronized(cache) { cache[videoId] = it }
                }
            }
        }.getOrNull()
    }

    fun parseVotes(json: String): RydVotes? = runCatching {
        val obj = JsonParser.`object`().from(json)
        if (!obj.has("dislikes")) return null
        RydVotes(
            likes = obj.getLong("likes", 0L).coerceAtLeast(0L),
            dislikes = obj.getLong("dislikes", 0L).coerceAtLeast(0L),
            rating = obj.getDouble("rating", 0.0)
        )
    }.getOrNull()

    @JvmStatic
    fun formatDislikes(votes: RydVotes, showPercentage: Boolean): String {
        val countStr = shortNumber(votes.dislikes)
        if (!showPercentage) return countStr
        val total = votes.likes + votes.dislikes
        if (total <= 0L) return countStr
        val pct = (votes.dislikes.toDouble() / total.toDouble()) * 100.0
        return String.format(Locale.US, "%s (%.1f%%)", countStr, pct)
    }

    internal fun shortNumber(value: Long): String = when {
        value >= 1_000_000_000L -> String.format(Locale.US, "%.1fB", value / 1_000_000_000.0)
        value >= 1_000_000L -> String.format(Locale.US, "%.1fM", value / 1_000_000.0)
        value >= 1_000L -> String.format(Locale.US, "%.1fK", value / 1_000.0)
        else -> value.toString()
    }
}
