package org.schabi.newpipe.euphrates.dearrow

import android.content.Context
import com.grack.nanojson.JsonParser
import java.security.MessageDigest
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.auth.OriginalTitleResolver
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.extractor.stream.StreamInfo

data class DeArrowBranding(
    val title: String?,
    val thumbnailTimestampSec: Double?
)

object DeArrowClient {
    private const val BRANDING_API = "https://sponsor.ajay.app/api/branding/"
    private val cache = object : LinkedHashMap<String, DeArrowBranding>(256, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, DeArrowBranding>
        ): Boolean = size > 256
    }

    @JvmStatic
    fun maybeApplyDeArrow(context: Context?, info: StreamInfo) {
        if (context == null || info.serviceId != 0) return
        if (!EuphratesPrefs.isDeArrowEnabled(context)) return
        val videoId = OriginalTitleResolver.extractYouTubeId(info.url)
            ?: info.id?.takeIf { it.length == 11 }
            ?: return
        val branding = fetchBranding(videoId) ?: return
        if (!branding.title.isNullOrBlank()) {
            OriginalTitleResolver.setInfoName(info, branding.title)
        }
    }

    fun fetchBranding(videoId: String): DeArrowBranding? {
        synchronized(cache) { cache[videoId] }?.let { return it }
        val client = DownloaderImpl.getInstance()?.client ?: return null
        val prefix = sha256Prefix4(videoId)
        val req = Request.Builder()
            .url(BRANDING_API + prefix)
            .header("Accept", "application/json")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                parseBrandingResponse(resp.body.string(), videoId)?.also {
                    synchronized(cache) { cache[videoId] = it }
                }
            }
        }.getOrNull()
    }

    fun sha256Prefix4(videoId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(videoId.toByteArray(Charsets.UTF_8))
        return digest.take(2).joinToString("") { "%02x".format(it) }
    }

    fun parseBrandingResponse(json: String, videoId: String): DeArrowBranding? = runCatching {
        val root = JsonParser.`object`().from(json)
        val videoObj = root.getObject(videoId, null) ?: return null
        val titles = videoObj.getArray("titles", null)
        var bestTitle: String? = null
        var bestVotes = Int.MIN_VALUE
        if (titles != null) {
            for (i in 0 until titles.size) {
                val t = titles.getObject(i, null) ?: continue
                val locked = t.getBoolean("locked", false)
                val votes = t.getInt("votes", 0)
                val text = t.getString("title", "").trim()
                if (text.isNotEmpty() && (locked || votes > bestVotes)) {
                    bestTitle = text
                    bestVotes = if (locked) Int.MAX_VALUE else votes
                }
            }
        }
        val thumbs = videoObj.getArray("thumbnails", null)
        var ts: Double? = null
        if (thumbs != null && thumbs.size > 0) {
            val first = thumbs.getObject(0, null)
            if (first != null && first.has("timestamp") && !first.getBoolean("original", false)) {
                ts = first.getDouble("timestamp")
            }
        }
        if (bestTitle == null && ts == null) null else DeArrowBranding(bestTitle, ts)
    }.getOrNull()
}
