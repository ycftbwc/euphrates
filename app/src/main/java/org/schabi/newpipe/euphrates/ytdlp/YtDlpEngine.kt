package org.schabi.newpipe.euphrates.ytdlp

import android.content.Context
import android.util.Log
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.R as YtDlpR
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

object YtDlpEngine {
    private const val TAG = "EuphratesYtDlp"
    private val VERSION_REGEX = Regex("""__version__\s*=\s*['"]([^'"]+)['"]""")

    @Volatile
    private var initialized = false
    private val initLock = Any()
    private val initExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "euphrates-ytdlp-init").apply { isDaemon = true }
    }

    @JvmStatic
    fun initAsync(context: Context) {
        val appContext = context.applicationContext
        initExecutor.execute {
            runCatching {
                initIfNeeded(appContext)
            }.onFailure {
                Log.w(TAG, "Background yt-dlp runtime init failed", it)
            }
        }
    }

    fun initIfNeeded(context: Context) {
        val appContext = context.applicationContext
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            YoutubeDL.getInstance().init(appContext)
            runCatching { FFmpeg.getInstance().init(appContext) }
                .onFailure { Log.w(TAG, "FFmpeg runtime init failed", it) }
            runCatching { Aria2c.getInstance().init(appContext) }
                .onFailure { Log.w(TAG, "Aria2c runtime init failed", it) }
            runCatching { refreshBundledYtDlpIfNewer(appContext) }
                .onFailure { Log.w(TAG, "Bundled yt-dlp refresh check failed", it) }
            initialized = true
            Log.i(TAG, "yt-dlp runtime ready: ${buildRuntimeSummaryInternal(appContext)}")
        }
    }

    private fun refreshBundledYtDlpIfNewer(appContext: Context) {
        val ytdlpFile = getYtDlpBinaryFile(appContext)
        val bundledBytes = runCatching {
            appContext.resources.openRawResource(YtDlpR.raw.ytdlp).use { it.readBytes() }
        }.getOrNull() ?: return
        val bundledVersion = readVersionFromZipAppBytes(bundledBytes)
        val installedVersion = if (ytdlpFile.exists()) readVersionFromZipAppFile(ytdlpFile) else null
        if (!ytdlpFile.exists() || isBundledNewer(bundledVersion, installedVersion)) {
            ytdlpFile.parentFile?.mkdirs()
            val tmp = File(ytdlpFile.parentFile, "${ytdlpFile.name}.tmp")
            tmp.writeBytes(bundledBytes)
            if (!tmp.renameTo(ytdlpFile)) {
                ytdlpFile.writeBytes(bundledBytes)
                tmp.delete()
            }
            Log.i(TAG, "Installed bundled yt-dlp $bundledVersion (was $installedVersion)")
        }
    }

    private fun getYtDlpBinaryFile(appContext: Context): File {
        val baseDir = File(appContext.noBackupFilesDir, YoutubeDL.baseName)
        val ytdlpDir = File(baseDir, YoutubeDL.ytdlpDirName)
        return File(ytdlpDir, YoutubeDL.ytdlpBin)
    }

    @JvmStatic
    fun getVersion(context: Context): String? {
        return runCatching {
            val appContext = context.applicationContext
            initIfNeeded(appContext)
            readInstalledVersionInternal(appContext)
        }.getOrNull()
    }

    private fun readInstalledVersionInternal(appContext: Context): String? {
        val fromUpdater = YoutubeDL.getInstance().versionName(appContext)
            ?: YoutubeDL.getInstance().version(appContext)
        if (!fromUpdater.isNullOrBlank()) return fromUpdater
        val onDisk = readVersionFromZipAppFile(getYtDlpBinaryFile(appContext))
        if (!onDisk.isNullOrBlank()) return onDisk
        return readBundledVersion(appContext)
    }

    private fun readBundledVersion(appContext: Context): String? {
        return runCatching {
            appContext.resources.openRawResource(YtDlpR.raw.ytdlp).use { input ->
                readVersionFromZipAppBytes(input.readBytes())
            }
        }.getOrNull()
    }

    private fun readVersionFromZipAppFile(file: File): String? {
        if (!file.exists() || file.length() == 0L) return null
        return runCatching { readVersionFromZipAppBytes(file.readBytes()) }.getOrNull()
    }

    internal fun readVersionFromZipAppBytes(bytes: ByteArray): String? {
        val zipStart = findZipHeaderOffset(bytes)
        if (zipStart < 0) return null
        return runCatching {
            ZipInputStream(ByteArrayInputStream(bytes, zipStart, bytes.size - zipStart)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (entry.name == "yt_dlp/version.py") {
                        val content = zis.readBytes().toString(Charsets.UTF_8)
                        return VERSION_REGEX.find(content)?.groupValues?.getOrNull(1)
                    }
                    entry = zis.nextEntry
                }
                null
            }
        }.getOrNull()
    }

    private fun findZipHeaderOffset(bytes: ByteArray): Int {
        for (i in 0..(bytes.size - 4)) {
            if (bytes[i] == 0x50.toByte() &&
                bytes[i + 1] == 0x4B.toByte() &&
                bytes[i + 2] == 0x03.toByte() &&
                bytes[i + 3] == 0x04.toByte()
            ) {
                return i
            }
        }
        return -1
    }

    internal fun isBundledNewer(bundledVersion: String?, installedVersion: String?): Boolean {
        val b = bundledVersion?.trim().orEmpty()
        if (b.isEmpty()) return false
        val i = installedVersion?.trim().orEmpty()
        if (i.isEmpty()) return true
        return b > i
    }

    internal fun buildProxyUrl(proxyType: String, host: String, port: Int): String? {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535) return null
        return when (proxyType.uppercase()) {
            "HTTP" -> "http://$cleanHost:$port"
            "SOCKS", "SOCKS5" -> "socks5://$cleanHost:$port"
            else -> null
        }
    }

    @JvmStatic
    fun getRuntimeSummary(context: Context): String {
        return runCatching {
            val appContext = context.applicationContext
            initIfNeeded(appContext)
            buildRuntimeSummaryInternal(appContext)
        }.getOrElse { "Runtime initialization pending" }
    }

    private fun buildRuntimeSummaryInternal(appContext: Context): String {
        val ver = readInstalledVersionInternal(appContext) ?: "bundled"
        val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)
        val components = buildList {
            if (File(nativeDir, "libpython.so").exists()) add("Python")
            if (File(nativeDir, "libqjs.so").exists()) add("QuickJS")
            if (File(nativeDir, "libffmpeg.so").exists()) add("FFmpeg")
            if (File(nativeDir, "libaria2c.so").exists()) add("Aria2c")
        }
        return if (components.isEmpty()) {
            "yt-dlp $ver"
        } else {
            "yt-dlp $ver (${components.joinToString(", ")})"
        }
    }

    @JvmStatic
    fun update(context: Context, nightly: Boolean): String {
        return update(context, if (nightly) "NIGHTLY" else "STABLE")
    }

    @JvmStatic
    fun update(context: Context, channelName: String): String {
        val appContext = context.applicationContext
        initIfNeeded(appContext)
        val channel = when (channelName.uppercase()) {
            "NIGHTLY" -> YoutubeDL.UpdateChannel.NIGHTLY
            "MASTER" -> YoutubeDL.UpdateChannel.MASTER
            else -> YoutubeDL.UpdateChannel.STABLE
        }
        val status = YoutubeDL.getInstance().updateYoutubeDL(appContext, channel)
        val version = readInstalledVersionInternal(appContext).orEmpty()
        return when (status) {
            YoutubeDL.UpdateStatus.DONE -> "Updated yt-dlp ($version)"
            YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "Already up to date ($version)"
            null -> "Update check finished ($version)"
        }
    }

    fun extractMediaData(context: Context, url: String, cookiesFile: File?): YtDlpMediaData {
        val appContext = context.applicationContext
        initIfNeeded(appContext)
        val req = YoutubeDLRequest(url)
            .addOption("--no-playlist")
            .addOption("--no-warnings")
            .addOption("--skip-download")
        if (cookiesFile != null && cookiesFile.exists() && cookiesFile.length() > 0L) {
            req.addOption("--cookies", cookiesFile.absolutePath)
        }
        val proxyUrl = buildProxyUrl(
            EuphratesPrefs.getProxyType(appContext),
            EuphratesPrefs.getProxyHost(appContext),
            EuphratesPrefs.getProxyPort(appContext)
        )
        if (proxyUrl != null) {
            req.addOption("--proxy", proxyUrl)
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
        val resLabel = if (fmt.height > 0) {
            "${fmt.height}p"
        } else {
            fmt.formatNote ?: fmt.format ?: ""
        }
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
            resolution = resLabel
        )
    }
}
