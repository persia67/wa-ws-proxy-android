package io.github.wawsproxy.proxy

import io.github.wawsproxy.data.AppSettings
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.dnsoverhttps.DnsOverHttps
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.TimeUnit

enum class TunnelKind(val param: String, val label: String) {
    CHAT("chat", "چت"),
    MEDIA("media", "مدیا"),
}

/**
 * Opens WebSocket tunnels to the relay (Cloudflare Worker or self-hosted server).
 * One WebSocket carries exactly one WhatsApp TCP connection.
 */
class TunnelClient(private val settings: AppSettings) {

    val baseUrl: HttpUrl = normalizeUrl(settings.relayUrl).toHttpUrl()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .dns(buildDns())
        .build()

    private fun buildDns(): Dns {
        val base: Dns = if (settings.useDoh) {
            DnsOverHttps.Builder()
                .client(OkHttpClient())
                .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
                .bootstrapDnsHosts(
                    InetAddress.getByName("1.1.1.1"),
                    InetAddress.getByName("1.0.0.1"),
                )
                .build()
        } else {
            Dns.SYSTEM
        }

        val cleanIps = settings.cleanIp
            .split(',', ' ', '\n', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { InetAddress.getByName(it) }
        if (cleanIps.isEmpty()) return base

        val relayHost = baseUrl.host
        return object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (hostname.equals(relayHost, ignoreCase = true)) cleanIps.shuffled() else base.lookup(hostname)
        }
    }

    private fun HttpUrl.Builder.auth(): HttpUrl.Builder = apply {
        if (settings.token.isNotBlank()) addQueryParameter("k", settings.token.trim())
    }

    fun open(kind: TunnelKind, listener: WebSocketListener): WebSocket {
        val url = baseUrl.newBuilder()
            .addPathSegment("tunnel")
            .addQueryParameter("t", kind.param)
            .addQueryParameter("pp", if (settings.sendProxyHeader) "1" else "0")
            .auth()
            .build()
        return http.newWebSocket(Request.Builder().url(url).build(), listener)
    }

    /** Blocking. Calls /health?probe=1 and returns a human-readable (Persian) report. */
    fun healthCheck(): String {
        val url = baseUrl.newBuilder()
            .addPathSegment("health")
            .addQueryParameter("probe", "1")
            .auth()
            .build()
        val client = http.newBuilder().readTimeout(25, TimeUnit.SECONDS).build()
        val started = System.nanoTime()
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            val ms = (System.nanoTime() - started) / 1_000_000
            if (resp.code == 404 || resp.code == 403) {
                return "رله پاسخ داد اما آدرس یا توکن درست نیست (HTTP ${resp.code})."
            }
            if (!resp.isSuccessful) return "خطای HTTP ${resp.code} از رله."
            val body = resp.body?.string().orEmpty()
            val json = try {
                JSONObject(body)
            } catch (e: Exception) {
                return "پاسخ رله قابل فهم نیست. آیا آدرس Worker درست است؟"
            }
            val sb = StringBuilder()
            sb.append("رله در دسترس است (${ms} ms).\n")
            for (k in TunnelKind.values()) {
                val okMs = json.optLong("${k.param}_ms", -1)
                if (okMs >= 0) {
                    sb.append("• سرور ${k.label} واتساپ: وصل شد (${okMs} ms)\n")
                } else {
                    sb.append("• سرور ${k.label} واتساپ: خطا — ${json.optString("${k.param}_error", "نامشخص")}\n")
                }
            }
            return sb.toString().trim()
        }
    }

    companion object {
        fun normalizeUrl(raw: String): String {
            var u = raw.trim().trimEnd('/')
            if (u.isEmpty()) throw IllegalArgumentException("آدرس رله خالی است")
            u = when {
                u.startsWith("wss://", ignoreCase = true) -> "https://" + u.substring(6)
                u.startsWith("ws://", ignoreCase = true) -> "http://" + u.substring(5)
                u.startsWith("https://", ignoreCase = true) || u.startsWith("http://", ignoreCase = true) -> u
                else -> "https://$u"
            }
            return "$u/"
        }
    }
}
