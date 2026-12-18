package org.schabi.newpipe.euphrates.network

import com.google.android.exoplayer2.upstream.DataSource
import com.google.android.exoplayer2.upstream.ResolvingDataSource
import java.net.HttpURLConnection

object EuphratesDataSourceFactory {
    private val ODYSEE_HEADERS = mapOf(
        "Referer" to "https://odysee.com/",
        "Origin" to "https://odysee.com"
    )

    @JvmStatic
    fun requiresOdyseeHeaders(host: String?): Boolean {
        val h = host?.trim()?.lowercase().orEmpty()
        if (h.isEmpty()) return false
        return h == "odycdn.com" ||
            h.endsWith(".odycdn.com") ||
            h == "odysee.com" ||
            h.endsWith(".odysee.com") ||
            h == "odysee.live" ||
            h.endsWith(".odysee.live")
    }

    @JvmStatic
    fun wrap(upstream: DataSource.Factory): DataSource.Factory {
        return ResolvingDataSource.Factory(upstream) { dataSpec ->
            if (requiresOdyseeHeaders(dataSpec.uri.host)) {
                dataSpec.withAdditionalHeaders(ODYSEE_HEADERS)
            } else {
                dataSpec
            }
        }
    }

    @JvmStatic
    fun applyHeaders(conn: HttpURLConnection) {
        if (requiresOdyseeHeaders(conn.url?.host)) {
            conn.setRequestProperty("Referer", "https://odysee.com/")
            conn.setRequestProperty("Origin", "https://odysee.com")
        }
    }
}
