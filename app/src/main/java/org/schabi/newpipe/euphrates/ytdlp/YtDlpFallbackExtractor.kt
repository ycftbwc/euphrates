package org.schabi.newpipe.euphrates.ytdlp

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import io.reactivex.rxjava3.core.Single
import org.schabi.newpipe.R
import org.schabi.newpipe.euphrates.auth.OriginalTitleResolver
import org.schabi.newpipe.euphrates.auth.YouTubeAuthManager
import org.schabi.newpipe.euphrates.dearrow.DeArrowClient
import org.schabi.newpipe.euphrates.platforms.BitChuteRumbleClient
import org.schabi.newpipe.euphrates.platforms.EuphratesServices
import org.schabi.newpipe.euphrates.platforms.OdyseeClient
import org.schabi.newpipe.euphrates.platforms.YtDlpUrlHelper
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs
import org.schabi.newpipe.extractor.stream.StreamInfo

object YtDlpFallbackExtractor {
    @JvmStatic
    fun wrapGetStreamInfo(
        context: Context?,
        serviceId: Int,
        url: String,
        upstreamSingle: Single<StreamInfo>
    ): Single<StreamInfo> {
        val enrichedUpstream = upstreamSingle.doOnSuccess { info ->
            OriginalTitleResolver.maybeApplyOriginalTitle(context, info)
            DeArrowClient.maybeApplyDeArrow(context, info)
        }
        if (context == null) return enrichedUpstream

        if (EuphratesServices.isCustomService(serviceId) ||
            !YtDlpUrlHelper.isNativeNewPipeUrl(url)
        ) {
            return extractViaYtDlpSingle(context, serviceId, url, showNotice = false)
        }

        return when (EuphratesPrefs.getYtDlpMode(context)) {
            "OFF" -> enrichedUpstream

            "ALWAYS_YOUTUBE" -> {
                if (serviceId == 0) {
                    extractViaYtDlpSingle(context, serviceId, url, showNotice = false)
                        .onErrorResumeNext { enrichedUpstream }
                } else {
                    enrichedUpstream
                }
            }

            else -> {
                enrichedUpstream.onErrorResumeNext { upstreamError ->
                    extractViaYtDlpSingle(context, serviceId, url, showNotice = true)
                        .onErrorResumeNext { Single.error(upstreamError) }
                }
            }
        }
    }

    private fun extractViaYtDlpSingle(
        context: Context,
        serviceId: Int,
        url: String,
        showNotice: Boolean
    ): Single<StreamInfo> = Single.fromCallable {
        val cookiesFile = if (YouTubeAuthManager.isYouTubeDomain(url)) {
            YouTubeAuthManager.getOrWriteCookiesFile(context)
        } else {
            null
        }
        val nativeMedia = when {
            serviceId == EuphratesServices.BITCHUTE_ID ||
                url.contains("bitchute.com", ignoreCase = true) ->
                runCatching { BitChuteRumbleClient.extractBitChuteStream(url) }.getOrNull()

            serviceId == EuphratesServices.RUMBLE_ID ||
                url.contains("rumble.com", ignoreCase = true) ->
                runCatching { BitChuteRumbleClient.extractRumbleStream(url) }.getOrNull()

            serviceId == EuphratesServices.ODYSEE_ID ||
                url.contains("odysee.com", ignoreCase = true) ||
                url.contains("lbry.tv", ignoreCase = true) ->
                runCatching { OdyseeClient.extractStream(url) }.getOrNull()

            else -> null
        }
        val media = nativeMedia ?: YtDlpEngine.extractMediaData(context, url, cookiesFile)
        val mapped = YtDlpStreamInfoMapper.toStreamInfo(serviceId, url, media)
        OriginalTitleResolver.maybeApplyOriginalTitle(context, mapped)
        DeArrowClient.maybeApplyDeArrow(context, mapped)
        if (showNotice) {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    context.applicationContext,
                    R.string.euphrates_ytdlp_fallback_used,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        mapped
    }
}
