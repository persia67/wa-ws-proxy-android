package io.github.wawsproxy.proxy

import io.github.wawsproxy.data.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ServerSocketFactory
import javax.net.ssl.SSLServerSocketFactory
import javax.net.ssl.SSLSocket

/**
 * Local proxy that the WhatsApp app connects to (Settings → Storage and data → Proxy).
 *
 * Works like the official WhatsApp proxy (HAProxy), except that instead of
 * opening TCP to WhatsApp directly, each connection is tunneled through a
 * WebSocket to the relay:
 *
 *   chat (TLS)   127.0.0.1:8443 → TLS terminated here → WS t=chat  → g.whatsapp.net:5222
 *   chat (plain) 127.0.0.1:5222 →                       WS t=chat  → g.whatsapp.net:5222
 *   media        127.0.0.1:7777 → raw bytes (client TLS) WS t=media → whatsapp.net:443
 */
class LocalProxyServer(
    private val settings: AppSettings,
    private val tunnel: TunnelClient,
    private val tlsFactory: SSLServerSocketFactory,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val servers = mutableListOf<ServerSocket>()
    private val clients: MutableSet<Socket> = Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())
    private val sockets: MutableSet<WebSocket> = Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())
    private val ids = AtomicInteger()

    /** Binds all ports. Throws IOException if a port is busy. */
    fun start() {
        val bind = InetAddress.getByName(if (settings.allowLan) "0.0.0.0" else "127.0.0.1")
        try {
            if (settings.chatTlsPort > 0) listen(tlsFactory, settings.chatTlsPort, bind, TunnelKind.CHAT, "چت TLS")
            if (settings.chatPort > 0) listen(ServerSocketFactory.getDefault(), settings.chatPort, bind, TunnelKind.CHAT, "چت")
            if (settings.mediaPort > 0) listen(ServerSocketFactory.getDefault(), settings.mediaPort, bind, TunnelKind.MEDIA, "مدیا")
        } catch (e: IOException) {
            stop()
            throw e
        }
        val host = if (settings.allowLan) "0.0.0.0 (LAN)" else "127.0.0.1"
        ProxyLog.i("پروکسی شروع شد روی $host")
    }

    private fun listen(
        factory: ServerSocketFactory,
        port: Int,
        bind: InetAddress,
        kind: TunnelKind,
        label: String,
    ) {
        val ss = factory.createServerSocket(port, 50, bind)
        if (ss is SSLSocket) {
            // already TLS
        }
        servers += ss
        scope.launch {
            ProxyLog.i("$label روی پورت $port آماده")
            while (isActive) {
                try {
                    val client = ss.accept()
                    clients += client
                    scope.launch { handleClient(client, kind, label) }
                } catch (e: IOException) {
                    if (isActive) ProxyLog.w("$label accept: ${e.message}")
                    break
                }
            }
        }
    }

    private suspend fun handleClient(client: Socket, kind: TunnelKind, label: String) {
        val id = ids.incrementAndGet()
        val tag = "$label#$id"
        ProxyStats.active.incrementAndGet()
        ProxyStats.total.incrementAndGet()
        ProxyLog.i("$tag اتصال جدید")
        var ws: WebSocket? = null
        try {
            client.tcpNoDelay = true
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val opened = CompletableDeferred<WebSocket>()
            val closed = CompletableDeferred<Unit>()

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    opened.complete(webSocket)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    try {
                        output.write(bytes.toByteArray())
                        output.flush()
                        ProxyStats.bytesDown.addAndGet(bytes.size.toLong())
                    } catch (e: IOException) {
                        webSocket.cancel()
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    closed.complete(Unit)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val why = t.message ?: t.javaClass.simpleName
                    if (!opened.isCompleted) {
                        opened.completeExceptionally(IOException(why))
                    } else {
                        ProxyLog.w("$tag تونل قطع شد: $why")
                    }
                    closed.complete(Unit)
                }
            }

            val socket = tunnel.open(kind, listener)
            ws = socket
            sockets += socket
            val ready = withTimeoutOrNull(15_000) {
                try {
                    opened.await()
                } catch (e: IOException) {
                    ProxyLog.e("$tag اتصال به رله ناموفق: ${e.message}")
                    null
                }
            }
            if (ready == null) {
                ProxyStats.failed.incrementAndGet()
                return
            }

            // Uplink: WhatsApp app → relay. Runs until the app closes or the tunnel dies.
            val uplink = scope.launch {
                val buf = ByteArray(16 * 1024)
                try {
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        if (!ready.send(buf.toByteString(0, n))) break
                        ProxyStats.bytesUp.addAndGet(n.toLong())
                        while (ready.queueSize() > MAX_QUEUE) delay(5)
                    }
                } catch (ignored: IOException) {
                    // socket closed
                } finally {
                    closed.complete(Unit)
                }
            }
            closed.await()
            uplink.cancel()
        } catch (e: Exception) {
            ProxyStats.failed.incrementAndGet()
            ProxyLog.w("$tag خطا: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            ws?.let {
                if (!it.close(1000, null)) it.cancel()
                sockets -= it
            }
            try {
                client.close()
            } catch (ignored: IOException) {
            }
            clients -= client
            ProxyStats.active.decrementAndGet()
        }
    }

    fun stop() {
        for (ss in servers) try { ss.close() } catch (ignored: IOException) {}
        servers.clear()
        for (s in clients.toList()) try { s.close() } catch (ignored: IOException) {}
        for (w in sockets.toList()) w.cancel()
        scope.cancel()
    }

    companion object {
        private const val MAX_QUEUE = 2L * 1024 * 1024
    }
}
