package org.schabi.newpipe.euphrates.platforms

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.EnumSet
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.MetaInfo
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.StreamingService.ServiceInfo.MediaCapability
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.comments.CommentsExtractor
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.kiosk.KioskExtractor
import org.schabi.newpipe.extractor.kiosk.KioskList
import org.schabi.newpipe.extractor.linkhandler.LinkHandler
import org.schabi.newpipe.extractor.linkhandler.LinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandlerFactory
import org.schabi.newpipe.extractor.playlist.PlaylistExtractor
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.stream.StreamExtractor
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.subscription.SubscriptionExtractor
import org.schabi.newpipe.extractor.suggestion.SuggestionExtractor

object EuphratesServices {
    const val BITCHUTE_ID = 5
    const val RUMBLE_ID = 6

    @JvmField
    val BitChute: StreamingService = YtDlpBackedService(
        serviceId = BITCHUTE_ID,
        name = "BitChute",
        baseUrl = "https://www.bitchute.com",
        platform = ExternalPlatform.BITCHUTE,
        capabilities = EnumSet.of(MediaCapability.AUDIO, MediaCapability.VIDEO)
    )

    @JvmField
    val Rumble: StreamingService = YtDlpBackedService(
        serviceId = RUMBLE_ID,
        name = "Rumble",
        baseUrl = "https://rumble.com",
        platform = ExternalPlatform.RUMBLE,
        capabilities = EnumSet.of(
            MediaCapability.AUDIO,
            MediaCapability.VIDEO,
            MediaCapability.LIVE
        )
    )

    private val customServices = listOf(BitChute, Rumble)

    @JvmStatic
    fun getAllServices(): List<StreamingService> {
        return ServiceList.all() + customServices
    }

    @JvmStatic
    fun isCustomService(serviceId: Int): Boolean {
        return serviceId == BITCHUTE_ID || serviceId == RUMBLE_ID
    }

    @JvmStatic
    @Throws(ExtractionException::class)
    fun getService(serviceId: Int): StreamingService {
        return customServices.firstOrNull { it.serviceId == serviceId }
            ?: NewPipe.getService(serviceId)
    }

    @JvmStatic
    @Throws(ExtractionException::class)
    fun getService(serviceName: String): StreamingService {
        val custom = customServices.firstOrNull {
            it.serviceInfo.name.equals(serviceName, ignoreCase = true)
        }
        return custom ?: NewPipe.getService(serviceName)
    }

    @JvmStatic
    @Throws(ExtractionException::class)
    fun getServiceByUrl(url: String): StreamingService {
        val custom = customServices.firstOrNull { svc ->
            runCatching {
                svc.getLinkTypeByUrl(url) != StreamingService.LinkType.NONE
            }.getOrDefault(false)
        }
        return custom ?: NewPipe.getServiceByUrl(url)
    }
}

private class UnsupportedListLinkHandlerFactory : ListLinkHandlerFactory() {
    override fun getId(url: String): String = ""

    override fun getUrl(
        id: String,
        contentFilter: List<String>,
        sortFilter: String
    ): String = ""

    override fun onAcceptUrl(url: String): Boolean = false
}

private class YtDlpStreamLinkHandlerFactory(
    private val platform: ExternalPlatform
) : LinkHandlerFactory() {
    override fun getId(url: String): String = url

    override fun getUrl(id: String): String {
        if (id.startsWith("http://") || id.startsWith("https://")) return id
        return when (platform) {
            ExternalPlatform.BITCHUTE -> "https://www.bitchute.com/video/$id/"
            ExternalPlatform.RUMBLE -> "https://rumble.com/$id"
        }
    }

    override fun onAcceptUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path?.lowercase().orEmpty()
        return when (platform) {
            ExternalPlatform.BITCHUTE ->
                (host == "bitchute.com" || host.endsWith(".bitchute.com")) &&
                    path.startsWith("/video/")

            ExternalPlatform.RUMBLE ->
                (host == "rumble.com" || host.endsWith(".rumble.com")) &&
                    path.length > 1 &&
                    !path.startsWith("/trending") &&
                    !path.startsWith("/search") &&
                    !path.startsWith("/videos") &&
                    !path.startsWith("/c/") &&
                    !path.startsWith("/user/") &&
                    !path.startsWith("/playlists") &&
                    !path.startsWith("/browse") &&
                    !path.startsWith("/category")
        }
    }
}

private class YtDlpChannelLinkHandlerFactory(
    private val platform: ExternalPlatform
) : ListLinkHandlerFactory() {
    override fun getId(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull()
        val path = uri?.path?.trim('/') ?: url.trim('/')
        return when (platform) {
            ExternalPlatform.BITCHUTE ->
                path.removePrefix("channel/").substringBefore('/').trim()

            ExternalPlatform.RUMBLE -> {
                val segments = path.split('/').filter { it.isNotEmpty() }
                if (segments.size >= 2 &&
                    (segments[0].equals("c", true) || segments[0].equals("user", true))
                ) {
                    "${segments[0].lowercase()}/${segments[1]}"
                } else {
                    path
                }
            }
        }
    }

    override fun getUrl(
        id: String,
        contentFilter: List<String>,
        sortFilter: String
    ): String {
        val trimmed = id.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return if (platform == ExternalPlatform.RUMBLE) {
                BitChuteRumbleClient.cleanRumbleUrl(trimmed)
            } else {
                trimmed
            }
        }
        return when (platform) {
            ExternalPlatform.BITCHUTE -> {
                val cleanId = trimmed.removePrefix("channel/").trim('/')
                "https://www.bitchute.com/channel/$cleanId/"
            }

            ExternalPlatform.RUMBLE -> {
                val cleanId = trimmed.trimStart('/')
                "https://rumble.com/$cleanId"
            }
        }
    }

    override fun onAcceptUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path?.lowercase().orEmpty()
        return when (platform) {
            ExternalPlatform.BITCHUTE ->
                (host == "bitchute.com" || host.endsWith(".bitchute.com")) &&
                    path.startsWith("/channel/") &&
                    path.removePrefix("/channel/").trim('/').isNotEmpty()

            ExternalPlatform.RUMBLE ->
                (host == "rumble.com" || host.endsWith(".rumble.com")) &&
                    (
                        (path.startsWith("/c/") && path.removePrefix("/c/").trim('/').isNotEmpty()) ||
                            (
                                path.startsWith("/user/") &&
                                    path.removePrefix("/user/").trim('/').isNotEmpty()
                                )
                        )
        }
    }
}

private class YtDlpChannelTabLinkHandlerFactory(
    private val channelLH: YtDlpChannelLinkHandlerFactory
) : ListLinkHandlerFactory() {
    override fun getId(url: String): String = channelLH.getId(url)

    override fun getUrl(
        id: String,
        contentFilter: List<String>,
        sortFilter: String
    ): String = channelLH.getUrl(id, contentFilter, sortFilter)

    override fun onAcceptUrl(url: String): Boolean = channelLH.onAcceptUrl(url)

    override fun getAvailableContentFilter(): Array<String> = arrayOf(ChannelTabs.VIDEOS)
}

private class YtDlpSearchQueryHandlerFactory(
    private val platform: ExternalPlatform
) : SearchQueryHandlerFactory() {
    override fun getUrl(
        query: String,
        contentFilter: List<String>,
        sortFilter: String
    ): String {
        val encoded = URLEncoder.encode(query, Charsets.UTF_8.name())
        return when (platform) {
            ExternalPlatform.BITCHUTE -> "https://www.bitchute.com/search/?query=$encoded"
            ExternalPlatform.RUMBLE -> "https://rumble.com/search/video?q=$encoded"
        }
    }

    override fun getSearchString(url: String): String {
        val queryPart = url.substringAfter('?', "")
        for (pair in queryPart.split('&')) {
            val key = pair.substringBefore('=')
            if (key == "q" || key == "query") {
                return URLDecoder.decode(pair.substringAfter('=', ""), Charsets.UTF_8.name())
            }
        }
        return ""
    }

    override fun getAvailableContentFilter(): Array<String> = arrayOf("videos")
}

private class YtDlpKioskLinkHandlerFactory(
    private val baseUrl: String
) : ListLinkHandlerFactory() {
    override fun getId(url: String): String = "Trending"

    override fun getUrl(
        id: String,
        contentFilter: List<String>,
        sortFilter: String
    ): String = "$baseUrl/trending"

    override fun onAcceptUrl(url: String): Boolean = url == "$baseUrl/trending"
}

private class YtDlpChannelExtractor(
    service: StreamingService,
    linkHandler: ListLinkHandler,
    private val platform: ExternalPlatform,
    private val channelTabLH: YtDlpChannelTabLinkHandlerFactory
) : ChannelExtractor(service, linkHandler) {
    private var info: PlatformChannelInfo? = null

    override fun onFetchPage(downloader: Downloader) {
        info = BitChuteRumbleClient.fetchChannel(platform, linkHandler.url)
            ?: throw ExtractionException("Failed to load ${platform.label} channel")
    }

    override fun getName(): String {
        assertPageFetched()
        return info?.name.orEmpty().ifBlank { platform.label }
    }

    override fun getAvatars(): List<Image> {
        assertPageFetched()
        return toImages(info?.avatarUrl)
    }

    override fun getBanners(): List<Image> {
        assertPageFetched()
        return toImages(info?.bannerUrl)
    }

    override fun getFeedUrl(): String = ""

    override fun getSubscriberCount(): Long {
        assertPageFetched()
        return info?.subscriberCount ?: UNKNOWN_SUBSCRIBER_COUNT
    }

    override fun getDescription(): String {
        assertPageFetched()
        return info?.description.orEmpty()
    }

    override fun getParentChannelName(): String = ""

    override fun getParentChannelUrl(): String = ""

    override fun getParentChannelAvatars(): List<Image> = emptyList()

    override fun isVerified(): Boolean {
        assertPageFetched()
        return info?.isVerified ?: false
    }

    override fun getTabs(): List<ListLinkHandler> {
        assertPageFetched()
        val tabId = info?.id?.takeIf { it.isNotBlank() } ?: linkHandler.id
        return listOf(channelTabLH.fromQuery(tabId, listOf(ChannelTabs.VIDEOS), ""))
    }
}

private class YtDlpChannelTabExtractor(
    service: StreamingService,
    linkHandler: ListLinkHandler,
    private val platform: ExternalPlatform
) : ChannelTabExtractor(service, linkHandler) {
    private var initialPage: PlatformVideosPage = PlatformVideosPage(emptyList())

    override fun onFetchPage(downloader: Downloader) {
        initialPage = BitChuteRumbleClient.fetchChannelVideos(platform, linkHandler.url, null)
    }

    override fun getInitialPage(): InfoItemsPage<InfoItem> {
        assertPageFetched()
        val items = initialPage.items.map { it.toStreamInfoItem(serviceId) }
        val next = initialPage.nextPageToken?.let { Page(it) }
        return InfoItemsPage(items, next, emptyList())
    }

    override fun getPage(page: Page?): InfoItemsPage<InfoItem> {
        val token = page?.url?.takeIf { it.isNotBlank() } ?: return InfoItemsPage.emptyPage()
        val nextPageData = BitChuteRumbleClient.fetchChannelVideos(
            platform,
            linkHandler.url,
            token
        )
        val items = nextPageData.items.map { it.toStreamInfoItem(serviceId) }
        val next = nextPageData.nextPageToken?.let { Page(it) }
        return InfoItemsPage(items, next, emptyList())
    }
}

private class YtDlpSearchExtractor(
    service: StreamingService,
    linkHandler: SearchQueryHandler,
    private val platform: ExternalPlatform
) : SearchExtractor(service, linkHandler) {
    private var initialPage: PlatformVideosPage = PlatformVideosPage(emptyList())

    override fun onFetchPage(downloader: Downloader) {
        val query = searchString.ifBlank { linkHandler.searchString }
        initialPage = BitChuteRumbleClient.searchPage(platform, query, null)
    }

    override fun getSearchSuggestion(): String = ""

    override fun isCorrectedSearch(): Boolean = false

    override fun getMetaInfo(): List<MetaInfo> = emptyList()

    override fun getInitialPage(): InfoItemsPage<InfoItem> {
        assertPageFetched()
        val items = initialPage.items.map { it.toStreamInfoItem(serviceId) }
        val next = initialPage.nextPageToken?.let { Page(it) }
        return InfoItemsPage(items, next, emptyList())
    }

    override fun getPage(page: Page?): InfoItemsPage<InfoItem> {
        val token = page?.url?.takeIf { it.isNotBlank() } ?: return InfoItemsPage.emptyPage()
        val query = searchString.ifBlank { linkHandler.searchString }
        val nextPageData = BitChuteRumbleClient.searchPage(platform, query, token)
        val items = nextPageData.items.map { it.toStreamInfoItem(serviceId) }
        val next = nextPageData.nextPageToken?.let { Page(it) }
        return InfoItemsPage(items, next, emptyList())
    }
}

private class YtDlpTrendingKioskExtractor(
    service: StreamingService,
    linkHandler: ListLinkHandler,
    kioskId: String,
    private val platform: ExternalPlatform
) : KioskExtractor<StreamInfoItem>(service, linkHandler, kioskId) {
    private var initialPage: PlatformVideosPage = PlatformVideosPage(emptyList())

    override fun onFetchPage(downloader: Downloader) {
        initialPage = BitChuteRumbleClient.fetchTrendingPage(platform, null)
    }

    override fun getName(): String = "Trending"

    override fun getInitialPage(): InfoItemsPage<StreamInfoItem> {
        assertPageFetched()
        val items = initialPage.items.map { it.toStreamInfoItem(serviceId) }
        val next = initialPage.nextPageToken?.let { Page(it) }
        return InfoItemsPage(items, next, emptyList())
    }

    override fun getPage(page: Page?): InfoItemsPage<StreamInfoItem> {
        val token = page?.url?.takeIf { it.isNotBlank() } ?: return InfoItemsPage.emptyPage()
        val nextPageData = BitChuteRumbleClient.fetchTrendingPage(platform, token)
        val items = nextPageData.items.map { it.toStreamInfoItem(serviceId) }
        val next = nextPageData.nextPageToken?.let { Page(it) }
        return InfoItemsPage(items, next, emptyList())
    }
}

private fun toImages(url: String?): List<Image> {
    val clean = url?.trim().orEmpty()
    if (clean.isEmpty()) return emptyList()
    return listOf(
        Image(
            clean,
            Image.HEIGHT_UNKNOWN,
            Image.WIDTH_UNKNOWN,
            Image.ResolutionLevel.UNKNOWN
        )
    )
}

private fun PlatformSearchItem.toStreamInfoItem(serviceId: Int): StreamInfoItem {
    val type = if (isLive) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM
    return StreamInfoItem(serviceId, url, title, type).apply {
        uploaderName = uploader.ifBlank { platform.label }
        if (this@toStreamInfoItem.uploaderUrl.isNotBlank()) {
            uploaderUrl = this@toStreamInfoItem.uploaderUrl
        }
        if (this@toStreamInfoItem.uploaderAvatarUrl.isNotBlank()) {
            uploaderAvatars = toImages(this@toStreamInfoItem.uploaderAvatarUrl)
        }
        if (this@toStreamInfoItem.viewCount >= 0L) {
            viewCount = this@toStreamInfoItem.viewCount
        }
        duration = BitChuteRumbleClient.parseDurationSeconds(durationText)
        if (thumbnailUrl.isNotBlank()) {
            thumbnails = toImages(thumbnailUrl)
        }
    }
}

private class YtDlpBackedService(
    serviceId: Int,
    name: String,
    private val baseUrl: String,
    private val platform: ExternalPlatform,
    capabilities: Set<MediaCapability>
) : StreamingService(serviceId, name, capabilities) {

    private val streamLH = YtDlpStreamLinkHandlerFactory(platform)
    private val channelLH = YtDlpChannelLinkHandlerFactory(platform)
    private val channelTabLH = YtDlpChannelTabLinkHandlerFactory(channelLH)
    private val searchQH = YtDlpSearchQueryHandlerFactory(platform)
    private val kioskLH = YtDlpKioskLinkHandlerFactory(baseUrl)
    private val unsupportedLH = UnsupportedListLinkHandlerFactory()

    override fun getBaseUrl(): String = baseUrl

    override fun getStreamLHFactory(): LinkHandlerFactory = streamLH

    override fun getChannelLHFactory(): ListLinkHandlerFactory = channelLH

    override fun getChannelTabLHFactory(): ListLinkHandlerFactory = channelTabLH

    override fun getPlaylistLHFactory(): ListLinkHandlerFactory = unsupportedLH

    override fun getSearchQHFactory(): SearchQueryHandlerFactory = searchQH

    override fun getCommentsLHFactory(): ListLinkHandlerFactory = unsupportedLH

    override fun getSearchExtractor(queryHandler: SearchQueryHandler): SearchExtractor {
        return YtDlpSearchExtractor(this, queryHandler, platform)
    }

    override fun getSuggestionExtractor(): SuggestionExtractor? = null

    override fun getSubscriptionExtractor(): SubscriptionExtractor? = null

    override fun getKioskList(): KioskList {
        val list = KioskList(this)
        list.addKioskEntry(
            KioskList.KioskExtractorFactory { _, _, _ ->
                YtDlpTrendingKioskExtractor(
                    this,
                    kioskLH.fromId("Trending"),
                    "Trending",
                    platform
                )
            },
            kioskLH,
            "Trending"
        )
        list.setDefaultKiosk("Trending")
        return list
    }

    override fun getChannelExtractor(linkHandler: ListLinkHandler): ChannelExtractor {
        return YtDlpChannelExtractor(this, linkHandler, platform, channelTabLH)
    }

    override fun getChannelTabExtractor(linkHandler: ListLinkHandler): ChannelTabExtractor {
        return YtDlpChannelTabExtractor(this, linkHandler, platform)
    }

    override fun getPlaylistExtractor(linkHandler: ListLinkHandler): PlaylistExtractor {
        throw ExtractionException("Playlists not supported for ${serviceInfo.name}")
    }

    override fun getStreamExtractor(linkHandler: LinkHandler): StreamExtractor {
        throw ExtractionException("Streams are handled via yt-dlp")
    }

    override fun getCommentsExtractor(linkHandler: ListLinkHandler): CommentsExtractor {
        throw ExtractionException("Comments not supported for ${serviceInfo.name}")
    }
}
