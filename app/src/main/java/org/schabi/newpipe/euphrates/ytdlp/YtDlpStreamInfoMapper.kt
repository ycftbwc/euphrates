package org.schabi.newpipe.euphrates.ytdlp

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

data class YtDlpFormatData(
    val formatId: String,
    val url: String,
    val manifestUrl: String? = null,
    val ext: String = "",
    val vcodec: String = "",
    val acodec: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val abr: Int = 0,
    val tbr: Int = 0,
    val resolution: String = ""
)

data class YtDlpMediaData(
    val id: String,
    val title: String,
    val webpageUrl: String,
    val durationSec: Long = -1L,
    val description: String = "",
    val uploader: String = "",
    val uploaderUrl: String = "",
    val uploaderAvatarUrl: String = "",
    val viewCount: Long = -1L,
    val likeCount: Long = -1L,
    val dislikeCount: Long = -1L,
    val manifestUrl: String = "",
    val directUrl: String = "",
    val directExt: String = "",
    val thumbnailUrls: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val category: String = "",
    val licence: String = "",
    val isLive: Boolean = false,
    val formats: List<YtDlpFormatData> = emptyList()
)

object YtDlpStreamInfoMapper {
    private val AUDIO_EXTS = setOf("m4a", "mp3", "opus", "ogg", "oga", "wav", "flac", "aac", "weba")
    private val VIDEO_EXTS = setOf("mp4", "webm", "mkv", "mov", "flv", "3gp", "m3u8", "ts")
    private val NON_MEDIA_EXTS = setOf(
        "mhtml", "jpg", "jpeg", "png", "webp", "vtt", "srt", "json", "ttml", "srv1", "srv2", "srv3"
    )
    private val RESOLUTION_REGEX = Regex("""(\d{3,4}p\d*)""", RegexOption.IGNORE_CASE)

    fun toStreamInfo(serviceId: Int, originalUrl: String, data: YtDlpMediaData): StreamInfo {
        val streamType = if (data.isLive) StreamType.LIVE_STREAM else StreamType.VIDEO_STREAM
        val info = StreamInfo(
            serviceId,
            data.webpageUrl.ifBlank { originalUrl },
            originalUrl,
            streamType,
            data.id,
            data.title,
            0
        )
        info.duration = data.durationSec
        info.description = Description.of(data.description, Description.Type.PLAIN_TEXT)
        info.uploaderName = data.uploader
        info.uploaderUrl = data.uploaderUrl
        if (data.uploaderAvatarUrl.isNotBlank()) {
            info.uploaderAvatars = listOf(
                Image(
                    data.uploaderAvatarUrl,
                    Image.HEIGHT_UNKNOWN,
                    Image.WIDTH_UNKNOWN,
                    Image.ResolutionLevel.UNKNOWN
                )
            )
        }
        info.viewCount = data.viewCount
        info.likeCount = data.likeCount
        info.dislikeCount = data.dislikeCount
        info.tags = data.tags
        info.category = data.category
        info.licence = data.licence
        info.thumbnails = data.thumbnailUrls.distinct().map { url ->
            Image(url, Image.HEIGHT_UNKNOWN, Image.WIDTH_UNKNOWN, Image.ResolutionLevel.HIGH)
        }

        val muxed = ArrayList<VideoStream>()
        val videoOnly = ArrayList<VideoStream>()
        val audio = ArrayList<AudioStream>()
        var hlsUrl = data.manifestUrl.takeIf { it.contains(".m3u8") }.orEmpty()
        var dashUrl = data.manifestUrl.takeIf { it.contains(".mpd") }.orEmpty()

        for (fmt in data.formats) {
            val lowerUrl = fmt.url.lowercase()
            val extLower = fmt.ext.lowercase()
            val isExplicitAudioOnly = fmt.vcodec.equals("none", ignoreCase = true)
            val isExplicitVideoOnly = fmt.acodec.equals("none", ignoreCase = true)
            if (extLower in NON_MEDIA_EXTS || (isExplicitAudioOnly && isExplicitVideoOnly)) {
                continue
            }
            if (hlsUrl.isEmpty() && lowerUrl.contains(".m3u8")) {
                hlsUrl = fmt.url
            } else if (dashUrl.isEmpty() && lowerUrl.contains(".mpd")) {
                dashUrl = fmt.url
            }
            val delivery = if (lowerUrl.contains(".m3u8")) {
                DeliveryMethod.HLS
            } else {
                DeliveryMethod.PROGRESSIVE_HTTP
            }
            val hasVideo = !isExplicitAudioOnly && (
                hasCodec(fmt.vcodec) ||
                    fmt.height > 0 ||
                    fmt.width > 0 ||
                    extLower in VIDEO_EXTS ||
                    lowerUrl.contains(".m3u8") ||
                    lowerUrl.contains(".mp4")
                )
            val hasAudio = !isExplicitVideoOnly &&
                (hasCodec(fmt.acodec) || extLower in AUDIO_EXTS)

            if (isExplicitAudioOnly || (!hasVideo && hasAudio)) {
                audio.add(buildAudioStream(fmt, delivery))
            } else if (hasVideo && isExplicitVideoOnly) {
                videoOnly.add(buildVideoStream(fmt, delivery, isVideoOnly = true))
            } else if (hasVideo) {
                muxed.add(buildVideoStream(fmt, delivery, isVideoOnly = false))
            }
        }

        if (muxed.isEmpty() && videoOnly.isEmpty() && audio.isEmpty() && data.directUrl.isNotBlank()) {
            val fallbackFmt = YtDlpFormatData(
                formatId = "direct",
                url = data.directUrl,
                ext = data.directExt.ifBlank { "mp4" },
                resolution = "720p"
            )
            val delivery = if (data.directUrl.contains(".m3u8")) {
                DeliveryMethod.HLS
            } else {
                DeliveryMethod.PROGRESSIVE_HTTP
            }
            muxed.add(buildVideoStream(fallbackFmt, delivery, isVideoOnly = false))
        }

        info.videoStreams = muxed
        info.videoOnlyStreams = videoOnly
        info.audioStreams = audio
        if (hlsUrl.isNotBlank()) info.hlsUrl = hlsUrl
        if (dashUrl.isNotBlank()) info.dashMpdUrl = dashUrl
        return info
    }

    private fun hasCodec(codec: String): Boolean {
        return codec.isNotBlank() && !codec.equals("none", ignoreCase = true)
    }

    private fun buildVideoStream(
        fmt: YtDlpFormatData,
        delivery: DeliveryMethod,
        isVideoOnly: Boolean
    ): VideoStream {
        val resolutionLabel = buildResolutionLabel(fmt)
        return VideoStream.Builder()
            .setId(fmt.formatId)
            .setContent(fmt.url, true)
            .setIsVideoOnly(isVideoOnly)
            .setResolution(resolutionLabel)
            .setDeliveryMethod(delivery)
            .setManifestUrl(fmt.manifestUrl)
            .setMediaFormat(mapVideoFormat(fmt.ext, fmt.vcodec))
            .build()
    }

    private fun buildAudioStream(fmt: YtDlpFormatData, delivery: DeliveryMethod): AudioStream {
        val bitrate = fmt.abr.takeIf { it > 0 } ?: fmt.tbr.takeIf { it > 0 }
            ?: AudioStream.UNKNOWN_BITRATE
        return AudioStream.Builder()
            .setId(fmt.formatId)
            .setContent(fmt.url, true)
            .setDeliveryMethod(delivery)
            .setManifestUrl(fmt.manifestUrl)
            .setMediaFormat(mapAudioFormat(fmt.ext, fmt.acodec))
            .setAverageBitrate(bitrate)
            .build()
    }

    internal fun buildResolutionLabel(fmt: YtDlpFormatData): String {
        if (fmt.height > 0) {
            return if (fmt.fps >= 50) "${fmt.height}p${fmt.fps}" else "${fmt.height}p"
        }
        val match = RESOLUTION_REGEX.find(fmt.resolution)
        if (match != null) {
            return match.groupValues[1].lowercase()
        }
        return "480p"
    }

    internal fun mapVideoFormat(ext: String, vcodec: String): MediaFormat {
        val e = ext.lowercase()
        val vc = vcodec.lowercase()
        return when {
            e == "webm" || vc.startsWith("vp") || vc.startsWith("av01") -> MediaFormat.WEBM
            e == "3gp" -> MediaFormat.v3GPP
            else -> MediaFormat.MPEG_4
        }
    }

    internal fun mapAudioFormat(ext: String, acodec: String): MediaFormat {
        val e = ext.lowercase()
        val ac = acodec.lowercase()
        return when {
            e == "opus" || ac.contains("opus") -> MediaFormat.WEBMA_OPUS
            e == "webm" -> MediaFormat.WEBMA
            e == "mp3" -> MediaFormat.MP3
            e == "ogg" || e == "oga" -> MediaFormat.OGG
            e == "wav" -> MediaFormat.WAV
            e == "flac" -> MediaFormat.FLAC
            else -> MediaFormat.M4A
        }
    }
}
