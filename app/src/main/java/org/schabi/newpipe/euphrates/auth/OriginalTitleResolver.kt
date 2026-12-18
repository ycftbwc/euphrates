package org.schabi.newpipe.euphrates.auth

import android.content.Context
import com.grack.nanojson.JsonParser
import java.lang.reflect.Field
import java.net.URLEncoder
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.extractor.Info
import org.schabi.newpipe.extractor.stream.StreamInfo

object OriginalTitleResolver {
    private val cache = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, String>
        ): Boolean = size > 256
    }

    private val infoNameField: Field? by lazy {
        runCatching {
            Info::class.java.getDeclaredField("name").apply { isAccessible = true }
        }.getOrNull()
    }

    @JvmStatic
    fun setInfoName(info: StreamInfo, newTitle: String) {
        if (newTitle.isBlank()) return
        runCatching { infoNameField?.set(info, newTitle) }
    }

    @JvmStatic
    fun maybeApplyOriginalTitle(context: Context?, info: StreamInfo) {
        if (context == null || info.serviceId != 0) return
        if (!EuphratesPrefs.isOriginalTitlesEnabled(context)) return
        val videoId = extractYouTubeId(info.url) ?: info.id?.takeIf { it.length == 11 } ?: return

        val cached = synchronized(cache) { cache[videoId] }
        if (!cached.isNullOrBlank()) {
            setInfoName(info, cached)
            return
        }

        val resolved = fetchOriginalTitle(videoId)
        if (!resolved.isNullOrBlank()) {
            synchronized(cache) { cache[videoId] = resolved }
            setInfoName(info, resolved)
        }
    }

    fun fetchOriginalTitle(videoId: String): String? {
        val downloader = DownloaderImpl.getInstance() ?: return null
        val watchUrl = URLEncoder.encode(
            "https://www.youtube.com/watch?v=$videoId",
            Charsets.UTF_8.name()
        )
        val oembedUrl = "https://www.youtube.com/oembed?url=$watchUrl&format=json"
        val req = Request.Builder()
            .url(oembedUrl)
            .header("Accept-Language", "en")
            .build()
        return runCatching {
            downloader.client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                parseOembedTitle(resp.body.string())
            }
        }.getOrNull()
    }

    fun parseOembedTitle(json: String): String? = runCatching {
        JsonParser.`object`().from(json).getString("title", "").takeIf { it.isNotBlank() }
    }.getOrNull()

    fun extractYouTubeId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val patterns = listOf(
            Regex("[?&]v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("/shorts/([A-Za-z0-9_-]{11})"),
            Regex("/embed/([A-Za-z0-9_-]{11})"),
            Regex("/live/([A-Za-z0-9_-]{11})")
        )
        for (p in patterns) {
            val m = p.find(url)
            if (m != null) return m.groupValues[1]
        }
        return null
    }
}
