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
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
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
        private val exec = ScheduledThreadPoolExecutor(1) { r ->
            Thread(r, "aesy-test-engine").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
        fun backlog(): Int = exec.queue.size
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
        val failed = CopyOnWriteArrayList<String>()
        @Volatile var packetHandler: ((String, JsonObj) -> Unit)? = null
        @Volatile var breakOn: String? = null

        override fun monoMs(): Long = (System.nanoTime() - startNano) / 1_000_000L
        override fun wallMs(): Long = System.currentTimeMillis()
        override fun onEvent(line: String, isDevices: Boolean) {
            events.add(line)
            if (breakOn != null && line.contains(breakOn!!)) throw IllegalStateException("a propósito")
        }
        override fun onActionFailed(act: String) { failed.add(act) }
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

    private fun testPairingFromBothSides() {
        val idA = makeIdentity("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa3", "EngineA", "phone")
        val idB = makeIdentity("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb4", "EngineB", "desktop")
        val srvA = Net.bindFirstFree(1720, 1764)
        val srvB = Net.bindFirstFree(1720, 1764)
        val hostA = TestHost(idA, srvA.localPort)
        val hostB = TestHost(idB, srvB.localPort)
        val engA = Engine(hostA)
        val engB = Engine(hostB)
        val ready = CountDownLatch(2)
        engA.start { ready.countDown() }
        engB.start { ready.countDown() }
        check(ready.await(5, TimeUnit.SECONDS), "pairing engines started")
        startAcceptLoop(srvA, engA)
        startAcceptLoop(srvB, engB)
        engA.announced("127.0.0.1", engB.announcementBytesSync()!!)
        // Lo que se ve es siempre el último estado publicado.
        fun shown(host: TestHost): String = host.events.lastOrNull { it.contains("\"event\":\"devices\"") }.orEmpty()
        fun code(host: TestHost): String? = Regex("\"code\":\"([0-9A-F]{8})\"").find(shown(host))?.groupValues?.get(1)
        check(waitFor(5000) { shown(hostA).contains(idB.id) && shown(hostB).contains(idA.id) }, "pairing engines see each other")
        check(engA.requestSync("{\"do\":\"pair\",\"id\":\"${idB.id}\"}").contains("\"ok\":true"), "pair request")
        check(waitFor(3000) { code(hostA) != null && code(hostB) != null }, "PA-1: both sides must end up showing the code (${code(hostA)} / ${code(hostB)})")
        val same = code(hostA)
        check(same == code(hostB), "PA-1: same code on both sides")
        engA.requestSync("{\"do\":\"confirm\",\"id\":\"${idB.id}\",\"code\":\"$same\"}")
        // En la misma tanda, después del aviso que falla, va la respuesta que A espera.
        hostB.breakOn = "\"event\":\"pairing\""
        engB.requestSync("{\"do\":\"confirm\",\"id\":\"${idA.id}\",\"code\":\"$same\"}")
        check(waitFor(3000) { shown(hostA).contains("\"paired\":true") && shown(hostB).contains("\"paired\":true") }, "EM-1: paired once both confirmed")
        check(hostB.failed == listOf("pairing"), "LI-5: a failing action is reported by name and does not stop the rest (${hostB.failed})")
        println("OK PA-1 / EM-1 / LI-5 (el que pide ve el código, y se unen al confirmar los dos aunque falle una acción)")

        val pings = AtomicInteger(0)
        hostB.packetHandler = { _, _ -> pings.incrementAndGet() }
        val gate = CountDownLatch(1)
        hostB.scheduler.post { gate.await() }
        val sent = AtomicInteger(0)
        hostA.scheduler.post { repeat(200) { if (engA.sendPacket(idB.id, JsonObj().put("type", "kdeconnect.ping").put("body", JsonObj()))) sent.incrementAndGet() } }
        repeat(1000) { engB.announced("127.0.${it / 250}.${it % 250 + 2}", ByteArray(16)) }
        check(waitFor(3000) { sent.get() == 200 }, "flood queued by the sender (${sent.get()})")
        Thread.sleep(200)
        val backlog = hostB.scheduler.backlog()
        check(backlog <= LinkConnection.MAX_READS_AHEAD + 32 + 32 + 2, "LI-1: a slow engine must not pile up what arrives ($backlog)")
        Socket("127.0.0.1", srvB.localPort).use {
            check(waitFor(2000) { hostB.scheduler.backlog() == backlog + 1 }, "LI-3: a UDP flood does not close the door to TCP")
        }
        check(engB.requestSync("{\"do\":\"reject\",\"id\":\"${idA.id}\"}", timeoutMs = 50).contains("timeout"), "a stuck engine answers timeout")
        gate.countDown()
        check(waitFor(5000) { pings.get() == 200 }, "nothing is lost once the engine catches up (${pings.get()})")
        check(shown(hostB).contains("\"paired\":true"), "an order reported as timed out must not run later")
        println("OK LI-1 (lo que llega espera en su conexión si el motor se atrasa: $backlog en cola)")
        srvA.close(); srvB.close(); engA.stop(); engB.stop()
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
        // Con el motor ocupado más de lo que se espera: si se dice que no salió, no puede salir después.
        val busy = CountDownLatch(1)
        hostA.scheduler.post { busy.await() }
        check(!engA.sendPacket(idB.id, filePacket("late"), 50), "AR-3: a send nobody waited for reports false")
        busy.countDown()
        check(!gotB.await(500, TimeUnit.MILLISECONDS), "AR-3: and it is not sent afterwards")
        // Un `stop` que el motor procesa antes que la oferta pendiente: la oferta no sale.
        val held = CountDownLatch(1)
        val stopped = AtomicBoolean(false)
        hostA.scheduler.post { held.await(); stopped.set(true) }
        val offered = AtomicBoolean(true)
        val sender = kotlin.concurrent.thread { offered.set(engA.sendPacket(idB.id, filePacket("stopped"), wanted = { !stopped.get() })) }
        Thread.sleep(100)
        held.countDown()
        sender.join(3000)
        check(!offered.get() && !gotB.await(500, TimeUnit.MILLISECONDS), "CA-6: an offer stopped while it waited for the engine is not sent")
        engA.sendPacket(idB.id, filePacket("from-a"))
        engB.sendPacket(idA.id, filePacket("from-b"))
        check(gotA.await(5, TimeUnit.SECONDS) && gotB.await(5, TimeUnit.SECONDS), "share.request reached Engine.runAction packet in both directions")
        check(channelA.get()?.plus == true && channelB.get()?.plus == true, "Engine.channelSync is reentrant on the engine thread")
        println("OK AR-4 / PE-2 (Engine share.request bidireccional + channel síncrono)")
        srvA.close(); srvB.close(); engA.stop(); engB.stop()
    }

    private class MemoryNotificationAppStore : NotificationAppStore {
        private var saved = emptyList<NotificationApp>()
        override fun load(): List<NotificationApp> = saved
        override fun save(apps: List<NotificationApp>) { saved = apps.toList() }
    }

    private fun testNotificationPolicy() {
        val store = MemoryNotificationAppStore()
        var nextReply = 0
        val policy = NotificationPolicy("dev.aesy", store) { "reply-${++nextReply}" }
        fun input(
            key: String = "note-1",
            app: String = "org.example.chat",
            title: String = "Title",
            text: String = "Hello",
            actions: List<String> = listOf("Open", "Reply"),
            canReply: Boolean = true,
            silent: Boolean = false,
            ongoing: Boolean = false,
            groupSummary: Boolean = false,
            media: Boolean = false,
            minimum: Boolean = false,
            conversation: Any = title,
            ticker: String = "ticker",
            clearable: Boolean = true,
            badge: String? = null,
            photo: String? = null,
            picture: String? = null,
        ) = NotificationInput(
            key, app, "Example Chat", title, text, ticker, "123", clearable, silent,
            ongoing, groupSummary, media, minimum, actions, canReply, badge, photo, picture, conversation,
        )

        for ((label, candidate) in listOf(
            "own" to input(app = "dev.aesy"),
            "ongoing" to input(key = "ongoing", ongoing = true),
            "group" to input(key = "group", groupSummary = true),
            "media" to input(key = "media", media = true),
            "minimum importance" to input(key = "minimum", minimum = true),
        )) {
            check(policy.posted(candidate).payload == null, "RE-1: suppress $label notification")
        }

        check(policy.applications().none { it.packageName == "dev.aesy" }, "its own notices never go out, so there is nothing to choose")
        val first = policy.posted(input()).payload ?: throw AssertionError("first notice must send")
        check(first.replyId == "reply-1" && first.actions.size == 2, "reply id and actions preserved")
        check(policy.posted(input(key = "low", silent = true)).payload?.silent == true, "low importance channel is marked silent")
        check(policy.posted(input()).payload == null, "an identical update must be deduplicated")
        val imagePolicy = NotificationPolicy("dev.aesy", MemoryNotificationAppStore()) { "id" }
        imagePolicy.posted(input())
        val imageUpdate = imagePolicy.posted(input(picture = "0123456789abcdef0123456789abcdef")).payload
        check(imageUpdate?.silent == true && imageUpdate.pictureKey == "0123456789abcdef0123456789abcdef", "RE-1: image-only update reuses notification without alerting again")
        val bare = NotificationPolicy("dev.aesy", MemoryNotificationAppStore()) { "id" }
        bare.posted(input(text = "", ticker = "one"))
        check(bare.posted(input(text = "", ticker = "two")).payload?.ticker == "two", "RE-1: without text the ticker is what is shown, so a new one is sent")
        check(bare.posted(input(text = "", ticker = "two", clearable = false)).payload?.let { it.silent && !it.clearable } == true, "RE-1: no longer clearable reaches the PC, quietly")
        check(policy.posted(input(title = "Changed title")).payload?.title == "Changed title", "same text from someone else is resent")
        val changedText = policy.posted(input(title = "Changed title", text = "Updated")).payload
        val other = policy.current().single { it.key == first.key }.replyId
        check(changedText != null && changedText.replyId == other && changedText.text == "Updated", "changed text is resent with stable reply id")
        check(other != null && other != first.replyId, "PE-2: the same notice for another conversation takes another reply id")
        val group = policy.posted(input(title = "Ana", text = "a", conversation = "Familia")).payload!!
        check(policy.posted(input(title = "Luis", text = "b", conversation = "Familia")).payload?.replyId == group.replyId, "a group keeps its reply id whoever writes")
        check(policy.posted(input(title = "Luis", text = "b", conversation = "Familia", canReply = false)).payload?.replyId == null, "losing the reply is told even if the text is the same")
        val back = policy.posted(input()).payload!!
        check(policy.markSent("device-a", first.key), "notice tracked for recipient")
        check(!policy.wasSent("device-b", first.key) && policy.keyForReply("device-b", back.replyId!!) == null, "ignore action/reply from a device that never received notice")
        check(policy.keyForReply("device-a", back.replyId!!) == first.key, "reply route only exists for recipient")
        check(policy.keyForReply("device-a", first.replyId!!) == null, "PE-2: an old reply id leads nowhere")
        check(policy.sync("device-a", 0).size == policy.current().size && policy.sync("device-a", 999).isEmpty(), "LI-1: asking again right away gets nothing")
        check(policy.sync("device-b", 999).isNotEmpty() && policy.sync("device-a", 1000).isNotEmpty(), "each device has its own turn")
        policy.connected("device-a")
        check(policy.sync("device-a", 1001).let { all -> all.isNotEmpty() && all.all { it.silent } }, "a device that just joined gets everything, and nothing pops up again")
        check(policy.removed(first.key)[first.key] == setOf("device-a"), "remove emits isCancel to the recipient")

        policy.posted(input(key = "filtered"))
        policy.markSent("device-a", "filtered")
        val cancellations = policy.setAppEnabled("org.example.chat", false)
        check(cancellations["filtered"] == setOf("device-a") && policy.posted(input(key = "filtered-2")).payload == null, "disabled application is filtered")
        val restored = NotificationPolicy("dev.aesy", store)
        check(restored.applications().single { it.packageName == "org.example.chat" }.enabled.not(), "application filter persists")

        val bounded = NotificationPolicy("dev.aesy", MemoryNotificationAppStore()) { "id" }
        val huge = bounded.posted(input(key = "bounded", title = "t".repeat(5000), text = "x".repeat(5000), actions = (1..12).map { "action-$it" })).payload!!
        check(huge.title.length == 4096 && huge.text.length == 4096 && huge.actions.size == 8, "notification fields are bounded")
        for (i in 1..NotificationPolicy.MAX_NOTIFICATIONS) bounded.posted(input(key = "cap-$i"))
        check(bounded.current().size == NotificationPolicy.MAX_NOTIFICATIONS, "notification cache is capped at 200")
        val crowded = NotificationPolicy("dev.aesy", MemoryNotificationAppStore()) { "id" }
        crowded.posted(input(key = "muted", app = "org.muted"))
        crowded.setAppEnabled("org.muted", false)
        for (i in 1..NotificationPolicy.MAX_APPS + 5) crowded.posted(input(key = "app-$i", app = "org.app$i"))
        check(crowded.applications().size == NotificationPolicy.MAX_APPS, "application list is capped")
        check(crowded.posted(input(key = "muted-2", app = "org.muted")).payload == null, "a muted application stays muted when the list is full")
        val heavy = NotificationPolicy("dev.aesy", MemoryNotificationAppStore()) { "id" }
        val quotes = "\u0001".repeat(NotificationPolicy.MAX_FIELD_CHARS)
        for (i in 1..NotificationPolicy.MAX_NOTIFICATIONS) heavy.posted(input(key = "h$i", title = quotes, text = quotes + "$i", actions = List(8) { quotes }))
        // `core` escribe dos veces lo que se muestra: también en `ticker`.
        fun wire(batch: List<NotificationPayload>) = batch.sumOf { n -> (listOf(n.title, n.shown, n.title, n.shown) + n.actions).sumOf { JsonStr(it).toJson().toByteArray().size } }
        val batch = heavy.sync("device-a", 0)
        check(batch.isNotEmpty() && batch.last().key == "h${NotificationPolicy.MAX_NOTIFICATIONS}" && wire(batch) < LinkConnection.MAX_OUT_QUEUE_BYTES / 2, "LI-1: a full sync keeps the newest and fits in the connection (${wire(batch)})")
        for (text in listOf("\u0001", "\"", "\u20ac", "a")) {
            val plain = NotificationPolicy("dev.aesy", MemoryNotificationAppStore()) { "id" }
            for (i in 1..NotificationPolicy.MAX_NOTIFICATIONS) plain.posted(input(key = "p$i", title = "t", text = text.repeat(4090) + i))
            plain.posted(input(key = "p1", title = "t", text = text.repeat(4090) + "nuevo"))
            val sent = plain.sync("device-a", 0)
            check(wire(sent) < LinkConnection.MAX_OUT_QUEUE_BYTES / 2 && sent.last().key == "p1", "LI-1: long texts fit too, and an updated notice counts as the newest (${wire(sent)})")
        }
        val bareHeavy = NotificationPolicy("dev.aesy", MemoryNotificationAppStore()) { "id" }
        for (i in 1..NotificationPolicy.MAX_NOTIFICATIONS) bareHeavy.posted(input(key = "t$i", title = "t", text = "", ticker = quotes))
        check(wire(bareHeavy.sync("device-a", 0)) < LinkConnection.MAX_OUT_QUEUE_BYTES / 2, "LI-1: notices with only a ticker count too")
        println("OK RE-1 (filtro, deduplicación, respuesta, cancelación y límites de notificaciones)")
    }

    private fun testMediaPolicy() {
        val selfFilter = MediaPolicy("dev.aesy")
        check(selfFilter.update(listOf(MediaSnapshot("Aesy", packageName = "dev.aesy", isPlaying = true)), 0).isEmpty() && selfFilter.playerList().isEmpty(), "MPRIS excludes own package to prevent session echo")
        val policy = MediaPolicy()
        val firstNames = policy.assignPlayerNames(listOf("session-a" to "Spotify", "session-b" to "Spotify"))
        check(firstNames == mapOf("session-a" to "Spotify", "session-b" to "Spotify 2"), "MPRIS gives duplicate app sessions visible unique names")
        val stableNames = policy.assignPlayerNames(listOf("session-b" to "Spotify", "session-a" to "Spotify"))
        check(stableNames == firstNames, "MPRIS keeps a session name while it lives")
        val order = MediaPolicy()
        val spotify = MediaSnapshot("Spotify", isPlaying = true)
        val video = MediaSnapshot("Video")
        order.update(listOf(spotify, video), 0)
        check(order.update(listOf(video.copy(isPlaying = true), spotify.copy(isPlaying = false)), 5000).none { it is MediaEmission.PlayerList } && order.playerList() == listOf("Spotify", "Video"), "pausing does not reorder the list even if Android does")
        for (steps in listOf(7, 15, 25, 30, 150)) for (step in 0..steps) {
            if (steps <= 100) check(MediaPolicy.stepOf(MediaPolicy.percentOf(step, steps), steps) == step, "volume step $step/$steps survives the round trip")
        }
        check(MediaPolicy.percentOf(3, 0) == 0 && MediaPolicy.percentOf(150, 150) == 100 && MediaPolicy.stepOf(900, 15) == 15, "volume conversion is bounded")
        val positionPolicy = MediaPolicy()
        val projected = positionPolicy.update(
            listOf(MediaSnapshot("player", isPlaying = true, positionMs = 1000, lengthMs = 10_000, lastPositionUpdateTimeMs = 500, playbackSpeed = 1.5)),
            1500,
        ).filterIsInstance<MediaEmission.Delta>().single()
        check(projected.fields["pos"] == 2500L, "MPRIS projects playing position from last position update and playback speed")
        val initial = MediaSnapshot("player", title = "title", artist = "artist", album = "album", canPlay = true, canPause = true, canSeek = true, canStop = true, canGoNext = true, canGoPrevious = true, lengthMs = 10_000, volume = 40)
        val first = policy.update(listOf(initial), 0)
        check(first.firstOrNull() == MediaEmission.PlayerList(listOf("player")), "MPRIS announces current players")
        check((first.filterIsInstance<MediaEmission.Delta>().single().fields["title"] as? String) == "title", "MPRIS sends initial state")
        check(policy.update(listOf(initial), 10).isEmpty(), "MPRIS does not repeat unchanged state")
        val changed = policy.update(listOf(initial.copy(title = "changed")), 20).filterIsInstance<MediaEmission.Delta>().single()
        check(changed.fields.keys == setOf("title"), "MPRIS sends only changed fields")
        check("artUrl" !in changed.fields && "albumArtUrl" !in changed.fields, "MPRIS does not request or send artwork")

        val bounded = MediaPolicy()
        val players = (0..20).map { MediaSnapshot("p$it", title = "x".repeat(600), artist = "a".repeat(600), album = "b".repeat(600), canSeek = true, lengthMs = Long.MAX_VALUE, positionMs = Long.MAX_VALUE, volume = 900) }
        val boundedEmissions = bounded.update(players, 0)
        check(bounded.playerList().size == MediaPolicy.MAX_PLAYERS, "MPRIS caps sessions at 16")
        val boundedDelta = boundedEmissions.filterIsInstance<MediaEmission.Delta>().first()
        check((boundedDelta.fields["title"] as String).length == 512 && (boundedDelta.fields["artist"] as String).length == 512 && (boundedDelta.fields["album"] as String).length == 512, "MPRIS caps text at 512 characters")
        check(boundedDelta.fields["length"] == MediaPolicy.MAX_POSITION_MS && boundedDelta.fields["pos"] == MediaPolicy.MAX_POSITION_MS && boundedDelta.fields["volume"] == 100, "MPRIS bounds position and volume")

        check(policy.accept("player", "Play", null, null, null) == MediaCommand.Play, "MPRIS accepts supported play action")
        check(policy.accept("player", "Bogus", null, null, null) == null, "MPRIS ignores unknown action")
        check(policy.accept("player", null, -20_000, null, null) == MediaCommand.SeekTo(0), "MPRIS clamps negative seek")
        check(policy.accept("player", null, null, Long.MAX_VALUE, null) == MediaCommand.SeekTo(10_000), "MPRIS clamps absolute position")
        check(policy.accept("player", null, null, null, 150) == MediaCommand.Volume(100), "MPRIS clamps volume")
        check(policy.accept("absent", "Play", null, null, null) == null, "MPRIS ignores command for unknown player")

        val rate = MediaPolicy()
        var current = MediaSnapshot("rate", title = "0")
        check(rate.update(listOf(current), 0).filterIsInstance<MediaEmission.Delta>().size == 1, "MPRIS emits initial state")
        for (index in 1..3) {
            current = current.copy(title = index.toString())
            check(rate.update(listOf(current), index * 100L).filterIsInstance<MediaEmission.Delta>().size == 1, "MPRIS allows four packets in one second")
        }
        current = current.copy(title = "pending")
        check(rate.update(listOf(current), 400).filterIsInstance<MediaEmission.Delta>().isEmpty(), "MPRIS suppresses fifth packet in one second")
        check(rate.flush(1000).filterIsInstance<MediaEmission.Delta>().single().fields["title"] == "pending", "MPRIS sends latest state after rate window")
        println("OK MPRIS (deltas, límites, controles y ritmo)")
    }

    private fun testPairingBell() {
        val bell = PairingBell()
        check(bell.rings(listOf("a"), 0) && !bell.rings(listOf("a"), 3000), "PA-3: asking in a loop rings once a minute")
        check(bell.rings(listOf("b"), 3000), "PA-3: one device does not silence another")
        check(bell.rings(listOf("c"), 3000) && !bell.rings(listOf("d"), 3000), "PA-3: made-up devices cannot ring forever")
        check(bell.rings(listOf("a"), 60_000), "it rings again after a minute")
        println("OK PA-3 (el aviso de emparejar suena por equipo y con tope)")
    }

    private fun testRingVolumePolicy() {
        val policy = RingVolumePolicy()
        check(policy.start(3), "ring saves the original alarm volume on first start")
        check(!policy.start(7), "a repeated start does not replace the saved volume")
        check(policy.stop() == RingStopResult(true, 3), "ring restores the original volume after repeated starts")
        check(policy.stop() == RingStopResult(false, null), "stopping an inactive ring does not restore twice")
        check(policy.start(5) && policy.stop() == RingStopResult(true, 5), "a later ring saves its own starting volume")
        check(policy.start(null) && policy.stop() == RingStopResult(true, null), "a denied volume read does not invent a restore value")
        println("OK LI-5 (el volumen de alarma vuelve al valor inicial tras reinicios rápidos)")
    }

    private fun testRemotePlayers() {
        val players = RemotePlayers()
        fun now(player: String, playing: Boolean, at: Long = 0) = players.update("pc", player, mapOf("isPlaying" to playing), at)
        check(players.playerList("pc", listOf("Radio", "Video")) == listOf("Radio", "Video"), "only new players are asked what they play")
        players.update("pc", "Radio", mapOf("title" to "One", "isPlaying" to true, "canPause" to true), 0)
        check(players.currentId() == RemotePlayerId("pc", "Radio"), "remote player initially follows playerList head")
        now("Radio", false)
        check(players.currentId() == RemotePlayerId("pc", "Radio"), "pausing keeps the player")
        now("Video", true)
        check(players.currentId() == RemotePlayerId("pc", "Video"), "a newly playing player replaces a paused selection")
        now("Radio", true)
        now("Video", false)
        check(players.currentId() == RemotePlayerId("pc", "Video"), "paused remote player remains selected")
        check(players.playerList("pc", listOf("Radio", "Video")).isEmpty() && players.currentId() == RemotePlayerId("pc", "Video"), "unchanged playerList head does not override the paused selection")
        check(players.playerList("pc", listOf("New", "Radio", "Video")) == listOf("New") && players.currentId() == RemotePlayerId("pc", "New"), "the one put first on the PC takes priority")
        check(players.selected() == null, "the chosen one has not told what it plays yet")
        check(players.playerList("pc", listOf("New", "Radio", "Video")) == listOf("New"), "one that never answered is asked again")
        players.playerList("pc", listOf("Radio", "Video"))
        check(players.currentId() == RemotePlayerId("pc", "Radio"), "closing the chosen one falls back to one that is playing")
        now("Radio", false)
        now("Video", true)
        players.playerList("pc", listOf("Video"))
        check(players.currentId() == RemotePlayerId("pc", "Video"), "closing another one does not change what is shown")
        players.playerList("tele", listOf("Aparte"))
        players.update("tele", "Aparte", mapOf("isPlaying" to false), 0)
        check(players.currentId() == RemotePlayerId("pc", "Video"), "a second PC that connects does not take over")
        players.dismiss()
        players.playerList("pc", listOf("Video", "Radio"))
        check(players.currentId() == null, "dismissed stays dismissed")
        now("Radio", true)
        check(players.currentId() == RemotePlayerId("pc", "Radio"), "dismissed comes back when something starts playing")
        players.disconnected("pc")
        check(players.currentId() == RemotePlayerId("tele", "Aparte"), "disconnect leaves the players of the other PC")
        players.disconnected("tele")
        check(players.currentId() == null && players.deviceIds().isEmpty(), "disconnect removes remote players")
        players.update("pc", "Radio", mapOf("isPlaying" to true), 0)
        check(players.currentId() == null, "a player that was never listed is ignored")

        players.playerList("pc", listOf("Radio"))
        players.update("pc", "Radio", mapOf("isPlaying" to true, "pos" to 1000L, "length" to 5000L), 100)
        check(players.selected()!!.positionAt(600) == 1500L && players.selected()!!.positionAt(90_000) == 5000L, "position advances while it plays, up to the end")
        now("Radio", false, 1100)
        check(players.selected()!!.positionAt(9000) == 2000L, "pausing without a position keeps the place")
        check(listOf(43 to 1, 43 to -1, 45 to 1, 45 to -1, 100 to 1, 2 to -1, 30 to 0).map { RemotePlayers.stepVolume(it.first, it.second) } == listOf(45, 40, 50, 40, 100, 0, 30), "volume keys land on multiples of five")
        val two = RemotePlayers()
        two.playerList("a", listOf("music"))
        two.update("a", "music", mapOf("isPlaying" to true), 0)
        val gone = two.selected()!!.id
        two.playerList("b", listOf("video"))
        two.disconnected("a")
        check(two.currentId() == RemotePlayerId("b", "video") && two.selected() == null && !two.has(gone), "what was shown no longer exists")

        val queue = mutableListOf<() -> Unit>()
        val sent = mutableListOf<Pair<String, Int>>()
        val volume = PendingVolume({ queue.add(it) }) { id, level -> sent.add(id.player to level) }
        val (one, other) = RemotePlayerId("pc", "a") to RemotePlayerId("pc", "b")
        volume.move(one, 5); volume.move(one, 10); volume.move(other, 40); volume.move(other, 80)
        check(sent == listOf("a" to 10), "changing player sends the volume of the previous one to it")
        queue.toList().forEach { it() }
        check(sent == listOf("a" to 10, "b" to 80) && !volume.moving, "each volume goes to its own player")
        println("OK MPRIS (cuál se muestra, posición, pausa, volumen y desconexión)")
    }

    private fun testPictureMemory() {
        val first = byteArrayOf(1, 2, 3)
        val second = byteArrayOf(4, 5, 6)
        val firstKey = PictureMemory.keyOf(first)
        val cache = PictureMemory(maxCount = 2, maxBytes = 6)
        check(cache.put(firstKey, first), "picture key is the first 16 SHA-256 bytes")
        check(cache.get(firstKey)?.contentEquals(first) == true, "picture cache returns a copy of its bytes")
        check(!cache.put(firstKey, second), "a data/key mismatch is refused")
        val secondKey = PictureMemory.keyOf(second)
        check(cache.put(secondKey, second, setOf(firstKey)) && cache.size() == 2, "picture cache keeps current entries under its count and byte limits")
        val third = byteArrayOf(7, 8, 9)
        val thirdKey = PictureMemory.keyOf(third)
        check(cache.put(thirdKey, third, setOf(secondKey)) && cache.get(firstKey) == null && cache.get(secondKey) != null, "picture cache evicts the least recently used noncurrent entry")
        val encoded = java.util.Base64.getEncoder().encodeToString(third)
        check(PictureMemory.decode(thirdKey, encoded)?.contentEquals(third) == true, "picture base64 validates its content key")
        check(PictureMemory.decode(firstKey, encoded) == null && PictureMemory.decode(thirdKey, "!") == null, "picture key mismatch and malformed base64 are dropped")
        println("OK LI-1 (claves, base64 y memoria de imágenes acotada)")
    }

    private fun testClipboardPolicy() {
        val policy = ClipboardPolicy()
        val text = "safe text"
        check(policy.localText(text, sensitive = true, timestampMs = 10, manual = true) == LocalClipboardDecision.Sensitive, "EN-3 refuses sensitive clipboard text")
        check(policy.localText(null, sensitive = false, timestampMs = 10, manual = true) == LocalClipboardDecision.Empty, "manual clipboard request reports empty text")
        check(policy.localText("x".repeat(ClipboardPolicy.MAX_BYTES + 1), false, 10, true) == LocalClipboardDecision.TooLarge, "clipboard enforces 256 KiB")
        check(policy.localText(text, false, 100, false) == LocalClipboardDecision.Send(text, 100), "clipboard sends changed text")
        check(policy.localText(text, false, 101, false) == LocalClipboardDecision.Ignore, "clipboard deduplicates unchanged text")
        check(policy.receive("older", 100, 1000) == RemoteClipboardDecision.Ignore, "clipboard connect ignores timestamp equal to own change")
        check(policy.receive("older", 99, 1000) == RemoteClipboardDecision.Ignore, "clipboard connect ignores older timestamp")
        check(policy.receive("newer", 102, 1000) == RemoteClipboardDecision.Apply("newer"), "clipboard connect applies newer timestamp")
        check(policy.localText("newer", false, 1100, false) == LocalClipboardDecision.Ignore, "clipboard does not echo received content")
        check(policy.localText("newer", false, 3000, false) == LocalClipboardDecision.Send("newer", 3000), "clipboard does not keep stale echo suppression")
        check(policy.receive("plain", null, 3001) == RemoteClipboardDecision.Apply("plain"), "clipboard accepts unversioned clipboard packet")
        check(policy.localText("plain", false, 3002, true) == LocalClipboardDecision.Send("plain", 3002), "clipboard honors an explicit send request")
        check(policy.localText("a".repeat(ClipboardPolicy.MAX_BYTES), false, 103, true) is LocalClipboardDecision.Send, "clipboard accepts exactly 256 KiB")
        val sensitiveOwn = ClipboardPolicy()
        check(sensitiveOwn.localText("secret", true, 500, false) == LocalClipboardDecision.Sensitive, "EN-3 tracks sensitive local changes without sending them")
        check(sensitiveOwn.receive("stale", 499, 500) == RemoteClipboardDecision.Ignore, "clipboard freshness includes a sensitive local change")
        val again = ClipboardPolicy()
        check(again.localText("mine", false, 100, false) is LocalClipboardDecision.Send, "own text goes out")
        check(again.receive("mine", 150, 150) == RemoteClipboardDecision.Ignore, "reconnecting does not copy again what is already here")
        check(again.receive("other", 200, 200) is RemoteClipboardDecision.Apply, "newer text on reconnect is applied")
        check(again.receive("other", null, 300) is RemoteClipboardDecision.Apply, "a live copy is always applied")
        val emptied = ClipboardPolicy()
        for ((label, now) in listOf("empty" to { emptied.localText(null, false, 200, false) }, "sensitive" to { emptied.localText("clave", true, 500, false) })) {
            val at = if (label == "empty") 100L else 400L
            check(emptied.localText("mine-$label", false, at, false) is LocalClipboardDecision.Send, "own text goes out before $label")
            now()
            check(emptied.receive("mine-$label", at + 200, at + 200) is RemoteClipboardDecision.Apply, "what is no longer here is copied again ($label)")
        }
        val crossed = ClipboardPolicy()
        crossed.receive("x", null, 50)
        crossed.localText("y", false, 100, false)
        crossed.localText(null, false, 200, false)
        check(crossed.receive("y", 300, 300) is RemoteClipboardDecision.Apply, "emptying is not the echo of an older copy")
        val back = ClipboardPolicy()
        check(back.localText("uno", false, 100, false) is LocalClipboardDecision.Send && back.receive("dos", 200, 200) is RemoteClipboardDecision.Apply, "one goes, another comes")
        check(back.localText("uno", false, 5000, false) is LocalClipboardDecision.Send, "copying the first one again replaces what the PC has")
        println("OK EN-3 (portapapeles: sensible, eco, frescura y límites)")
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
                onBytes = { _, _ -> gotBytes.set(true) },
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

    private fun testSnapshotState() {
        val state = SnapshotState()
        state.hosts(listOf("192.0.2.1"))
        state.devices("""{"event":"devices","devices":[{"id":"phone","paired":true,"online":true},{"id":"off","paired":true,"online":false}]}""")
        state.packet("phone", JsonObj().put("type", "kdeconnect.battery").put("body", JsonObj().put("level", 72)))
        state.packet("phone", JsonObj().put("type", "aesy.theme").put("body", JsonObj().put("accent", 123)))
        for (n in 1L..45L) state.transfer("""{"event":"transfer","no":$n,"state":"done"}""")
        val events = Json.parseObj(state.snapshotJson())?.arr("events")?.items.orEmpty()
        check(events.size == 45, "snapshot has devices, hosts, ringing, two packets, and only 40 transfers")
        check((events[0] as JsonObj).str("event") == "devices", "snapshot starts with devices")
        check((events[1] as JsonObj).str("event") == "hosts", "snapshot includes manual hosts second")
        check((events[2] as JsonObj).let { it.str("event") == "ringing" && it.bool("on") == false }, "snapshot tells whether this phone rings")
        check((events[3] as JsonObj).obj("packet")?.str("type") == "kdeconnect.battery", "battery packet follows devices")
        check((events[4] as JsonObj).obj("packet")?.str("type") == "aesy.theme", "theme packet follows battery")
        check((events[5] as JsonObj).long("no") == 6L && (events.last() as JsonObj).long("no") == 45L, "snapshot keeps latest 40 transfers")
        state.devices("""{"event":"devices","devices":[{"id":"phone","paired":true,"online":false}]}""")
        check(!state.snapshotJson().contains("kdeconnect.battery") && !state.snapshotJson().contains("aesy.theme"), "disconnect forgets battery and theme")
        state.ringing(true, "pc")
        state.packet("phone", JsonObj().put("type", "aesy.ringing").put("body", JsonObj().put("on", false)))
        check(state.snapshotJson().contains("""{"event":"ringing","on":true,"by":"pc"}"""), "what this phone does is not mixed with what the PC tells")
        for (link in 1..2) state.devices("""{"event":"devices","devices":[{"id":"phone","paired":true,"online":true,"link":$link}]}""").also {
            check(!state.snapshotJson().contains("kdeconnect.battery"), "another connection starts from nothing")
            state.packet("phone", JsonObj().put("type", "kdeconnect.battery").put("body", JsonObj().put("level", 72)))
        }
        println("OK snapshot (orden, paquetes conectados, transfers acotadas y limpieza al desconectar)")
    }

    private fun testManualHosts() {
        val hosts = ManualHosts()
        for (n in 1..16) check(hosts.update("192.0.2.$n", true), "host below limit accepted")
        check(!hosts.update("192.0.2.17", true), "host cap is 16")
        check(hosts.update("192.0.2.1", false) && hosts.all().size == 15, "on false removes host")
        check(hosts.update("192.0.2.17", true), "removed slot is reusable")
        check(!hosts.update("999.0.2.1", true), "invalid IPv4 refused")
        println("OK hosts (tope 16, alta, baja y dirección inválida)")
    }

    private fun testPluginContracts() {
        val sends = PluginContracts.SENDS.toSet()
        val accepts = PluginContracts.ACCEPTS.toSet()
        check(sends.size == PluginContracts.SENDS.size, "plugin send capabilities are unique")
        check(accepts.size == PluginContracts.ACCEPTS.size, "plugin receive capabilities are unique")
        for (type in listOf(
            "kdeconnect.mpris.request", "kdeconnect.systemvolume.request", "kdeconnect.ping",
            "kdeconnect.findmyphone.request", "kdeconnect.share.request", "kdeconnect.mousepad.request",
            "aesy.ringing", "aesy.picture", "aesy.picture.request", "aesy.turn", "aesy.folder", "aesy.folder.request",
        )) check(type in sends, "plugin sends $type")
        for (type in listOf("kdeconnect.mpris", "kdeconnect.systemvolume", "aesy.theme", "aesy.ring", "aesy.ringing", "aesy.picture", "aesy.picture.request", "aesy.turn.request", "aesy.folder", "aesy.folder.request")) {
            check(type in accepts, "plugin accepts $type")
        }
        check("kdeconnect.share.request" in sends && "kdeconnect.clipboard" in sends, "share text/link and clipboard can be sent")
        println("OK PE-2 (capacidades anunciadas cubren paquetes emitidos y atendidos)")
    }

    private fun why(run: () -> Unit): String? = try { run(); null } catch (e: TransferException) { e.why }

    private fun testSharedFolders() {
        for (ok in listOf("Fotos", "día 1", "a b.jpg", "x".repeat(200), "ñ".repeat(100), "\uD83D\uDE00")) check(FilesCore.isOpenName(ok), "CA-3: open name $ok")
        for (bad in listOf("..", ".", "", "a/b", "/etc", "a\\b", ".ssh", "a\u0000b", "a\nb", "a\u007Fb", "a\u0085b", "a\u061Cb", "a\u200Fb", "a\u202Eb", "a\u2066b", "a\uD800b", "x".repeat(201), "ñ".repeat(101))) {
            check(!FilesCore.isOpenName(bad), "CA-3: rejected name ${bad.take(20)}")
            check(FilesCore.parts(JsonArray(mutableListOf(JsonStr("Fotos"), JsonStr(bad)))) == null, "CA-3: a bad part rejects the whole path")
        }
        check(FilesCore.parts(JsonArray()) == emptyList<String>(), "CA-3: empty path")
        check(FilesCore.parts(JsonArray(MutableList(17) { JsonStr("a") }))?.size == 17 && FilesCore.parts(JsonArray(MutableList(18) { JsonStr("a") })) == null, "CA-3: at most 17 parts")
        check(FilesCore.parts(JsonStr("Fotos")) == null && FilesCore.parts(JsonArray(mutableListOf(JsonNum("1")))) == null, "CA-3: only a list of names")

        val (sorted, cut) = FilesCore.arrange(listOf(FolderEntry("viejo", 1, 1), FolderEntry("b"), FolderEntry("nuevo", 1, 2), FolderEntry("a", modified = 9), FolderEntry("igual", 0, 1)))
        check(sorted.map { it.name } == listOf("a", "b", "nuevo", "igual", "viejo") && !cut, "folders by name, files by date")
        check(FilesCore.arrange(listOf(FolderEntry("\uD83D\uDE00"), FolderEntry("\uFF21"))).first.map { it.name } == listOf("\uFF21", "\uD83D\uDE00"), "names by UTF-8 bytes, like Blood")
        val (most, more) = FilesCore.arrange(List(1005) { FolderEntry("f$it", 1, it.toLong()) })
        check(more && most.size == 1000 && most.first().name == "f1004" && most.last().name == "f5", "LI-1: the newest 1000 stay")
        check(FilesCore.shareName("x", listOf()) == "x" && FilesCore.shareName("x", listOf("x", "x (2)")) == "x (3)", "CA-2: repeated names are numbered")
        println("OK CA-3 (nombres, orden, corte y nombres de compartidas)")

        var usual = 0
        check(why { FilesCore.land<String>(listOf("Fotos"), { null as String? }, { usual++; "Descargas" }) } == "io" && usual == 0, "CA-5: aesyInto never falls back to Downloads")
        check(why { FilesCore.land<String>(emptyList(), { it.firstOrNull() }, { usual++; "Descargas" }) } == "io" && usual == 0, "CA-5: nor when the destination is not understood")
        check(FilesCore.land(null, { "compartida" }, { "Descargas" }) == "Descargas", "CA-5: without aesyInto it goes to Downloads")
        println("OK CA-5 (lo que iba a una compartida no cae en Descargas)")

        val on = setOf("pc")
        check(!FilesCore.mustCut("pc", true, on, on) && !FilesCore.mustCut("pc", false, on, emptySet()), "CA-1: allowed goes on")
        check(FilesCore.mustCut("pc", true, on, emptySet()) && FilesCore.mustCut("pc", true, emptySet(), on) && FilesCore.mustCut("pc", false, emptySet(), on), "CA-1: turning off browse or files cuts")
        println("OK CA-1 (decisión de cortar al apagar browse)")

        val asks = AskGate()
        check(asks.list("pc", 0) && !asks.list("pc", 0) && asks.list("otra", 0), "LI-1: one listing waiting per device")
        asks.listStarted("pc")
        for (i in 1..7) { check(asks.list("pc", i.toLong()), "LI-1: listing $i"); asks.listStarted("pc") }
        check(!asks.list("pc", 999) && asks.list("pc", 1000), "LI-1: 8 listings per second")
        println("OK LI-1 (límites de pedidos de carpetas)")

        val list = { n: Int, name: String -> JsonArray(MutableList(n) { JsonStr(name) }) }
        check(FilesCore.names(list(1000, "a"))?.size == 1000 && FilesCore.names(list(1001, "a")) == null && FilesCore.names(list(0, "a")) == null, "CA-6: 1 to 1000 names")
        check(FilesCore.names(list(1, "..")) == null && FilesCore.names(JsonStr("a")) == null, "CA-3: names are names")
        println("OK CA-6 (nombres de un pedido)")

        val dirs = listOf("Viaje" to true, "nota" to false)
        check(FilesCore.folderSlot("Viaje", dirs) == ("Viaje" to true) && FilesCore.folderSlot("otra", dirs) == ("otra" to false), "CA-5: same folder or a new one")
        check(FilesCore.folderSlot("viaje", dirs) == ("viaje (2)" to false) && FilesCore.folderSlot("viaje", dirs + ("viaje (2)" to true), mine = "viaje (2)") == ("viaje (2)" to true), "CA-5: Viaje and viaje never mix")
        check(FilesCore.folderSlot("Nota", dirs) == ("Nota (2)" to false) && FilesCore.folderSlot("nota", dirs) == ("nota (2)" to false), "CA-5: nor land on a file")

        // Con `Viaje` ya en el teléfono, `viaje` y `viaje (2)` llegan a carpetas distintas, en cualquier orden.
        for (order in listOf(listOf("viaje", "viaje (2)"), listOf("viaje (2)", "viaje"))) {
            val disk = mutableListOf("Viaje" to true)
            val given = HashMap<String, String>()
            fun land(wanted: String): String {
                val (name, there) = FilesCore.folderSlot(wanted, disk, given[wanted], given.filterKeys { it != wanted }.values)
                if (name != wanted) given[wanted] = name
                if (!there) disk.add(name to true)
                return name
            }
            val first = order.map(::land)
            check(first.toSet().size == 2 && "Viaje" !in first, "CA-5: three names, three folders ($first)")
            check(order.map(::land) == first && land("Viaje") == "Viaje" && disk.size == 3, "CA-5: and the same ones next time ($disk)")
        }

        var aborted = 0
        FilesCore.keep({ 1 }, { aborted++ }) { throw IllegalStateException("notify") }
        check(aborted == 0, "AR-2: a failure after saving does not delete the file")
        check(runCatching { FilesCore.keep<Int>({ throw IllegalStateException("save") }, { aborted++ }) {} }.isFailure && aborted == 1, "AR-2: a failed save is discarded")
        check(runCatching { FilesCore.keep<Int>({ settled -> settled(); throw IllegalStateException("close") }, { aborted++ }) {} }.isFailure && aborted == 1, "AR-2: closing the connection cannot delete a saved file")

        val queue0 = ArrayDeque(listOf("propio", "pedido 1", "pedido 2"))
        FilesCore.addOwn(queue0, listOf("otro")) { it.startsWith("pedido") }
        check(queue0.toList() == listOf("propio", "otro", "pedido 1", "pedido 2"), "CA-6: own sends go before what the other side asked")

        val long = List(16) { "x".repeat(200) }
        val hostile = FilesCore.askedFor(long, List(1000) { "n$it" })
        check(FilesCore.fit(hostile, FilesCore.MAX_ASKED_BYTES).size in 1..700, "LI-1: the queue is capped by bytes")
        check(FilesCore.askedFor(listOf("Fotos", "DCIM", "Camera"), List(10_000) { "IMG_20261231_$it.jpg" }.take(1000)).let { FilesCore.fit(it, FilesCore.MAX_ASKED_BYTES / 10).size == 1000 }, "LI-1: 10000 ordinary files fit")
        val tight = FilesCore.unfold(FilesCore.askedFor(long.take(14), listOf("d"))[0], List(20) { FolderEntry("f$it", 1) }, 100, 20_000)
        check(tight.second == "busy" && tight.first.size in 1..4, "LI-1: unfolding obeys the byte cap (${tight.first.size})")

        val many = FilesCore.askedFor(listOf("Fotos"), List(5000) { "a$it" }) + FilesCore.askedFor(listOf("Fotos", "sub"), listOf("b"))
        val said = FilesCore.notices(many.map { "pc" to it })
        check(said.map { it.second.asked } == listOf(listOf("Fotos", "a0"), listOf("Fotos", "sub", "b")) && many.all { it.told.get() }, "CA-2: one notice per folder, not per file")

        val named = FilesCore.askedFor(listOf("Fotos", "DCIM"), listOf("a.jpg", "Viaje", "no-está")) + FilesCore.askedFor(listOf("Fotos"), listOf("a.jpg"))
        val rows = listOf(FolderEntry("a.jpg", 7, 9, "id:a"), FolderEntry("Viaje", id = "id:viaje"), FolderEntry("a.jpg", 1, 1, "id:otra"))
        val before = named.sumOf { it.bytes }
        FilesCore.resolve(named, listOf("Fotos", "DCIM"), rows)
        check(named.sumOf { it.bytes } == before + named.sumOf { it.entry?.id.orEmpty().toByteArray().size }, "LI-1: the provider id counts too")
        check(named.map { it.entry?.id } == listOf("id:a", "id:viaje", null, null) && named.map { it.missing } == listOf(false, false, true, false), "CA-4: one listing resolves every name asked from that folder")
        check(FilesCore.unfold(named[1], rows, 10).first.map { it.entry?.id }.toSet() == setOf("id:a", "id:viaje", "id:otra"), "CA-4: what unfolds carries the provider's identifier")

        val (top, other) = FilesCore.askedFor(listOf("Fotos"), listOf("Viaje", "a.jpg"))
        check(top.path == listOf("Fotos", "Viaje") && top.asked == top.path && top.folder == "" && other.told !== top.told, "CA-6: one notice per asked name")
        val inside = listOf(FolderEntry("b.jpg", 1), FolderEntry(".oculto", 1), FolderEntry("día"), FolderEntry("a/b", 1), FolderEntry("a.jpg", 1))
        val (found, whole) = FilesCore.unfold(top, inside, 10)
        check(whole == null && found.map { it.name } == listOf("a.jpg", "b.jpg", "día") && found.all { it.folder == "Viaje" && it.asked == top.asked && it.told === top.told }, "CA-3 CA-6: what takes the folder's place")
        check(FilesCore.unfold(found[2], listOf(FolderEntry("c", 1)), 10).first.single().let { it.folder == "Viaje/día" && it.path == listOf("Fotos", "Viaje", "día", "c") }, "CA-6: the tree is kept")
        check(FilesCore.unfold(top, inside, 2).let { it.first.size == 2 && it.second == "busy" }, "CA-6: what does not fit is said")
        val deep = Asked(List(FilesCore.MAX_PARTS) { "d" }, "", listOf("d", "d"))
        check(FilesCore.unfold(deep, listOf(FolderEntry("x", 1)), 10) == (emptyList<Asked>() to "io") && FilesCore.unfold(deep, emptyList(), 10).second == null, "CA-6: no deeper than MAX_PARTS")
        println("OK CA-6 (abrir una carpeta cuando le toca)")

        val queue = ArrayDeque(listOf(top, other))
        check(FilesCore.replaceHead(queue, top, found) && queue.toList() == found + other, "CA-6: same place in the queue")
        queue.removeAll { it.told === top.told }
        check(!FilesCore.replaceHead(queue, found[0], found) && queue.toList() == listOf(other), "CA-6: stopped while opening, nothing comes back")
        println("OK CA-6 (cortar mientras se abre)")
    }

    private fun testFilesCore() {
        // AR-1: carpetas relativas seguras y rechazo de rutas peligrosas.
        check(FilesCore.plainName("Viaje: 2026 ñ?") == "Viaje_ 2026 ñ_", "folder name as Android writes it")
        check(FilesCore.treeLabel("primary:Movies/Aesy") == "Movies/Aesy" && FilesCore.treeLabel("12AB-34CD:") == "12AB-34CD", "folder label")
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

        // El motivo que ve la persona es el verdadero: ni un disco lleno ni un permiso apagado son "el otro cortó".
        val full = object : java.io.OutputStream() {
            override fun write(b: Int) = throw java.io.IOException("write failed: ENOSPC (No space left on device)")
        }
        check(why { FilesCore.receiveStream(java.io.ByteArrayInputStream(payload), full, payload.size.toLong(), false, AtomicBoolean(false)) {} } == "full", "full disk must say full")
        val nobody = object : java.net.ServerSocket() {
            override fun accept(): Socket = throw java.net.SocketTimeoutException()
        }
        val me = makeIdentity("eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee", "SrvFile", "desktop")
        check(why { FilesCore.serveToPeer(nobody, "127.0.0.1", me, me.certificate.encoded, java.io.ByteArrayInputStream(payload), payload.size.toLong(), true, AtomicBoolean(false)) {} } == "ignored", "nobody took it must say ignored")
        println("OK motivo verdadero: disco lleno y nadie lo acepto")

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

    private fun testWebCovers() {
        fun ok(url: String) = WebCovers.accepted(url) != null
        check(ok("https://yt3.googleusercontent.com/a=w544-h544") && ok("https://i.scdn.co:443/image/x?y=1#z"), "IM-3: public https cover accepted")
        for (bad in listOf(
            "http://a.example/x", "file:///etc/passwd", "ftp://a.example/x", "javascript:1", "", "https://", "https://a.example:8443/x",
            "https://u:p@a.example/x", "https://192.168.1.1/x", "https://127.1/", "https://127.0.0.1./", "https://2130706433/", "https://[::1]/", "https://a.example/" + "x".repeat(1024),
        )) check(!ok(bad), "IM-3: cover address refused: ${bad.take(40)}")
        fun public(ip: String) = WebCovers.isPublic(java.net.InetAddress.getByName(ip))
        for (ip in listOf("8.8.8.8", "142.250.79.1", "100.63.255.255", "100.128.0.1", "172.15.0.1", "172.32.0.1", "2800:3f0:4002::1", "64:ff9b::808:808")) check(public(ip), "IM-3: $ip is public")
        for (ip in listOf(
            "0.0.0.0", "10.0.0.1", "127.0.0.1", "100.64.0.1", "100.127.255.254", "169.254.1.1", "172.16.0.1", "172.31.255.255", "192.168.1.55", "192.0.0.1", "198.18.0.1",
            "224.0.0.251", "255.255.255.255", "::1", "::", "fe80::1", "fd7a:115c:a1e0::1", "ff02::1", "::ffff:192.168.1.1", "64:ff9b::c0a8:101", "2002:c0a8:101::1", "2001::1", "2001:db8::1",
        )) check(!public(ip), "IM-3: $ip is not public")

        // Lo que contesta un servidor. `localhost` no pasaría `accepted`: acá se prueba solo la bajada.
        val seen = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = java.net.ServerSocket(0, 8, java.net.InetAddress.getLoopbackAddress())
        val piece = ByteArray(65536) { 7 }
        Thread {
            while (true) {
                val s = try { server.accept() } catch (_: Exception) { return@Thread }
                Thread {
                    try {
                        s.use {
                            val path = it.getInputStream().bufferedReader().readLine().split(' ')[1]
                            seen.add(path)
                            val out = it.getOutputStream()
                            fun head(status: String, vararg more: String) = out.write(("HTTP/1.1 $status\r\nConnection: close\r\n" + more.joinToString("") { h -> "$h\r\n" } + "\r\n").toByteArray())
                            when (path) {
                                "/ok" -> { head("200 OK", "Content-Length: 3"); out.write(byteArrayOf(1, 2, 3)) }
                                "/away" -> head("302 Found", "Location: /ok", "Content-Length: 0")
                                "/broken" -> head("500 Error", "Location: /ok", "Content-Length: 0")
                                "/gone" -> { head("404 Not Found", "Content-Length: 3"); out.write(byteArrayOf(1, 2, 3)) }
                                "/flaky" -> if (seen.count { p -> p == path } == 1) head("503 Busy") else { head("200 OK", "Content-Length: 1"); out.write(1) }
                                "/endless" -> { head("200 OK"); while (true) out.write(piece) }
                                "/slow" -> { head("200 OK", "Content-Length: 100"); while (true) { out.write(1); out.flush(); Thread.sleep(100) } }
                            }
                        }
                    } catch (_: Exception) {}
                }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; start() }
        val quick = WebCovers.client.newBuilder().callTimeout(700, TimeUnit.MILLISECONDS).build()
        fun at(path: String) = okhttp3.HttpUrl.Builder().scheme("http").host("127.0.0.1").port(server.localPort).addPathSegment(path).build()
        val cost = mutableListOf<Long>()
        fun fetch(path: String, client: okhttp3.OkHttpClient = quick) =
            try { WebCovers.read(client.newCall(okhttp3.Request.Builder().url(at(path)).build())) { cost.add(it) } } catch (_: java.io.IOException) { null }
        check(fetch("ok")?.toList() == listOf<Byte>(1, 2, 3), "IM-3: cover downloaded")
        check(fetch("away") == null && seen.count { it == "/ok" } == 1, "IM-3: redirects are not followed")
        check(WebCovers.redirect(at("away"), quick) == "/ok" && WebCovers.redirect(at("ok"), quick) == null && seen.count { it == "/ok" } == 2, "where the latest release is, without going there")
        check(WebCovers.redirect(at("silent"), quick) == null, "nobody answers: no release")
        check(WebCovers.redirect(at("broken"), quick) == null, "RE-3: an error with an address is not a redirect")
        check(fetch("gone") == null, "IM-3: an error page is not a cover")
        check(fetch("endless", WebCovers.client) == null, "IM-3: endless body is cut")
        check(cost.take(3).all { it == 65536L } && cost[3] in WebCovers.MAX_BYTES..WebCovers.MAX_BYTES + 65536, "IM-3: what was downloaded counts, useful or not")
        val began = System.nanoTime()
        check(fetch("slow") == null && System.nanoTime() - began < 3_000_000_000, "IM-3: a dripping server is cut by the total time")

        val got = java.util.Collections.synchronizedList(mutableListOf<String>())
        var keeping: (String) -> Unit = {}
        fun loader(budget: Long = WebCovers.MAX_HOUR_BYTES, vararg retry: Long) = CoverLoader(quick, HourBudget(budget) { 0 }, { 0 }, retry.toList(), { key, _ -> keeping(key); true }) { key, device -> got.add("$key:$device") }
        fun until(what: String, ok: () -> Boolean) {
            val end = System.nanoTime() + 3_000_000_000
            while (!ok() && System.nanoTime() < end) Thread.sleep(5)
            check(ok(), what)
        }
        fun asked(path: String) = synchronized(seen) { seen.count { it == path } }

        val off = loader()
        off.want("a", at("slow"), "pc"); off.want("b", at("queued"), "pc")
        until("the first one starts") { asked("/slow") == 2 }
        off.turn(false)
        off.want("c", at("after"), "pc")
        Thread.sleep(900)
        check(asked("/queued") == 0 && asked("/after") == 0 && got.isEmpty(), "IM-3: turning covers off stops the queue too")
        off.turn(true)
        off.want("b", at("ok"), "pc")
        until("back on, it downloads again") { got == listOf("b:pc") }
        off.stop()

        got.clear()
        val two = loader(WebCovers.MAX_HOUR_BYTES, 50)
        two.want("s", at("slow"), "x"); two.want("k", at("ok"), "a"); two.want("k", at("ok"), "b"); two.want("gone", at("gone"), "a")
        val before = asked("/ok")
        until("both PCs get the one download") { "k:a" in got && "k:b" in got }
        check(asked("/ok") == before + 1, "the same address is downloaded once for two PCs")
        two.want("f", at("flaky"), "a")
        until("a network failure is tried again") { "f:a" in got }
        check(asked("/flaky") == 2, "retried once")
        until("a missing page is asked once") { asked("/gone") == 2 }
        Thread.sleep(50)
        two.want("gone", at("gone"), "a")
        two.want("last", at("ok"), "a")
        until("others go on") { "last:a" in got }
        check(asked("/gone") == 2, "what is not a cover is not asked again and again")
        two.stop()

        got.clear()
        val late = loader()
        val once = asked("/ok")
        // Mientras se prepara, la pide otra PC: es la misma bajada.
        keeping = { late.want(it, at("ok"), "b") }
        late.want("m", at("ok"), "a")
        until("a PC that asks while it is being prepared gets it too") { got.toSet() == setOf("m:a", "m:b") }
        keeping = { late.turn(false) }
        late.want("n", at("ok"), "a")
        until("the second one is downloaded") { asked("/ok") == once + 2 }
        Thread.sleep(100)
        check(got.size == 2, "IM-3: turned off while preparing, nobody gets it")
        keeping = {}
        late.turn(true)
        late.want("s", at("slow"), "a")
        for (i in 0 until 50) late.want("q$i", at("ok"), "a")
        check(late.queued() <= 8, "dropped covers do not stay queued")
        late.stop()

        got.clear()
        val poor = loader(WebCovers.MAX_READ + 65535)
        poor.want("1", at("ok"), "a"); poor.want("2", at("last"), "a")
        until("the first one fits") { got.size == 1 }
        Thread.sleep(100)
        check(asked("/last") == 0, "IM-3: the hourly limit is never crossed")
        poor.stop()
        var now = 0L
        val budget = HourBudget(10) { now }
        budget.add(9)
        check(budget.fits(1).also { budget.add(9) } && !budget.fits(2), "budget counts")
        now = HourBudget.HOUR_MS + 1
        check(budget.fits(10), "budget starts again after an hour")
        server.close()

        val offered = OfferedPictures()
        offered.add("pc", "player", "cover", 16)
        for (i in 0 until 200) offered.add("pc", "notice", "n$i", 128)
        check(offered.has("pc", "player", "cover") && offered.has("pc", "notice", "n199") && offered.has("pc", "notice", "n72") && !offered.has("pc", "notice", "n71"), "many notices do not take the cover away")
        check(!offered.has("other", "player", "cover"), "offered to one PC only")

        val covers = PictureMemory(1, 10, byContent = false)
        val key = PictureMemory.keyOf("https://a.example/x".toByteArray())
        check(covers.put(key, byteArrayOf(1)) && covers.get(key)?.size == 1 && !covers.put("x", byteArrayOf(1)), "cover kept by its address")
        println("OK IM-3 (carátulas de internet: dirección, red pública, redirección, tamaño y tiempo)")
    }

    private fun testQuarterTurn() {
        check(quarterTurn(-1, null) == null && quarterTurn(-1, 90) == 90, "flat phone keeps the last turn")
        check(listOf(0, 44, 46, 90, 180, 271, 315, 359).map { quarterTurn(it, null) } == listOf(0, 0, 90, 90, 180, 270, 0, 0), "first reading goes to the nearest quarter")
        check(quarterTurn(50, 0) == 0 && quarterTurn(61, 0) == 90 && quarterTurn(40, 90) == 90 && quarterTurn(29, 90) == 0, "diagonal does not flicker")
        check(quarterTurn(305, 0) == 0 && quarterTurn(299, 0) == 270 && quarterTurn(329, 270) == 270 && quarterTurn(331, 270) == 0 && quarterTurn(180, 0) == 180, "wraps around zero")
        println("OK giro del teléfono")
    }

    @JvmStatic
    fun main(args: Array<String>) {
        check(args.isNotEmpty(), "usage: LoopbackTest <path-to-libaesy.so>")
        Core.loadPath(args[0])
        testSnapshotState()
        testManualHosts()
        testPluginContracts()
        testFilesCore()
        testSharedFolders()
        testIdentityTooLong()
        testNoClientCertRejected()
        testHandshakeTimeout()
        testPairingFromBothSides()
        testEngineFilePacketsBothDirections()
        testNotificationPolicy()
        testMediaPolicy()
        testClipboardPolicy()
        testPairingBell()
        testRingVolumePolicy()
        testRemotePlayers()
        testPictureMemory()
        testWebCovers()
        testQuarterTurn()
        testFileTlsCommitAndCancel()
        testMutualTlsAndPinning()
        println("OK TODAS LAS PRUEBAS PASARON")
    }
}
