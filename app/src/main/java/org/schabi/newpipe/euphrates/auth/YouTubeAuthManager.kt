package org.schabi.newpipe.euphrates.auth

import android.content.Context
import java.io.File
import java.security.MessageDigest
import okhttp3.Request
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

object YouTubeAuthManager {
    private const val YT_ORIGIN = "https://www.youtube.com"

    @JvmStatic
    fun applyAuthHeaders(context: Context?, url: String, builder: Request.Builder) {
        if (context == null || !isYouTubeDomain(url)) return
        val cookies = EuphratesPrefs.getYouTubeCookies(context)
        if (cookies.isEmpty()) return

        builder.header("Cookie", cookies)
        val sapisidHash = buildSapisidHash(cookies, YT_ORIGIN)
        if (sapisidHash != null) {
            builder.header("Authorization", sapisidHash)
            builder.header("Origin", YT_ORIGIN)
            builder.header("X-Origin", YT_ORIGIN)
        }
    }

    @JvmStatic
    fun getOrWriteCookiesFile(context: Context): File? {
        val cookies = EuphratesPrefs.getYouTubeCookies(context)
        if (cookies.isEmpty()) return null
        val file = File(context.cacheDir, "euphrates_yt_cookies.txt")
        file.writeText(toNetscapeCookies(cookies))
        return file
    }

    fun isYouTubeDomain(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("youtube.com") || lower.contains("youtu.be")
    }

    fun parseCookieMap(cookieHeader: String): Map<String, String> {
        if (cookieHeader.isBlank()) return emptyMap()
        val map = LinkedHashMap<String, String>()
        cookieHeader.split(';').forEach { part ->
            val idx = part.indexOf('=')
            if (idx > 0) {
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isNotEmpty() && value.isNotEmpty()) {
                    map[name] = value
                }
            }
        }
        return map
    }

    fun buildSapisidHash(
        cookieHeader: String,
        origin: String = YT_ORIGIN,
        timestampSeconds: Long = System.currentTimeMillis() / 1000L
    ): String? {
        val cookies = parseCookieMap(cookieHeader)
        val sapisid = cookies["__Secure-3PAPISID"]
            ?: cookies["SAPISID"]
            ?: cookies["__Secure-1PAPISID"]
            ?: return null
        val input = "$timestampSeconds $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${timestampSeconds}_$digest"
    }

    fun toNetscapeCookies(cookieHeader: String): String {
        val cookies = parseCookieMap(cookieHeader)
        if (cookies.isEmpty()) return ""
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        val expiry = (System.currentTimeMillis() / 1000L) + 86400L * 365L
        for ((name, value) in cookies) {
            val secure = if (name.startsWith("__Secure-") || name.startsWith("__Host-")) {
                "TRUE"
            } else {
                "FALSE"
            }
            sb.append(".youtube.com\tTRUE\t/\t").append(secure)
                .append('\t').append(expiry)
                .append('\t').append(name)
                .append('\t').append(value)
                .append('\n')
        }
        return sb.toString()
    }
}
