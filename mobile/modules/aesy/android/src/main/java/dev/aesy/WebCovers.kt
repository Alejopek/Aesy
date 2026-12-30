package dev.aesy

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import okhttp3.Call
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
    /** Lo que cuesta preguntar, aunque no venga nada: con esto también hay un tope de pedidos. */
    private const val MIN_COST = 64L * 1024
    /** Lo más que se llega a leer: para saber que sobraban datos hay que pedir otro bloque. */
    const val MAX_READ = MAX_BYTES + 8192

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

    /** Adónde manda una dirección, sin ir. `null` si no contestó o no manda a ningún lado. */
    fun redirect(address: HttpUrl, client: OkHttpClient = this.client): String? = try {
        client.newCall(Request.Builder().url(address).head().build()).execute().use { if (it.isRedirect) it.header("Location") else null }?.takeIf { it.length <= MAX_URL }
    } catch (_: IOException) { null }

    /**
     * `null`: contestó, pero no con una carátula. Con `IOException` falló la red y más tarde puede andar. `took` recibe lo que
     * se bajó, haya servido o no.
     */
    fun read(call: Call, took: (Long) -> Unit): ByteArray? {
        var size = 0L
        try {
            call.execute().use { answer ->
                if (answer.code >= 500) throw IOException()
                val source = answer.body?.source()
                if (answer.code != 200 || source == null) return null
                val more = try { source.request(MAX_BYTES + 1) } finally { size = source.buffer.size }
                return if (more) null else source.buffer.readByteArray()
            }
        } finally { took(maxOf(size, MIN_COST)) }
    }
}

/** Lo que se lleva bajado en la hora. */
class HourBudget(private val max: Long, private val clock: () -> Long) {
    private var since: Long? = null
    private var spent = 0L

    /** Si entra una más, aunque resulte la más grande. */
    @Synchronized
    fun fits(most: Long): Boolean {
        val now = clock()
        if (since.let { it == null || now - it > HOUR_MS }) { since = now; spent = 0 }
        return spent + most <= max
    }

    @Synchronized
    fun add(bytes: Long) { spent += bytes }

    companion object { const val HOUR_MS = 3_600_000L }
}

/**
 * Las que faltan bajar: de a una, y cada dirección una sola vez aunque la pidan dos PC. Si falla la red insiste un rato: quien
 * la muestra la pidió una vez y espera. `keep` la guarda y dice si era una imagen; `deliver` la reparte.
 */
class CoverLoader(
    private val client: OkHttpClient,
    private val budget: HourBudget,
    private val clock: () -> Long,
    private val retryMs: List<Long> = listOf(10_000, 60_000, 300_000),
    private val keep: (key: String, raw: ByteArray) -> Boolean,
    private val deliver: (key: String, device: String) -> Unit,
) {
    private class Job(val url: HttpUrl, val devices: LinkedHashSet<String>) {
        var tries = 0
        var next: Future<*>? = null
    }
    private val jobs = LinkedHashMap<String, Job>()
    private val failed = LinkedHashMap<String, Long>()
    private var running: Call? = null
    private var on = true
    private val pool = ScheduledThreadPoolExecutor(1).apply { setKeepAliveTime(30, TimeUnit.SECONDS); allowCoreThreadTimeOut(true); removeOnCancelPolicy = true }

    @Synchronized
    fun want(key: String, url: HttpUrl, device: String) {
        if (!on || failed[key]?.let { clock() - it < GIVE_UP_MS } == true) return
        jobs[key]?.let { it.devices.add(device); return }
        // Lo que sonaba hace ocho temas ya no le importa a nadie.
        if (jobs.size >= MAX_JOBS) jobs.remove(jobs.keys.first())?.next?.cancel(false)
        val job = Job(url, linkedSetOf(device))
        jobs[key] = job
        later(key, job, 0)
    }

    /** Al apagar no empieza ninguna más, y la que se está bajando se corta. */
    @Synchronized
    fun turn(to: Boolean) {
        on = to
        failed.clear()
        if (to) return
        jobs.clear()
        pool.queue.clear()
        running?.cancel()
    }

    @Synchronized
    fun connected(devices: Set<String>) {
        jobs.values.forEach { it.devices.retainAll(devices) }
        jobs.values.removeIf { it.devices.isEmpty() }
    }

    fun stop() {
        turn(false)
        pool.shutdownNow()
    }

    fun queued(): Int = pool.queue.size

    private fun later(key: String, job: Job, ms: Long) { job.next = pool.schedule({ run(key, job) }, ms, TimeUnit.MILLISECONDS) }

    private fun run(key: String, job: Job) {
        val call = synchronized(this) {
            if (jobs[key] !== job) return
            if (!budget.fits(WebCovers.MAX_READ)) return giveUp(key)
            client.newCall(Request.Builder().url(job.url).build()).also { running = it }
        }
        val raw = try { WebCovers.read(call, budget::add) } catch (_: Exception) {
            synchronized(this) {
                running = null
                if (jobs[key] === job) retryMs.getOrNull(job.tries++)?.let { later(key, job, it) } ?: giveUp(key)
            }
            return
        }
        // Sigue anotada mientras se prepara: a la otra PC que la pida justo ahora también le llega, y si se apaga, a ninguna.
        val good = raw != null && keep(key, raw)
        synchronized(this) {
            running = null
            if (jobs[key] !== job) return
            if (!good) return giveUp(key)
            jobs.remove(key)
            job.devices.forEach { deliver(key, it) }
        }
    }

    private fun giveUp(key: String) {
        jobs.remove(key)
        failed[key] = clock()
        if (failed.size > MAX_FAILED) failed.remove(failed.keys.first())
    }

    companion object {
        private const val MAX_JOBS = 8
        private const val MAX_FAILED = 64
        private const val GIVE_UP_MS = 1_800_000L
    }
}
