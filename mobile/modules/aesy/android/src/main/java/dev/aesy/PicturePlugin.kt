package dev.aesy

import android.graphics.BitmapFactory
import android.os.SystemClock
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class PicturePlugin(
    private val emitEvent: (String) -> Unit,
) : FeaturePlugin {
    // Aparte: cien avisos con foto no desalojan la carátula de lo que suena.
    private val own = mapOf("notice" to PictureMemory(MAX_OWN_COUNT, MAX_OWN_BYTES), "player" to PictureMemory(MAX_COVERS, MAX_COVER_BYTES))
    private val received = PictureMemory(MAX_RECEIVED_COUNT, MAX_RECEIVED_BYTES)
    private val allowed = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()
    private val waiting = ConcurrentHashMap<String, Long>()
    private val receivedTypes = ConcurrentHashMap<String, MutableSet<String>>()

    // Las que están en internet: por la suma de su dirección. Se bajan de a una y el hilo se va solo.
    private val links = LinkedHashMap<String, String>()
    private val covers = PictureMemory(MAX_COVERS, MAX_COVER_BYTES, byContent = false)
    private val loader = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, ArrayBlockingQueue(MAX_COVERS))
    private var spent = 0L
    private var spentSince = 0L
    @Volatile var webCovers = true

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

    private fun load(deviceId: String, key: String, url: String) {
        if (!webCovers) return
        val waitKey = deviceId + "\u0000player\u0000" + key
        if (waiting.putIfAbsent(waitKey, SystemClock.elapsedRealtime()) != null) return
        try {
            loader.execute {
                val bytes = fetch(url)
                waiting.remove(waitKey)
                if (bytes == null || !webCovers || !covers.put(key, bytes)) return@execute
                ready(deviceId, "player", key, Base64.getEncoder().encodeToString(bytes), bytes)
            }
        } catch (_: RejectedExecutionException) { waiting.remove(waitKey) }
    }

    /** Se vuelve a armar acá: a la app nunca le llegan los bytes de afuera. */
    private fun fetch(url: String): ByteArray? {
        val now = SystemClock.elapsedRealtime()
        if (spentSince == 0L || now - spentSince > HOUR_MS) { spentSince = now; spent = 0 }
        if (spent >= WebCovers.MAX_HOUR_BYTES) return null
        val raw = WebCovers.accepted(url)?.let { WebCovers.fetch(it) }
        // La que no se terminó de bajar cuenta como la más grande.
        spent += raw?.size?.toLong() ?: WebCovers.MAX_BYTES
        val whole = raw?.let { PictureCodec.decode(it, MAX_COVER_SIDE * 2) } ?: return null
        return try { PictureCodec.encode(whole, MAX_COVER_SIDE)?.bytes } finally { whole.recycle() }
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
            return covers.get(key)?.takeIf { webCovers } ?: run { load(deviceId, key, url); null }
        }
        val waitKey = deviceId + "\u0000" + of + "\u0000" + key
        val now = SystemClock.elapsedRealtime()
        waiting.entries.removeIf { now - it.value > PENDING_TTL_MS }
        if (!waiting.containsKey(waitKey)) {
            if (waiting.size >= MAX_PENDING) return null
            waiting[waitKey] = now
            AesyService.active?.sendPacket(deviceId, JsonObj().put("type", "aesy.picture.request")
                .put("body", JsonObj().put("of", of).put("key", key)))
        }
        return null
    }

    fun markSent(deviceId: String, of: String, key: String) {
        if (own[of]?.contains(key) != true) return
        val map = allowed.computeIfAbsent(deviceId) { ConcurrentHashMap() }
        map["$of:$key"] = of
        while (map.size > MAX_GRANTED_PER_DEVICE) map.keys.firstOrNull()?.let(map::remove) ?: break
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        when (packet.str("type")) {
            "aesy.picture.request" -> {
                val body = packet.obj("body") ?: return
                val of = body.str("of") ?: return
                val key = body.str("key") ?: return
                if (of !in TYPES || allowed[deviceId]?.get("$of:$key") != of) return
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
        allowed.remove(deviceId)
    }

    fun devicesChanged(connectedIds: Set<String>) {
        allowed.keys.removeIf { it !in connectedIds }
        waiting.keys.removeIf { wait ->
            val deviceId = wait.substringBefore('\u0000')
            deviceId !in connectedIds
        }
    }

    override fun stop() {
        loader.shutdownNow()
        allowed.clear()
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
        const val MAX_GRANTED_PER_DEVICE = 128
        private const val MAX_LINKS = 16
        private const val MAX_COVERS = 8
        private const val MAX_COVER_BYTES = 1024 * 1024
        private const val MAX_COVER_SIDE = 512
        private const val HOUR_MS = 3_600_000L
        private const val PENDING_TTL_MS = 30_000L
        private val TYPES = setOf("notice", "player")
    }
}
