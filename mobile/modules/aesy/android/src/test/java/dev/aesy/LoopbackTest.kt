package dev.aesy

import java.io.ByteArrayInputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import java.nio.file.Files

object LoopbackTest {
    private val PASS = "aesytest"
    private val ACCEPTS = listOf("kdeconnect.ping", "aesy.beat")

    private fun check(ok: Boolean, msg: String) {
        if (!ok) throw AssertionError("FAIL: $msg")
    }

    private fun makeIdentity(id: String, name: String, kind: String): IdentityMaterial {
        val dir = Files.createTempDirectory("aesy-id-")
        val p12 = dir.resolve("id.p12").toFile()
        val keytool = "${System.getProperty("java.home")}/bin/keytool"
        val proc = ProcessBuilder(
            keytool, "-genkeypair",
            "-alias", "aesy",
            "-keyalg", "EC",
            "-groupname", "secp256r1",
            "-sigalg", "SHA256withECDSA",
            "-validity", "3650",
            "-dname", "CN=$id, OU=KDE Connect, O=KDE",
            "-keystore", p12.absolutePath,
            "-storetype", "PKCS12",
            "-storepass", PASS,
            "-keypass", PASS,
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.readBytes().toString(Charsets.UTF_8)
        check(proc.waitFor() == 0, "keytool failed: $out")

        val ks = KeyStore.getInstance("PKCS12")
        p12.inputStream().use { ks.load(it, PASS.toCharArray()) }
        val key = ks.getKey("aesy", PASS.toCharArray()) as PrivateKey
        val cert = ks.getCertificate("aesy") as X509Certificate
        p12.delete()
        dir.toFile().delete()
        return IdentityMaterial(id, name, kind, key, cert)
    }

    private class TestScheduler : EngineScheduler {
        private val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "aesy-test-engine").apply { isDaemon = true }
        }
        private var delayed: ScheduledFuture<*>? = null

        override fun post(block: () -> Unit) {
            if (!exec.isShutdown) exec.execute(block)
        }

        override fun postDelayed(delayMs: Long, block: () -> Unit) {
            clearDelayed()
            if (!exec.isShutdown) delayed = exec.schedule(block, delayMs, TimeUnit.MILLISECONDS)
        }

        override fun clearDelayed() {
            delayed?.cancel(false)
            delayed = null
        }

        override fun quit() {
            clearDelayed()
            exec.shutdownNow()
        }
    }

    private class TestHost(
        override val identity: IdentityMaterial,
        override val tcpPort: Int,
        initialState: String = "",
        override val accepts: List<String> = ACCEPTS,
    ) : EngineHost {
        override val scheduler = TestScheduler()
        var savedState: String = initialState
        override val storage = object : EngineStorage {
            override fun loadState() = savedState
            override fun saveState(state: String) { savedState = state }
        }
        override val sends = ACCEPTS
        private val startNano = System.nanoTime()
        val events = CopyOnWriteArrayList<String>()
        val fatal = AtomicBoolean(false)
        val crashes = AtomicInteger(0)
        @Volatile var packetHandler: ((String, JsonObj) -> Unit)? = null

        override fun monoMs(): Long = (System.nanoTime() - startNano) / 1_000_000L
        override fun wallMs(): Long = System.currentTimeMillis()
        override fun onEvent(line: String, isDevices: Boolean) { events.add(line) }
        override fun onPacket(deviceId: String, packet: JsonObj) { packetHandler?.invoke(deviceId, packet) }
        override fun onFatalState(reason: String) { fatal.set(true) }
        override fun onCoreCrash(backoffMs: Long) { crashes.incrementAndGet() }
    }

    private fun startAcceptLoop(server: ServerSocket, engine: Engine): Thread {
        return Thread({
            while (!server.isClosed) {
                try {
                    val s = server.accept()
                    engine.accepted("127.0.0.1", s)
                } catch (_: Exception) {
                    break
                }
            }
        }, "test-accept").apply { isDaemon = true; start() }
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun testMutualTlsAndPinning() {
        val idA = makeIdentity("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "PhoneA", "phone")
        val idB = makeIdentity("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "PcB", "desktop")

        val srvA = Net.bindFirstFree(1720, 1764)
        val srvB = Net.bindFirstFree(1720, 1764)
        val hostA = TestHost(idA, srvA.localPort)
        val hostB = TestHost(idB, srvB.localPort)
        val engA = Engine(hostA)
        val engB = Engine(hostB)

        val latchA = CountDownLatch(1)
        val latchB = CountDownLatch(1)
        engA.start { check(it, "engA start"); latchA.countDown() }
        engB.start { check(it, "engB start"); latchB.countDown() }
        check(latchA.await(5, TimeUnit.SECONDS) && latchB.await(5, TimeUnit.SECONDS), "engines started")

        startAcceptLoop(srvA, engA)
        startAcceptLoop(srvB, engB)

        // ID-4: TLS mutuo por loopback sin certificado fijado previo (emparejamiento).
        val helloB = engB.announcementBytesSync()!!
        engA.announced("127.0.0.1", helloB)
        val ok1 = waitFor(5000) {
            hostA.events.any { it.contains(idB.id) && it.contains("\"online\":true") } &&
                hostB.events.any { it.contains(idA.id) && it.contains("\"online\":true") }
        }
        check(ok1, "ID-4: mutual TLS handshake did not reach online state (A=${hostA.events}, B=${hostB.events})")

        // ID-3: pin igual pasa TLS y queda online.
        val certBHex = idB.certificate.encoded.joinToString("") { "%02x".format(it) }
        val pinnedState = """{"version":1,"devices":[{"id":"${idB.id}","name":"PcB","kind":"desktop","cert":"$certBHex","allowed":["ping","battery"]}]}"""
        srvA.close(); srvB.close(); engA.stop(); engB.stop()

        val srvA2 = Net.bindFirstFree(1720, 1764)
        val srvB2 = Net.bindFirstFree(1720, 1764)
        val hostA2 = TestHost(idA, srvA2.localPort, pinnedState)
        val hostB2 = TestHost(idB, srvB2.localPort)
        val engA2 = Engine(hostA2)
        val engB2 = Engine(hostB2)
        val lA2 = CountDownLatch(1); val lB2 = CountDownLatch(1)
        engA2.start { check(it, "engA2 start"); lA2.countDown() }
        engB2.start { check(it, "engB2 start"); lB2.countDown() }
        check(lA2.await(5, TimeUnit.SECONDS) && lB2.await(5, TimeUnit.SECONDS), "engines2 started")
        startAcceptLoop(srvA2, engA2)
        startAcceptLoop(srvB2, engB2)

        engA2.announced("127.0.0.1", engB2.announcementBytesSync()!!)
        check(waitFor(5000) {
            hostA2.events.any { it.contains(idB.id) && it.contains("\"online\":true") && it.contains("\"paired\":true") }
        }, "ID-3: matching pinned certificate should connect")
        println("OK ID-4 / ID-3 (TLS mutuo + pin igual)")

        // ID-3: pin distinto corta con pin=true y marca impostor.
        val idC = makeIdentity(idB.id, "ImpostorC", "desktop") // mismo ID, otra clave/cert
        val srvC = Net.bindFirstFree(1720, 1764)
        val hostC = TestHost(idC, srvC.localPort)
        val engC = Engine(hostC)
        val lC = CountDownLatch(1)
        engC.start { check(it, "engC start"); lC.countDown() }
        check(lC.await(5, TimeUnit.SECONDS), "engC started")
        startAcceptLoop(srvC, engC)

        val srvA3 = Net.bindFirstFree(1720, 1764)
        val hostA3 = TestHost(idA, srvA3.localPort, pinnedState)
        val engA3 = Engine(hostA3)
        val lA3 = CountDownLatch(1)
        engA3.start { check(it, "engA3 start"); lA3.countDown() }
        check(lA3.await(5, TimeUnit.SECONDS), "engA3 started")
        startAcceptLoop(srvA3, engA3)

        engA3.announced("127.0.0.1", engC.announcementBytesSync()!!)
        check(waitFor(5000) {
            hostA3.events.any { it.contains(idB.id) && it.contains("\"impostor\":true") }
        }, "ID-3: mismatched pinned certificate must fail with pin=true")
        println("OK ID-3 (pin distinto -> impostor)")

        srvA2.close(); srvB2.close(); engA2.stop(); engB2.stop()
        srvC.close(); engC.stop(); srvA3.close(); engA3.stop()
    }

    private fun pairedState(remote: IdentityMaterial): String {
        val cert = remote.certificate.encoded.joinToString("") { "%02x".format(it) }
        return """{"version":1,"devices":[{"id":"${remote.id}","name":"${remote.name}","kind":"${remote.kind}","cert":"$cert","allowed":["files"]}]}"""
    }

    private fun testEngineFilePacketsBothDirections() {
        val idA = makeIdentity("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa1", "EngineA", "phone")
        val idB = makeIdentity("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb2", "EngineB", "desktop")
        val caps = listOf("kdeconnect.ping", "aesy.beat", "kdeconnect.share.request", "aesy.files")
        val srvA = Net.bindFirstFree(1720, 1764)
        val srvB = Net.bindFirstFree(1720, 1764)
        val hostA = TestHost(idA, srvA.localPort, pairedState(idB), caps)
        val hostB = TestHost(idB, srvB.localPort, pairedState(idA), caps)
        val engA = Engine(hostA)
        val engB = Engine(hostB)
        val readyA = CountDownLatch(1)
        val readyB = CountDownLatch(1)
        engA.start { check(it, "engine A file start"); readyA.countDown() }
        engB.start { check(it, "engine B file start"); readyB.countDown() }
        check(readyA.await(5, TimeUnit.SECONDS) && readyB.await(5, TimeUnit.SECONDS), "file engines started")
        startAcceptLoop(srvA, engA)
        startAcceptLoop(srvB, engB)
        engA.announced("127.0.0.1", engB.announcementBytesSync()!!)
        check(waitFor(5000) {
            hostA.events.any { it.contains(idB.id) && it.contains("\"paired\":true") && it.contains("\"online\":true") } &&
                hostB.events.any { it.contains(idA.id) && it.contains("\"paired\":true") && it.contains("\"online\":true") }
        }, "paired Engine links for file packets")

        val gotA = CountDownLatch(1)
        val gotB = CountDownLatch(1)
        val channelA = AtomicReference<EngineChannel?>(null)
        val channelB = AtomicReference<EngineChannel?>(null)
        hostA.packetHandler = { id, packet ->
            if (packet.str("type") == "kdeconnect.share.request") {
                channelA.set(engA.channelSync(id))
                gotA.countDown()
            }
        }
        hostB.packetHandler = { id, packet ->
            if (packet.str("type") == "kdeconnect.share.request") {
                channelB.set(engB.channelSync(id))
                gotB.countDown()
            }
        }
        fun filePacket(side: String) = JsonObj()
            .put("type", "kdeconnect.share.request")
            .put("payloadSize", 3)
            .put("payloadTransferInfo", JsonObj().put("port", 1740))
            .put("body", JsonObj().put("filename", "$side.txt").put("aesySum", true))
        engA.sendPacket(idB.id, filePacket("from-a"))
        engB.sendPacket(idA.id, filePacket("from-b"))
        check(gotA.await(5, TimeUnit.SECONDS) && gotB.await(5, TimeUnit.SECONDS), "share.request reached Engine.runAction packet in both directions")
        check(channelA.get()?.plus == true && channelB.get()?.plus == true, "Engine.channelSync is reentrant on the engine thread")
        println("OK AR-4 / PE-2 (Engine share.request bidireccional + channel síncrono)")
        srvA.close(); srvB.close(); engA.stop(); engB.stop()
    }

    private fun testNoClientCertRejected() {
        val srvId = makeIdentity("cccccccccccccccccccccccccccccccc", "Srv", "desktop")
        val ss = ServerSocket(0)
        val done = CountDownLatch(1)
        val serverFailed = AtomicBoolean(false)

        Thread {
            try {
                ss.accept().use { s ->
                    Tls.upgrade(s, srvId, server = true, pinned = ByteArray(0))
                }
            } catch (_: Exception) {
                serverFailed.set(true)
            } finally {
                done.countDown()
            }
        }.start()

        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<out X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), null) }
        try {
            Socket("127.0.0.1", ss.localPort).use { raw ->
                val ssl = ctx.socketFactory.createSocket(raw, "127.0.0.1", ss.localPort, true) as SSLSocket
                ssl.useClientMode = true
                ssl.soTimeout = 3000
                ssl.startHandshake()
                // En TLS 1.3 el fallo puede llegar al primer read().
                ssl.inputStream.read()
            }
        } catch (_: Exception) {
        }

        check(done.await(5, TimeUnit.SECONDS) && serverFailed.get(), "ID-4: server must reject client without certificate")
        ss.close()
        println("OK ID-4 (sin certificado de cliente -> rechazado)")
    }

    private fun testIdentityTooLong() {
        val ss = ServerSocket(0)
        val closed = AtomicBoolean(false)
        val gotBytes = AtomicBoolean(false)
        val done = CountDownLatch(1)
        Thread {
            val s = ss.accept()
            val conn = LinkConnection(
                linkId = 1,
                socket = s,
                onBytes = { gotBytes.set(true) },
                onClosed = { closed.set(true); done.countDown() },
            )
            conn.startPlain()
        }.start()

        Socket("127.0.0.1", ss.localPort).use { c ->
            val junk = ByteArray(LinkConnection.MAX_IDENTITY_BYTES + 16) { 'a'.code.toByte() }
            try {
                c.getOutputStream().write(junk)
                c.getOutputStream().flush()
            } catch (_: Exception) {}
            check(done.await(3, TimeUnit.SECONDS), "LI-1: connection not closed on >8192 byte identity")
            check(closed.get() && !gotBytes.get(), "LI-1: must close before delivering oversized identity")
        }
        ss.close()
        println("OK LI-1 (linea de identidad > 8192 bytes -> cerrada)")
    }

    private fun testHandshakeTimeout() {
        val srvId = makeIdentity("dddddddddddddddddddddddddddddddd", "Srv", "desktop")
        val ss = ServerSocket(0)
        val elapsedMs = AtomicLong(0)
        val done = CountDownLatch(1)
        val failed = AtomicBoolean(false)

        Thread {
            val t0 = System.nanoTime()
            try {
                ss.accept().use { s ->
                    Tls.upgrade(s, srvId, server = true, pinned = ByteArray(0))
                }
            } catch (_: Exception) {
                failed.set(true)
            } finally {
                elapsedMs.set((System.nanoTime() - t0) / 1_000_000L)
                done.countDown()
            }
        }.start()

        Socket("127.0.0.1", ss.localPort).use {
            check(done.await(8, TimeUnit.SECONDS), "LI-2: handshake did not time out within 8s")
            check(failed.get(), "LI-2: stalled handshake must fail")
            check(elapsedMs.get() in 4500L..7000L, "LI-2: unexpected timeout ${elapsedMs.get()}ms")
        }
        ss.close()
        println("OK LI-2 (saludo TLS sin respuesta -> corte en ${elapsedMs.get()} ms)")
    }

    private fun testEventBuffer() {
        val buf = EventBuffer(4)
        buf.push("""{"event":"devices","n":1}""", isDevices = true)
        buf.push("""{"event":"packet","n":2}""", isDevices = false)
        buf.push("""{"event":"packet","n":3}""", isDevices = false)
        buf.push("""{"event":"packet","n":4}""", isDevices = false)
        buf.push("""{"event":"packet","n":5}""", isDevices = false)
        val out = buf.drainJson()
        check(out.contains("\"devices\"") && out.contains("\"n\":5"), "EventBuffer must keep last devices event")
        check(!out.contains("\"n\":2"), "EventBuffer must drop oldest non-devices event")
        println("OK EventBuffer (tope y conservacion del ultimo devices)")
    }

    private fun testFilesCore() {
        // AR-1: carpetas relativas seguras y rechazo de rutas peligrosas.
        check(FilesCore.isSafeFolder(""), "AR-1: empty folder should be valid")
        check(FilesCore.isSafeFolder("viaje/dia 1"), "AR-1: relative folder should be valid")
        check(!FilesCore.isSafeFolder("../etc"), "AR-1: parent traversal must be rejected")
        check(!FilesCore.isSafeFolder("a/./b"), "AR-1: dot segment must be rejected")
        check(!FilesCore.isSafeFolder("a\\b"), "AR-1: backslash must be rejected")
        println("OK AR-1 (validacion de carpetas)")

        // EN-1: solo http/https.
        check(FilesCore.isWebUrl("https://example.com/a"), "EN-1: https should be valid")
        check(FilesCore.isWebUrl("http://example.com"), "EN-1: http should be valid")
        check(!FilesCore.isWebUrl("javascript:alert(1)"), "EN-1: javascript must be rejected")
        check(!FilesCore.isWebUrl("file:///etc/passwd"), "EN-1: file must be rejected")
        println("OK EN-1 (validacion de enlaces web)")

        val payload = ByteArray(150_000) { (it * 31 + 7).toByte() }
        val sha = java.security.MessageDigest.getInstance("SHA-256").digest(payload)
        val noCancel = AtomicBoolean(false)

        // Entero con SHA-256 (AR-3).
        val goodOut = java.io.ByteArrayOutputStream()
        val goodGot = FilesCore.receiveStream(
            java.io.ByteArrayInputStream(payload + sha),
            goodOut,
            payload.size.toLong(),
            expectSum = true,
            cancelled = noCancel,
            onProgress = {},
        )
        check(goodGot == payload.size.toLong() && goodOut.toByteArray().contentEquals(payload), "AR-3: exact file with valid sum failed")
        println("OK AR-3 (archivo entero con SHA-256)")

        // Byte de más (AR-3).
        var extraFailed = false
        try {
            FilesCore.receiveStream(
                java.io.ByteArrayInputStream(payload + sha + byteArrayOf(1)),
                java.io.ByteArrayOutputStream(),
                payload.size.toLong(),
                expectSum = true,
                cancelled = noCancel,
                onProgress = {},
            )
        } catch (e: TransferException) {
            extraFailed = e.why == "integrity"
        }
        check(extraFailed, "AR-3: extra byte must fail with integrity")
        println("OK AR-3 (byte de mas -> integrity)")

        // Byte de menos (AR-3).
        var shortFailed = false
        try {
            FilesCore.receiveStream(
                java.io.ByteArrayInputStream(payload.copyOf(payload.size - 1)),
                java.io.ByteArrayOutputStream(),
                payload.size.toLong(),
                expectSum = true,
                cancelled = noCancel,
                onProgress = {},
            )
        } catch (e: TransferException) {
            shortFailed = e.why == "closed"
        }
        check(shortFailed, "AR-3: missing byte must fail with closed")
        println("OK AR-3 (byte de menos -> closed)")

        // Resumen distinto (AR-3).
        val badSha = sha.copyOf().apply { this[0] = (this[0].toInt() xor 0xFF).toByte() }
        var sumFailed = false
        try {
            FilesCore.receiveStream(
                java.io.ByteArrayInputStream(payload + badSha),
                java.io.ByteArrayOutputStream(),
                payload.size.toLong(),
                expectSum = true,
                cancelled = noCancel,
                onProgress = {},
            )
        } catch (e: TransferException) {
            sumFailed = e.why == "integrity"
        }
        check(sumFailed, "AR-3: wrong SHA-256 must fail with integrity")
        println("OK AR-3 (SHA-256 distinto -> integrity)")

        // Cancelado a la mitad.
        val cancelFlag = AtomicBoolean(false)
        var cancelledOk = false
        try {
            FilesCore.receiveStream(
                java.io.ByteArrayInputStream(payload + sha),
                java.io.ByteArrayOutputStream(),
                payload.size.toLong(),
                expectSum = true,
                cancelled = cancelFlag,
                onProgress = { cancelFlag.set(true) },
            )
        } catch (e: TransferException) {
            cancelledOk = e.why == "cancelled"
        }
        check(cancelledOk, "cancel mid-transfer must fail with cancelled")
        println("OK cancelado a la mitad")

        // AR-4: certificado equivocado en canal de archivos.
        val srvId = makeIdentity("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", "SrvFile", "desktop")
        val cliId = makeIdentity("11111111111111111111111111111111", "CliFile", "phone")
        val wrongId = makeIdentity("22222222222222222222222222222222", "WrongFile", "phone")

        val ss1 = FilesCore.bindDataPort(1745, 1764)
        val srvThread = Thread {
            try {
                FilesCore.serveToPeer(
                    ss1,
                    "127.0.0.1",
                    srvId,
                    cliId.certificate.encoded,
                    java.io.ByteArrayInputStream(payload),
                    payload.size.toLong(),
                    sendSum = true,
                    cancelled = AtomicBoolean(false),
                    onProgress = {},
                )
            } catch (_: Exception) {}
        }.apply { start() }

        var wrongPinFailed = false
        try {
            FilesCore.receiveFromPeer(
                "127.0.0.1",
                ss1.localPort,
                wrongId,
                srvId.certificate.encoded,
                payload.size.toLong(),
                expectSum = true,
                java.io.ByteArrayOutputStream(),
                AtomicBoolean(false),
                onProgress = {},
            )
        } catch (_: Exception) {
            wrongPinFailed = true
        }
        srvThread.join(5000)
        check(wrongPinFailed, "AR-4: wrong pinned certificate must fail")
        println("OK AR-4 (certificado equivocado rechazado)")

        // AR-4: conexión desde otra dirección se descarta.
        val ss2 = FilesCore.bindDataPort(1745, 1764)
        val wrongHostDone = AtomicBoolean(false)
        val srvThread2 = Thread {
            try {
                FilesCore.serveToPeer(
                    ss2,
                    "192.0.2.99", // no coincide con 127.0.0.1
                    srvId,
                    cliId.certificate.encoded,
                    java.io.ByteArrayInputStream(payload),
                    payload.size.toLong(),
                    sendSum = true,
                    cancelled = AtomicBoolean(false),
                    onProgress = {},
                )
            } catch (_: Exception) {
                wrongHostDone.set(true)
            }
        }.apply { start() }

        try {
            Socket("127.0.0.1", ss2.localPort).use { s ->
                s.soTimeout = 1000
                s.inputStream.read()
            }
        } catch (_: Exception) {}
        ss2.close()
        srvThread2.join(3000)
        check(wrongHostDone.get(), "AR-4: connection from wrong host must be rejected")
        println("OK AR-4 (conexion desde otra direccion rechazada)")
    }

    private fun testFileTlsCommitAndCancel() {
        val srvId = makeIdentity("ccccccccccccccccccccccccccccccc3", "CommitSrv", "desktop")
        val cliId = makeIdentity("ddddddddddddddddddddddddddddddd4", "CommitCli", "phone")
        val body = byteArrayOf(4, 5, 6)
        val server = FilesCore.bindDataPort(1745, 1764)
        val serving = AtomicBoolean(false)
        val sender = Thread {
            try {
                FilesCore.serveToPeer(
                    server, "127.0.0.1", srvId, cliId.certificate.encoded,
                    java.io.ByteArrayInputStream(body), body.size.toLong(), sendSum = true,
                    cancelled = AtomicBoolean(false), onProgress = {},
                )
                serving.set(true)
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }
        val committed = AtomicBoolean(false)
        val received = FilesCore.receiveFromPeer(
            "127.0.0.1", server.localPort, cliId, srvId.certificate.encoded,
            body.size.toLong(), expectSum = true, java.io.ByteArrayOutputStream(), AtomicBoolean(false),
            onVerified = { committed.set(true) }, onProgress = {},
        )
        sender.join(3000)
        check(received == body.size.toLong() && committed.get() && serving.get(), "AR-3: receiver commit must precede close_notify and sender confirmation")
        println("OK AR-3 (commit antes de close_notify y confirmación plus)")

        val abruptServer = ServerSocket(0)
        val abruptDone = CountDownLatch(1)
        val abruptThread = Thread {
            try {
                val raw = abruptServer.accept()
                val ssl = Tls.upgrade(raw, srvId, server = true, pinned = cliId.certificate.encoded).socket
                ssl.outputStream.write(body)
                ssl.outputStream.flush()
                FilesCore.closeSocket(raw, clean = false)
            } catch (_: Exception) {} finally { abruptDone.countDown() }
        }.apply { isDaemon = true; start() }
        val falselyCommitted = AtomicBoolean(false)
        var abruptFailed = false
        try {
            FilesCore.receiveFromPeer(
                "127.0.0.1", abruptServer.localPort, cliId, srvId.certificate.encoded,
                body.size.toLong(), expectSum = false, java.io.ByteArrayOutputStream(), AtomicBoolean(false),
                onVerified = { falselyCommitted.set(true) }, onProgress = {},
            )
        } catch (_: Exception) { abruptFailed = true }
        abruptDone.await(2, TimeUnit.SECONDS)
        abruptServer.close()
        check(abruptFailed && !falselyCommitted.get(), "AR-3: raw abort without close_notify must not commit")
        println("OK AR-3 (cierre TCP abrupto no confirma)")

        val stalledServer = ServerSocket(0)
        val handshakeDone = CountDownLatch(1)
        val stalledThread = Thread {
            try {
                val raw = stalledServer.accept()
                val ssl = Tls.upgrade(raw, srvId, server = true, pinned = cliId.certificate.encoded).socket
                handshakeDone.countDown()
                try { ssl.inputStream.read() } catch (_: Exception) {}
                FilesCore.closeSocket(raw, clean = false)
            } catch (_: Exception) { handshakeDone.countDown() }
        }.apply { isDaemon = true; start() }
        val readSocket = AtomicReference<Socket?>(null)
        val socketSeen = CountDownLatch(1)
        val stopped = AtomicBoolean(false)
        val cancelledAsExpected = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val receiver = Thread {
            try {
                FilesCore.receiveFromPeer(
                    "127.0.0.1", stalledServer.localPort, cliId, srvId.certificate.encoded,
                    1, false, java.io.ByteArrayOutputStream(), cancelled,
                    onSocket = { socket -> if (socket != null) { readSocket.set(socket); socketSeen.countDown() } },
                    onProgress = {},
                )
            } catch (e: Exception) {
                stopped.set(true)
                cancelledAsExpected.set(e is TransferException && e.why == "cancelled")
            }
        }.apply { isDaemon = true; start() }
        check(socketSeen.await(2, TimeUnit.SECONDS) && handshakeDone.await(2, TimeUnit.SECONDS), "AR-3: stalled TLS socket reached read")
        val began = System.currentTimeMillis()
        cancelled.set(true)
        FilesCore.closeSocket(readSocket.get(), clean = false)
        receiver.join(1500)
        check(stopped.get() && cancelledAsExpected.get() && !receiver.isAlive && System.currentTimeMillis() - began < 1500, "AR-3: cancellation closes the raw socket and wakes read")
        stalledServer.close()
        stalledThread.join(1000)
        println("OK AR-3 (cancelación despierta lectura TLS)")
    }

    @JvmStatic
    fun main(args: Array<String>) {
        check(args.isNotEmpty(), "usage: LoopbackTest <path-to-libaesy.so>")
        Core.loadPath(args[0])
        testEventBuffer()
        testFilesCore()
        testIdentityTooLong()
        testNoClientCertRejected()
        testHandshakeTimeout()
        testEngineFilePacketsBothDirections()
        testFileTlsCommitAndCancel()
        testMutualTlsAndPinning()
        println("OK TODAS LAS PRUEBAS PASARON")
    }
}
