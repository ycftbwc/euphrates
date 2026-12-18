package org.schabi.newpipe.euphrates.platforms

import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonWriter
import java.net.URLEncoder
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.schabi.newpipe.App
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.ytdlp.YtDlpEngine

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
    val platform: ExternalPlatform
)

object BitChuteRumbleClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"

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
        val url = "https://rumble.com/videos?sort=views&date=today"
        val htmlItems = fetchRumbleHtmlItems(url)
        if (htmlItems.isNotEmpty()) return htmlItems
        val app = runCatching { App.instance }.getOrNull() ?: return emptyList()
        return runCatching {
            YtDlpEngine.extractFlatPlaylist(app, url, ExternalPlatform.RUMBLE, 25)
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
        val client = DownloaderImpl.getInstance()?.client ?: return emptyList()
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
        val items = doc.select("li.video-listing-entry, div.videostream")
        for (el in items) {
            val link = el.selectFirst("a.title__link, a.videostream__link, h3 a") ?: continue
            val href = link.absUrl("href").ifBlank { "https://rumble.com" + link.attr("href") }
            if (href.isBlank() || !seen.add(href)) continue
            val title = el.selectFirst("h3.thumbnail__title, h3.video-item--title, h3")?.text()
                ?.trim().orEmpty().ifBlank { link.text().trim() }
            if (title.isEmpty()) continue
            val uploader = el.selectFirst(".channel__name, .video-item--by-a, address")?.text()
                ?.trim().orEmpty()
            val thumb = el.selectFirst("img")?.let {
                it.absUrl("src").ifBlank { it.absUrl("data-src") }
            }.orEmpty()
            val duration = el.selectFirst(".videostream__status--duration, .video-item--duration")
                ?.text()?.trim().orEmpty()
            out.add(
                PlatformSearchItem(
                    title = title,
                    url = href,
                    uploader = uploader,
                    thumbnailUrl = thumb,
                    durationText = duration,
                    platform = ExternalPlatform.RUMBLE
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
