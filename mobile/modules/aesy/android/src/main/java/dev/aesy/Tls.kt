package dev.aesy

import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

class PinMismatchException : CertificateException("pin mismatch")

data class TlsResult(
    val socket: SSLSocket,
    val certDer: ByteArray,
    val cn: String,
    val spkiDer: ByteArray,
)

object Tls {
    const val HANDSHAKE_TIMEOUT_MS = 5000

    fun upgrade(
        raw: Socket,
        identity: IdentityMaterial,
        server: Boolean,
        pinned: ByteArray,
    ): TlsResult {
        val ctx = createContext(identity, pinned)
        val host = raw.inetAddress?.hostAddress ?: "127.0.0.1"
        val ssl = ctx.socketFactory.createSocket(raw, host, raw.port, true) as SSLSocket
        ssl.useClientMode = !server
        if (server) {
            ssl.needClientAuth = true
        }
        ssl.enabledProtocols = filterProtocols(ssl.supportedProtocols)
        ssl.enableSessionCreation = true
        ssl.soTimeout = HANDSHAKE_TIMEOUT_MS

        ssl.startHandshake()

        // ID-4: validar que se negoció TLS 1.2 o superior.
        val proto = ssl.session.protocol
        if (proto != "TLSv1.2" && proto != "TLSv1.3") {
            ssl.close()
            throw SSLException("unsupported protocol")
        }

        val peerCert = ssl.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: run {
                ssl.close()
                throw SSLException("missing peer cert")
            }

        val certDer = peerCert.encoded
        if (pinned.isNotEmpty() && !certDer.contentEquals(pinned)) {
            ssl.close()
            throw PinMismatchException()
        }

        ssl.soTimeout = 0
        return TlsResult(
            socket = ssl,
            certDer = certDer,
            cn = extractCn(peerCert),
            spkiDer = peerCert.publicKey.encoded,
        )
    }

    fun isPinFailure(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is PinMismatchException) return true
            cur = cur.cause
        }
        return false
    }

    private fun filterProtocols(supported: Array<String>): Array<String> {
        val allowed = supported.filter { it == "TLSv1.3" || it == "TLSv1.2" }
        return if (allowed.isNotEmpty()) allowed.toTypedArray() else arrayOf("TLSv1.2")
    }

    private fun createContext(identity: IdentityMaterial, pinned: ByteArray): SSLContext {
        val km = SingleKeyManager(identity.privateKey, arrayOf(identity.certificate))
        val tm = PinTrustManager(pinned)
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(arrayOf<KeyManager>(km), arrayOf<TrustManager>(tm), SecureRandom())
        // ID-4: sin caché de sesiones para evitar reanudación.
        ctx.clientSessionContext.sessionCacheSize = 0
        ctx.serverSessionContext.sessionCacheSize = 0
        ctx.clientSessionContext.sessionTimeout = 1
        ctx.serverSessionContext.sessionTimeout = 1
        return ctx
    }

    private class SingleKeyManager(
        private val key: PrivateKey,
        private val chain: Array<X509Certificate>,
    ) : X509ExtendedKeyManager() {
        private val alias = "aesy"

        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String = alias
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(alias)
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String = alias
        override fun getCertificateChain(alias: String?): Array<X509Certificate>? = if (alias == this.alias) chain else null
        override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == this.alias) key else null
    }

    private class PinTrustManager(private val pinned: ByteArray) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)

        private fun check(chain: Array<out X509Certificate>?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("empty chain")
            if (pinned.isNotEmpty() && !leaf.encoded.contentEquals(pinned)) {
                throw PinMismatchException()
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
