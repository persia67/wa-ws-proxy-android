package io.github.wawsproxy.proxy

import android.content.Context
import io.github.wawsproxy.R
import java.security.KeyFactory
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory

/**
 * TLS for the local chat port. WhatsApp's own proxy uses a self-signed
 * certificate too: the client does not verify it, because the chat stream is
 * end-to-end protected by WhatsApp's Noise protocol inside the TLS layer.
 */
object LocalTls {
    private val PASS = "wawsproxy".toCharArray()

    fun serverSocketFactory(context: Context): SSLServerSocketFactory {
        val res = context.resources
        val cert = res.openRawResource(R.raw.proxy_cert).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val keyBytes = res.openRawResource(R.raw.proxy_key).use { it.readBytes() }
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyBytes))

        val ks = KeyStore.getInstance(KeyStore.getDefaultType())
        ks.load(null, null)
        ks.setKeyEntry("proxy", key, PASS, arrayOf(cert))

        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, PASS)
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(kmf.keyManagers, null, null)
        return ctx.serverSocketFactory
    }
}
