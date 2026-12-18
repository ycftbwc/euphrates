package org.schabi.newpipe.euphrates.ytdlp

import android.content.Context
import android.util.Log
import com.grack.nanojson.JsonParser
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.R as YtDlpR
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.subjects.BehaviorSubject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.platforms.ExternalPlatform
import org.schabi.newpipe.euphrates.platforms.PlatformSearchItem
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

enum class YtDlpPhase {
    IDLE,
    UNPACKING_PYTHON,
    UNPACKING_YTDLP,
    UNPACKING_FFMPEG,
    UNPACKING_ARIA2C,
    CHECKING_UPDATE,
    DOWNLOADING_UPDATE,
    READY,
    ERROR
}

data class YtDlpProgress(
    val phase: YtDlpPhase,
    val percent: Int,
    val completedBytes: Long,
    val totalBytes: Long,
    val detail: String,
    val installedVersion: String? = null
)

object YtDlpEngine {
    private const val TAG = "EuphratesYtDlp"
    private val VERSION_REGEX = Regex("""__version__\s*=\s*['"]([^'"]+)['"]""")

    @Volatile
    private var initialized = false
    private val initLock = Any()
    private val initExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "euphrates-ytdlp-init").apply { isDaemon = true }
    }

    private val progressSubject = BehaviorSubject.createDefault(
        YtDlpProgress(YtDlpPhase.IDLE, 0, 0L, 0L, "Waiting to initialize yt-dlp…")
    )

    @JvmStatic
    fun observeProgress(): Observable<YtDlpProgress> {
        return progressSubject.hide()
    }

    @JvmStatic
    fun currentProgress(): YtDlpProgress {
        return progressSubject.value ?: YtDlpProgress(
            YtDlpPhase.IDLE,
            0,
            0L,
            0L,
            "Waiting to initialize yt-dlp…"
        )
    }

    @JvmStatic
    fun isReady(): Boolean {
        return initialized && currentProgress().phase == YtDlpPhase.READY
    }

    private fun emitProgress(
        phase: YtDlpPhase,
        percent: Int,
        completedBytes: Long,
        totalBytes: Long,
        version: String? = null,
        customDetail: String? = null
    ) {
        val clamped = percent.coerceIn(0, 100)
        val detail = customDetail ?: formatProgressDetail(
            phase,
            clamped,
            completedBytes,
            totalBytes,
            version
        )
        progressSubject.onNext(
            YtDlpProgress(
                phase = phase,
                percent = clamped,
                completedBytes = completedBytes,
                totalBytes = totalBytes,
                detail = detail,
                installedVersion = version
            )
        )
    }

    internal fun formatProgressDetail(
        phase: YtDlpPhase,
        percent: Int,
        completedBytes: Long,
        totalBytes: Long,
        version: String? = null
    ): String {
        val remainingMb = ((totalBytes - completedBytes).coerceAtLeast(0L)) / (1024.0 * 1024.0)
        val doneMb = completedBytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
        val totalMb = totalBytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
        return when (phase) {
            YtDlpPhase.IDLE -> "Waiting to initialize yt-dlp…"

            YtDlpPhase.UNPACKING_PYTHON -> if (totalBytes > 0L) {
                String.format(
                    Locale.US,
                    "Unpacking Python (%d%%) — ~%.1f MB left",
                    percent,
                    remainingMb
                )
            } else {
                "Unpacking Python ($percent%)…"
            }

            YtDlpPhase.UNPACKING_YTDLP -> "Updating bundled yt-dlp ($percent%)…"

            YtDlpPhase.UNPACKING_FFMPEG -> if (totalBytes > 0L) {
                String.format(
                    Locale.US,
                    "Unpacking FFmpeg (%d%%) — ~%.1f MB left",
                    percent,
                    remainingMb
                )
            } else {
                "Unpacking FFmpeg ($percent%)…"
            }

            YtDlpPhase.UNPACKING_ARIA2C -> if (totalBytes > 0L) {
                String.format(
                    Locale.US,
                    "Unpacking Aria2c (%d%%) — ~%.1f MB left",
                    percent,
                    remainingMb
                )
            } else {
                "Unpacking Aria2c ($percent%)…"
            }

            YtDlpPhase.CHECKING_UPDATE -> "Checking GitHub releases…"

            YtDlpPhase.DOWNLOADING_UPDATE -> if (totalBytes > 0L) {
                String.format(
                    Locale.US,
                    "Downloading yt-dlp%s — %d%% (%.1f / %.1f MB · %.1f MB left)",
                    if (!version.isNullOrBlank()) " $version" else "",
                    percent,
                    doneMb,
                    totalMb,
                    remainingMb
                )
            } else {
                String.format(Locale.US, "Downloading yt-dlp — %.1f MB", doneMb)
            }

            YtDlpPhase.READY -> if (!version.isNullOrBlank()) {
                "Ready · yt-dlp $version"
            } else {
                "Ready"
            }

            YtDlpPhase.ERROR -> "yt-dlp runtime error"
        }
    }

    @JvmStatic
    fun initAsync(context: Context) {
        val appContext = context.applicationContext
        initExecutor.execute {
            runCatching {
                initIfNeeded(appContext)
            }.onFailure { err ->
                Log.w(TAG, "Background yt-dlp runtime init failed", err)
                emitProgress(
                    YtDlpPhase.ERROR,
                    0,
                    0L,
                    0L,
                    customDetail = "Init error: ${err.localizedMessage ?: "unknown"}"
                )
            }
        }
    }

    fun initIfNeeded(context: Context) {
        val appContext = context.applicationContext
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return

            val baseDir = File(appContext.noBackupFilesDir, YoutubeDL.baseName)
            val packagesDir = File(baseDir, "packages")
            val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)

            val pythonZip = File(nativeDir, "libpython.zip.so")
            val ffmpegZip = File(nativeDir, "libffmpeg.zip.so")
            val aria2Zip = File(nativeDir, "libaria2c.zip.so")
            val pythonDir = File(packagesDir, "python")
            val ffmpegDir = File(packagesDir, "ffmpeg")
            val aria2Dir = File(packagesDir, "aria2c")

            val estPythonTotal = (pythonZip.length() * 25L / 10L).coerceAtLeast(1L)
            val estYtdlpTotal = 3_100_000L
            val estFfmpegTotal = (ffmpegZip.length() * 22L / 10L).coerceAtLeast(1L)
            val estAria2Total = (aria2Zip.length() * 22L / 10L).coerceAtLeast(1L)
            val overallTotal = estPythonTotal + estYtdlpTotal + estFfmpegTotal + estAria2Total

            runMonitoredStage(
                phase = YtDlpPhase.UNPACKING_PYTHON,
                watchDir = pythonDir,
                stageExpectedBytes = estPythonTotal,
                baseCompletedBytes = 0L,
                overallTotalBytes = overallTotal
            ) {
                YoutubeDL.getInstance().init(appContext)
            }

            emitProgress(
                YtDlpPhase.UNPACKING_YTDLP,
                32,
                estPythonTotal,
                overallTotal
            )
            runCatching { refreshBundledYtDlpIfNewer(appContext) }
                .onFailure { Log.w(TAG, "Bundled yt-dlp refresh check failed", it) }

            runMonitoredStage(
                phase = YtDlpPhase.UNPACKING_FFMPEG,
                watchDir = ffmpegDir,
                stageExpectedBytes = estFfmpegTotal,
                baseCompletedBytes = estPythonTotal + estYtdlpTotal,
                overallTotalBytes = overallTotal
            ) {
                runCatching { FFmpeg.getInstance().init(appContext) }
                    .onFailure { Log.w(TAG, "FFmpeg runtime init failed", it) }
            }

            runMonitoredStage(
                phase = YtDlpPhase.UNPACKING_ARIA2C,
                watchDir = aria2Dir,
                stageExpectedBytes = estAria2Total,
                baseCompletedBytes = estPythonTotal + estYtdlpTotal + estFfmpegTotal,
                overallTotalBytes = overallTotal
            ) {
                runCatching { Aria2c.getInstance().init(appContext) }
                    .onFailure { Log.w(TAG, "Aria2c runtime init failed", it) }
            }

            initialized = true
            val ver = readInstalledVersionInternal(appContext)
            val summary = buildRuntimeSummaryInternal(appContext)
            emitProgress(
                YtDlpPhase.READY,
                100,
                overallTotal,
                overallTotal,
                version = ver,
                customDetail = "Ready · $summary"
            )
            Log.i(TAG, "yt-dlp runtime ready: $summary")
        }
    }

    private fun runMonitoredStage(
        phase: YtDlpPhase,
        watchDir: File,
        stageExpectedBytes: Long,
        baseCompletedBytes: Long,
        overallTotalBytes: Long,
        block: () -> Unit
    ) {
        val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "euphrates-unpack-meter").apply { isDaemon = true }
        }
        val task = scheduler.scheduleAtFixedRate({
            val unpacked = dirSizeBytes(watchDir).coerceAtMost(stageExpectedBytes)
            val completed = (baseCompletedBytes + unpacked).coerceAtMost(overallTotalBytes - 1L)
            val pct = ((completed.toDouble() / overallTotalBytes.toDouble()) * 99.0).toInt()
            emitProgress(phase, pct, completed, overallTotalBytes)
        }, 0L, 250L, TimeUnit.MILLISECONDS)
        try {
            block()
        } finally {
            task.cancel(false)
            scheduler.shutdownNow()
        }
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        val children = dir.listFiles() ?: return 0L
        var sum = 0L
        for (c in children) {
            sum += if (c.isDirectory) dirSizeBytes(c) else c.length()
        }
        return sum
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
            if (!bundledVersion.isNullOrBlank()) {
                persistDlpVersion(appContext, bundledVersion, bundledVersion)
            }
            Log.i(TAG, "Installed bundled yt-dlp $bundledVersion (was $installedVersion)")
        }
    }

    private fun persistDlpVersion(appContext: Context, version: String, releaseName: String) {
        runCatching {
            appContext.getSharedPreferences("youtubedl-android", Context.MODE_PRIVATE)
                .edit()
                .putString("dlpVersion", version)
                .putString("dlpVersionName", releaseName)
                .apply()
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
        val onDisk = readVersionFromZipAppFile(getYtDlpBinaryFile(appContext))
        if (!onDisk.isNullOrBlank()) return onDisk
        val fromUpdater = YoutubeDL.getInstance().versionName(appContext)
            ?: YoutubeDL.getInstance().version(appContext)
        if (!fromUpdater.isNullOrBlank()) return fromUpdater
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
        val apiUrl = when (channelName.uppercase()) {
            "NIGHTLY" -> YoutubeDL.UpdateChannel.NIGHTLY.apiUrl
            "MASTER" -> YoutubeDL.UpdateChannel.MASTER.apiUrl
            else -> YoutubeDL.UpdateChannel.STABLE.apiUrl
        }

        val currentVer = readInstalledVersionInternal(appContext)
        emitProgress(
            YtDlpPhase.CHECKING_UPDATE,
            0,
            0L,
            0L,
            version = currentVer,
            customDetail = "Checking GitHub releases ($channelName)…"
        )

        val client = DownloaderImpl.getInstance()?.client ?: OkHttpClient()
        try {
            val releaseReq = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .build()
            val json = client.newCall(releaseReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub API HTTP ${resp.code}")
                }
                JsonParser.`object`().from(resp.body.string())
            }

            val newTag = json.getString("tag_name", "").trim()
            val releaseName = json.getString("name", "").trim().ifEmpty { newTag }
            if (newTag.isNotEmpty() && newTag == currentVer) {
                val summary = buildRuntimeSummaryInternal(appContext)
                emitProgress(
                    YtDlpPhase.READY,
                    100,
                    1L,
                    1L,
                    version = currentVer,
                    customDetail = "Ready · $summary"
                )
                return "Already up to date ($currentVer)"
            }

            val assets = json.getArray("assets", null)
            var downloadUrl = ""
            var assetSize = 0L
            if (assets != null) {
                for (i in 0 until assets.size) {
                    val a = assets.getObject(i, null) ?: continue
                    if (a.getString("name", "") == YoutubeDL.ytdlpBin) {
                        downloadUrl = a.getString("browser_download_url", "")
                        assetSize = a.getLong("size", 0L)
                        break
                    }
                }
            }
            if (downloadUrl.isBlank()) {
                throw IllegalStateException("No yt-dlp asset in release $newTag")
            }

            val targetFile = getYtDlpBinaryFile(appContext)
            targetFile.parentFile?.mkdirs()
            val tempFile = File(appContext.cacheDir, "yt-dlp-update.tmp")
            tempFile.delete()

            val dlReq = Request.Builder().url(downloadUrl).build()
            client.newCall(dlReq).execute().use { dlResp ->
                if (!dlResp.isSuccessful) {
                    throw IllegalStateException("Download HTTP ${dlResp.code}")
                }
                val body = dlResp.body
                val total = if (body.contentLength() > 0L) body.contentLength() else assetSize
                var downloaded = 0L
                var lastEmitAt = 0L
                val buf = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmitAt >= 100L || (total > 0L && downloaded >= total)) {
                                val pct = if (total > 0L) {
                                    ((downloaded.toDouble() / total.toDouble()) * 100.0).toInt()
                                } else {
                                    0
                                }
                                emitProgress(
                                    YtDlpPhase.DOWNLOADING_UPDATE,
                                    pct,
                                    downloaded,
                                    total,
                                    version = newTag
                                )
                                lastEmitAt = now
                            }
                        }
                    }
                }
            }

            val parsedVersion = readVersionFromZipAppFile(tempFile) ?: newTag
            if (findZipHeaderOffset(tempFile.readBytes()) < 0) {
                tempFile.delete()
                throw IllegalStateException("Downloaded file is not a valid yt-dlp binary")
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            persistDlpVersion(appContext, parsedVersion, releaseName)

            val summary = buildRuntimeSummaryInternal(appContext)
            emitProgress(
                YtDlpPhase.READY,
                100,
                1L,
                1L,
                version = parsedVersion,
                customDetail = "Ready · $summary"
            )
            return "Updated yt-dlp to $parsedVersion"
        } catch (t: Throwable) {
            val summary = buildRuntimeSummaryInternal(appContext)
            emitProgress(
                YtDlpPhase.READY,
                100,
                1L,
                1L,
                version = currentVer,
                customDetail = "Ready · $summary"
            )
            throw t
        }
    }

    fun extractFlatPlaylist(
        context: Context,
        url: String,
        platform: ExternalPlatform,
        limit: Int = 25
    ): List<PlatformSearchItem> {
        val appContext = context.applicationContext
        initIfNeeded(appContext)
        val req = YoutubeDLRequest(url)
            .addOption("--flat-playlist")
            .addOption("--dump-single-json")
            .addOption("--no-warnings")
            .addOption("--playlist-end", limit.toString())
        applyProxyOption(appContext, req)
        val resp = runCatching { YoutubeDL.getInstance().execute(req) }.getOrNull() ?: return emptyList()
        val out = resp.out?.trim().orEmpty()
        if (out.isEmpty()) return emptyList()

        return runCatching {
            val root = JsonParser.`object`().from(out)
            val entries = root.getArray("entries", null) ?: return emptyList()
            val results = ArrayList<PlatformSearchItem>(entries.size)
            for (i in 0 until entries.size) {
                val e = entries.getObject(i, null) ?: continue
                val title = e.getString("title", "").trim()
                val rawUrl = e.getString("webpage_url", "")
                    .ifBlank { e.getString("url", "") }
                    .trim()
                if (title.isEmpty() || rawUrl.isEmpty()) continue
                val itemUrl = if (rawUrl.startsWith("http")) {
                    rawUrl
                } else if (platform == ExternalPlatform.RUMBLE) {
                    "https://rumble.com/${rawUrl.trimStart('/')}"
                } else {
                    "https://www.bitchute.com/video/$rawUrl/"
                }
                val uploader = e.getString("uploader", "")
                    .ifBlank { e.getString("channel", "") }
                val thumb = e.getString("thumbnail", "")
                val durSec = e.getDouble("duration", -1.0).toLong()
                val durText = if (durSec > 0L) "${durSec}s" else ""
                results.add(
                    PlatformSearchItem(
                        title = title,
                        url = itemUrl,
                        uploader = uploader,
                        thumbnailUrl = thumb,
                        durationText = durText,
                        platform = platform
                    )
                )
            }
            results
        }.getOrElse { emptyList() }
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
        applyProxyOption(appContext, req)
        val info = YoutubeDL.getInstance().getInfo(req)
        return fromVideoInfo(url, info)
    }

    private fun applyProxyOption(appContext: Context, req: YoutubeDLRequest) {
        val proxyUrl = buildProxyUrl(
            EuphratesPrefs.getProxyType(appContext),
            EuphratesPrefs.getProxyHost(appContext),
            EuphratesPrefs.getProxyPort(appContext)
        )
        if (proxyUrl != null) {
            req.addOption("--proxy", proxyUrl)
        }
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
