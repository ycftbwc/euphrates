package org.schabi.newpipe.euphrates.ytdlp

import android.content.Context
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.subjects.BehaviorSubject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.DownloaderImpl
import org.schabi.newpipe.euphrates.platforms.ExternalPlatform
import org.schabi.newpipe.euphrates.platforms.PlatformSearchItem
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

enum class YtDlpPhase {
    READY,
    CHECKING_UPDATE,
    DOWNLOADING_UPDATE,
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
    private val VERSION_REGEX = Regex("""__version__\s*=\s*['"]([^'"]+)['"]""")
    private val versionCache = ConcurrentHashMap<String, String>()

    private const val STABLE_API =
        "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
    private const val NIGHTLY_API =
        "https://api.github.com/repos/yt-dlp/yt-dlp-nightly-builds/releases/latest"
    private const val MASTER_API =
        "https://api.github.com/repos/yt-dlp/yt-dlp-master-builds/releases/latest"

    private val progressSubject = BehaviorSubject.createDefault(
        YtDlpProgress(YtDlpPhase.READY, 100, 1L, 1L, "Ready")
    )

    @JvmStatic
    fun observeProgress(): Observable<YtDlpProgress> {
        return progressSubject.hide()
    }

    @JvmStatic
    fun currentProgress(): YtDlpProgress {
        return progressSubject.value ?: YtDlpProgress(
            YtDlpPhase.READY,
            100,
            1L,
            1L,
            "Ready"
        )
    }

    @JvmStatic
    fun isReady(): Boolean {
        return currentProgress().phase == YtDlpPhase.READY
    }

    @JvmStatic
    fun isRuntimePresent(context: Context): Boolean {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        return File(nativeDir, "libpython.so").exists() &&
            File(nativeDir, "libytdlp_boot.so").exists() &&
            File(nativeDir, "libpython_stdlib.zip.so").exists() &&
            File(nativeDir, "libytdlp_app.so").exists()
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

    private fun getUpdatedYtDlpFile(appContext: Context): File {
        return File(File(appContext.noBackupFilesDir, "euphrates-ytdlp"), "yt-dlp")
    }

    private fun getBundledYtDlpFile(appContext: Context): File {
        return File(appContext.applicationInfo.nativeLibraryDir, "libytdlp_app.so")
    }

    private fun resolveYtDlpScript(appContext: Context): File {
        val bundled = getBundledYtDlpFile(appContext)
        val updated = getUpdatedYtDlpFile(appContext)
        if (!updated.exists() || updated.length() <= 500_000L) return bundled
        val updatedVer = readVersionFromZipAppFile(updated)
        if (updatedVer.isNullOrBlank()) return bundled
        val bundledVer = readVersionFromZipAppFile(bundled)
        val useUpdated = !bundled.exists() ||
            (!isBundledNewer(bundledVer, updatedVer) && updatedVer != bundledVer)
        return if (useUpdated) updated else bundled
    }

    @JvmStatic
    fun getVersion(context: Context): String? {
        return runCatching {
            val appContext = context.applicationContext
            val script = resolveYtDlpScript(appContext)
            readVersionFromZipAppFile(script) ?: readVersionFromZipAppFile(
                getBundledYtDlpFile(appContext)
            )
        }.getOrNull()
    }

    internal fun readVersionFromZipAppFile(file: File): String? {
        if (!file.exists() || file.length() == 0L) return null
        val cacheKey = "${file.absolutePath}:${file.length()}:${file.lastModified()}"
        versionCache[cacheKey]?.let { return it }
        val version = runCatching {
            ZipFile(file).use { zf ->
                val entry = zf.getEntry("yt_dlp/version.py") ?: return@use null
                val content = zf.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
                VERSION_REGEX.find(content)?.groupValues?.getOrNull(1)
            }
        }.getOrNull() ?: runCatching { readVersionFromZipAppBytes(file.readBytes()) }.getOrNull()
        if (!version.isNullOrBlank()) {
            versionCache[cacheKey] = version
        }
        return version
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
        val appContext = context.applicationContext
        val ver = getVersion(appContext) ?: "missing"
        val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)
        val components = buildList {
            if (File(nativeDir, "libpython.so").exists()) add("Python 3.12")
            if (File(nativeDir, "libqjs.so").exists()) add("QuickJS")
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
        val apiUrl = when (channelName.uppercase()) {
            "NIGHTLY" -> NIGHTLY_API
            "MASTER" -> MASTER_API
            else -> STABLE_API
        }

        val currentVer = getVersion(appContext)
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
            if (newTag.isNotEmpty() && newTag == currentVer) {
                val summary = getRuntimeSummary(appContext)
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
                    if (a.getString("name", "") == "yt-dlp") {
                        downloadUrl = a.getString("browser_download_url", "")
                        assetSize = a.getLong("size", 0L)
                        break
                    }
                }
            }
            if (downloadUrl.isBlank()) {
                throw IllegalStateException("No yt-dlp asset in release $newTag")
            }

            val targetFile = getUpdatedYtDlpFile(appContext)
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

            val summary = getRuntimeSummary(appContext)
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
            val summary = getRuntimeSummary(appContext)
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

    private fun executeYtDlp(
        appContext: Context,
        extraArgs: List<String>,
        timeoutSec: Long = 90L
    ): String {
        val nativeDir = File(appContext.applicationInfo.nativeLibraryDir)
        val pythonBin = File(nativeDir, "libpython.so")
        val bootScript = File(nativeDir, "libytdlp_boot.so")
        val stdlibZip = File(nativeDir, "libpython_stdlib.zip.so")
        val caCert = File(nativeDir, "libpython_cacert.so")
        val qjsBin = File(nativeDir, "libqjs.so")
        val ytdlpScript = resolveYtDlpScript(appContext)

        if (!pythonBin.exists() || !bootScript.exists() || !stdlibZip.exists() ||
            !ytdlpScript.exists()
        ) {
            throw IllegalStateException("Bundled Python/yt-dlp runtime missing in nativeLibraryDir")
        }

        val cmd = ArrayList<String>(12 + extraArgs.size)
        cmd.add(pythonBin.absolutePath)
        cmd.add("-S")
        cmd.add(bootScript.absolutePath)
        cmd.add(ytdlpScript.absolutePath)
        cmd.add("--no-cache-dir")
        cmd.add("--no-warnings")
        if (qjsBin.exists()) {
            cmd.add("--js-runtimes")
            cmd.add("quickjs:${qjsBin.absolutePath}")
        }
        cmd.addAll(extraArgs)

        val pb = ProcessBuilder(cmd)
        val env = pb.environment()
        env["LD_LIBRARY_PATH"] = nativeDir.absolutePath
        env["PYTHONPATH"] = stdlibZip.absolutePath
        if (caCert.exists()) {
            env["SSL_CERT_FILE"] = caCert.absolutePath
        }
        env["PYTHONUTF8"] = "1"
        env["PYTHONNOUSERSITE"] = "1"
        val tmpPath = appContext.cacheDir.absolutePath
        env["HOME"] = tmpPath
        env["TMPDIR"] = tmpPath
        val existingPath = System.getenv("PATH")
        env["PATH"] = if (existingPath.isNullOrBlank()) {
            nativeDir.absolutePath
        } else {
            "$existingPath:${nativeDir.absolutePath}"
        }

        val proc = pb.start()
        val errBuf = StringBuilder()
        val errThread = Thread({
            runCatching {
                proc.errorStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    errBuf.append(reader.readText())
                }
            }
        }, "euphrates-ytdlp-err").apply { isDaemon = true }
        errThread.start()

        val stdout = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            errThread.join(1000L)
            throw IllegalStateException("yt-dlp timed out after ${timeoutSec}s")
        }
        errThread.join(2000L)
        val exitCode = proc.exitValue()
        if (exitCode != 0) {
            val errMsg = errBuf.toString().trim().ifEmpty { "Unknown error" }
            throw IllegalStateException("yt-dlp exit $exitCode: ${errMsg.take(400)}")
        }
        return stdout
    }

    fun extractFlatPlaylist(
        context: Context,
        url: String,
        platform: ExternalPlatform,
        limit: Int = 25
    ): List<PlatformSearchItem> {
        val appContext = context.applicationContext
        val args = ArrayList<String>(8)
        args.add("--flat-playlist")
        args.add("--dump-single-json")
        args.add("--playlist-end")
        args.add(limit.toString())
        buildProxyArg(appContext)?.let { proxy ->
            args.add("--proxy")
            args.add(proxy)
        }
        args.add(url)

        val out = runCatching { executeYtDlp(appContext, args, 60L) }
            .getOrNull()?.trim().orEmpty()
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
        val args = ArrayList<String>(10)
        args.add("--no-playlist")
        args.add("--skip-download")
        args.add("--dump-single-json")
        if (cookiesFile != null && cookiesFile.exists() && cookiesFile.length() > 0L) {
            args.add("--cookies")
            args.add(cookiesFile.absolutePath)
        }
        buildProxyArg(appContext)?.let { proxy ->
            args.add("--proxy")
            args.add(proxy)
        }
        args.add(url)

        val out = executeYtDlp(appContext, args, 90L)
        return parseMediaJson(url, out)
    }

    private fun buildProxyArg(appContext: Context): String? {
        return buildProxyUrl(
            EuphratesPrefs.getProxyType(appContext),
            EuphratesPrefs.getProxyHost(appContext),
            EuphratesPrefs.getProxyPort(appContext)
        )
    }

    internal fun parseMediaJson(requestUrl: String, jsonText: String): YtDlpMediaData {
        val root = JsonParser.`object`().from(jsonText)
        val rawFormats = root.getArray("formats", null)
            ?: root.getArray("requested_formats", null)
        val formats = ArrayList<YtDlpFormatData>()
        if (rawFormats != null) {
            for (i in 0 until rawFormats.size) {
                val obj = rawFormats.getObject(i, null) ?: continue
                toFormatData(obj)?.let(formats::add)
            }
        }

        val thumbs = ArrayList<String>()
        val thumbArr = root.getArray("thumbnails", null)
        if (thumbArr != null) {
            for (i in 0 until thumbArr.size) {
                val tObj = thumbArr.getObject(i, null) ?: continue
                val tUrl = tObj.getString("url", "").trim()
                if (tUrl.isNotEmpty()) thumbs.add(tUrl)
            }
        }
        if (thumbs.isEmpty()) {
            root.getString("thumbnail", "").trim().takeIf { it.isNotEmpty() }?.let(thumbs::add)
        }

        val tags = ArrayList<String>()
        val tagsArr = root.getArray("tags", null)
        if (tagsArr != null) {
            for (i in 0 until tagsArr.size) {
                tagsArr.getString(i, "").trim().takeIf { it.isNotEmpty() }?.let(tags::add)
            }
        }

        val categoriesArr = root.getArray("categories", null)
        val category = if (categoriesArr != null && categoriesArr.size > 0) {
            categoriesArr.getString(0, "").trim()
        } else {
            ""
        }

        return YtDlpMediaData(
            id = root.getString("id", "").ifBlank { requestUrl.hashCode().toString() },
            title = root.getString("fulltitle", "")
                .ifBlank { root.getString("title", "") }
                .ifBlank { requestUrl },
            webpageUrl = root.getString("webpage_url", "").ifBlank { requestUrl },
            durationSec = readLong(root, "duration", -1L),
            description = root.getString("description", ""),
            uploader = root.getString("uploader", "")
                .ifBlank { root.getString("channel", "") }
                .ifBlank { root.getString("extractor_key", "yt-dlp") },
            uploaderUrl = root.getString("uploader_url", "")
                .ifBlank { root.getString("channel_url", "") }
                .ifBlank { root.getString("uploader_id", "") },
            viewCount = readLong(root, "view_count", -1L),
            likeCount = readLong(root, "like_count", -1L),
            dislikeCount = readLong(root, "dislike_count", -1L),
            manifestUrl = root.getString("manifest_url", ""),
            directUrl = root.getString("url", ""),
            directExt = root.getString("ext", ""),
            thumbnailUrls = thumbs,
            tags = tags,
            category = category,
            licence = root.getString("license", ""),
            isLive = root.getBoolean("is_live", false),
            formats = formats
        )
    }

    private fun toFormatData(fmt: JsonObject): YtDlpFormatData? {
        val url = fmt.getString("url", "").trim()
            .ifBlank { fmt.getString("manifest_url", "").trim() }
        if (url.isEmpty()) return null
        val height = readInt(fmt, "height", 0)
        val resLabel = if (height > 0) {
            "${height}p"
        } else {
            fmt.getString("format_note", "").ifBlank { fmt.getString("format", "") }
        }
        return YtDlpFormatData(
            formatId = fmt.getString("format_id", "unknown"),
            url = url,
            manifestUrl = fmt.getString("manifest_url", "").takeIf { it.isNotBlank() },
            ext = fmt.getString("ext", ""),
            vcodec = fmt.getString("vcodec", ""),
            acodec = fmt.getString("acodec", ""),
            width = readInt(fmt, "width", 0),
            height = height,
            fps = readInt(fmt, "fps", 0),
            abr = readInt(fmt, "abr", 0),
            tbr = readInt(fmt, "tbr", 0),
            resolution = resLabel
        )
    }

    private fun readLong(obj: JsonObject, key: String, fallback: Long): Long {
        val raw = obj[key] ?: return fallback
        return when (raw) {
            is Number -> raw.toLong()
            is String -> raw.trim().toLongOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun readInt(obj: JsonObject, key: String, fallback: Int): Int {
        val raw = obj[key] ?: return fallback
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull() ?: raw.trim().toDoubleOrNull()?.toInt() ?: fallback
            else -> fallback
        }
    }
}
