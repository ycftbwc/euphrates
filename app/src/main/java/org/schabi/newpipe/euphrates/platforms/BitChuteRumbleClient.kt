package org.schabi.newpipe.euphrates.platforms

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.net.URI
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
    RUMBLE("Rumble"),
    ODYSEE("Odysee")
}

data class PlatformSearchItem(
    val title: String,
    val url: String,
    val uploader: String,
    val thumbnailUrl: String,
    val durationText: String,
    val platform: ExternalPlatform,
    val isLive: Boolean = false,
    val uploaderUrl: String = "",
    val viewCount: Long = -1L,
    val uploaderAvatarUrl: String = ""
)

data class PlatformChannelInfo(
    val id: String,
    val name: String,
    val url: String,
    val description: String = "",
    val avatarUrl: String = "",
    val bannerUrl: String = "",
    val subscriberCount: Long = -1L,
    val isVerified: Boolean = false
)

data class PlatformVideosPage(
    val items: List<PlatformSearchItem>,
    val nextPageToken: String? = null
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
    private const val PAGE_LIMIT = 25
    private val BITCHUTE_VIDEO_ID_REGEX = Regex("""/video/([A-Za-z0-9_-]+)""")
    private val BITCHUTE_CHANNEL_ID_REGEX = Regex("""/channel/([^/?#]+)""")
    private val RUMBLE_EMBED_URL_REGEX = Regex("""rumble\.com/embed/(v[a-z0-9]+)""")
    private val RUMBLE_VIDEO_FIELD_REGEX = Regex(""""video"\s*:\s*"(v[a-z0-9]+)"""")
    private val RUMBLE_CHANNEL_PATH_REGEX =
        Regex("""^/(c|user)/([^/?#]+)""", RegexOption.IGNORE_CASE)
    private val RUMBLE_FOLLOWERS_REGEX =
        Regex("""([\d.,]+\s*[KMB]?)\s*(?:Followers|Subscribers)""", RegexOption.IGNORE_CASE)
    private val PAGE_PARAM_REGEX = Regex("""[?&]page=(\d+)""")

    private val rumbleCookieJar = InMemoryCookieJar()

    private fun rumbleClient(): OkHttpClient? {
        val base = DownloaderImpl.getInstance()?.client ?: return null
        return base.newBuilder()
            .cookieJar(rumbleCookieJar)
            .build()
    }

    private fun warmupRumbleCookies(client: OkHttpClient) {
        if (rumbleCookieJar.hasCookie("rumble.com", "RNSC")) return
        val warmupReq = Request.Builder()
            .url("https://rumble.com/videos")
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        runCatching { client.newCall(warmupReq).execute().close() }
    }

    fun search(platform: ExternalPlatform, query: String): List<PlatformSearchItem> {
        return searchPage(platform, query, null).items
    }

    fun searchPage(
        platform: ExternalPlatform,
        query: String,
        pageToken: String?
    ): PlatformVideosPage {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return PlatformVideosPage(emptyList())
        return when (platform) {
            ExternalPlatform.BITCHUTE -> searchBitChutePage(trimmed, pageToken?.toIntOrNull() ?: 0)
            ExternalPlatform.RUMBLE -> searchRumblePage(trimmed, pageToken)
            ExternalPlatform.ODYSEE -> OdyseeClient.searchPage(trimmed, pageToken)
        }
    }

    fun fetchTrending(platform: ExternalPlatform): List<PlatformSearchItem> {
        return fetchTrendingPage(platform, null).items
    }

    fun fetchTrendingPage(platform: ExternalPlatform, pageToken: String?): PlatformVideosPage {
        return when (platform) {
            ExternalPlatform.BITCHUTE -> fetchBitChuteTrendingPage(pageToken?.toIntOrNull() ?: 0)
            ExternalPlatform.RUMBLE -> fetchRumbleTrendingPage(pageToken)
            ExternalPlatform.ODYSEE -> OdyseeClient.fetchTrendingPage(pageToken)
        }
    }

    fun fetchChannel(platform: ExternalPlatform, channelUrl: String): PlatformChannelInfo? {
        return when (platform) {
            ExternalPlatform.BITCHUTE -> fetchBitChuteChannel(channelUrl)
            ExternalPlatform.RUMBLE -> fetchRumbleChannel(channelUrl)
            ExternalPlatform.ODYSEE -> OdyseeClient.fetchChannel(channelUrl)
        }
    }

    fun fetchChannelVideos(
        platform: ExternalPlatform,
        channelUrl: String,
        pageToken: String?
    ): PlatformVideosPage {
        return when (platform) {
            ExternalPlatform.BITCHUTE -> fetchBitChuteChannelVideos(channelUrl, pageToken)
            ExternalPlatform.RUMBLE -> fetchRumbleChannelVideos(channelUrl, pageToken)
            ExternalPlatform.ODYSEE -> OdyseeClient.fetchChannelVideos(channelUrl, pageToken)
        }
    }

    private fun postBitChuteApi(endpoint: String, bodyJson: String): String? {
        val client = DownloaderImpl.getInstance()?.client ?: return null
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

    private fun fetchBitChuteTrendingPage(offset: Int): PlatformVideosPage {
        val safeOffset = offset.coerceAtLeast(0)
        val bodyJson = JsonWriter.string()
            .`object`()
            .value("selection", "trending-day")
            .value("offset", safeOffset)
            .value("limit", PAGE_LIMIT)
            .value("advertisable", true)
            .end()
            .done()
        val respJson = postBitChuteApi("https://api.bitchute.com/api/beta/videos", bodyJson)
            ?: return PlatformVideosPage(emptyList())
        val items = parseBitChuteJson(respJson)
        val next = if (items.size >= PAGE_LIMIT) (safeOffset + items.size).toString() else null
        return PlatformVideosPage(items, next)
    }

    private fun searchBitChutePage(query: String, offset: Int): PlatformVideosPage {
        val safeOffset = offset.coerceAtLeast(0)
        val bodyJson = JsonWriter.string()
            .`object`()
            .value("query", query)
            .value("offset", safeOffset)
            .value("limit", PAGE_LIMIT)
            .value("sensitivity_id", "normal")
            .end()
            .done()
        val respJson = postBitChuteApi("https://api.bitchute.com/api/beta/search/videos", bodyJson)
        if (!respJson.isNullOrBlank()) {
            val apiResults = parseBitChuteJson(respJson)
            if (apiResults.isNotEmpty()) {
                val next = if (apiResults.size >= PAGE_LIMIT) {
                    (safeOffset + apiResults.size).toString()
                } else {
                    null
                }
                return PlatformVideosPage(apiResults, next)
            }
        }
        if (safeOffset > 0) return PlatformVideosPage(emptyList())

        val client = DownloaderImpl.getInstance()?.client ?: return PlatformVideosPage(emptyList())
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val htmlReq = Request.Builder()
            .url("https://www.bitchute.com/search/?query=$encoded&kind=video")
            .header("Accept", "text/html")
            .build()
        val items = runCatching {
            client.newCall(htmlReq).execute().use { resp ->
                if (!resp.isSuccessful) emptyList() else parseBitChuteHtml(resp.body.string())
            }
        }.getOrElse { emptyList() }
        return PlatformVideosPage(items, null)
    }

    private fun extractBitChuteChannelSlug(channelUrlOrId: String): String {
        val trimmed = channelUrlOrId.trim()
        return BITCHUTE_CHANNEL_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)
            ?: trimmed.trim('/')
    }

    private fun fetchBitChuteChannel(channelUrlOrId: String): PlatformChannelInfo? {
        val slugOrId = extractBitChuteChannelSlug(channelUrlOrId)
        if (slugOrId.isEmpty()) return null
        val bodyJson = JsonWriter.string()
            .`object`()
            .value("channel_id", slugOrId)
            .end()
            .done()
        val json = postBitChuteApi("https://api.bitchute.com/api/beta/channel", bodyJson)
            ?: return null
        return parseBitChuteChannelJson(json, channelUrlOrId)
    }

    internal fun parseBitChuteChannelJson(
        json: String,
        fallbackUrl: String
    ): PlatformChannelInfo? = runCatching {
        val root = JsonParser.`object`().from(json)
        val id = root.getString("channel_id", "").trim()
        val name = root.getString("channel_name", "").trim()
        if (id.isEmpty() || name.isEmpty()) return null
        val rawUrl = root.getString("channel_url", "").trim()
        val canonicalUrl = when {
            rawUrl.startsWith("http") -> rawUrl
            rawUrl.isNotBlank() -> "https://www.bitchute.com/${rawUrl.trimStart('/')}"
            else -> "https://www.bitchute.com/channel/$id/"
        }.ifBlank { fallbackUrl }
        val description = root.getString("description", "").trim()
        val avatarUrl = root.getString("thumbnail_url", "").trim()
        val subscriberCount = readJsonLong(root, "subscriber_count", -1L)
        val verified = root.getBoolean("is_verified", false)
        PlatformChannelInfo(
            id = id,
            name = name,
            url = canonicalUrl,
            description = description,
            avatarUrl = avatarUrl,
            subscriberCount = subscriberCount,
            isVerified = verified
        )
    }.getOrNull()

    private fun fetchBitChuteChannelVideos(
        channelUrlOrId: String,
        pageToken: String?
    ): PlatformVideosPage {
        val offset = pageToken?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        var cid = extractBitChuteChannelSlug(channelUrlOrId)
        if (cid.isEmpty()) return PlatformVideosPage(emptyList())

        fun requestVideos(channelId: String): String? {
            val bodyJson = JsonWriter.string()
                .`object`()
                .value("channel_id", channelId)
                .value("offset", offset)
                .value("limit", PAGE_LIMIT)
                .value("order_by", "latest")
                .end()
                .done()
            return postBitChuteApi("https://api.bitchute.com/api/beta/channel/videos", bodyJson)
        }

        var respJson = requestVideos(cid)
        if (respJson.isNullOrBlank() && offset == 0) {
            val resolved = fetchBitChuteChannel(cid)
            if (resolved != null && resolved.id != cid) {
                cid = resolved.id
                respJson = requestVideos(cid)
            }
        }
        if (respJson.isNullOrBlank()) return PlatformVideosPage(emptyList())

        val channelUrl = "https://www.bitchute.com/channel/$cid/"
        val items = parseBitChuteJson(respJson, fallbackUploaderUrl = channelUrl)
        val next = if (items.size >= 10) (offset + items.size).toString() else null
        return PlatformVideosPage(items, next)
    }

    private fun fetchRumbleHtml(url: String): String? {
        val client = rumbleClient() ?: return null
        warmupRumbleCookies(client)
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body.string() else null
            }
        }.getOrNull()
    }

    private fun fetchRumbleTrendingPage(pageToken: String?): PlatformVideosPage {
        val targetUrl = pageToken?.takeIf { it.isNotBlank() }
            ?: "https://rumble.com/videos?sort=views&date=today"
        val html = fetchRumbleHtml(targetUrl)
        if (!html.isNullOrBlank()) {
            val items = parseRumbleHtml(html)
            if (items.isNotEmpty()) {
                return PlatformVideosPage(items, extractRumbleNextPageUrl(html, targetUrl))
            }
        }

        if (pageToken == null) {
            val fallbackUrl = "https://rumble.com/videos"
            val fallbackHtml = fetchRumbleHtml(fallbackUrl)
            if (!fallbackHtml.isNullOrBlank()) {
                val fallbackItems = parseRumbleHtml(fallbackHtml)
                if (fallbackItems.isNotEmpty()) {
                    return PlatformVideosPage(
                        fallbackItems,
                        extractRumbleNextPageUrl(fallbackHtml, fallbackUrl)
                    )
                }
            }

            val app = runCatching { App.instance }.getOrNull()
            if (app != null) {
                val ytItems = runCatching {
                    YtDlpEngine.extractFlatPlaylist(app, targetUrl, ExternalPlatform.RUMBLE, 25)
                }.getOrElse { emptyList() }
                return PlatformVideosPage(ytItems, null)
            }
        }
        return PlatformVideosPage(emptyList())
    }

    private fun searchRumblePage(query: String, pageToken: String?): PlatformVideosPage {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        val searchUrl = pageToken?.takeIf { it.isNotBlank() }
            ?: "https://rumble.com/search/video?q=$encoded"
        val html = fetchRumbleHtml(searchUrl)
        if (!html.isNullOrBlank()) {
            val htmlItems = parseRumbleHtml(html)
            if (htmlItems.isNotEmpty()) {
                return PlatformVideosPage(htmlItems, extractRumbleNextPageUrl(html, searchUrl))
            }
        }
        if (pageToken == null) {
            val app = runCatching { App.instance }.getOrNull()
            if (app != null) {
                val ytItems = runCatching {
                    YtDlpEngine.extractFlatPlaylist(app, searchUrl, ExternalPlatform.RUMBLE, 25)
                }.getOrElse { emptyList() }
                return PlatformVideosPage(ytItems, null)
            }
        }
        return PlatformVideosPage(emptyList())
    }

    private fun fetchRumbleChannel(channelUrl: String): PlatformChannelInfo? {
        val cleanUrl = cleanRumbleUrl(channelUrl)
        if (cleanUrl.isEmpty()) return null
        val html = fetchRumbleHtml(cleanUrl) ?: return null
        return parseRumbleChannelHtml(html, cleanUrl)?.first
    }

    private fun fetchRumbleChannelVideos(
        channelUrl: String,
        pageToken: String?
    ): PlatformVideosPage {
        val cleanChannelUrl = cleanRumbleUrl(channelUrl).trimEnd('/')
        if (cleanChannelUrl.isEmpty()) return PlatformVideosPage(emptyList())
        val targetUrl = pageToken?.takeIf { it.isNotBlank() }
            ?: if (cleanChannelUrl.endsWith("/videos")) {
                cleanChannelUrl
            } else {
                "$cleanChannelUrl/videos"
            }
        val html = fetchRumbleHtml(targetUrl)
        if (!html.isNullOrBlank()) {
            val parsed = parseRumbleChannelHtml(html, cleanChannelUrl)
            val page = parsed?.second
            if (page != null && page.items.isNotEmpty()) {
                val next = extractRumbleNextPageUrl(html, targetUrl) ?: page.nextPageToken
                return PlatformVideosPage(page.items, next)
            }
        }
        if (pageToken == null && targetUrl != cleanChannelUrl) {
            val fallbackHtml = fetchRumbleHtml(cleanChannelUrl)
            if (!fallbackHtml.isNullOrBlank()) {
                val fallbackParsed = parseRumbleChannelHtml(fallbackHtml, cleanChannelUrl)
                if (fallbackParsed != null && fallbackParsed.second.items.isNotEmpty()) {
                    return fallbackParsed.second
                }
            }
        }
        return PlatformVideosPage(emptyList())
    }

    fun extractBitChuteStream(url: String): YtDlpMediaData? {
        val videoId = BITCHUTE_VIDEO_ID_REGEX.find(url)?.groupValues?.getOrNull(1) ?: return null
        val bodyJson = JsonWriter.string()
            .`object`()
            .value("video_id", videoId)
            .end()
            .done()

        val mediaJson = postBitChuteApi(
            "https://api.bitchute.com/api/beta/video/media",
            bodyJson
        ) ?: return null
        val detailJson = postBitChuteApi(
            "https://api.bitchute.com/api/beta/video",
            bodyJson
        ).orEmpty()
        val countsJson = postBitChuteApi(
            "https://api.bitchute.com/api/beta/video/counts",
            bodyJson
        ).orEmpty()
        return parseBitChuteStreamJson(url, detailJson, mediaJson, countsJson)
    }

    internal fun parseBitChuteStreamJson(
        videoUrl: String,
        detailJson: String,
        mediaJson: String,
        countsJson: String = ""
    ): YtDlpMediaData? = runCatching {
        val mediaObj = JsonParser.`object`().from(mediaJson)
        val mediaUrl = mediaObj.getString("media_url", "").trim()
        if (mediaUrl.isBlank()) return null

        val detailObj = if (detailJson.isNotBlank()) {
            runCatching { JsonParser.`object`().from(detailJson) }.getOrNull()
        } else {
            null
        }
        val countsObj = if (countsJson.isNotBlank()) {
            runCatching { JsonParser.`object`().from(countsJson) }.getOrNull()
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
        val channelId = channelObj?.getString("channel_id", "")?.trim().orEmpty()
        val rawChannelUrl = channelObj?.getString("channel_url", "")?.trim().orEmpty()
        val uploaderUrl = when {
            rawChannelUrl.startsWith("http") -> rawChannelUrl
            rawChannelUrl.isNotBlank() -> "https://www.bitchute.com/${rawChannelUrl.trimStart('/')}"
            channelId.isNotBlank() -> "https://www.bitchute.com/channel/$channelId/"
            else -> ""
        }
        val uploaderAvatarUrl = channelObj?.getString("thumbnail_url", "")?.trim().orEmpty()
        val viewCount = detailObj?.let { readJsonLong(it, "view_count", -1L) }?.takeIf { it >= 0L }
            ?: countsObj?.let { readJsonLong(it, "view_count", -1L) }
            ?: -1L
        val likeCount = countsObj?.let { readJsonLong(it, "like_count", -1L) } ?: -1L
        val dislikeCount = countsObj?.let { readJsonLong(it, "dislike_count", -1L) } ?: -1L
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
            uploaderAvatarUrl = uploaderAvatarUrl,
            viewCount = viewCount,
            likeCount = likeCount,
            dislikeCount = dislikeCount,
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
        var pageDescription = ""
        var pageAvatarUrl = ""
        val embedId = directEmbed ?: run {
            val html = fetchRumbleHtml(url) ?: return null
            val doc = Jsoup.parse(html, url)
            pageDescription = doc.selectFirst(
                ".media-description, meta[name=description], meta[property=og:description]"
            )?.let { el ->
                if (el.tagName().equals("meta", ignoreCase = true)) {
                    el.attr("content")
                } else {
                    el.text()
                }
            }?.trim().orEmpty()
            pageAvatarUrl = doc.selectFirst(".media-by--img, .media-by img")?.let {
                it.absUrl("src").ifBlank { it.absUrl("data-src") }
            }.orEmpty()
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

        return parseRumbleEmbedJson(
            pageUrl = url,
            embedId = embedId,
            jsonText = embedJson,
            descriptionOverride = pageDescription,
            uploaderAvatarOverride = pageAvatarUrl
        )
    }

    internal fun extractRumbleEmbedId(url: String, pageHtml: String): String? {
        return RUMBLE_EMBED_URL_REGEX.find(url)?.groupValues?.getOrNull(1)
            ?: RUMBLE_EMBED_URL_REGEX.find(pageHtml)?.groupValues?.getOrNull(1)
            ?: RUMBLE_VIDEO_FIELD_REGEX.find(pageHtml)?.groupValues?.getOrNull(1)
    }

    internal fun parseRumbleEmbedJson(
        pageUrl: String,
        embedId: String,
        jsonText: String,
        descriptionOverride: String = "",
        uploaderAvatarOverride: String = ""
    ): YtDlpMediaData? = runCatching {
        val root = JsonParser.`object`().from(jsonText)
        val title = root.getString("title", "").trim().ifBlank { embedId }
        val author = root.getObject("author", null)
        val uploader = author?.getString("name", "")?.trim().orEmpty().ifBlank { "Rumble" }
        val uploaderUrl = author?.getString("url", "")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let(::cleanRumbleUrl)
            .orEmpty()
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
            relPath.startsWith("http") -> cleanRumbleUrl(relPath)
            relPath.isNotBlank() -> cleanRumbleUrl("https://rumble.com/${relPath.trimStart('/')}")
            else -> cleanRumbleUrl(pageUrl).ifBlank { pageUrl }
        }
        YtDlpMediaData(
            id = embedId,
            title = title,
            webpageUrl = canonicalUrl,
            durationSec = durationSec,
            description = descriptionOverride,
            uploader = uploader,
            uploaderUrl = uploaderUrl,
            uploaderAvatarUrl = uploaderAvatarOverride,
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

    @JvmOverloads
    fun parseBitChuteJson(
        json: String,
        fallbackUploader: String = "",
        fallbackUploaderUrl: String = ""
    ): List<PlatformSearchItem> = runCatching {
        val root = JsonParser.`object`().from(json)
        val arr = root.getArray("videos", null) ?: return emptyList()
        val out = ArrayList<PlatformSearchItem>(arr.size)
        for (i in 0 until arr.size) {
            val obj = arr.getObject(i, null) ?: continue
            val id = obj.getString("video_id", "").trim()
            val title = obj.getString("video_name", "").trim()
            if (id.isEmpty() || title.isEmpty()) continue
            val channelObj = obj.getObject("channel", null)
            val uploader = channelObj?.getString("channel_name", "")?.trim().orEmpty()
                .ifBlank { obj.getString("channel_name", "").trim() }
                .ifBlank { fallbackUploader }
            val channelId = channelObj?.getString("channel_id", "")?.trim().orEmpty()
            val rawChannelUrl = channelObj?.getString("channel_url", "")?.trim().orEmpty()
            val uploaderUrl = when {
                rawChannelUrl.startsWith("http") -> rawChannelUrl

                rawChannelUrl.isNotBlank() ->
                    "https://www.bitchute.com/${rawChannelUrl.trimStart('/')}"

                channelId.isNotBlank() -> "https://www.bitchute.com/channel/$channelId/"

                else -> fallbackUploaderUrl
            }
            val uploaderAvatarUrl = channelObj?.getString("thumbnail_url", "")?.trim().orEmpty()
            val viewCount = readJsonLong(obj, "view_count", -1L)
            val thumb = obj.getString("thumbnail_url", "")
            val duration = obj.getString("duration", "")
            out.add(
                PlatformSearchItem(
                    title = title,
                    url = "https://www.bitchute.com/video/$id/",
                    uploader = uploader,
                    thumbnailUrl = thumb,
                    durationText = duration,
                    platform = ExternalPlatform.BITCHUTE,
                    uploaderUrl = uploaderUrl,
                    viewCount = viewCount,
                    uploaderAvatarUrl = uploaderAvatarUrl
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

    @JvmOverloads
    fun parseRumbleHtml(
        html: String,
        defaultUploader: String = "",
        defaultUploaderUrl: String = ""
    ): List<PlatformSearchItem> {
        val doc = Jsoup.parse(html, "https://rumble.com")
        val out = ArrayList<PlatformSearchItem>()
        val seen = HashSet<String>()

        val gridScript = doc.selectFirst("rum-videos-grid script[type=application/json]")
        if (gridScript != null) {
            val gridItems = parseRumbleVideosGridJson(
                gridScript.data().ifBlank { gridScript.html() },
                defaultUploader,
                defaultUploaderUrl
            )
            for (item in gridItems) {
                if (seen.add(item.url)) {
                    out.add(item)
                }
            }
        }

        val items = doc.select("li.video-listing-entry, div.videostream").ifEmpty {
            doc.select("article.video-item")
        }
        for (el in items) {
            val link = el.selectFirst(
                "a.video-item--a, a.title__link, a.videostream__link, h3 a, a[href^=/v]"
            ) ?: continue
            val rawHref = link.absUrl("href").ifBlank { "https://rumble.com" + link.attr("href") }
            val href = cleanRumbleUrl(rawHref)
            if (href.isBlank() || !seen.add(href)) continue
            val title = el.selectFirst(
                "h3.video-item--title, h3.thumbnail__title, h3"
            )?.text()?.trim().orEmpty()
                .ifBlank { el.selectFirst("img")?.attr("alt")?.trim().orEmpty() }
                .ifBlank { link.text().trim() }
            if (title.isEmpty()) continue
            val uploaderEl = el.selectFirst(
                ".video-item--by-a .ellipsis-1, .video-item--by-a, .channel__name, " +
                    "a[rel=author], .videostream__subfooter a"
            )
            val uploader = if (uploaderEl != null) {
                uploaderEl.clone().apply { select("svg").remove() }.text().trim()
            } else {
                ""
            }.ifBlank { defaultUploader }
            val rawUploaderHref = el.selectFirst(
                "a.video-item--by-a[href], a[rel=author][href], .channel__name[href], " +
                    ".videostream__subfooter a[href]"
            )?.let { it.absUrl("href").ifBlank { it.attr("href") } }.orEmpty()
            val uploaderUrl = cleanRumbleUrl(rawUploaderHref).ifBlank { defaultUploaderUrl }
            val thumb = el.selectFirst("img.video-item--img, img.thumbnail__image, img")?.let {
                it.absUrl("src").ifBlank { it.absUrl("data-src") }
            }.orEmpty()
            val duration = el.selectFirst(
                ".video-item--duration, .videostream__status--duration"
            )?.let { it.attr("data-value").ifBlank { it.text() } }
                ?.trim().orEmpty()
            val isLive = el.selectFirst(".video-item--live, .videostream__status--live") != null
            val viewCount = el.selectFirst(".video-item--views, .videostream__views")
                ?.let { parseCompactCount(it.attr("data-value").ifBlank { it.text() }) }
                ?: -1L
            out.add(
                PlatformSearchItem(
                    title = title,
                    url = href,
                    uploader = uploader,
                    thumbnailUrl = thumb,
                    durationText = duration,
                    platform = ExternalPlatform.RUMBLE,
                    isLive = isLive,
                    uploaderUrl = uploaderUrl,
                    viewCount = viewCount
                )
            )
        }
        return out
    }

    internal fun parseRumbleVideosGridJson(
        jsonText: String,
        defaultUploader: String = "",
        defaultUploaderUrl: String = ""
    ): List<PlatformSearchItem> = runCatching {
        val root = JsonParser.`object`().from(jsonText)
        val arr = root.getArray("items", null) ?: return emptyList()
        val out = ArrayList<PlatformSearchItem>(arr.size)
        for (i in 0 until arr.size) {
            val obj = arr.getObject(i, null) ?: continue
            val title = obj.getString("title", "").trim()
            val rawUrl = obj.getString("url", "")
                .ifBlank { obj.getString("relative_url", "") }
                .trim()
            val cleanUrl = cleanRumbleUrl(rawUrl)
            if (title.isEmpty() || cleanUrl.isEmpty()) continue
            val by = obj.getObject("by", null)
            val uploader = by?.getString("name", "")?.trim().orEmpty().ifBlank { defaultUploader }
            val rawByUrl = by?.getString("url", "")
                ?.ifBlank { by.getString("relative_url", "") }
                ?.trim().orEmpty()
            val uploaderUrl = cleanRumbleUrl(rawByUrl).ifBlank { defaultUploaderUrl }
            val uploaderAvatar = by?.getString("thumb", "")?.trim().orEmpty()
            val thumb = obj.getString("thumb", "").trim()
            val durSec = readJsonLong(obj, "duration", -1L)
            val durText = if (durSec > 0L) "${durSec}s" else ""
            val isLive = obj.getBoolean("live", false) || obj.getInt("livestream_status", 0) == 2
            val views = readJsonLong(obj, "views", -1L)
            out.add(
                PlatformSearchItem(
                    title = title,
                    url = cleanUrl,
                    uploader = uploader,
                    thumbnailUrl = thumb,
                    durationText = durText,
                    platform = ExternalPlatform.RUMBLE,
                    isLive = isLive,
                    uploaderUrl = uploaderUrl,
                    viewCount = views,
                    uploaderAvatarUrl = uploaderAvatar
                )
            )
        }
        out
    }.getOrElse { emptyList() }

    internal fun extractRumbleNextPageUrl(html: String, currentUrl: String): String? {
        val doc = Jsoup.parse(html, currentUrl)
        val directNext = doc.selectFirst(
            "link[rel=next][href], a[rel=next][href], a.paginator--link[aria-label*=next i][href]"
        )?.absUrl("href")?.trim().orEmpty()
        if (directNext.isNotEmpty()) return directNext

        val currentPage = PAGE_PARAM_REGEX.find(currentUrl)
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: 1
        val nextPage = currentPage + 1
        val targetParam = "page=$nextPage"
        for (a in doc.select("a[href]")) {
            val abs = a.absUrl("href").trim()
            if (abs.contains(targetParam)) {
                return abs
            }
        }
        return null
    }

    internal fun parseRumbleChannelHtml(
        html: String,
        channelUrl: String
    ): Pair<PlatformChannelInfo, PlatformVideosPage>? {
        val cleanUrl = cleanRumbleUrl(channelUrl).ifBlank { channelUrl }
        val uri = runCatching { URI(cleanUrl) }.getOrNull()
        val path = uri?.path?.trimEnd('/').orEmpty()
        val idMatch = RUMBLE_CHANNEL_PATH_REGEX.find(path)
        val channelId = if (idMatch != null) {
            "${idMatch.groupValues[1].lowercase()}/${idMatch.groupValues[2]}"
        } else {
            path.trimStart('/')
        }

        val doc = Jsoup.parse(html, cleanUrl)
        val name = doc.selectFirst(".channel-header--title h1, h1")?.text()?.trim().orEmpty()
            .ifBlank { channelId }
        val avatarUrl = doc.selectFirst("img.channel-header--img")?.let {
            it.absUrl("src").ifBlank { it.absUrl("data-src") }
        }.orEmpty()
        val bannerUrl = doc.selectFirst("img.channel-header--backsplash-img")?.let {
            it.absUrl("src").ifBlank { it.absUrl("data-src") }
        }.orEmpty()
        val isVerified = doc.selectFirst(".channel-header--verified") != null
        val headerText = doc.selectFirst(".channel-header--title, .channel-header--content")
            ?.text().orEmpty()
        val followersMatch = RUMBLE_FOLLOWERS_REGEX.find(headerText)
        val subscriberCount = parseCompactCount(followersMatch?.groupValues?.getOrNull(1))
        val description = doc.selectFirst("meta[name=description], meta[property=og:description]")
            ?.attr("content")?.trim().orEmpty()

        val videos = parseRumbleHtml(html, defaultUploader = name, defaultUploaderUrl = cleanUrl)
        val nextPage = extractRumbleNextPageUrl(html, cleanUrl)
        val info = PlatformChannelInfo(
            id = channelId,
            name = name,
            url = cleanUrl,
            description = description,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            subscriberCount = subscriberCount,
            isVerified = isVerified
        )
        return info to PlatformVideosPage(videos, nextPage)
    }

    fun cleanRumbleUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val abs = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> "https://rumble.com$trimmed"
            else -> "https://rumble.com/$trimmed"
        }
        val uri = runCatching { URI(abs) }.getOrNull() ?: return abs
        val host = uri.host?.lowercase().orEmpty()
        if (host != "rumble.com" && !host.endsWith(".rumble.com")) return abs
        val path = uri.rawPath.orEmpty()
        if (path.startsWith("/search") || path.startsWith("/videos")) {
            return abs
        }
        val cleanPath = if (path == "/") "/" else path.trimEnd('/')
        return "https://$host$cleanPath"
    }

    fun parseCompactCount(text: String?): Long {
        val raw = text?.trim()?.replace(",", "")?.uppercase().orEmpty()
        if (raw.isEmpty()) return -1L
        val multiplier = when {
            raw.endsWith("B") -> 1_000_000_000.0
            raw.endsWith("M") -> 1_000_000.0
            raw.endsWith("K") -> 1_000.0
            else -> 1.0
        }
        val numPart = if (multiplier > 1.0) raw.dropLast(1).trim() else raw
        val parsed = numPart.toDoubleOrNull() ?: return -1L
        return (parsed * multiplier).toLong()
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
