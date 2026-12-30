package dev.aesy

import android.graphics.BitmapFactory
import android.os.SystemClock
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class PicturePlugin(
    private val emitEvent: (String) -> Unit,
) : FeaturePlugin {
    private val own = PictureMemory(MAX_OWN_COUNT, MAX_OWN_BYTES)
    private val received = PictureMemory(MAX_RECEIVED_COUNT, MAX_RECEIVED_BYTES)
    private val allowed = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()
    private val waiting = ConcurrentHashMap<String, Long>()
    private val receivedTypes = ConcurrentHashMap<String, MutableSet<String>>()

    fun keepOwn(of: String, key: String, bytes: ByteArray, current: Set<String> = emptySet()): Boolean {
        if (of !in TYPES) return false
        return own.put(key, bytes, current)
    }

    fun cached(of: String, key: String): ByteArray? = if (of in TYPES && of in receivedTypes[key].orEmpty()) received.get(key) else null

    fun ownCached(key: String): Boolean = own.contains(key)

    fun request(deviceId: String, of: String, key: String): ByteArray? {
        if (of !in TYPES || !PictureMemory.validKey(key)) return null
        cached(of, key)?.let { return it }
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
        if (of !in TYPES || !own.contains(key)) return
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
                val bytes = own.get(key) ?: return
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
                emitEvent(JsonObj().put("event", "picture").put("id", deviceId).put("of", of)
                    .put("key", key).put("data", data).toJson())
                if (of == "player") AesyService.active?.remoteMediaPlugin?.pictureReady(key, bytes)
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
        private const val PENDING_TTL_MS = 30_000L
        private val TYPES = setOf("notice", "player")
    }
}
