package dev.aesy

import java.security.MessageDigest
import java.util.Base64

/** `byContent`: la clave es la suma de los bytes. Si no, la de la dirección de donde salieron. */
class PictureMemory(val maxCount: Int, private val maxBytes: Int, private val byContent: Boolean = true) {
    private data class Entry(val bytes: ByteArray, var used: Long)
    private val entries = LinkedHashMap<String, Entry>()
    private var clock = 0L
    private var total = 0

    @Synchronized
    fun get(key: String): ByteArray? {
        val entry = entries[key] ?: return null
        entry.used = ++clock
        return entry.bytes.copyOf()
    }

    @Synchronized
    fun contains(key: String): Boolean {
        val entry = entries[key] ?: return false
        entry.used = ++clock
        return true
    }

    @Synchronized
    fun put(key: String, bytes: ByteArray, current: Set<String> = emptySet()): Boolean {
        if (!validKey(key) || bytes.isEmpty() || bytes.size > maxBytes || byContent && keyOf(bytes) != key) return false
        entries.remove(key)?.let { total -= it.bytes.size }
        while (entries.size >= maxCount || total + bytes.size > maxBytes) {
            val oldest = entries.entries.filter { it.key !in current }.minByOrNull { it.value.used } ?: return false
            entries.remove(oldest.key)
            total -= oldest.value.bytes.size
        }
        entries[key] = Entry(bytes.copyOf(), ++clock)
        total += bytes.size
        return true
    }

    @Synchronized
    fun remove(key: String) {
        entries.remove(key)?.let { total -= it.bytes.size }
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun bytes(): Int = total

    companion object {
        fun keyOf(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).take(16)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

        fun validKey(key: String): Boolean = key.length == 32 && key.all { it in '0'..'9' || it in 'a'..'f' }

        fun decode(key: String, data: String): ByteArray? {
            if (!validKey(key) || data.length > 131_072 || data.length % 4 != 0) return null
            val bytes = try { Base64.getDecoder().decode(data) } catch (_: IllegalArgumentException) { return null }
            return bytes.takeIf { keyOf(it) == key }
        }
    }
}

/** Lo que se le ofreció a cada equipo y por eso puede pedir. Por equipo y por tipo, lo último. */
class OfferedPictures {
    private val keys = HashMap<Pair<String, String>, LinkedHashSet<String>>()

    @Synchronized
    fun add(device: String, of: String, key: String, most: Int) {
        val kept = keys.getOrPut(device to of) { LinkedHashSet() }
        kept.remove(key)
        kept.add(key)
        if (kept.size > most) kept.remove(kept.first())
    }

    @Synchronized
    fun has(device: String, of: String, key: String): Boolean = key in keys[device to of].orEmpty()

    @Synchronized
    fun forget(gone: (String) -> Boolean) { keys.keys.removeIf { gone(it.first) } }
}
