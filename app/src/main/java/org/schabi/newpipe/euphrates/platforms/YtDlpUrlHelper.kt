package org.schabi.newpipe.euphrates.platforms

import java.net.URI

object YtDlpUrlHelper {
    private val nativeHosts = listOf(
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "soundcloud.com",
        "media.ccc.de",
        "bandcamp.com"
    )

    private val externalPlatforms = listOf(
        "bitchute.com",
        "rumble.com",
        "bilibili.com",
        "b23.tv",
        "nicovideo.jp",
        "nico.ms",
        "twitch.tv",
        "vimeo.com",
        "dailymotion.com",
        "dai.ly",
        "odysee.com",
        "lbry.tv",
        "tiktok.com",
        "x.com",
        "twitter.com",
        "reddit.com",
        "v.redd.it",
        "streamable.com",
        "kick.com"
    )

    @JvmStatic
    fun isNativeNewPipeUrl(url: String?): Boolean {
        val host = extractHost(url) ?: return false
        return nativeHosts.any { host == it || host.endsWith(".$it") }
    }

    @JvmStatic
    fun isSupportedExternalUrl(url: String?): Boolean {
        val host = extractHost(url) ?: return false
        return externalPlatforms.any { host == it || host.endsWith(".$it") }
    }

    @JvmStatic
    fun isValidHttpUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim().lowercase()
        return trimmed.startsWith("http://") || trimmed.startsWith("https://")
    }

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            URI(url.trim()).host?.lowercase()?.removePrefix("www.")
        }.getOrNull()
    }
}
