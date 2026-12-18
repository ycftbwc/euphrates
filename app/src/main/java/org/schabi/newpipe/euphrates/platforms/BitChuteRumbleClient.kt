package org.schabi.newpipe.euphrates.platforms

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.schabi.newpipe.App
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.ytdlp.YtDlpEngine
import org.schabi.newpipe.euphrates.ytdlp.YtDlpFormatData
import org.schabi.newpipe.euphrates.ytdlp.YtDlpMediaData

enum class ExternalPlatform(val label: String) {
    BITCHUTE("BitChute"),
    RUMBLE("Rumble")
}

data class PlatformSearchItem(
    val title: String,
    val url: String,
    val uploader: String,
    val thumbnailUrl: String,
    val durationText: String,
    val platform: ExternalPlatform,
    val isLive: Boolean = false
)

private class InMemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val list = store.getOrPut(url.host) { mutableListOf() }
        synchronized(list) {
            for (c in cookies) {
                list.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
                list.add(c)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        val matched = ArrayList<Cookie>()
        for ((_, list) in store) {
            synchronized(list) {
                list.removeAll { it.expiresAt < now }
                for (c in list) {
                    if (c.matches(url)) {
                        matched.add(c)
                    }
                }
            }
        }
        return matched
    }

    fun hasCookie(host: String, name: String): Boolean {
        val now = System.currentTimeMillis()
        for ((_, list) in store) {
            synchronized(list) {
                if (list.any {
                        it.expiresAt >= now &&
                            it.name == name &&
                            (host == it.domain || host.endsWith(".${it.domain}"))
                    }
                ) {
                    return true
                }
            }
        }
        return false
    }
}

object BitChuteRumbleClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"
    private val BITCHUTE_VIDEO_ID_REGEX = Regex("""/video/([A-Za-z0-9_-]+)""")
    private val RUMBLE_EMBED_URL_REGEX = Regex("""rumble\.com/embed/(v[a-z0-9]+)""")
    private val RUMBLE_VIDEO_FIELD_REGEX = Regex(""""video"\s*:\s*"(v[a-z0-9]+)"""")

    private val rumbleCookieJar = InMemoryCookieJar()

    private fun rumbleClient(): OkHttpClient? {
        val base = DownloaderImpl.getInstance()?.client ?: return null
        return base.newBuilder()
            .cookieJar(rumbleCookieJar)
            .build()
    }

    fun search(platform: ExternalPlatform, query: String): List<PlatformSearchItem> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        return when (platform) {
            ExternalPlatform.BITCHUTE -> searchBitChute(trimmed)
            ExternalPlatform.RUMBLE -> searchRumble(trimmed)
        }
    }

    fun fetchTrending(platform: ExternalPlatform): List<PlatformSearchItem> {
        return when (platform) {
            ExternalPlatform.BITCHUTE -> fetchBitChuteTrending()
            ExternalPlatform.RUMBLE -> fetchRumbleTrending()
        }
    }

    private fun fetchBitChuteTrending(): List<PlatformSearchItem> {
        val client = DownloaderImpl.getInstance()?.client ?: return emptyList()
        val bodyJson = JsonWriter.string()
            .`object`()
            .value("selection", "trending-day")
            .value("offset", 0)
            .value("limit", 25)
            .value("advertisable", true)
            .end()
            .done()
        val req = Request.Builder()
            .url("https://api.bitchute.com/api/beta/videos")
            .post(bodyJson.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .header("Origin", "https://www.bitchute.com")
            .header("Referer", "https://www.bitchute.com/")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseBitChuteJson(resp.body.string())
            }
        }.getOrElse { emptyList() }
    }

    private fun fetchRumbleTrending(): List<PlatformSearchItem> {
        val primaryUrl = "https://rumble.com/videos?sort=views&date=today"
        val primaryItems = fetchRumbleHtmlItems(primaryUrl)
        if (primaryItems.isNotEmpty()) return primaryItems

        val fallbackUrl = "https://rumble.com/videos"
        val fallbackItems = fetchRumbleHtmlItems(fallbackUrl)
        if (fallbackItems.isNotEmpty()) return fallbackItems

        val app = runCatching { App.instance }.getOrNull() ?: return emptyList()
        return runCatching {
            YtDlpEngine.extractFlatPlaylist(app, primaryUrl, ExternalPlatform.RUMBLE, 25)
        }.getOrElse { emptyList() }
    }

    private fun searchBitChute(query: String): List<PlatformSearchItem> {
        val client = DownloaderImpl.getInstance()?.client ?: return emptyList()
        val bodyJson = JsonWriter.string()
            .`object`()
            .value("query", query)
            .value("offset", 0)
            .value("limit", 25)
            .value("sensitivity_id", "normal")
            .end()
            .done()
        val apiReq = Request.Builder()
            .url("https://api.bitchute.com/api/beta/search/videos")
            .post(bodyJson.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .header("Origin", "https://www.bitchute.com")
            .header("Referer", "https://www.bitchute.com/")
            .build()

        val apiResults = runCatching {
            client.newCall(apiReq).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseBitChuteJson(resp.body.string())
            }
        }.getOrElse { emptyList() }
        if (apiResults.isNotEmpty()) return apiResults

        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val htmlReq = Request.Builder()
            .url("https://www.bitchute.com/search/?query=$encoded&kind=video")
            .header("Accept", "text/html")
            .build()
        return runCatching {
            client.newCall(htmlReq).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseBitChuteHtml(resp.body.string())
            }
        }.getOrElse { emptyList() }
    }

    private fun searchRumble(query: String): List<PlatformSearchItem> {
        val client = rumbleClient()
        if (client != null && !rumbleCookieJar.hasCookie("rumble.com", "RNSC")) {
            val warmupReq = Request.Builder()
                .url("https://rumble.com/videos")
                .header("User-Agent", BROWSER_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            runCatching { client.newCall(warmupReq).execute().close() }
        }
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val searchUrl = "https://rumble.com/search/video?q=$encoded"
        val htmlItems = fetchRumbleHtmlItems(searchUrl)
        if (htmlItems.isNotEmpty()) return htmlItems
        val app = runCatching { App.instance }.getOrNull() ?: return emptyList()
        return runCatching {
            YtDlpEngine.extractFlatPlaylist(app, searchUrl, ExternalPlatform.RUMBLE, 25)
        }.getOrElse { emptyList() }
    }

    private fun fetchRumbleHtmlItems(url: String): List<PlatformSearchItem> {
        val client = rumbleClient() ?: return emptyList()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseRumbleHtml(resp.body.string())
            }
        }.getOrElse { emptyList() }
    }

    fun extractBitChuteStream(url: String): YtDlpMediaData? {
        val client = DownloaderImpl.getInstance()?.client ?: return null
        val videoId = BITCHUTE_VIDEO_ID_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return null
        val bodyJson = JsonWriter.string()
            .`object`()
            .value("video_id", videoId)
            .end()
            .done()

        fun postBitChute(endpoint: String): String? {
            val req = Request.Builder()
                .url(endpoint)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .header("Accept", "application/json")
                .header("Origin", "https://www.bitchute.com")
                .header("Referer", "https://www.bitchute.com/")
                .build()
            return runCatching {
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body.string() else null
                }
            }.getOrNull()
        }

        val mediaJson = postBitChute("https://api.bitchute.com/api/beta/video/media") ?: return null
        val detailJson = postBitChute("https://api.bitchute.com/api/beta/video").orEmpty()
        return parseBitChuteStreamJson(url, detailJson, mediaJson)
    }

    internal fun parseBitChuteStreamJson(
        videoUrl: String,
        detailJson: String,
        mediaJson: String
    ): YtDlpMediaData? = runCatching {
        val mediaObj = JsonParser.`object`().from(mediaJson)
        val mediaUrl = mediaObj.getString("media_url", "").trim()
        if (mediaUrl.isBlank()) return null

        val detailObj = if (detailJson.isNotBlank()) {
            runCatching { JsonParser.`object`().from(detailJson) }.getOrNull()
        } else {
            null
        }
        val videoId = mediaObj.getString("video_id", "")
            .ifBlank { detailObj?.getString("video_id", "").orEmpty() }
            .ifBlank {
                BITCHUTE_VIDEO_ID_REGEX.find(videoUrl)?.groupValues?.getOrNull(1).orEmpty()
            }
        val title = detailObj?.getString("video_name", "")?.trim().orEmpty()
            .ifBlank { videoUrl }
        val description = detailObj?.getString("description", "").orEmpty()
        val durationSec = parseDurationSeconds(detailObj?.getString("duration", ""))
        val channelObj = detailObj?.getObject("channel", null)
        val uploader = channelObj?.getString("channel_name", "")?.trim().orEmpty()
            .ifBlank { "BitChute" }
        val rawChannelUrl = channelObj?.getString("channel_url", "")?.trim().orEmpty()
        val uploaderUrl = when {
            rawChannelUrl.startsWith("http") -> rawChannelUrl
            rawChannelUrl.isNotBlank() -> "https://www.bitchute.com/${rawChannelUrl.trimStart('/')}"
            else -> ""
        }
        val viewCount = detailObj?.getLong("view_count", -1L) ?: -1L
        val thumb = detailObj?.getString("thumbnail_url", "")?.trim().orEmpty()
        val thumbs = if (thumb.isNotEmpty()) listOf(thumb) else emptyList()
        val tagsArr = detailObj?.getArray("hashtags", null)
        val tags = ArrayList<String>()
        if (tagsArr != null) {
            for (i in 0 until tagsArr.size) {
                tagsArr.getString(i, "").trim().takeIf { it.isNotEmpty() }?.let(tags::add)
            }
        }
        val ext = if (mediaUrl.lowercase().contains(".m3u8")) "m3u8" else "mp4"
        val format = YtDlpFormatData(
            formatId = ext,
            url = mediaUrl,
            ext = ext,
            vcodec = "avc1",
            acodec = "mp4a",
            resolution = "480p"
        )
        YtDlpMediaData(
            id = videoId.ifBlank { videoUrl.hashCode().toString() },
            title = title,
            webpageUrl = videoUrl,
            durationSec = durationSec,
            description = description,
            uploader = uploader,
            uploaderUrl = uploaderUrl,
            viewCount = viewCount,
            directUrl = mediaUrl,
            directExt = ext,
            thumbnailUrls = thumbs,
            tags = tags,
            formats = listOf(format)
        )
    }.getOrNull()

    fun extractRumbleStream(url: String): YtDlpMediaData? {
        val client = rumbleClient() ?: return null
        val directEmbed = RUMBLE_EMBED_URL_REGEX.find(url)?.groupValues?.getOrNull(1)
        val embedId = directEmbed ?: run {
            val pageReq = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .build()
            val html = runCatching {
                client.newCall(pageReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body.string() else null
                }
            }.getOrNull() ?: return null
            extractRumbleEmbedId(url, html)
        } ?: return null

        val embedReq = Request.Builder()
            .url("https://rumble.com/embedJS/u3/?request=video&ver=2&v=$embedId")
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "application/json")
            .header("Referer", url)
            .build()
        val embedJson = runCatching {
            client.newCall(embedReq).execute().use { resp ->
                if (resp.isSuccessful) resp.body.string() else null
            }
        }.getOrNull() ?: return null

        return parseRumbleEmbedJson(url, embedId, embedJson)
    }

    internal fun extractRumbleEmbedId(url: String, pageHtml: String): String? {
        return RUMBLE_EMBED_URL_REGEX.find(url)?.groupValues?.getOrNull(1)
            ?: RUMBLE_EMBED_URL_REGEX.find(pageHtml)?.groupValues?.getOrNull(1)
            ?: RUMBLE_VIDEO_FIELD_REGEX.find(pageHtml)?.groupValues?.getOrNull(1)
    }

    internal fun parseRumbleEmbedJson(
        pageUrl: String,
        embedId: String,
        jsonText: String
    ): YtDlpMediaData? = runCatching {
        val root = JsonParser.`object`().from(jsonText)
        val title = root.getString("title", "").trim().ifBlank { embedId }
        val author = root.getObject("author", null)
        val uploader = author?.getString("name", "")?.trim().orEmpty().ifBlank { "Rumble" }
        val uploaderUrl = author?.getString("url", "")?.trim().orEmpty()
        val durationSec = readJsonLong(root, "duration", -1L)
        val isLive = root.getInt("live", 0) == 2
        val defaultFps = root.getInt("fps", 0)

        val thumbs = ArrayList<String>()
        val thumbArr = root.getArray("t", null)
        if (thumbArr != null) {
            for (i in 0 until thumbArr.size) {
                val tObj = thumbArr.getObject(i, null) ?: continue
                tObj.getString("i", "").trim().takeIf { it.isNotEmpty() }?.let(thumbs::add)
            }
        }
        if (thumbs.isEmpty()) {
            root.getString("i", "").trim().takeIf { it.isNotEmpty() }?.let(thumbs::add)
        }

        val formats = ArrayList<YtDlpFormatData>()
        var hlsManifestUrl = ""
        val uaObj = root.getObject("ua", null)
        val uObj = root.getObject("u", null)

        fun collectVariantMap(container: JsonObject?, kind: String) {
            val mapObj = container?.get(kind) as? JsonObject ?: return
            for ((resKey, rawVal) in mapObj) {
                val entry = rawVal as? JsonObject ?: continue
                val entryUrl = entry.getString("url", "").trim()
                if (entryUrl.isEmpty()) continue
                val meta = entry.getObject("meta", null)
                val w = meta?.getInt("w", 0) ?: 0
                val h = (meta?.getInt("h", 0) ?: 0).takeIf { it > 0 }
                    ?: resKey.toIntOrNull()
                    ?: 0
                val bitrate = meta?.getInt("bitrate", 0) ?: 0
                if (kind == "hls") {
                    if (resKey == "auto" || hlsManifestUrl.isEmpty()) {
                        hlsManifestUrl = entryUrl
                    }
                    if (resKey == "auto") continue
                }
                val (ext, vcodec, acodec) = when (kind) {
                    "webm" -> Triple("webm", "vp9", "opus")
                    else -> Triple("mp4", "avc1", "mp4a")
                }
                formats.add(
                    YtDlpFormatData(
                        formatId = "$kind-$resKey",
                        url = entryUrl,
                        manifestUrl = if (kind == "hls") entryUrl else null,
                        ext = ext,
                        vcodec = vcodec,
                        acodec = acodec,
                        width = w,
                        height = h,
                        fps = defaultFps,
                        tbr = bitrate,
                        resolution = if (h > 0) "${h}p" else "480p"
                    )
                )
            }
        }

        collectVariantMap(uaObj, "mp4")
        collectVariantMap(uaObj, "webm")
        collectVariantMap(uaObj, "hls")

        if (hlsManifestUrl.isEmpty()) {
            val uHls = uObj?.get("hls") as? JsonObject
            hlsManifestUrl = uHls?.getString("url", "")?.trim().orEmpty()
        }
        if (formats.isEmpty() && uObj != null) {
            for (kind in listOf("mp4", "webm", "hls")) {
                val entry = uObj[kind] as? JsonObject ?: continue
                val entryUrl = entry.getString("url", "").trim()
                if (entryUrl.isEmpty()) continue
                val meta = entry.getObject("meta", null)
                val h = meta?.getInt("h", 0) ?: root.getInt("h", 0)
                val w = meta?.getInt("w", 0) ?: root.getInt("w", 0)
                val (ext, vcodec, acodec) = when (kind) {
                    "webm" -> Triple("webm", "vp9", "opus")
                    else -> Triple("mp4", "avc1", "mp4a")
                }
                formats.add(
                    YtDlpFormatData(
                        formatId = kind,
                        url = entryUrl,
                        manifestUrl = if (kind == "hls") entryUrl else null,
                        ext = ext,
                        vcodec = vcodec,
                        acodec = acodec,
                        width = w,
                        height = h,
                        fps = defaultFps,
                        resolution = if (h > 0) "${h}p" else "480p"
                    )
                )
            }
        }

        if (formats.isEmpty() && hlsManifestUrl.isEmpty()) return null

        val relPath = root.getString("l", "").trim()
        val canonicalUrl = when {
            relPath.startsWith("http") -> relPath
            relPath.isNotBlank() -> "https://rumble.com/${relPath.trimStart('/')}"
            else -> pageUrl
        }
        YtDlpMediaData(
            id = embedId,
            title = title,
            webpageUrl = canonicalUrl,
            durationSec = durationSec,
            uploader = uploader,
            uploaderUrl = uploaderUrl,
            manifestUrl = hlsManifestUrl,
            directUrl = formats.firstOrNull()?.url ?: hlsManifestUrl,
            directExt = formats.firstOrNull()?.ext ?: "mp4",
            thumbnailUrls = thumbs,
            isLive = isLive,
            formats = formats
        )
    }.getOrNull()

    private fun readJsonLong(obj: JsonObject, key: String, fallback: Long): Long {
        val raw = obj[key] ?: return fallback
        return when (raw) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull() ?: fallback
            else -> fallback
        }
    }

    fun parseBitChuteJson(json: String): List<PlatformSearchItem> = runCatching {
        val root = JsonParser.`object`().from(json)
        val arr = root.getArray("videos", null) ?: return emptyList()
        val out = ArrayList<PlatformSearchItem>(arr.size)
        for (i in 0 until arr.size) {
            val obj = arr.getObject(i, null) ?: continue
            val id = obj.getString("video_id", "").trim()
            val title = obj.getString("video_name", "").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val uploader = obj.getObject("channel", null)?.getString("channel_name", "").orEmpty()
                .ifBlank { obj.getString("channel_name", "") }
            val thumb = obj.getString("thumbnail_url", "")
            val duration = obj.getString("duration", "")
            out.add(
                PlatformSearchItem(
                    title = title,
                    url = "https://www.bitchute.com/video/$id/",
                    uploader = uploader,
                    thumbnailUrl = thumb,
                    durationText = duration,
                    platform = ExternalPlatform.BITCHUTE
                )
            )
        }
        out
    }.getOrElse { emptyList() }

    fun parseBitChuteHtml(html: String): List<PlatformSearchItem> {
        val doc = Jsoup.parse(html, "https://www.bitchute.com")
        val out = ArrayList<PlatformSearchItem>()
        val cards = doc.select("a[href*=/video/]")
        val seen = HashSet<String>()
        for (a in cards) {
            val href = a.absUrl("href").ifBlank { "https://www.bitchute.com" + a.attr("href") }
            if (!href.contains("/video/") || !seen.add(href)) continue
            val title = a.attr("title").ifBlank { a.text() }.trim()
            if (title.isEmpty()) continue
            val thumb = a.parent()?.selectFirst("img")?.let {
                it.absUrl("data-src").ifBlank { it.absUrl("src") }
            }.orEmpty()
            out.add(
                PlatformSearchItem(
                    title = title,
                    url = href,
                    uploader = "",
                    thumbnailUrl = thumb,
                    durationText = "",
                    platform = ExternalPlatform.BITCHUTE
                )
            )
        }
        return out
    }

    fun parseRumbleHtml(html: String): List<PlatformSearchItem> {
        val doc = Jsoup.parse(html, "https://rumble.com")
        val out = ArrayList<PlatformSearchItem>()
        val seen = HashSet<String>()
        val items = doc.select("li.video-listing-entry, article.video-item, div.videostream")
        for (el in items) {
            val link = el.selectFirst(
                "a.video-item--a, a.title__link, a.videostream__link, h3 a, a[href^=/v]"
            ) ?: continue
            val href = link.absUrl("href").ifBlank { "https://rumble.com" + link.attr("href") }
            if (href.isBlank() || !seen.add(href)) continue
            val title = el.selectFirst("h3.video-item--title, h3.thumbnail__title, h3")
                ?.text()?.trim().orEmpty()
                .ifBlank { el.selectFirst("img")?.attr("alt")?.trim().orEmpty() }
                .ifBlank { link.text().trim() }
            if (title.isEmpty()) continue
            val uploaderEl = el.selectFirst(
                ".video-item--by-a .ellipsis-1, .video-item--by-a, .channel__name, address"
            )
            val uploader = if (uploaderEl != null) {
                uploaderEl.clone().apply { select("svg").remove() }.text().trim()
            } else {
                ""
            }
            val thumb = el.selectFirst("img.video-item--img, img")?.let {
                it.absUrl("src").ifBlank { it.absUrl("data-src") }
            }.orEmpty()
            val duration = el.selectFirst(".video-item--duration, .videostream__status--duration")
                ?.let { it.attr("data-value").ifBlank { it.text() } }
                ?.trim().orEmpty()
            val isLive = el.selectFirst(".video-item--live, .videostream__status--live") != null
            out.add(
                PlatformSearchItem(
                    title = title,
                    url = href,
                    uploader = uploader,
                    thumbnailUrl = thumb,
                    durationText = duration,
                    platform = ExternalPlatform.RUMBLE,
                    isLive = isLive
                )
            )
        }
        return out
    }

    fun parseDurationSeconds(text: String?): Long {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return -1L
        if (raw.endsWith("s")) {
            return raw.dropLast(1).toLongOrNull() ?: -1L
        }
        val parts = raw.split(':').mapNotNull { it.trim().toLongOrNull() }
        if (parts.isEmpty()) return -1L
        var total = 0L
        for (p in parts) {
            total = (total * 60L) + p
        }
        return total
    }
}
