package dev.aesy

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Carátulas de internet: la dirección la elige el reproductor de la PC, así que se la trata como ajena. Solo `https`, solo
 * direcciones públicas y con todo medido. Sin nada de Android.
 */
object WebCovers {
    const val MAX_BYTES = 2L * 1024 * 1024
    /** Cuánto se baja por hora como mucho: una PC comprometida no gasta los datos del teléfono. */
    const val MAX_HOUR_BYTES = 32L * 1024 * 1024
    private const val MAX_URL = 1024

    /** La dirección si se acepta. Un número en vez de un nombre no: OkHttp no le preguntaría a `dns`. */
    fun accepted(url: String): HttpUrl? {
        if (url.length > MAX_URL) return null
        val u = url.toHttpUrlOrNull() ?: return null
        if (!u.isHttps || u.port != 443 || u.username.isNotEmpty() || u.password.isNotEmpty()) return null
        return u.takeIf { ':' !in u.host && u.host.any(Char::isLetter) }
    }

    /** Ni la red propia, ni este teléfono, ni Tailscale. */
    fun isPublic(address: InetAddress): Boolean {
        val b = address.address.map { it.toInt() and 0xff }
        return when (address) {
            is Inet4Address -> isPublic(b)
            // Lo repartido hoy es 2000::/3. Afuera, lo que lleva una IPv4 adentro (Teredo y 6to4) y lo de documentación.
            is Inet6Address -> when {
                b[0] == 0x20 && b[1] == 0x01 && b[2] == 0 && b[3] == 0 -> false
                b[0] == 0x20 && b[1] == 0x01 && b[2] == 0x0d && b[3] == 0xb8 -> false
                b[0] == 0x20 && b[1] == 0x02 -> false
                // NAT64: así se ve la IPv4 de afuera en muchas redes de celular.
                b[0] == 0 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b && b.subList(4, 12).all { it == 0 } -> isPublic(b.subList(12, 16))
                else -> b[0] and 0xe0 == 0x20
            }
            else -> false
        }
    }

    private fun isPublic(b: List<Int>): Boolean = when {
        b[0] == 0 || b[0] == 10 || b[0] == 127 || b[0] >= 224 -> false
        b[0] == 100 && b[1] in 64..127 -> false
        b[0] == 169 && b[1] == 254 -> false
        b[0] == 172 && b[1] in 16..31 -> false
        b[0] == 192 && (b[1] == 168 || b[1] == 0 && b[2] in setOf(0, 2)) -> false
        b[0] == 198 && (b[1] in 18..19 || b[1] == 51 && b[2] == 100) -> false
        b[0] == 203 && b[1] == 0 && b[2] == 113 -> false
        else -> true
    }

    /** Se conecta a lo que devuelve esto y a nada más: no hay una segunda consulta que pueda dar otra cosa. */
    private val publicDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).filter(::isPublic).ifEmpty { throw UnknownHostException() }
    }

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(publicDns)
            // Con uno, el nombre lo resolvería otro.
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .build()
    }

    fun fetch(url: HttpUrl, client: OkHttpClient = this.client): ByteArray? = try {
        client.newCall(Request.Builder().url(url).build()).execute().use { answer ->
            val source = answer.body?.source()
            if (answer.code != 200 || source == null || source.request(MAX_BYTES + 1)) null else source.buffer.readByteArray()
        }
    } catch (_: IOException) { null }
}
