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
                    !path.startsWith("/videos")
        }
    }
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

private class YtDlpSearchExtractor(
    service: StreamingService,
    linkHandler: SearchQueryHandler,
    private val platform: ExternalPlatform
) : SearchExtractor(service, linkHandler) {
    private var results: List<InfoItem> = emptyList()

    override fun onFetchPage(downloader: Downloader) {
        val query = searchString.ifBlank { linkHandler.searchString }
        val items = BitChuteRumbleClient.search(platform, query)
        results = items.map { it.toStreamInfoItem(serviceId) }
    }

    override fun getSearchSuggestion(): String = ""

    override fun isCorrectedSearch(): Boolean = false

    override fun getMetaInfo(): List<MetaInfo> = emptyList()

    override fun getInitialPage(): InfoItemsPage<InfoItem> {
        assertPageFetched()
        return InfoItemsPage(results, null, emptyList())
    }

    override fun getPage(page: Page?): InfoItemsPage<InfoItem> = InfoItemsPage.emptyPage()
}

private class YtDlpTrendingKioskExtractor(
    service: StreamingService,
    linkHandler: ListLinkHandler,
    kioskId: String,
    private val platform: ExternalPlatform
) : KioskExtractor<StreamInfoItem>(service, linkHandler, kioskId) {
    private var results: List<StreamInfoItem> = emptyList()

    override fun onFetchPage(downloader: Downloader) {
        val items = BitChuteRumbleClient.fetchTrending(platform)
        results = items.map { it.toStreamInfoItem(serviceId) }
    }

    override fun getName(): String = "Trending"

    override fun getInitialPage(): InfoItemsPage<StreamInfoItem> {
        assertPageFetched()
        return InfoItemsPage(results, null, emptyList())
    }

    override fun getPage(page: Page?): InfoItemsPage<StreamInfoItem> = InfoItemsPage.emptyPage()
}

private fun PlatformSearchItem.toStreamInfoItem(serviceId: Int): StreamInfoItem {
    val type = if (isLive) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM
    return StreamInfoItem(serviceId, url, title, type).apply {
        uploaderName = uploader.ifBlank { platform.label }
        duration = BitChuteRumbleClient.parseDurationSeconds(durationText)
        if (thumbnailUrl.isNotBlank()) {
            thumbnails = listOf(
                Image(
                    thumbnailUrl,
                    Image.HEIGHT_UNKNOWN,
                    Image.WIDTH_UNKNOWN,
                    Image.ResolutionLevel.UNKNOWN
                )
            )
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
    private val searchQH = YtDlpSearchQueryHandlerFactory(platform)
    private val kioskLH = YtDlpKioskLinkHandlerFactory(baseUrl)
    private val unsupportedLH = UnsupportedListLinkHandlerFactory()

    override fun getBaseUrl(): String = baseUrl

    override fun getStreamLHFactory(): LinkHandlerFactory = streamLH

    override fun getChannelLHFactory(): ListLinkHandlerFactory = unsupportedLH

    override fun getChannelTabLHFactory(): ListLinkHandlerFactory = unsupportedLH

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
        throw ExtractionException("Channel extraction not supported for ${serviceInfo.name}")
    }

    override fun getChannelTabExtractor(linkHandler: ListLinkHandler): ChannelTabExtractor {
        throw ExtractionException("Channel tabs not supported for ${serviceInfo.name}")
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
