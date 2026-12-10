package io.github.wawsproxy.data

import android.content.Context

/**
 * All user settings. Stored in SharedPreferences.
 */
data class AppSettings(
    /** Relay address: Cloudflare Worker (https://name.user.workers.dev) or your own server. */
    val relayUrl: String = "",
    /** Shared secret; must match the TOKEN variable of the Worker / relay. */
    val token: String = "",
    /** Optional clean Cloudflare IP(s), comma separated. Used instead of DNS for the relay host. */
    val cleanIp: String = "",
    /** Resolve the relay host with DNS-over-HTTPS (Cloudflare 1.1.1.1). */
    val useDoh: Boolean = false,
    /** Ask the relay to send a PROXY v1 header to WhatsApp's chat server (like the official proxy). */
    val sendProxyHeader: Boolean = true,
    /** Local chat port that expects TLS from WhatsApp (Android WhatsApp uses TLS). */
    val chatTlsPort: Int = 8443,
    /** Local chat port without TLS. */
    val chatPort: Int = 5222,
    /** Local media port (raw TLS passthrough to whatsapp.net:443). */
    val mediaPort: Int = 7777,
    /** Listen on all interfaces so other devices on the same Wi-Fi / hotspot can use it. */
    val allowLan: Boolean = false,
) {
    fun isConfigured(): Boolean = relayUrl.isNotBlank()
}

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun load(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            relayUrl = prefs.getString("relayUrl", d.relayUrl) ?: d.relayUrl,
            token = prefs.getString("token", d.token) ?: d.token,
            cleanIp = prefs.getString("cleanIp", d.cleanIp) ?: d.cleanIp,
            useDoh = prefs.getBoolean("useDoh", d.useDoh),
            sendProxyHeader = prefs.getBoolean("sendProxyHeader", d.sendProxyHeader),
            chatTlsPort = prefs.getInt("chatTlsPort", d.chatTlsPort),
            chatPort = prefs.getInt("chatPort", d.chatPort),
            mediaPort = prefs.getInt("mediaPort", d.mediaPort),
            allowLan = prefs.getBoolean("allowLan", d.allowLan),
        )
    }

    fun save(s: AppSettings) {
        prefs.edit()
            .putString("relayUrl", s.relayUrl)
            .putString("token", s.token)
            .putString("cleanIp", s.cleanIp)
            .putBoolean("useDoh", s.useDoh)
            .putBoolean("sendProxyHeader", s.sendProxyHeader)
            .putInt("chatTlsPort", s.chatTlsPort)
            .putInt("chatPort", s.chatPort)
            .putInt("mediaPort", s.mediaPort)
            .putBoolean("allowLan", s.allowLan)
            .apply()
    }
}
