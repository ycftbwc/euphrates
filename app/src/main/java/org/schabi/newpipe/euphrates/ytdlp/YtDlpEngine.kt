package org.schabi.newpipe.euphrates.ytdlp

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import java.io.File

object YtDlpEngine {
    @Volatile
    private var initialized = false
    private val initLock = Any()

    fun initIfNeeded(context: Context) {
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            YoutubeDL.getInstance().init(context.applicationContext)
            initialized = true
        }
    }

    @JvmStatic
    fun getVersion(context: Context): String? = runCatching {
        initIfNeeded(context)
        YoutubeDL.getInstance().versionName(context.applicationContext)
            ?: YoutubeDL.getInstance().version(context.applicationContext)
    }.getOrNull()

    @JvmStatic
    fun update(context: Context, nightly: Boolean): String {
        initIfNeeded(context)
        val channel = if (nightly) {
            YoutubeDL.UpdateChannel.NIGHTLY
        } else {
            YoutubeDL.UpdateChannel.STABLE
        }
        val status = YoutubeDL.getInstance().updateYoutubeDL(context.applicationContext, channel)
        val version = getVersion(context).orEmpty()
        return when (status) {
            YoutubeDL.UpdateStatus.DONE -> "Updated yt-dlp ($version)"
            YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Already up to date ($version)"
            null -> "Update check finished ($version)"
        }
    }

    fun extractMediaData(context: Context, url: String, cookiesFile: File?): YtDlpMediaData {
        initIfNeeded(context)
        val req = YoutubeDLRequest(url)
            .addOption("--no-playlist")
            .addOption("--no-warnings")
            .addOption("--skip-download")
        if (cookiesFile != null && cookiesFile.exists() && cookiesFile.length() > 0L) {
            req.addOption("--cookies", cookiesFile.absolutePath)
        }
        val info = YoutubeDL.getInstance().getInfo(req)
        return fromVideoInfo(url, info)
    }

    internal fun fromVideoInfo(requestUrl: String, info: VideoInfo): YtDlpMediaData {
        val rawFormats = buildList {
            info.formats?.let { addAll(it) }
            if (isEmpty()) {
                info.requestedFormats?.let { addAll(it) }
            }
        }
        val formats = rawFormats.mapNotNull { fmt -> toFormatData(fmt) }
        val thumbs = info.thumbnails?.mapNotNull { it.url }?.filter { it.isNotBlank() }.orEmpty()
            .ifEmpty { listOfNotNull(info.thumbnail?.takeIf { it.isNotBlank() }) }

        return YtDlpMediaData(
            id = info.id ?: requestUrl.hashCode().toString(),
            title = info.fulltitle ?: info.title ?: requestUrl,
            webpageUrl = info.webpageUrl ?: requestUrl,
            durationSec = info.duration.toLong(),
            description = info.description.orEmpty(),
            uploader = info.uploader ?: info.extractorKey ?: "yt-dlp",
            uploaderUrl = info.uploaderId.orEmpty(),
            viewCount = info.viewCount?.toLongOrNull() ?: -1L,
            likeCount = info.likeCount?.toLongOrNull() ?: -1L,
            dislikeCount = info.dislikeCount?.toLongOrNull() ?: -1L,
            manifestUrl = info.manifestUrl.orEmpty(),
            directUrl = info.url.orEmpty(),
            directExt = info.ext.orEmpty(),
            thumbnailUrls = thumbs,
            tags = info.tags?.toList().orEmpty(),
            category = info.categories?.firstOrNull().orEmpty(),
            licence = info.license.orEmpty(),
            formats = formats
        )
    }

    private fun toFormatData(fmt: VideoFormat): YtDlpFormatData? {
        val url = fmt.url?.takeIf { it.isNotBlank() } ?: fmt.manifestUrl?.takeIf { it.isNotBlank() }
            ?: return null
        return YtDlpFormatData(
            formatId = fmt.formatId ?: "unknown",
            url = url,
            manifestUrl = fmt.manifestUrl,
            ext = fmt.ext.orEmpty(),
            vcodec = fmt.vcodec.orEmpty(),
            acodec = fmt.acodec.orEmpty(),
            width = fmt.width,
            height = fmt.height,
            fps = fmt.fps,
            abr = fmt.abr,
            tbr = fmt.tbr,
            resolution = if (fmt.height > 0) "${fmt.height}p" else (fmt.formatNote ?: fmt.format ?: "")
        )
    }
}
