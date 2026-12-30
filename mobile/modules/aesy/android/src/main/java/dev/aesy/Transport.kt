package dev.aesy

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocket

class LinkConnection(
    val linkId: Long,
    @Volatile var socket: Socket,
    /** Lo segundo se llama cuando el motor los tomó. */
    private val onBytes: (ByteArray, () -> Unit) -> Unit,
    private val onClosed: (Boolean) -> Unit,
) {
    companion object {
        const val MAX_IDENTITY_BYTES = 8192
        const val READ_CHUNK_BYTES = 16 * 1024
        const val MAX_OUT_QUEUE_BYTES = 4 * 1024 * 1024
        const val MAX_READS_AHEAD = 4
    }

    private val closed = AtomicBoolean(false)
    private val pinFailed = AtomicBoolean(false)
    private val securing = AtomicBoolean(false)
    private val queuedBytes = AtomicLong(0)
    private val outQueue = LinkedBlockingQueue<ByteArray>()
    /** LI-1: quien manda más rápido de lo que el motor atiende espera en su propia conexión, no en esta memoria. */
    private val ahead = Semaphore(MAX_READS_AHEAD)
    @Volatile private var reader: Thread? = null
    @Volatile private var writer: Thread? = null
    @Volatile private var isSecure = false

    fun startPlain() {
        startWriter()
        reader = Thread({
            try {
                val input = socket.getInputStream()
                val line = readIdentityLine(input) ?: return@Thread
                hand(line)
                // Pausa la lectura hasta que `upgradeTls` tome el control sin tragarse bytes de TLS.
                while (!isSecure && !closed.get()) {
                    synchronized(this) {
                        if (!isSecure && !closed.get()) {
                            (this as Object).wait(500)
                        }
                    }
                }
                if (closed.get() || !isSecure) return@Thread
                readLoop(socket.getInputStream())
            } catch (_: IOException) {
            } finally {
                finish()
            }
        }, "aesy-r-$linkId").apply { isDaemon = true; start() }
    }

    fun startDialed() {
        startWriter()
    }

    fun enqueue(bytes: ByteArray): Boolean {
        if (closed.get() || bytes.isEmpty()) return false
        val total = queuedBytes.addAndGet(bytes.size.toLong())
        if (total > MAX_OUT_QUEUE_BYTES) {
            queuedBytes.addAndGet(-bytes.size.toLong())
            close()
            return false
        }
        outQueue.offer(bytes)
        return true
    }

    fun upgradeTls(
        identity: IdentityMaterial,
        server: Boolean,
        pinned: ByteArray,
        onSecured: (TlsResult) -> Unit,
    ) {
        if (!securing.compareAndSet(false, true) || closed.get()) return
        Thread({
            try {
                // Esperar a que salga la identidad en claro (`queuedBytes` baja recién después de escribir).
                val waitDeadline = System.currentTimeMillis() + Tls.HANDSHAKE_TIMEOUT_MS
                while (queuedBytes.get() > 0L && !closed.get() && System.currentTimeMillis() < waitDeadline) {
                    Thread.sleep(2)
                }
                if (closed.get()) return@Thread
                val result = Tls.upgrade(socket, identity, server, pinned)
                if (closed.get()) {
                    try { result.socket.close() } catch (_: IOException) {}
                    return@Thread
                }
                socket = result.socket
                isSecure = true
                onSecured(result)
                synchronized(this) { (this as Object).notifyAll() }
                if (reader == null) {
                    reader = Thread({
                        try {
                            readLoop(result.socket.getInputStream())
                        } catch (_: IOException) {
                        } finally {
                            finish()
                        }
                    }, "aesy-r-$linkId").apply { isDaemon = true; start() }
                }
            } catch (t: Throwable) {
                if (Tls.isPinFailure(t)) {
                    pinFailed.set(true)
                }
                finish()
            }
        }, "aesy-tls-$linkId").apply { isDaemon = true; start() }
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            synchronized(this) { (this as Object).notifyAll() }
            writer?.interrupt()
            try {
                // `SSLSocket.close()` envía `close_notify`.
                socket.close()
            } catch (_: IOException) {}
            onClosed(pinFailed.get())
        }
    }

    private fun finish() {
        close()
    }

    private fun startWriter() {
        writer = Thread({
            try {
                while (!closed.get()) {
                    val chunk = outQueue.take()
                    try {
                        val out: OutputStream = socket.getOutputStream()
                        out.write(chunk)
                        out.flush()
                    } finally {
                        queuedBytes.addAndGet(-chunk.size.toLong())
                    }
                }
            } catch (_: InterruptedException) {
            } catch (_: IOException) {
            } finally {
                finish()
            }
        }, "aesy-w-$linkId").apply { isDaemon = true; start() }
    }

    private fun readLoop(input: InputStream) {
        val buf = ByteArray(READ_CHUNK_BYTES)
        while (!closed.get()) {
            val n = input.read(buf)
            if (n <= 0) return
            hand(buf.copyOf(n))
        }
    }

    private fun hand(bytes: ByteArray) {
        while (!ahead.tryAcquire(500, TimeUnit.MILLISECONDS)) if (closed.get()) return
        onBytes(bytes) { ahead.release() }
    }

    private fun readIdentityLine(input: InputStream): ByteArray? {
        val out = ByteArrayOutputStream(256)
        while (!closed.get()) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            if (b == '\n'.code) return out.toByteArray()
            if (out.size() > MAX_IDENTITY_BYTES) {
                return null
            }
        }
        return null
    }
}

object Net {
    const val FIRST_PORT = 1716
    const val LAST_PORT = 1764
    const val MAX_UDP_BYTES = 8192
    const val DIAL_TIMEOUT_MS = 5000

    fun bindFirstFree(from: Int = FIRST_PORT, to: Int = LAST_PORT): ServerSocket {
        var lastErr: IOException? = null
        for (port in from..to) {
            try {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
            } catch (e: IOException) {
                lastErr = e
            }
        }
        throw lastErr ?: IOException("no free port")
    }

    fun dial(host: String, port: Int, timeoutMs: Int = DIAL_TIMEOUT_MS): Socket {
        return Socket().apply {
            connect(InetSocketAddress(host, port), timeoutMs)
            tcpNoDelay = true
        }
    }

    fun sendUdp(socket: DatagramSocket, host: String, port: Int, data: ByteArray) {
        if (data.size > MAX_UDP_BYTES) return
        val addr = InetAddress.getByName(host)
        socket.send(DatagramPacket(data, data.size, addr, port))
    }
}
