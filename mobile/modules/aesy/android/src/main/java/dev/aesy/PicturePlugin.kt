package dev.aesy

import android.graphics.BitmapFactory
import android.os.SystemClock
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class PicturePlugin(
    private val emitEvent: (String) -> Unit,
) : FeaturePlugin {
    // Aparte: cien avisos con foto no desalojan la carátula de lo que suena.
    private val own = mapOf("notice" to PictureMemory(MAX_OWN_COUNT, MAX_OWN_BYTES), "player" to PictureMemory(MediaPolicy.MAX_PLAYERS, MAX_OWN_COVER_BYTES))
    private val received = PictureMemory(MAX_RECEIVED_COUNT, MAX_RECEIVED_BYTES)
    private val offered = OfferedPictures()
    private val waiting = ConcurrentHashMap<String, Long>()
    private val receivedTypes = ConcurrentHashMap<String, MutableSet<String>>()

    /** Con qué conexión se le pidió algo a cada equipo: lo que se esperaba por otra ya no llega. */
    @Volatile private var online = emptyMap<String, Long>()

    // Las que están en internet: por la suma de su dirección.
    private val links = LinkedHashMap<String, String>()
    private val covers = PictureMemory(MAX_COVERS, MAX_COVER_BYTES, byContent = false)
    private val loader = CoverLoader(WebCovers.client, budget, SystemClock::elapsedRealtime, keep = ::keepCover, deliver = ::coverReady)
    @Volatile var webCovers = true
        set(on) {
            field = on
            loader.turn(on)
        }

    /** Antes de avisarle a la app, que pide la imagen enseguida. */
    fun noteLink(packet: JsonObj) {
        if (packet.str("type") != "kdeconnect.mpris") return
        val body = packet.obj("body") ?: return
        val url = body.str("albumArtUrl")?.takeIf { it.isNotEmpty() } ?: return
        val key = PictureMemory.keyOf(url.toByteArray())
        if (body.str("aesyArt") != key || WebCovers.accepted(url) == null) return
        synchronized(links) {
            links.remove(key)
            links[key] = url
            if (links.size > MAX_LINKS) links.remove(links.keys.first())
        }
    }

    /** Se vuelve a armar acá: a la app nunca le llegan los bytes de afuera. */
    private fun keepCover(key: String, raw: ByteArray): Boolean {
        val whole = PictureCodec.decode(raw, MAX_COVER_SIDE * 2) ?: return false
        val bytes = try { PictureCodec.encode(whole, MAX_COVER_SIDE)?.bytes } finally { whole.recycle() }
        return bytes != null && covers.put(key, bytes)
    }

    private fun coverReady(key: String, device: String) {
        val bytes = covers.get(key) ?: return
        ready(device, "player", key, Base64.getEncoder().encodeToString(bytes), bytes)
    }

    private fun ready(deviceId: String, of: String, key: String, data: String, bytes: ByteArray) {
        emitEvent(JsonObj().put("event", "picture").put("id", deviceId).put("of", of)
            .put("key", key).put("data", data).toJson())
        if (of == "player") AesyService.active?.remoteMediaPlugin?.pictureReady(key, bytes)
    }

    fun keepOwn(of: String, key: String, bytes: ByteArray, current: Set<String> = emptySet()): Boolean {
        return own[of]?.put(key, bytes, current) == true
    }

    fun cached(of: String, key: String): ByteArray? = if (of in TYPES && of in receivedTypes[key].orEmpty()) received.get(key) else null

    fun ownBadge(key: String): Boolean = own.getValue("notice").contains(key)

    fun request(deviceId: String, of: String, key: String): ByteArray? {
        if (of !in TYPES || !PictureMemory.validKey(key)) return null
        cached(of, key)?.let { return it }
        if (of == "player") synchronized(links) { links[key] }?.let { url ->
            if (!webCovers) return null
            covers.get(key)?.let { return it }
            WebCovers.accepted(url)?.let { loader.want(key, it, deviceId) }
            return null
        }
        val waitKey = deviceId + "\u0000" + of + "\u0000" + key
        val now = SystemClock.elapsedRealtime()
        waiting.entries.removeIf { now - it.value > PENDING_TTL_MS }
        if (!waiting.containsKey(waitKey)) {
            if (waiting.size >= MAX_PENDING) waiting.entries.minByOrNull { it.value }?.let { waiting.remove(it.key) }
            waiting[waitKey] = now
            AesyService.active?.sendPacket(deviceId, JsonObj().put("type", "aesy.picture.request")
                .put("body", JsonObj().put("of", of).put("key", key)))
        }
        return null
    }

    fun markSent(deviceId: String, of: String, key: String) {
        val memory = own[of]?.takeIf { it.contains(key) } ?: return
        offered.add(deviceId, of, key, memory.maxCount)
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        when (packet.str("type")) {
            "aesy.picture.request" -> {
                val body = packet.obj("body") ?: return
                val of = body.str("of") ?: return
                val key = body.str("key") ?: return
                if (of !in TYPES || !offered.has(deviceId, of, key)) return
                val bytes = own[of]?.get(key) ?: return
                send(deviceId, JsonObj().put("type", "aesy.picture").put("body", JsonObj()
                    .put("of", of).put("key", key).put("data", Base64.getEncoder().encodeToString(bytes))))
            }
            "aesy.picture" -> {
                val body = packet.obj("body") ?: return
                val of = body.str("of") ?: return
                val key = body.str("key") ?: return
                val data = body.str("data") ?: return
                if (of !in TYPES || data.length > MAX_DATA_CHARS) return
                // Solo lo que se pidió: nadie llena la memoria por su cuenta.
                if (waiting.remove(deviceId + "\u0000" + of + "\u0000" + key) == null) return
                val bytes = PictureMemory.decode(key, data) ?: return
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || maxOf(bounds.outWidth, bounds.outHeight) > MAX_SIDE) return
                if (!received.put(key, bytes)) return
                receivedTypes.computeIfAbsent(key) { ConcurrentHashMap.newKeySet() }.add(of)
                while (receivedTypes.size > MAX_RECEIVED_COUNT) {
                    val oldest = receivedTypes.keys.firstOrNull { it != key } ?: break
                    receivedTypes.remove(oldest)
                    received.remove(oldest)
                }
                ready(deviceId, of, key, data, bytes)
            }
        }
    }

    override fun onDeviceConnected(deviceId: String, send: (String, JsonObj) -> Unit) {
        offered.forget { it == deviceId }
    }

    /** Cada equipo con el número de su conexión. */
    fun devicesChanged(now: Map<String, Long>) {
        val before = online
        online = now
        offered.forget { it !in now }
        waiting.keys.removeIf { wait -> wait.substringBefore('\u0000').let { it !in now || now[it] != before[it] } }
        loader.connected(now.keys)
    }

    override fun stop() {
        loader.stop()
        offered.forget { true }
        waiting.clear()
        receivedTypes.clear()
    }

    companion object {
        const val MAX_DATA_CHARS = 131_072
        const val MAX_SIDE = 2048
        const val MAX_OWN_COUNT = 128
        const val MAX_OWN_BYTES = 6 * 1024 * 1024
        const val MAX_RECEIVED_COUNT = 32
        const val MAX_RECEIVED_BYTES = 4 * 1024 * 1024
        const val MAX_PENDING = 32
        private const val MAX_LINKS = 16
        private const val MAX_COVERS = 8
        private const val MAX_COVER_BYTES = 1024 * 1024
        private const val MAX_COVER_SIDE = 512
        private const val MAX_OWN_COVER_BYTES = 2 * 1024 * 1024
        private const val PENDING_TTL_MS = 600_000L
        /** Del proceso: que el servicio arranque de nuevo no la pone en cero. */
        private val budget = HourBudget(WebCovers.MAX_HOUR_BYTES, SystemClock::elapsedRealtime)
        private val TYPES = setOf("notice", "player")
    }
}
