package org.schabi.newpipe.euphrates.network

import android.content.Context
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.security.KeyStore
import java.security.Security
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import org.conscrypt.Conscrypt
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

object EuphratesNetworkHelper {
    private const val BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    @Volatile
    private var conscryptInstalled = false

    @JvmStatic
    fun installConscryptIfEnabled(context: Context) {
        if (!EuphratesPrefs.isConscryptEnabled(context) || conscryptInstalled) return
        synchronized(this) {
            if (conscryptInstalled) return
            runCatching {
                if (Security.getProvider("Conscrypt") == null) {
                    Security.insertProviderAt(Conscrypt.newProvider(), 1)
                }
                conscryptInstalled = true
            }
        }
    }

    @JvmStatic
    fun configureClientBuilder(
        context: Context?,
        builder: OkHttpClient.Builder
    ): OkHttpClient.Builder {
        if (context == null) return builder
        if (EuphratesPrefs.isConscryptEnabled(context)) {
            installConscryptIfEnabled(context)
            runCatching {
                val provider = Security.getProvider("Conscrypt") ?: Conscrypt.newProvider()
                val tmf = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm()
                )
                tmf.init(null as KeyStore?)
                val x509 = tmf.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
                if (x509 != null) {
                    val sslContext = SSLContext.getInstance("TLS", provider)
                    sslContext.init(null, arrayOf(x509), null)
                    builder.sslSocketFactory(sslContext.socketFactory, x509)
                }
            }
        }

        val proxy = buildProxy(
            EuphratesPrefs.getProxyType(context),
            EuphratesPrefs.getProxyHost(context),
            EuphratesPrefs.getProxyPort(context)
        )
        if (proxy != null) {
            builder.proxy(proxy)
        }

        val doh = buildDohDns(
            EuphratesPrefs.getDohProvider(context),
            EuphratesPrefs.getDohCustomUrl(context),
            proxy
        )
        if (doh != null) {
            builder.dns(doh)
        }
        return builder
    }

    @JvmStatic
    fun applyRequestHeaders(context: Context?, url: String, builder: Request.Builder) {
        if (context == null || !EuphratesPrefs.isCensorshipCircumventionEnabled(context)) return
        val lower = url.lowercase()
        if (lower.contains("rumble.com") || lower.contains("bitchute.com")) {
            builder.header("User-Agent", BROWSER_UA)
            builder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            builder.header("Accept-Language", "en-US,en;q=0.9")
            builder.header("Sec-Fetch-Dest", "document")
            builder.header("Sec-Fetch-Mode", "navigate")
            builder.header("Sec-Fetch-Site", "none")
            builder.header("Upgrade-Insecure-Requests", "1")
        }
    }

    internal fun buildProxy(type: String, host: String, port: Int): Proxy? {
        if (host.isBlank() || port !in 1..65535) return null
        val proxyType = when (type.uppercase()) {
            "HTTP" -> Proxy.Type.HTTP
            "SOCKS", "SOCKS5" -> Proxy.Type.SOCKS
            else -> return null
        }
        return Proxy(proxyType, InetSocketAddress.createUnresolved(host.trim(), port))
    }

    private fun buildDohDns(
        provider: String,
        customUrl: String,
        proxy: Proxy?
    ): DnsOverHttps? {
        val spec = resolveDohSpec(provider, customUrl) ?: return null
        return runCatching {
            val bootstrapBuilder = OkHttpClient.Builder()
            if (proxy != null) bootstrapBuilder.proxy(proxy)
            val dohBuilder = DnsOverHttps.Builder()
                .client(bootstrapBuilder.build())
                .url(spec.url.toHttpUrl())
            if (spec.bootstrapIps.isNotEmpty()) {
                dohBuilder.bootstrapDnsHosts(
                    spec.bootstrapIps.map { InetAddress.getByName(it) }
                )
            }
            dohBuilder.build()
        }.getOrNull()
    }

    internal data class DohSpec(val url: String, val bootstrapIps: List<String>)

    internal fun resolveDohSpec(provider: String, customUrl: String): DohSpec? {
        return when (provider.uppercase()) {
            "CLOUDFLARE" -> DohSpec(
                "https://cloudflare-dns.com/dns-query",
                listOf("1.1.1.1", "1.0.0.1")
            )

            "QUAD9" -> DohSpec(
                "https://dns.quad9.net/dns-query",
                listOf("9.9.9.9", "149.112.112.112")
            )

            "ADGUARD" -> DohSpec(
                "https://dns.adguard-dns.com/dns-query",
                listOf("94.140.14.14", "94.140.15.15")
            )

            "CUSTOM" -> {
                if (customUrl.startsWith("https://")) {
                    DohSpec(customUrl, emptyList())
                } else {
                    null
                }
            }

            else -> null
        }
    }
}
