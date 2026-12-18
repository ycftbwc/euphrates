package org.schabi.newpipe.euphrates.playback

import android.content.Context
import android.media.MediaCodecList
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.VideoStream

object CodecPreferenceHelper {
    @Volatile
    private var cachedSupport: Pair<Boolean, Boolean>? = null

    fun detectHardwareOrSoftwareSupport(): Pair<Boolean, Boolean> {
        cachedSupport?.let { return it }
        val result = runCatching {
            val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            var av1 = false
            var vp9 = false
            for (info in codecs) {
                if (info.isEncoder) continue
                for (type in info.supportedTypes) {
                    val lower = type.lowercase()
                    if (lower.contains("av01")) av1 = true
                    if (lower.contains("x-vnd.on2.vp9") || lower.contains("vp9")) vp9 = true
                }
            }
            av1 to vp9
        }.getOrElse { true to true }
        cachedSupport = result
        return result
    }

    @JvmStatic
    fun applyVideoCodecPreference(
        context: Context?,
        streams: List<VideoStream>
    ): List<VideoStream> {
        if (context == null || streams.size <= 1) return streams
        val pref = EuphratesPrefs.getPreferredVideoCodec(context)
        if (pref == "AUTO") return streams
        val (av1Ok, vp9Ok) = detectHardwareOrSoftwareSupport()
        return sortVideoStreams(streams, pref, av1Ok, vp9Ok)
    }

    fun sortVideoStreams(
        streams: List<VideoStream>,
        preference: String,
        av1Supported: Boolean,
        vp9Supported: Boolean
    ): List<VideoStream> {
        if (streams.size <= 1 || preference == "AUTO") return streams
        val effectivePref = when (preference) {
            "AV1" -> when {
                av1Supported -> "AV1"
                vp9Supported -> "VP9"
                else -> "AUTO"
            }

            "VP9" -> if (vp9Supported) "VP9" else "AUTO"

            else -> preference
        }
        if (effectivePref == "AUTO") return streams
        // ListHelper keeps preferred streams near the front/back depending on caller,
        // so preserving relative resolution order while stably boosting matching codec works cleanly.
        return streams.sortedByDescending { stream -> videoCodecRank(stream, effectivePref) }
    }

    @JvmStatic
    fun applyAudioCodecPreference(
        context: Context?,
        streams: List<AudioStream>
    ): List<AudioStream> {
        if (context == null || streams.size <= 1) return streams
        return sortAudioStreams(streams, EuphratesPrefs.getPreferredAudioCodec(context))
    }

    fun sortAudioStreams(streams: List<AudioStream>, preference: String): List<AudioStream> {
        if (streams.size <= 1 || preference == "AUTO") return streams
        return streams.sortedBy { stream -> audioCodecRank(stream, preference) }
    }

    internal fun videoCodecRank(stream: VideoStream, pref: String): Int {
        val codec = stream.codec.orEmpty().lowercase()
        val format = stream.format
        val isAv1 = codec.contains("av01") || codec.contains("av1")
        val isVp9 = codec.contains("vp9") || codec.contains("vp09") ||
            (format == MediaFormat.WEBM && !isAv1)
        val isH264 = codec.contains("avc") || codec.contains("h264") ||
            (format == MediaFormat.MPEG_4 && !isAv1 && !isVp9)
        return when (pref) {
            "AV1" -> when {
                isAv1 -> 3
                isVp9 -> 2
                isH264 -> 1
                else -> 0
            }

            "VP9" -> when {
                isVp9 -> 3
                isH264 -> 2
                isAv1 -> 1
                else -> 0
            }

            "H264" -> when {
                isH264 -> 3
                isVp9 -> 2
                isAv1 -> 1
                else -> 0
            }

            else -> 0
        }
    }

    private fun audioCodecRank(stream: AudioStream, pref: String): Int {
        val fmt = stream.format
        val codec = stream.codec.orEmpty().lowercase()
        val isOpus = fmt == MediaFormat.OPUS || fmt == MediaFormat.WEBMA_OPUS ||
            codec.contains("opus")
        val isM4a = fmt == MediaFormat.M4A || codec.contains("mp4a")
        // ListHelper orders preferred audio stream LAST in sorted list
        return when (pref) {
            "OPUS" -> if (isOpus) 1 else 0
            "M4A" -> if (isM4a) 1 else 0
            else -> 0
        }
    }
}
