package dev.aesy

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket

data class TransferProgress(
    val no: Long,
    val deviceId: String,
    val name: String,
    val incoming: Boolean,
    val done: Long,
    val total: Long?,
    val left: Int,
    val state: String, // "active" | "done" | "failed"
    val why: String? = null,
) {
    fun toEventJson(): String {
        val obj = JsonObj()
            .put("event", "transfer")
            .put("no", no)
            .put("id", deviceId)
            .put("name", name)
            .put("incoming", incoming)
            .put("done", done)
            .put("left", left)
            .put("state", state)
        if (total != null) obj.put("total", total) else obj.put("total", JsonNull)
        if (why != null) obj.put("why", why) else obj.put("why", JsonNull)
        return obj.toJson()
    }
}

class TransferException(val why: String) : IOException(why)

/** Sin `size` es una carpeta. `modified` en milisegundos. `id` es el del proveedor: nunca llega de la red ni sale a ella. */
data class FolderEntry(val name: String, val size: Long? = null, val modified: Long = 0, val id: String = "")

/** Algo que pidió el otro: `path` desde la compartida, `folder` donde cae allá y `asked` lo que eligió la persona. */
class Asked(
    val path: List<String>,
    val folder: String,
    val asked: List<String>,
    val told: AtomicBoolean = AtomicBoolean(),
    /** Lo que dijo el proveedor al listar su carpeta: con eso se abre sin volver a buscarlo. */
    var entry: FolderEntry? = null,
) {
    /** Se listó su carpeta y no estaba. */
    var missing = false
    val name get() = path.last()
    val share get() = path.first()
    /** Lo que pesa en la cola: las rutas y los nombres que guarda. */
    val bytes: Long get() = own + utf8(entry?.id.orEmpty())
    private val own = (path.sumOf { utf8(it) } + asked.sumOf { utf8(it) } + utf8(folder)).toLong()

    private fun utf8(text: String) = text.toByteArray(Charsets.UTF_8).size
}

/** LI-1: cuánto se le acepta a cada equipo mientras espera al único hilo de las carpetas. */
class AskGate {
    private val listing = HashSet<String>()
    private val recent = HashMap<String, ArrayDeque<Long>>()

    /** Un listado en espera y 8 por segundo. */
    @Synchronized
    fun list(id: String, now: Long): Boolean {
        val times = recent.getOrPut(id) { ArrayDeque() }
        while (times.isNotEmpty() && now - times.first() >= 1000) times.removeFirst()
        if (times.size >= 8 || !listing.add(id)) return false
        times.addLast(now)
        return true
    }

    @Synchronized
    fun listStarted(id: String) { listing.remove(id) }
}

object FilesCore {
    const val FIRST_PORT = 1739
    const val LAST_PORT = 1764
    const val CHUNK = 64 * 1024
    const val SUM_BYTES = 32
    const val OFFER_TIMEOUT_MS = 10_000
    const val STALL_TIMEOUT_MS = 30_000
    const val TELL_INTERVAL_MS = 100L
    const val MAX_UNSIZED = 1L shl 32
    const val MAX_SHARES = 8
    const val MAX_ENTRIES = 1000
    const val MAX_ROWS = 5000
    /** LI-1: lo que espera salir a pedido de un equipo. El cupo es de cada uno: así ninguno deja sin lugar a otro. */
    const val MAX_ASKED = 10_000
    /** Y en bytes de rutas y nombres, igual que en la PC: con rutas de 16 partes largas, 10000 cosas no entran en memoria.
     * shortcut: el identificador de lo que ya entró se suma después y puede pasarse; mide como su ruta, así que a lo sumo es el doble. */
    const val MAX_ASKED_BYTES = 4L shl 20
    /** La compartida y todo lo que se puede bajar desde ella. */
    const val MAX_PARTS = 17

    fun bindDataPort(from: Int = FIRST_PORT, to: Int = LAST_PORT): ServerSocket {
        var last: IOException? = null
        for (port in from..to) {
            try {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port), 1)
                }
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("busy")
    }

    /** Como lo va a escribir Android: esos signos no existen en una tarjeta. Buscarla con el nombre original no la encontraría. */
    fun plainName(name: String): String = name.map { if (it in "\"*/:<>?\\|") '_' else it }.joinToString("")

    /**
     * En qué carpeta de `existing` (nombre y si es carpeta) cae `wanted`, y si ya está o hay que crearla. El almacenamiento del
     * teléfono no distingue mayúsculas: `viaje` al lado de `Viaje` pasa a `viaje (2)`. `mine` es el nombre que ya se le dio y
     * `taken` los que se les dieron a otros en la misma carpeta: así `viaje` y `viaje (2)` nunca terminan juntos.
     */
    fun folderSlot(wanted: String, existing: List<Pair<String, Boolean>>, mine: String? = null, taken: Collection<String> = emptyList()): Pair<String, Boolean> {
        fun used(name: String) = existing.any { it.first.equals(name, ignoreCase = true) }
        fun given(name: String) = taken.any { it.equals(name, ignoreCase = true) }
        if (mine != null && (mine to true in existing || !used(mine))) return mine to (mine to true in existing)
        if (!given(wanted)) {
            if (wanted to true in existing) return wanted to true
            if (!used(wanted)) return wanted to false
        }
        // Con número solo se crea: una que ya estaba puede ser de otro nombre.
        var n = 2
        while (used("$wanted ($n)") || given("$wanted ($n)")) n++
        return "$wanted ($n)" to false
    }

    /** `primary:Movies/Aesy` es `Movies/Aesy`. La raíz de una tarjeta se queda con su nombre. */
    fun treeLabel(id: String): String = id.substringAfter(':').ifEmpty { id.substringBefore(':') }

    fun isSafeFolder(raw: String): Boolean {
        if (raw.isEmpty()) return true
        if (raw.length > 16 * 201) return false
        val parts = raw.split('/')
        if (parts.size > 16) return false
        for (part in parts) {
            if (part.isEmpty() || part == "." || part == ".." || part.length > 200) return false
            if (part.any { it.code < 0x20 || it.code == 0x7F || it == '\\' }) return false
        }
        return true
    }

    /** CA-3: igual que `is_open_name` de `core`. No corrige: vale o no vale. */
    fun isOpenName(name: String): Boolean {
        if (name.isEmpty() || name.startsWith('.') || name.length > 200) return false
        var i = 0
        while (i < name.length) {
            val c = name.codePointAt(i)
            if (c < 0x20 || c in 0x7F..0x9F || c == '/'.code || c == '\\'.code || c in 0xD800..0xDFFF) return false
            if (c == 0x061C || c == 0x200E || c == 0x200F || c in 0x2028..0x202E || c in 0x2066..0x2069) return false
            i += Character.charCount(c)
        }
        return name.toByteArray(Charsets.UTF_8).size <= 200
    }

    /** Una ruta que llegó como lista de nombres; `null` si algo no vale. */
    fun parts(value: JsonValue?): List<String>? {
        val items = (value as? JsonArray)?.items ?: return null
        if (items.size > MAX_PARTS) return null
        return items.map { (it as? JsonStr)?.value?.takeIf(::isOpenName) ?: return null }
    }

    /** De 1 a 1000 nombres de una misma carpeta; `null` si alguno no vale. */
    fun names(value: JsonValue?): List<String>? {
        val items = (value as? JsonArray)?.items ?: return null
        if (items.isEmpty() || items.size > MAX_ENTRIES) return null
        return items.map { (it as? JsonStr)?.value?.takeIf(::isOpenName) ?: return null }
    }

    fun askedFor(path: List<String>, names: List<String>): List<Asked> = names.map { Asked(path + it, "", path + it) }

    /**
     * Lo que ocupa el lugar de una carpeta en la cola, y por qué algo quedó afuera si fue así.
     * Lo que está más hondo que `MAX_PARTS` no se manda.
     */
    fun unfold(dir: Asked, found: List<FolderEntry>, room: Int, bytes: Long = MAX_ASKED_BYTES): Pair<List<Asked>, String?> {
        val open = found.filter { isOpenName(it.name) }.sortedWith { a, b -> byName(a.name, b.name) }
        if (dir.path.size >= MAX_PARTS) return emptyList<Asked>() to (if (open.isEmpty()) null else "io")
        val folder = if (dir.folder.isEmpty()) dir.name else "${dir.folder}/${dir.name}"
        val inside = fit(open.take(room.coerceAtLeast(0)).map { Asked(dir.path + it.name, folder, dir.asked, dir.told, it) }, bytes)
        return inside to (if (open.size > inside.size) "busy" else null)
    }

    /**
     * Lo nombrado de una misma carpeta se resuelve con una sola lectura de ella, no una por archivo. Lo que no aparece en `rows`
     * ya no está.
     */
    fun resolve(items: List<Asked>, parent: List<String>, rows: List<FolderEntry>) {
        val byName = HashMap<String, FolderEntry>()
        for (row in rows) byName.putIfAbsent(row.name, row)
        for (item in items) {
            if (item.entry != null || item.path.size != parent.size + 1 || item.path.subList(0, parent.size) != parent) continue
            item.entry = byName[item.name]
            item.missing = item.entry == null
        }
    }

    /** Los primeros que entran en `bytes`. */
    fun fit(items: List<Asked>, bytes: Long): List<Asked> {
        var left = bytes
        return items.takeWhile { left -= it.bytes; left >= 0 }
    }

    /** Lo que manda la persona no espera detrás de todo lo que el otro equipo pidió. */
    fun <T> addOwn(queue: ArrayDeque<T>, own: List<T>, isAsked: (T) -> Boolean) {
        val at = queue.indexOfFirst(isAsked)
        queue.addAll(if (at < 0) queue.size else at, own)
    }

    /** Un aviso por cada carpeta desde la que se pidió, no uno por archivo; los demás quedan dados por avisados. */
    fun <K> notices(cut: List<Pair<K, Asked>>): List<Pair<K, Asked>> {
        val fresh = cut.filter { !it.second.told.getAndSet(true) }
        return fresh.distinctBy { it.first to it.second.asked.dropLast(1) }
    }

    /**
     * `abort` solo si no se llegó a guardar: lo que falle después no puede borrar un archivo ya guardado. `save` avisa apenas lo
     * guardó, porque todavía le queda cerrar la conexión.
     */
    fun <T> keep(save: (settled: () -> Unit) -> T, abort: () -> Unit, tell: (T) -> Unit) {
        var settled = false
        val saved = try { save { settled = true } } catch (e: Throwable) { if (!settled) abort(); throw e }
        try { tell(saved) } catch (_: Exception) {}
    }

    /** Si `head` sigue primero, lo cambia por `with`. Si no, es que lo cortaron mientras se abría. */
    fun <T> replaceHead(queue: ArrayDeque<T>, head: T, with: List<T>): Boolean {
        if (queue.firstOrNull() !== head) return false
        queue.removeFirst()
        queue.addAll(0, with)
        return true
    }

    fun folderReply(path: List<String>, why: String? = null): JsonObj {
        val body = JsonObj().put("path", JsonArray(path.map { JsonStr(it) }.toMutableList<JsonValue>()))
        if (why != null) body.put("why", why)
        return JsonObj().put("type", "aesy.folder").put("body", body)
    }

    /** Por bytes, como compara Blood: el orden de `String` en Java es otro fuera del plano básico. */
    private fun byName(a: String, b: String): Int {
        val x = a.toByteArray(Charsets.UTF_8)
        val y = b.toByteArray(Charsets.UTF_8)
        for (i in 0 until minOf(x.size, y.size)) if (x[i] != y[i]) return (x[i].toInt() and 0xFF) - (y[i].toInt() and 0xFF)
        return x.size - y.size
    }

    /** Como `Folder.arrange`: lo que queda y si hubo que cortar. */
    fun arrange(entries: List<FolderEntry>): Pair<List<FolderEntry>, Boolean> {
        val sorted = entries.sortedWith { a, b ->
            when {
                (a.size == null) != (b.size == null) -> if (a.size == null) -1 else 1
                a.size != null && a.modified != b.modified -> b.modified.compareTo(a.modified)
                else -> byName(a.name, b.name)
            }
        }
        return sorted.take(MAX_ENTRIES) to (sorted.size > MAX_ENTRIES)
    }

    /** Como `share_names`: numerado si se repite. */
    fun shareName(base: String, taken: Collection<String>): String {
        var name = base
        var n = 2
        while (name in taken) name = "$base (${n++})"
        return name
    }

    /** CA-1: lo que el otro pidió o dejó en una carpeta compartida necesita también ese permiso. */
    fun mustCut(deviceId: String, shared: Boolean, files: Set<String>, browse: Set<String>): Boolean =
        deviceId !in files || (shared && deviceId !in browse)

    /** CA-5: lo que iba a una compartida y no se puede dejar ahí falla. Nunca cae en Descargas. */
    fun <T> land(into: List<String>?, shared: (List<String>) -> T?, usual: () -> T): T =
        if (into == null) usual() else shared(into) ?: throw TransferException("io")

    fun isWebUrl(url: String): Boolean {
        if (url.length > 8192) return false
        if (url.any { it.code <= 0x20 || it.code == 0x7F }) return false
        val low = url.take(8).lowercase()
        return (low.startsWith("https://") && url.length > 8) || (low.startsWith("http://") && url.length > 7)
    }

    /** Sin esto, un disco lleno se confunde con que el otro equipo cortó. */
    private fun save(output: OutputStream, data: ByteArray, count: Int) {
        try { output.write(data, 0, count) } catch (e: IOException) {
            throw TransferException(if (e.message?.contains("No space left") == true) "full" else "io")
        }
    }

    fun receiveStream(
        input: InputStream,
        output: OutputStream,
        expectedSize: Long?,
        expectSum: Boolean,
        cancelled: AtomicBoolean,
        onProgress: (Long) -> Unit,
    ): Long {
        val useSum = expectSum && expectedSize != null
        val digest = if (useSum) MessageDigest.getInstance("SHA-256") else null
        val buf = ByteArray(CHUNK)
        val tail = ArrayList<Byte>(SUM_BYTES)
        var done = 0L
        var lastTell = 0L

        while (true) {
            if (cancelled.get()) throw TransferException("cancelled")
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue

            if (expectedSize == null) {
                if (done + n > MAX_UNSIZED) throw TransferException("full")
                save(output, buf, n)
                done += n
            } else {
                val need = (expectedSize - done).coerceAtLeast(0L)
                val body = minOf(n.toLong(), need).toInt()
                if (body > 0) {
                    save(output, buf, body)
                    digest?.update(buf, 0, body)
                    done += body
                }
                for (i in body until n) {
                    tail.add(buf[i])
                }
                val maxTail = if (useSum) SUM_BYTES else 0
                if (tail.size > maxTail) throw TransferException("integrity")
            }

            val now = System.currentTimeMillis()
            if (now - lastTell >= TELL_INTERVAL_MS) {
                lastTell = now
                onProgress(done)
            }
        }

        if (cancelled.get()) throw TransferException("cancelled")
        if (expectedSize != null) {
            if (done != expectedSize) throw TransferException("closed")
            if (useSum) {
                if (tail.size != SUM_BYTES) throw TransferException("integrity")
                val expectedHash = ByteArray(SUM_BYTES) { tail[it] }
                val actualHash = digest!!.digest()
                if (!actualHash.contentEquals(expectedHash)) throw TransferException("integrity")
            }
        }
        output.flush()
        onProgress(done)
        return done
    }

    fun sendStream(
        input: InputStream,
        output: OutputStream,
        size: Long,
        sendSum: Boolean,
        cancelled: AtomicBoolean,
        onProgress: (Long) -> Unit,
    ): Long {
        val digest = if (sendSum) MessageDigest.getInstance("SHA-256") else null
        val buf = ByteArray(CHUNK)
        var done = 0L
        var lastTell = 0L

        while (done < size) {
            if (cancelled.get()) throw TransferException("cancelled")
            val ask = minOf(buf.size.toLong(), size - done).toInt()
            val n = input.read(buf, 0, ask)
            if (n < 0) throw TransferException("changed")
            if (n == 0) continue
            output.write(buf, 0, n)
            digest?.update(buf, 0, n)
            done += n

            val now = System.currentTimeMillis()
            if (now - lastTell >= TELL_INTERVAL_MS) {
                lastTell = now
                onProgress(done)
            }
        }
        if (sendSum) {
            output.write(digest!!.digest())
        }
        output.flush()
        onProgress(done)
        return done
    }

    fun receiveFromPeer(
        host: String,
        port: Int,
        identity: IdentityMaterial,
        pinnedCert: ByteArray,
        expectedSize: Long?,
        expectSum: Boolean,
        output: OutputStream,
        cancelled: AtomicBoolean,
        onSocket: (Socket?) -> Unit = {},
        prepare: (Socket, InetAddress) -> Unit = { _, _ -> },
        onVerified: () -> Unit = {},
        onProgress: (Long) -> Unit,
    ): Long {
        val raw = Socket()
        var ssl: SSLSocket? = null
        var ok = false
        try {
            onSocket(raw)
            if (cancelled.get()) throw TransferException("cancelled")
            val address = InetAddress.getByName(host)
            prepare(raw, address)
            raw.connect(InetSocketAddress(address, port), OFFER_TIMEOUT_MS)
            raw.soTimeout = STALL_TIMEOUT_MS
            val res = Tls.upgrade(raw, identity, server = false, pinned = pinnedCert)
            ssl = res.socket
            ssl.soTimeout = STALL_TIMEOUT_MS
            val done = receiveStream(ssl.inputStream, output, expectedSize, expectSum, cancelled, onProgress)
            onVerified()
            ok = true
            return done
        } catch (e: Exception) {
            if (cancelled.get()) throw TransferException("cancelled")
            throw e
        } finally {
            onSocket(null)
            closeConnection(raw, ssl, clean = ok)
        }
    }

    fun serveToPeer(
        serverSocket: ServerSocket,
        expectedHost: String,
        identity: IdentityMaterial,
        pinnedCert: ByteArray,
        input: InputStream,
        size: Long,
        sendSum: Boolean,
        cancelled: AtomicBoolean,
        onSocket: (Socket?) -> Unit = {},
        onVerified: () -> Unit = {},
        onProgress: (Long) -> Unit,
    ): Long {
        serverSocket.soTimeout = OFFER_TIMEOUT_MS
        var client: Socket? = null
        var ssl: SSLSocket? = null
        var ok = false
        try {
            val deadline = System.currentTimeMillis() + OFFER_TIMEOUT_MS
            while (!cancelled.get()) {
                val left = (deadline - System.currentTimeMillis()).coerceAtLeast(1L).toInt()
                serverSocket.soTimeout = left
                val candidate = try { serverSocket.accept() } catch (_: java.net.SocketTimeoutException) { throw TransferException("ignored") }
                val remote = candidate.inetAddress?.hostAddress
                if (remote != expectedHost) {
                    closeSocket(candidate, clean = false)
                    if (System.currentTimeMillis() >= deadline) throw TransferException("ignored")
                    continue
                }
                client = candidate
                onSocket(candidate)
                break
            }
            if (cancelled.get()) throw TransferException("cancelled")
            val accepted = client ?: throw TransferException("timeout")
            accepted.soTimeout = STALL_TIMEOUT_MS
            val res = Tls.upgrade(accepted, identity, server = true, pinned = pinnedCert)
            ssl = res.socket
            ssl.soTimeout = STALL_TIMEOUT_MS
            val done = sendStream(input, ssl.outputStream, size, sendSum, cancelled, onProgress)
            if (sendSum) {
                ssl.soTimeout = OFFER_TIMEOUT_MS
                ssl.shutdownOutput()
                try {
                    if (ssl.inputStream.read() != -1) throw TransferException("integrity")
                } catch (e: javax.net.ssl.SSLException) {
                    throw TransferException("integrity")
                } catch (e: java.net.SocketTimeoutException) {
                    throw TransferException("timeout")
                }
                onVerified()
            }
            ok = true
            return done
        } catch (e: Exception) {
            if (cancelled.get()) throw TransferException("cancelled")
            throw e
        } finally {
            onSocket(null)
            if (client != null) closeConnection(client!!, ssl, clean = ok)
            try { serverSocket.close() } catch (_: IOException) {}
        }
    }

    private fun closeConnection(raw: Socket, ssl: SSLSocket?, clean: Boolean) {
        if (!clean) {
            closeSocket(raw, clean = false)
            return
        }
        closeSocket(ssl ?: raw, clean = true)
    }

    fun closeSocket(socket: Socket?, clean: Boolean) {
        if (socket == null) return
        try {
            if (!clean) {
                // Abortar sin close_notify para que el otro lado detecte el fallo.
                try { socket.setSoLinger(true, 0) } catch (_: IOException) {}
            }
            socket.close()
        } catch (_: IOException) {}
    }
}
