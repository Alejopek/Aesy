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

object FilesCore {
    const val FIRST_PORT = 1739
    const val LAST_PORT = 1764
    const val CHUNK = 64 * 1024
    const val SUM_BYTES = 32
    const val OFFER_TIMEOUT_MS = 10_000
    const val STALL_TIMEOUT_MS = 30_000
    const val TELL_INTERVAL_MS = 100L
    const val MAX_UNSIZED = 1L shl 32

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
