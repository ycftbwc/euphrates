package org.schabi.newpipe.euphrates.platforms

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonStringWriter
import com.grack.nanojson.JsonWriter
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.ytdlp.YtDlpFormatData
import org.schabi.newpipe.euphrates.ytdlp.YtDlpMediaData

data class OdyseeCommentItem(
    val commentId: String,
    val text: String,
    val uploaderName: String,
    val uploaderUrl: String,
    val timestampSec: Long,
    val isPinned: Boolean,
    val isCreator: Boolean
)

data class OdyseeCommentsPage(
    val items: List<OdyseeCommentItem>,
    val totalCount: Int,
    val nextPageToken: String? = null
)

object OdyseeClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:133.0) Gecko/20100101 Firefox/133.0"
    private const val LBRY_API_URL = "https://api.na-backend.odysee.com/api/v1/proxy"
    private const val LIGHTHOUSE_SEARCH_URL = "https://lighthouse.odysee.tv/search"
    private const val COMMENTS_API_URL = "https://comments.odysee.com/api/v2"
    private const val LIVESTREAM_API_URL = "https://api.odysee.live/livestream/is_live"
    private const val PAGE_SIZE = 25
    private const val MAX_CACHE_ENTRIES = 500
    private val CLAIM_ID_REGEX = Regex("^[0-9a-f]{40}$", RegexOption.IGNORE_CASE)

    private val RESERVED_FIRST_SEGMENTS = setOf(
        "trending",
        "search",
        "about",
        "privacy",
        "tos",
        "categories",
        "playlists",
        "following",
        "library",
        "uploads",
        "notifications",
        "settings",
        "wallet"
    )

    private val claimIdCache = ConcurrentHashMap<String, String>()
    private val channelIdCache = ConcurrentHashMap<String, String>()

    private fun httpClient(): OkHttpClient {
        return DownloaderImpl.getInstance()?.client ?: OkHttpClient()
    }

    private fun cachePut(cache: ConcurrentHashMap<String, String>, key: String, value: String) {
        if (key.isBlank() || value.isBlank()) return
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        cache[key] = value
    }

    private fun postJsonRpc(
        endpoint: String,
        method: String,
        paramsBuilder: (JsonStringWriter) -> Unit
    ): JsonObject? {
        val writer = JsonWriter.string().`object`()
            .value("jsonrpc", "2.0")
            .value("id", 1)
            .value("method", method)
            .`object`("params")
        paramsBuilder(writer)
        val bodyJson = writer.end().end().done()
        val req = Request.Builder()
            .url(endpoint)
            .post(bodyJson.toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .header("Origin", "https://odysee.com")
            .header("Referer", "https://odysee.com/")
            .header("User-Agent", BROWSER_UA)
            .build()
        return runCatching {
            httpClient().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val root = JsonParser.`object`().from(resp.body.string())
                if (root.getObject("error", null) != null) return@use null
                root.getObject("result", null)
            }
        }.getOrNull()
    }

    private fun getText(url: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Origin", "https://odysee.com")
            .header("Referer", "https://odysee.com/")
            .header("User-Agent", BROWSER_UA)
            .build()
        return runCatching {
            httpClient().newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body.string() else null
            }
        }.getOrNull()
    }

    fun lbryUrlToOdyseeUrl(lbryUrl: String): String {
        val raw = lbryUrl.trim().removePrefix("lbry://").trim('/')
        if (raw.isEmpty()) return "https://odysee.com"
        val encodedSegments = raw.split('/')
            .filter { it.isNotEmpty() }
            .map { seg ->
                val colonSeg = seg.replace('#', ':')
                encodePathSegment(colonSeg)
            }
        return "https://odysee.com/${encodedSegments.joinToString("/")}"
    }

    fun odyseeUrlToLbryUri(url: String): String {
        val trimmed = url.trim()
        if (trimmed.startsWith("lbry://", ignoreCase = true)) {
            return "lbry://${trimmed.substring(7).trim('/')}"
        }
        val path = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            runCatching { URI(trimmed).rawPath }.getOrNull().orEmpty()
        } else {
            trimmed.substringBefore('?').substringBefore('#')
        }
        val segments = path.trim('/').split('/')
            .filter { it.isNotEmpty() }
            .map { seg ->
                val decoded = runCatching {
                    URLDecoder.decode(seg, Charsets.UTF_8.name())
                }.getOrDefault(seg)
                decoded.replace(':', '#')
            }
        return "lbry://${segments.joinToString("/")}"
    }

    fun isOdyseeChannelPath(path: String): Boolean {
        val segments = path.substringBefore('?').substringBefore('#')
            .trim('/')
            .split('/')
            .filter { it.isNotEmpty() }
        return segments.size == 1 && segments[0].startsWith("@") && segments[0].length > 1
    }

    fun isOdyseeStreamPath(path: String): Boolean {
        val segments = path.substringBefore('?').substringBefore('#')
            .trim('/')
            .split('/')
            .filter { it.isNotEmpty() }
        if (segments.isEmpty()) return false
        if (segments.any { it.startsWith("$") }) return false
        val firstLower = segments[0].lowercase()
        if (firstLower in RESERVED_FIRST_SEGMENTS) return false
        return (segments.size == 2 && segments[0].startsWith("@")) ||
            (segments.size == 1 && !segments[0].startsWith("@"))
    }

    private fun encodePathSegment(segment: String): String {
        val sb = StringBuilder(segment.length)
        for (byte in segment.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            val safe = (c in 'a'.code..'z'.code) ||
                (c in 'A'.code..'Z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code ||
                c == '_'.code ||
                c == '.'.code ||
                c == '~'.code ||
                c == ':'.code ||
                c == '@'.code
            if (safe) {
                sb.append(c.toChar())
            } else {
                sb.append('%')
                sb.append(String.format("%02X", c))
            }
        }
        return sb.toString()
    }

    fun fetchTrendingPage(pageToken: String?): PlatformVideosPage {
        val page = pageToken?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val result = postJsonRpc(LBRY_API_URL, "claim_search") { p ->
            p.value("page", page)
            p.value("page_size", PAGE_SIZE)
            p.array("claim_type").value("stream").end()
            p.array("stream_types").value("video").end()
            p.value("fee_amount", "<=0")
            p.array("order_by").value("trending_group").value("trending_mixed").end()
            p.value("no_totals", true)
            p.value("has_source", true)
        } ?: return PlatformVideosPage(emptyList())

        val items = parseClaimSearchItems(result)
        val next = if (items.size >= PAGE_SIZE) (page + 1).toString() else null
        return PlatformVideosPage(items, next)
    }

    fun searchPage(query: String, pageToken: String?): PlatformVideosPage {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return PlatformVideosPage(emptyList())
        val offset = pageToken?.toIntOrNull()?.coerceAtLeast(0) ?: 0

        val encoded = URLEncoder.encode(trimmed, Charsets.UTF_8.name())
        val lhUrl = "$LIGHTHOUSE_SEARCH_URL?s=$encoded&size=$PAGE_SIZE" +
            "&from=$offset&mediaType=video,audio&nsfw=false"
        val lhText = getText(lhUrl)
        val orderedIds = if (!lhText.isNullOrBlank()) {
            runCatching {
                val arr = JsonParser.array().from(lhText)
                (0 until arr.size).mapNotNull { i ->
                    arr.getObject(i, null)?.getString("claimId", "")?.trim()
                        ?.takeIf { it.isNotEmpty() }
                }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        if (orderedIds.isNotEmpty()) {
            val result = postJsonRpc(LBRY_API_URL, "claim_search") { p ->
                val arr = p.array("claim_ids")
                for (id in orderedIds) arr.value(id)
                arr.end()
                p.value("page_size", orderedIds.size)
                p.value("no_totals", true)
            }
            if (result != null) {
                val byId = parseClaimSearchItemsWithIds(result)
                val ordered = orderedIds.mapNotNull { byId[it] }
                if (ordered.isNotEmpty()) {
                    val next = if (orderedIds.size >= PAGE_SIZE) {
                        (offset + orderedIds.size).toString()
                    } else {
                        null
                    }
                    return PlatformVideosPage(ordered, next)
                }
            }
        }

        if (offset > 0) return PlatformVideosPage(emptyList())

        val fallback = postJsonRpc(LBRY_API_URL, "claim_search") { p ->
            p.value("text", trimmed)
            p.array("claim_type").value("stream").end()
            p.array("stream_types").value("video").value("audio").end()
            p.value("fee_amount", "<=0")
            p.value("page", 1)
            p.value("page_size", PAGE_SIZE)
            p.value("no_totals", true)
        } ?: return PlatformVideosPage(emptyList())

        val items = parseClaimSearchItems(fallback)
        return PlatformVideosPage(items, null)
    }

    fun fetchChannel(channelUrl: String): PlatformChannelInfo? {
        val lbryUri = odyseeUrlToLbryUri(channelUrl)
        if (lbryUri == "lbry://") return null
        val result = postJsonRpc(LBRY_API_URL, "resolve") { p ->
            p.array("urls").value(lbryUri).end()
        } ?: return null

        val info = parseChannelResolveJson(result, channelUrl) ?: return null
        cachePut(channelIdCache, normalizeKey(channelUrl), info.id)
        cachePut(channelIdCache, normalizeKey(info.url), info.id)
        return info
    }

    fun fetchChannelVideos(channelUrl: String, pageToken: String?): PlatformVideosPage {
        val page = pageToken?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val rawTrimmed = channelUrl.trim()
        val channelClaimId = if (CLAIM_ID_REGEX.matches(rawTrimmed)) {
            rawTrimmed
        } else {
            channelIdCache[normalizeKey(rawTrimmed)] ?: fetchChannel(rawTrimmed)?.id
        } ?: return PlatformVideosPage(emptyList())

        val result = postJsonRpc(LBRY_API_URL, "claim_search") { p ->
            p.array("channel_ids").value(channelClaimId).end()
            p.array("claim_type").value("stream").end()
            p.array("stream_types").value("video").value("audio").end()
            p.value("fee_amount", "<=0")
            p.array("order_by").value("release_time").end()
            p.value("page", page)
            p.value("page_size", PAGE_SIZE)
            p.value("no_totals", true)
        } ?: return PlatformVideosPage(emptyList())

        val items = parseClaimSearchItems(result)
        val next = if (items.size >= PAGE_SIZE) (page + 1).toString() else null
        return PlatformVideosPage(items, next)
    }

    fun extractStream(url: String): YtDlpMediaData? {
        val lbryUri = odyseeUrlToLbryUri(url)
        if (lbryUri == "lbry://") return null

        val resolveResult = postJsonRpc(LBRY_API_URL, "resolve") { p ->
            p.array("urls").value(lbryUri).end()
        } ?: return null

        val claim = firstValidClaim(resolveResult) ?: return null
        val claimId = claim.getString("claim_id", "").trim()
        if (claimId.isEmpty()) return null

        val canonicalRaw = claim.getString("canonical_url", "")
            .ifBlank { claim.getString("permanent_url", "") }
        val canonicalOdysee = if (canonicalRaw.isNotBlank()) {
            lbryUrlToOdyseeUrl(canonicalRaw)
        } else {
            url
        }
        cachePut(claimIdCache, normalizeKey(url), claimId)
        cachePut(claimIdCache, normalizeKey(canonicalOdysee), claimId)

        val valueObj = claim.getObject("value", null)
        val sourceObj = valueObj?.getObject("source", null)
        val signingCh = claim.getObject("signing_channel", null)
        val channelClaimId = signingCh?.getString("claim_id", "")?.trim().orEmpty()

        var liveStreamUrl = ""
        if (sourceObj == null && channelClaimId.isNotEmpty()) {
            val liveText = getText("$LIVESTREAM_API_URL?channel_claim_id=$channelClaimId")
            if (!liveText.isNullOrBlank()) {
                val liveData = runCatching {
                    JsonParser.`object`().from(liveText).getObject("data", null)
                }.getOrNull()
                if (liveData?.getBoolean("Live", false) == true) {
                    liveStreamUrl = liveData.getString("VideoURL", "").trim()
                }
            }
        }

        val getResult = if (liveStreamUrl.isEmpty()) {
            val permUri = claim.getString("permanent_url", "").ifBlank { lbryUri }
            var res = postJsonRpc(LBRY_API_URL, "get") { p ->
                p.value("uri", permUri)
            }
            if (res == null || res.getString("streaming_url", "").isBlank()) {
                res = postJsonRpc(LBRY_API_URL, "get") { p ->
                    p.value("uri", permUri)
                }
            }
            res
        } else {
            null
        }

        return parseStreamResolveAndGetJson(
            requestUrl = url,
            claim = claim,
            getResult = getResult,
            liveStreamUrl = liveStreamUrl
        )
    }

    fun fetchCommentsPage(streamUrl: String, pageToken: String?): OdyseeCommentsPage {
        val page = pageToken?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        var claimId = claimIdCache[normalizeKey(streamUrl)]
        if (claimId.isNullOrBlank()) {
            val lbryUri = odyseeUrlToLbryUri(streamUrl)
            val resolved = postJsonRpc(LBRY_API_URL, "resolve") { p ->
                p.array("urls").value(lbryUri).end()
            }
            val claim = resolved?.let(::firstValidClaim)
            claimId = claim?.getString("claim_id", "")?.trim().orEmpty()
            if (claimId.isNotEmpty()) {
                cachePut(claimIdCache, normalizeKey(streamUrl), claimId)
            }
        }
        if (claimId.isNullOrBlank()) return OdyseeCommentsPage(emptyList(), 0, null)

        val result = postJsonRpc(COMMENTS_API_URL, "comment.List") { p ->
            p.value("claim_id", claimId)
            p.value("page", page)
            p.value("page_size", PAGE_SIZE)
            p.value("sort_by", 0)
            p.value("top_level", true)
        } ?: return OdyseeCommentsPage(emptyList(), 0, null)

        return parseCommentsJson(result, page)
    }

    internal fun parseClaimSearchItems(resultObj: JsonObject): List<PlatformSearchItem> {
        return parseClaimSearchItemsWithIds(resultObj).values.toList()
    }

    internal fun parseClaimSearchItemsWithIds(
        resultObj: JsonObject
    ): Map<String, PlatformSearchItem> {
        val itemsArr = resultObj.getArray("items", null) ?: return emptyMap()
        val out = LinkedHashMap<String, PlatformSearchItem>(itemsArr.size)
        for (i in 0 until itemsArr.size) {
            val obj = itemsArr.getObject(i, null) ?: continue
            val claimId = obj.getString("claim_id", "").trim()
            val valueObj = obj.getObject("value", null) ?: continue
            val title = valueObj.getString("title", "").trim()
                .ifBlank { obj.getString("name", "").trim() }
            val rawUrl = obj.getString("canonical_url", "")
                .ifBlank { obj.getString("short_url", "") }
                .ifBlank { obj.getString("permanent_url", "") }
                .trim()
            if (title.isEmpty() || rawUrl.isEmpty()) continue

            val itemUrl = lbryUrlToOdyseeUrl(rawUrl)
            if (claimId.isNotEmpty()) {
                cachePut(claimIdCache, normalizeKey(itemUrl), claimId)
            }

            val videoObj = valueObj.getObject("video", null)
            val audioObj = valueObj.getObject("audio", null)
            val durSec = readJsonLong(videoObj, "duration", -1L)
                .takeIf { it > 0L }
                ?: readJsonLong(audioObj, "duration", -1L)
            val durText = if (durSec > 0L) "${durSec}s" else ""
            val thumb = valueObj.getObject("thumbnail", null)
                ?.getString("url", "")?.trim().orEmpty()

            val signingCh = obj.getObject("signing_channel", null)
            val chValue = signingCh?.getObject("value", null)
            val chName = chValue?.getString("title", "")?.trim().orEmpty()
                .ifBlank { signingCh?.getString("name", "")?.trim().orEmpty() }
                .ifBlank { "Odysee" }
            val chRawUrl = signingCh?.getString("canonical_url", "")
                ?.ifBlank { signingCh.getString("short_url", "") }
                ?.ifBlank { signingCh.getString("permanent_url", "") }
                ?.trim().orEmpty()
            val chUrl = if (chRawUrl.isNotEmpty()) lbryUrlToOdyseeUrl(chRawUrl) else ""
            val chAvatar = chValue?.getObject("thumbnail", null)
                ?.getString("url", "")?.trim().orEmpty()
            val chId = signingCh?.getString("claim_id", "")?.trim().orEmpty()
            if (chId.isNotEmpty() && chUrl.isNotEmpty()) {
                cachePut(channelIdCache, normalizeKey(chUrl), chId)
            }
            val isLive = valueObj.getObject("source", null) == null &&
                valueObj.getString("stream_type", "") == "video"

            val item = PlatformSearchItem(
                title = title,
                url = itemUrl,
                uploader = chName,
                thumbnailUrl = thumb,
                durationText = durText,
                platform = ExternalPlatform.ODYSEE,
                isLive = isLive,
                uploaderUrl = chUrl,
                uploaderAvatarUrl = chAvatar
            )
            out[claimId.ifBlank { itemUrl }] = item
        }
        return out
    }

    internal fun parseChannelResolveJson(
        resultObj: JsonObject,
        fallbackUrl: String
    ): PlatformChannelInfo? {
        val claim = firstValidClaim(resultObj) ?: return null
        val id = claim.getString("claim_id", "").trim()
        if (id.isEmpty()) return null
        val valueObj = claim.getObject("value", null)
        val name = valueObj?.getString("title", "")?.trim().orEmpty()
            .ifBlank { claim.getString("name", "").trim() }
            .ifBlank { "Odysee" }
        val canonicalRaw = claim.getString("canonical_url", "")
            .ifBlank { claim.getString("permanent_url", "") }
            .trim()
        val url = if (canonicalRaw.isNotEmpty()) lbryUrlToOdyseeUrl(canonicalRaw) else fallbackUrl
        val description = valueObj?.getString("description", "")?.trim().orEmpty()
        val avatarUrl = valueObj?.getObject("thumbnail", null)
            ?.getString("url", "")?.trim().orEmpty()
        val bannerUrl = valueObj?.getObject("cover", null)
            ?.getString("url", "")?.trim().orEmpty()
        return PlatformChannelInfo(
            id = id,
            name = name,
            url = url,
            description = description,
            avatarUrl = avatarUrl,
            bannerUrl = bannerUrl,
            subscriberCount = -1L,
            isVerified = false
        )
    }

    internal fun parseStreamResolveAndGetJson(
        requestUrl: String,
        claim: JsonObject,
        getResult: JsonObject?,
        liveStreamUrl: String = ""
    ): YtDlpMediaData? {
        val claimId = claim.getString("claim_id", "").trim()
        if (claimId.isEmpty()) return null
        val valueObj = claim.getObject("value", null) ?: return null
        val canonicalRaw = claim.getString("canonical_url", "")
            .ifBlank { claim.getString("permanent_url", "") }
            .trim()
        val webpageUrl = if (canonicalRaw.isNotEmpty()) {
            lbryUrlToOdyseeUrl(canonicalRaw)
        } else {
            requestUrl
        }
        val title = valueObj.getString("title", "").trim()
            .ifBlank { claim.getString("name", "").trim() }
            .ifBlank { requestUrl }
        val description = valueObj.getString("description", "").trim()
        val streamType = valueObj.getString("stream_type", "").lowercase()

        val videoObj = valueObj.getObject("video", null)
        val audioObj = valueObj.getObject("audio", null)
        val durationSec = readJsonLong(videoObj, "duration", -1L)
            .takeIf { it > 0L }
            ?: readJsonLong(audioObj, "duration", -1L)
        val width = videoObj?.getInt("width", 0) ?: 0
        val height = videoObj?.getInt("height", 0) ?: 0

        val thumb = valueObj.getObject("thumbnail", null)?.getString("url", "")?.trim().orEmpty()
        val thumbs = if (thumb.isNotEmpty()) listOf(thumb) else emptyList()

        val tags = ArrayList<String>()
        val tagsArr = valueObj.getArray("tags", null)
        if (tagsArr != null) {
            for (i in 0 until tagsArr.size) {
                tagsArr.getString(i, "").trim().takeIf { it.isNotEmpty() }?.let(tags::add)
            }
        }

        val signingCh = claim.getObject("signing_channel", null)
        val chValue = signingCh?.getObject("value", null)
        val uploader = chValue?.getString("title", "")?.trim().orEmpty()
            .ifBlank { signingCh?.getString("name", "")?.trim().orEmpty() }
            .ifBlank { "Odysee" }
        val chRawUrl = signingCh?.getString("canonical_url", "")
            ?.ifBlank { signingCh.getString("permanent_url", "") }
            ?.trim().orEmpty()
        val uploaderUrl = if (chRawUrl.isNotEmpty()) lbryUrlToOdyseeUrl(chRawUrl) else ""
        val uploaderAvatar = chValue?.getObject("thumbnail", null)
            ?.getString("url", "")?.trim().orEmpty()

        val sourceObj = valueObj.getObject("source", null)
        val sdHash = sourceObj?.getString("sd_hash", "")?.trim().orEmpty()
        val mediaType = sourceObj?.getString("media_type", "")?.lowercase().orEmpty()

        val isLive = liveStreamUrl.isNotBlank()
        var streamingUrl = liveStreamUrl.ifBlank {
            getResult?.getString("streaming_url", "")?.trim().orEmpty()
        }
        if (streamingUrl.isEmpty() && sdHash.length >= 6) {
            streamingUrl = "https://player.odycdn.com/v6/streams/$claimId/${sdHash.take(6)}.mp4"
        }
        if (streamingUrl.isEmpty()) return null

        val isHls = isLive || streamingUrl.lowercase().contains(".m3u8")
        val isAudioOnly = !isHls && (streamType == "audio" || mediaType.startsWith("audio/"))
        val ext = when {
            isHls -> "m3u8"
            isAudioOnly && mediaType.contains("mpeg") -> "mp3"
            isAudioOnly -> "m4a"
            mediaType.contains("webm") -> "webm"
            else -> "mp4"
        }
        val format = if (isAudioOnly) {
            YtDlpFormatData(
                formatId = "odysee-audio",
                url = streamingUrl,
                ext = ext,
                vcodec = "none",
                acodec = if (ext == "mp3") "mp3" else "mp4a",
                abr = 128
            )
        } else {
            YtDlpFormatData(
                formatId = if (isHls) "odysee-hls" else "odysee-mp4",
                url = streamingUrl,
                manifestUrl = if (isHls) streamingUrl else null,
                ext = ext,
                vcodec = if (ext == "webm") "vp9" else "avc1",
                acodec = if (ext == "webm") "opus" else "mp4a",
                width = width,
                height = height,
                resolution = if (height > 0) "${height}p" else "720p"
            )
        }

        return YtDlpMediaData(
            id = claimId,
            title = title,
            webpageUrl = webpageUrl,
            durationSec = durationSec,
            description = description,
            uploader = uploader,
            uploaderUrl = uploaderUrl,
            uploaderAvatarUrl = uploaderAvatar,
            manifestUrl = if (isHls) streamingUrl else "",
            directUrl = streamingUrl,
            directExt = ext,
            thumbnailUrls = thumbs,
            tags = tags,
            licence = valueObj.getString("license", "").trim(),
            isLive = isLive,
            formats = listOf(format)
        )
    }

    internal fun parseCommentsJson(resultObj: JsonObject, currentPage: Int): OdyseeCommentsPage {
        val totalItems = resultObj.getInt("total_items", 0)
        val totalPages = resultObj.getInt("total_pages", 0)
        val arr: JsonArray? = resultObj.getArray("items", null)
        if (arr == null) {
            return OdyseeCommentsPage(emptyList(), totalItems, null)
        }
        val out = ArrayList<OdyseeCommentItem>(arr.size)
        for (i in 0 until arr.size) {
            val obj = arr.getObject(i, null) ?: continue
            if (obj.getBoolean("is_hidden", false)) continue
            val text = obj.getString("comment", "").trim()
            val commentId = obj.getString("comment_id", "").trim()
            if (text.isEmpty() || commentId.isEmpty()) continue
            val author = obj.getString("channel_name", "").trim().ifBlank { "Anonymous" }
            val chRawUrl = obj.getString("channel_url", "").trim()
            val chUrl = if (chRawUrl.isNotEmpty()) lbryUrlToOdyseeUrl(chRawUrl) else ""
            val ts = readJsonLong(obj, "timestamp", 0L)
            out.add(
                OdyseeCommentItem(
                    commentId = commentId,
                    text = text,
                    uploaderName = author,
                    uploaderUrl = chUrl,
                    timestampSec = ts,
                    isPinned = obj.getBoolean("is_pinned", false),
                    isCreator = obj.getBoolean("is_creator", false)
                )
            )
        }
        val next = if (currentPage < totalPages) (currentPage + 1).toString() else null
        return OdyseeCommentsPage(out, totalItems, next)
    }

    private fun firstValidClaim(resolveResult: JsonObject): JsonObject? {
        for ((_, rawVal) in resolveResult) {
            val obj = rawVal as? JsonObject ?: continue
            if (obj.getString("error", "").isNotBlank()) continue
            if (obj.getString("claim_id", "").isNotBlank()) return obj
        }
        return null
    }

    private fun normalizeKey(url: String): String {
        return url.trim().trimEnd('/').lowercase()
    }

    private fun readJsonLong(obj: JsonObject?, key: String, fallback: Long): Long {
        val raw = obj?.get(key) ?: return fallback
        return when (raw) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull() ?: fallback
            else -> fallback
        }
    }
}
