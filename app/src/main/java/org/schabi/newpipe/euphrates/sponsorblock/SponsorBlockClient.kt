package org.schabi.newpipe.euphrates.sponsorblock

import android.content.Context
import com.grack.nanojson.JsonParser
import java.net.URLEncoder
import java.security.MessageDigest
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.auth.OriginalTitleResolver
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

object SponsorBlockClient {
    private const val BILIBILI_SB_API = "https://bsbsb.top"
    private val cache = object : LinkedHashMap<String, List<SponsorBlockSegment>>(128, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<SponsorBlockSegment>>
        ): Boolean = size > 128
    }
    private val bvidRegex = Regex("(BV[0-9A-Za-z]{10})")

    fun fetchSegments(
        context: Context,
        streamUrl: String?,
        uploaderName: String? = null,
        uploaderUrl: String? = null
    ): List<SponsorBlockSegment> {
        if (!EuphratesPrefs.isSponsorBlockEnabled(context)) return emptyList()
        if (isWhitelistedChannel(context, uploaderName, uploaderUrl)) return emptyList()

        val target = resolveTarget(context, streamUrl) ?: return emptyList()
        val cacheKey = "${target.apiBase}:${target.videoId}"
        synchronized(cache) { cache[cacheKey] }?.let { return it }

        val activeCategories = SponsorBlockCategory.entries.filter { cat ->
            val act = EuphratesPrefs.getSponsorBlockCategoryAction(
                context,
                cat.apiKey,
                cat.defaultAction.name
            )
            act != SponsorBlockAction.IGNORE.name
        }
        if (activeCategories.isEmpty()) return emptyList()

        val client = DownloaderImpl.getInstance()?.client ?: return emptyList()
        val catsParam = URLEncoder.encode(
            activeCategories.joinToString(prefix = "[", postfix = "]") { "\"${it.apiKey}\"" },
            Charsets.UTF_8.name()
        )
        val prefix = sha256Prefix4(target.videoId)
        val url = "${target.apiBase}/api/skipSegments/$prefix?categories=$catsParam" +
            "&actionTypes=%5B%22skip%22%2C%22mute%22%2C%22poi%22%2C%22full%22%5D"
        val req = Request.Builder().url(url).header("Accept", "application/json").build()

        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val segments = parseHashPrefixResponse(resp.body.string(), target.videoId)
                synchronized(cache) { cache[cacheKey] = segments }
                segments
            }
        }.getOrElse { emptyList() }
    }

    internal data class Target(val apiBase: String, val videoId: String)

    internal fun resolveTarget(context: Context, streamUrl: String?): Target? {
        if (streamUrl.isNullOrBlank()) return null
        val ytId = OriginalTitleResolver.extractYouTubeId(streamUrl)
        if (ytId != null) {
            return Target(EuphratesPrefs.getSponsorBlockApiUrl(context), ytId)
        }
        if (EuphratesPrefs.isSponsorBlockBilibiliEnabled(context) &&
            streamUrl.lowercase().contains("bilibili.com")
        ) {
            val bv = bvidRegex.find(streamUrl)?.groupValues?.getOrNull(1)
            if (bv != null) return Target(BILIBILI_SB_API, bv)
        }
        return null
    }

    fun isWhitelistedChannel(
        context: Context,
        uploaderName: String?,
        uploaderUrl: String?
    ): Boolean {
        val wl = EuphratesPrefs.getSponsorBlockWhitelistedChannels(context)
        if (wl.isEmpty()) return false
        val nameLower = uploaderName?.trim()?.lowercase().orEmpty()
        val urlLower = uploaderUrl?.trim()?.lowercase().orEmpty()
        return wl.any { entry ->
            (nameLower.isNotEmpty() && nameLower == entry) ||
                (urlLower.isNotEmpty() && urlLower.contains(entry))
        }
    }

    fun sha256Prefix4(videoId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(videoId.toByteArray(Charsets.UTF_8))
        return digest.take(2).joinToString("") { "%02x".format(it) }
    }

    fun parseHashPrefixResponse(json: String, targetVideoId: String): List<SponsorBlockSegment> {
        val root = runCatching { JsonParser.array().from(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SponsorBlockSegment>()
        for (i in 0 until root.size) {
            val obj = root.getObject(i, null) ?: continue
            if (obj.getString("videoID") != targetVideoId) continue
            val segs = obj.getArray("segments", null) ?: continue
            for (j in 0 until segs.size) {
                val segObj = segs.getObject(j, null) ?: continue
                val category = SponsorBlockCategory.fromApiKey(segObj.getString("category", ""))
                    ?: continue
                val arr = segObj.getArray("segment", null) ?: continue
                if (arr.size < 2) continue
                val startMs = (arr.getDouble(0, 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val endMs = (arr.getDouble(1, 0.0) * 1000.0).toLong().coerceAtLeast(startMs)
                val uuid = segObj.getString("UUID", "")
                val actionType = segObj.getString("actionType", "skip")
                out.add(SponsorBlockSegment(uuid, category, startMs, endMs, actionType))
            }
        }
        return out.sortedBy { it.startMs }
    }
}
