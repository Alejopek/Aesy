package dev.aesy

import java.io.IOException
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

interface EngineScheduler {
    fun post(block: () -> Unit)
    fun postDelayed(delayMs: Long, block: () -> Unit)
    fun clearDelayed()
    fun quit()
}

interface EngineStorage {
    fun loadState(): String
    fun saveState(state: String)
}

interface EngineHost {
    val scheduler: EngineScheduler
    val storage: EngineStorage
    val identity: IdentityMaterial
    val tcpPort: Int
    val accepts: List<String>
    val sends: List<String>
    fun monoMs(): Long
    fun wallMs(): Long
    fun onEvent(line: String, isDevices: Boolean)
    fun onPacket(deviceId: String, packet: JsonObj)
    fun onFatalState(reason: String)
    fun onCoreCrash(backoffMs: Long)
    /** Solo el nombre de la acción: nunca lo que llevaba (RE-1). */
    fun onActionFailed(act: String) {}
    fun acquireWorkLock() {}
    fun releaseWorkLock() {}
    fun dialSocket(host: String, port: Int): Socket = Net.dial(host, port)
}

data class EngineChannel(val certificate: ByteArray, val host: String, val plus: Boolean)

class Engine(
    private val host: EngineHost,
    private val core: Core = Core(),
) {
    private var handle: Long = 0
    private var running = false
    @Volatile private var engineThread: Thread? = null
    private var backoffMs = 1000L
    private val links = LinkedHashMap<Long, LinkConnection>()
    private val pending = ArrayDeque<JsonObj>()
    private var draining = false
    /** LI-1: lo que mandan desconocidos y el motor todavía no atendió. Aparte: UDP se falsifica y no puede tapar a TCP. */
    private val callers = Semaphore(MAX_STRANGERS)
    private val announcers = Semaphore(MAX_STRANGERS)
    /** LI-3: el mismo límite por dirección que `core`, también antes de la cola. */
    private val lastHeard = object : LinkedHashMap<String, ArrayDeque<Long>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArrayDeque<Long>>) = size > 256
    }
    private val tickTask = Runnable { step(JsonObj().put("do", "tick")) }

    fun start(onReady: ((Boolean) -> Unit)? = null) {
        host.scheduler.post {
            engineThread = Thread.currentThread()
            val ok = openSession()
            running = ok
            onReady?.invoke(ok)
        }
    }

    fun stop() {
        host.scheduler.post {
            running = false
            host.scheduler.clearDelayed()
            closeAllLinks()
            if (handle != 0L) {
                core.close(handle)
                handle = 0L
            }
            host.scheduler.quit()
        }
    }

    fun accepted(remoteHost: String, socket: Socket) {
        if (!callers.tryAcquire()) {
            closeQuiet(socket)
            return
        }
        host.scheduler.post {
            callers.release()
            if (!running || handle == 0L) {
                closeQuiet(socket)
                return@post
            }
            val reply = step(JsonObj().put("do", "accepted").put("host", remoteHost)) ?: run {
                closeQuiet(socket)
                return@post
            }
            val ok = reply.bool("ok") == true
            val linkId = reply.long("link")
            if (!ok || linkId == null) {
                closeQuiet(socket)
                return@post
            }
            val conn = LinkConnection(
                linkId = linkId,
                socket = socket,
                onBytes = { bytes, done -> onReceived(linkId, bytes, done) },
                onClosed = { pin -> onClosed(linkId, pin) },
            )
            links[linkId] = conn
            conn.startPlain()
        }
    }

    fun announced(remoteHost: String, datagram: ByteArray) {
        if (datagram.size > Net.MAX_UDP_BYTES || !dueFrom(remoteHost) || !announcers.tryAcquire()) return
        val b64 = Base64.getEncoder().encodeToString(datagram)
        host.scheduler.post {
            announcers.release()
            if (!running) return@post
            step(JsonObj().put("do", "announced").put("host", remoteHost).put("data", b64))
        }
    }

    private fun dueFrom(remoteHost: String): Boolean = synchronized(lastHeard) {
        val now = host.monoMs()
        val times = lastHeard.getOrPut(remoteHost) { ArrayDeque() }
        while (times.isNotEmpty() && now - times.first() >= 500) times.removeFirst()
        (times.size < 4).also { if (it) times.addLast(now) }
    }

    fun announcementBytesSync(timeoutMs: Long = 2000): ByteArray? {
        val out = AtomicReference<ByteArray?>()
        val latch = CountDownLatch(1)
        host.scheduler.post {
            try {
                if (running && handle != 0L) {
                    val reply = step(JsonObj().put("do", "announcement"))
                    val data = reply?.str("data")
                    if (data != null) out.set(Base64.getDecoder().decode(data))
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return out.get()
    }

    fun requestSync(json: String, timeoutMs: Long = 3000): String {
        val parsed = Json.parseObj(json) ?: return err("bad")
        val action = parsed.str("do") ?: return err("bad")
        val out = AtomicReference(err("timeout"))
        val latch = CountDownLatch(1)
        // La toma uno solo: o la empieza el motor, o la abandona quien se cansó de esperar.
        val taken = AtomicBoolean(false)
        host.scheduler.post {
            try {
                if (!taken.compareAndSet(false, true)) return@post
                if (!running || handle == 0L) {
                    out.set(err("stopped"))
                    return@post
                }
                val reply = step(parsed)
                if (reply == null) {
                    out.set(err("crashed"))
                    return@post
                }
                val ok = reply.bool("ok") == true
                val res = JsonObj().put("ok", ok)
                if (!ok) res.put("why", reply.str("why") ?: "bad")
                out.set(res.toJson())
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            // "timeout" quiere decir que no se hizo ni se va a hacer. Si ya empezó, se espera el resultado.
            if (taken.compareAndSet(false, true)) return err("timeout")
            latch.await()
        }
        return out.get()
    }

    /** `wanted` se mira en el hilo del motor, justo antes de enviar: algo que el motor procesó antes puede haberlo cortado. */
    fun sendPacket(deviceId: String, packet: JsonObj, timeoutMs: Long = 2000, wanted: () -> Boolean = { true }): Boolean {
        if (Thread.currentThread() === engineThread) return wanted() && sendPacketOnEngine(deviceId, packet)
        val out = AtomicBoolean(false)
        // De quién es el paquete: de quien lo manda o de quien se cansó de esperar. Si se dice que no salió, no sale después.
        val taken = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        host.scheduler.post {
            try { if (taken.compareAndSet(false, true)) out.set(wanted() && sendPacketOnEngine(deviceId, packet)) } finally { latch.countDown() }
        }
        if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS) && taken.compareAndSet(false, true)) return false
        latch.await()
        return out.get()
    }

    private fun sendPacketOnEngine(deviceId: String, packet: JsonObj): Boolean {
        if (!running || handle == 0L) return false
        return step(JsonObj().put("do", "send").put("id", deviceId).put("packet", packet))?.bool("ok") == true
    }

    fun channelSync(deviceId: String, timeoutMs: Long = 2000): EngineChannel? {
        // onPacket is dispatched by runAction while step() is already on this
        // thread. Re-enqueueing here would wait for the thread currently waiting.
        if (Thread.currentThread() === engineThread) return channelOnEngine(deviceId)
        val out = AtomicReference<EngineChannel?>(null)
        val latch = CountDownLatch(1)
        host.scheduler.post {
            try {
                if (running && handle != 0L) {
                    out.set(channelOnEngine(deviceId))
                }
            } finally {
                latch.countDown()
            }
        }
        latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return out.get()
    }

    private fun channelOnEngine(deviceId: String): EngineChannel? {
        if (!running || handle == 0L) return null
        val reply = step(JsonObj().put("do", "channel").put("id", deviceId)) ?: return null
        if (reply.bool("ok") != true) return null
        val cert = decodeB64(reply.str("cert")) ?: return null
        val remoteHost = reply.str("host")?.takeIf { it.isNotEmpty() } ?: return null
        return EngineChannel(cert, remoteHost, reply.bool("plus") == true)
    }

    fun refreshDevices() {
        host.scheduler.post {
            if (!running || handle == 0L) return@post
            step(JsonObj().put("do", "devices"))
        }
    }

    private fun onReceived(linkId: Long, bytes: ByteArray, done: () -> Unit) {
        val b64 = Base64.getEncoder().encodeToString(bytes)
        host.scheduler.post {
            done()
            if (!running || handle == 0L) return@post
            step(JsonObj().put("do", "received").put("link", linkId).put("data", b64))
        }
    }

    private fun onClosed(linkId: Long, pin: Boolean) {
        host.scheduler.post {
            links.remove(linkId)
            if (!running || handle == 0L) return@post
            step(JsonObj().put("do", "closed").put("link", linkId).put("pin", pin))
        }
    }

    private fun openSession(): Boolean {
        val state = host.storage.loadState()
        val req = JsonObj()
            .put("id", host.identity.id)
            .put("name", host.identity.name)
            .put("kind", host.identity.kind)
            .put("port", host.tcpPort)
            .put("spki", Base64.getEncoder().encodeToString(host.identity.certificate.publicKey.encoded))
            .put("accepts", JsonArray(host.accepts.map { JsonStr(it) }.toMutableList()))
            .put("sends", JsonArray(host.sends.map { JsonStr(it) }.toMutableList()))
            .put("state", state)
            .toJson()
            .toByteArray(Charsets.UTF_8)

        val opened = core.open(req)
        if (opened == 0L) {
            host.onFatalState("invalid_state")
            return false
        }
        handle = opened
        backoffMs = 1000L
        return true
    }

    /**
     * Contesta enseguida, pero las acciones salen en el orden en que el motor las decidió. Correr una puede llamar de
     * nuevo a step(), y un estado viejo publicado después del nuevo lo taparía.
     */
    private fun step(req: JsonObj): JsonObj? {
        if (handle == 0L) return null
        host.acquireWorkLock()
        try {
            req.put("mono", host.monoMs())
            req.put("wall", host.wallMs())
            val raw = core.step(handle, req.toJson().toByteArray(Charsets.UTF_8))
            if (raw == null) {
                handleCrash()
                return null
            }
            val reply = Json.parseObj(String(raw, Charsets.UTF_8)) ?: run {
                handleCrash()
                return null
            }
            reply.arr("actions")?.items?.filterIsInstanceTo(pending, JsonObj::class.java)
            host.scheduler.clearDelayed()
            val next = reply.long("next")
            if (next != null && running && handle != 0L) {
                host.scheduler.postDelayed(next.coerceAtLeast(0L)) { tickTask.run() }
            }
            if (!draining) {
                draining = true
                try {
                    while (true) {
                        val act = pending.removeFirstOrNull() ?: break
                        // Que una falle no puede dejar a las demás esperando al próximo paso.
                        try { runAction(act) } catch (_: Exception) { host.onActionFailed(act.str("act") ?: "") }
                    }
                } finally {
                    draining = false
                }
            }
            return reply
        } finally {
            host.releaseWorkLock()
        }
    }

    private fun runAction(act: JsonObj) {
        when (act.str("act")) {
            "dial" -> {
                val linkId = act.long("link") ?: return
                val remoteHost = act.str("host") ?: return
                val port = act.long("port")?.toInt() ?: return
                Thread({
                    try {
                        val socket = host.dialSocket(remoteHost, port)
                        host.scheduler.post {
                            if (!running || handle == 0L) { closeQuiet(socket); return@post }
                            val conn = LinkConnection(
                                linkId = linkId,
                                socket = socket,
                                onBytes = { bytes, done -> onReceived(linkId, bytes, done) },
                                onClosed = { pin -> onClosed(linkId, pin) },
                            )
                            links[linkId] = conn
                            conn.startDialed()
                            step(JsonObj().put("do", "dialed").put("link", linkId))
                        }
                    } catch (_: IOException) {
                        onClosed(linkId, false)
                    }
                }, "aesy-dial-$linkId").apply { isDaemon = true; start() }
            }
            "write" -> {
                val linkId = act.long("link") ?: return
                val data = decodeB64(act.str("data")) ?: return
                links[linkId]?.enqueue(data)
            }
            "secure" -> {
                val linkId = act.long("link") ?: return
                val server = act.bool("server") == true
                val pinned = decodeB64(act.str("pinned")) ?: ByteArray(0)
                val conn = links[linkId] ?: return
                conn.upgradeTls(host.identity, server, pinned) { res ->
                    val certB64 = Base64.getEncoder().encodeToString(res.certDer)
                    val spkiB64 = Base64.getEncoder().encodeToString(res.spkiDer)
                    host.scheduler.post {
                        if (!running || handle == 0L) return@post
                        step(
                            JsonObj()
                                .put("do", "secured")
                                .put("link", linkId)
                                .put("cert", certB64)
                                .put("cn", res.cn)
                                .put("spki", spkiB64),
                        )
                    }
                }
            }
            "close" -> {
                val linkId = act.long("link") ?: return
                links.remove(linkId)?.close()
            }
            "save" -> {
                val state = act.str("state") ?: return
                host.storage.saveState(state)
            }
            "devices" -> {
                val ev = JsonObj().put("event", "devices")
                ev.put("devices", act["devices"] ?: JsonArray())
                host.onEvent(ev.toJson(), isDevices = true)
            }
            "code" -> {
                val linkId = act.long("link") ?: return
                val seconds = act.long("seconds") ?: return
                val input = decodeB64(act.str("input")) ?: return
                val digest = MessageDigest.getInstance("SHA-256").digest(input)
                val digestB64 = Base64.getEncoder().encodeToString(digest)
                step(
                    JsonObj()
                        .put("do", "coded")
                        .put("link", linkId)
                        .put("seconds", seconds)
                        .put("digest", digestB64),
                )
            }
            "pairing" -> {
                val ev = JsonObj()
                    .put("event", "pairing")
                    .put("id", act.str("id") ?: "")
                    .put("how", act.str("how") ?: "")
                host.onEvent(ev.toJson(), isDevices = false)
            }
            "blocked" -> {
                val ev = JsonObj()
                    .put("event", "blocked")
                    .put("id", act.str("id") ?: "")
                    .put("feature", act.str("feature") ?: "")
                host.onEvent(ev.toJson(), isDevices = false)
            }
            "packet" -> {
                val deviceId = act.str("id") ?: return
                val packet = act.obj("packet") ?: return
                val ev = JsonObj()
                    .put("event", "packet")
                    .put("id", deviceId)
                    .put("packet", packet)
                host.onEvent(ev.toJson(), isDevices = false)
                host.onPacket(deviceId, packet)
            }
        }
    }

    private fun handleCrash() {
        pending.clear()
        host.scheduler.clearDelayed()
        closeAllLinks()
        if (handle != 0L) {
            core.close(handle)
            handle = 0L
        }
        val wait = backoffMs
        backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
        host.onCoreCrash(wait)
        if (running) {
            host.scheduler.postDelayed(wait) {
                if (running && openSession()) {
                    step(JsonObj().put("do", "devices"))
                }
            }
        }
    }

    private fun closeAllLinks() {
        val copy = links.values.toList()
        links.clear()
        for (c in copy) c.close()
    }

    private fun decodeB64(s: String?): ByteArray? {
        if (s == null) return null
        return try {
            Base64.getDecoder().decode(s)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun closeQuiet(s: Socket) {
        try { s.close() } catch (_: IOException) {}
    }

    private fun err(why: String): String = JsonObj().put("ok", false).put("why", why).toJson()

    private companion object { const val MAX_STRANGERS = 32 }
}
