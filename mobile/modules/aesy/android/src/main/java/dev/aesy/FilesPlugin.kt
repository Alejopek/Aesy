package dev.aesy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import dev.aesy.module.R
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class FilesPlugin(
    private val context: Context,
    private val identity: IdentityMaterial,
    private val channelOf: (String) -> EngineChannel?,
    private val emitEvent: (String) -> Unit,
    private val sendPacket: (String, JsonObj, wanted: () -> Boolean) -> Boolean,
    private val useLocalNetwork: (Socket, InetAddress) -> Unit,
) : FeaturePlugin {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val wake = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Aesy:Files")
    private val wifiLock = context.applicationContext.getSystemService(WifiManager::class.java)
        ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Aesy:FilesWifi")

    private val nextNo = AtomicLong(1)
    private val activeCount = AtomicInteger(0)
    /** Solo para avisar al instante: quien decide es `core`. */
    @Volatile private var allowed: Set<String> = emptySet()
    @Volatile private var browsing: Set<String> = emptySet()
    /** Que cambiar un permiso y encolar no se crucen. */
    private val permits = Any()
    private val active = ConcurrentHashMap<Long, ActiveTransfer>()
    private val queues = ConcurrentHashMap<String, ArrayDeque<SendJob>>()
    private val sendingDevice = ConcurrentHashMap.newKeySet<String>()
    private val receiveCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val lastNotification = ConcurrentHashMap<Long, AtomicLong>()
    /** Un archivo vacío no abre conexión, y crearlo recorre carpetas: ni en el hilo del motor ni sin tope (LI-1). */
    private val empties = ThreadPoolExecutor(1, 1, 0L, TimeUnit.SECONDS, LinkedBlockingQueue(MAX_EMPTIES)) { Thread(it, "aesy-empty").apply { isDaemon = true } }

    private class ActiveTransfer(
        val no: Long,
        val deviceId: String,
        val name: String,
        val incoming: Boolean,
        /** La compartida de la que sale o a la que va, si es una. */
        val share: String? = null,
        /** Sale porque lo pidió el otro equipo. */
        val asked: Boolean = false,
        val cancelled: AtomicBoolean = AtomicBoolean(false),
        val source: Closeable? = null,
        @Volatile var socket: Socket? = null,
        @Volatile var serverSocket: ServerSocket? = null,
    ) {
        fun attach(socket: Socket?) {
            this.socket = socket
            if (socket != null && cancelled.get()) FilesCore.closeSocket(socket, clean = false)
        }
    }

    data class OpenedShare(
        val descriptor: AssetFileDescriptor,
        val name: String,
        val size: Long?,
        val lastModified: Long?,
        /** La carpeta compartida del otro donde tiene que quedar. */
        val into: List<String>? = null,
        /** La subcarpeta en la que cae allá. */
        val folder: String = "",
    )

    /** Algo ya abierto, o algo que pidió el otro y todavía no se abrió. */
    private class SendJob(val deviceId: String, val file: OpenedShare?, val asked: Asked? = null)

    /** Lo que salió bien con un equipo, en un sentido: una sola notificación. */
    private class Tally {
        var count = 0
        var name = ""
        var elsewhere = false
        var shown = false
        var waiting = false
    }

    private val tallies = HashMap<String, Tally>()
    private val main = Handler(Looper.getMainLooper())

    init {
        val ch = NotificationChannel(
            CHANNEL_FILES,
            context.getString(R.string.aesy_channel_files),
            NotificationManager.IMPORTANCE_LOW,
        )
        nm.createNotificationChannel(ch)
        wake.setReferenceCounted(false)
        wifiLock?.setReferenceCounted(false)
        instance = this
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        if (packet.str("type") != "kdeconnect.share.request") return
        val body = packet.obj("body") ?: return
        val name = body.str("filename") ?: return
        val folder = body.str("aesyFolder") ?: ""
        if (!FilesCore.isSafeFolder(folder)) return
        // Un destino que no se entiende queda vacío, y eso falla: no se cambia por Descargas.
        val into = body["aesyInto"]?.let { FilesCore.parts(it).orEmpty() }
        val sum = body.bool("aesySum") == true
        val payloadInfo = packet.obj("payloadTransferInfo")
        val port = payloadInfo?.long("port")?.toInt()
        val sizeRaw = packet.long("payloadSize")
        val size = if (sizeRaw != null && sizeRaw >= 0) sizeRaw else null

        if (port == null) {
            try {
                empties.execute { saveEmptyFile(deviceId, name, folder, into) }
            } catch (_: RejectedExecutionException) {
                emit(nextNo.getAndIncrement(), deviceId, name, true, 0, 0, "failed", "busy")
            }
            return
        }
        val channel = channelOf(deviceId) ?: return
        val no = nextNo.getAndIncrement()
        val count = receiveCounts.getOrPut(deviceId) { AtomicInteger() }
        if (count.incrementAndGet() > MAX_RECEIVES_PER_DEVICE) {
            count.decrementAndGet()
            emit(no, deviceId, name, true, 0, size, "failed", "busy")
            return
        }
        val tr = ActiveTransfer(no, deviceId, name, incoming = true, share = into?.let { it.firstOrNull().orEmpty() })
        active[no] = tr
        acquireLocks()

        Thread({
            var target: SavedTarget? = null
            try {
                FilesCore.keep(save = { settled ->
                    target = createTarget(name, folder, into)
                    emit(no, deviceId, name, true, 0, size, "active", null)
                    notifyProgressThrottled(no, name, true, 0, size)
                    val saved = checkNotNull(target)
                    saved.openOutput().use { out ->
                        FilesCore.receiveFromPeer(
                            host = channel.host,
                            port = port,
                            identity = identity,
                            pinnedCert = channel.certificate,
                            expectedSize = size,
                            expectSum = sum,
                            output = out,
                            cancelled = tr.cancelled,
                            onSocket = tr::attach,
                            prepare = useLocalNetwork,
                            onVerified = {
                                out.close()
                                saved.commit()
                                settled()
                            },
                            onProgress = { bytes ->
                                emit(no, deviceId, name, true, bytes, size, "active", null)
                                notifyProgressThrottled(no, name, true, bytes, size)
                            },
                        )
                    }
                }, abort = { target?.abort() }) { done ->
                    emit(no, deviceId, name, true, done, size ?: done, "done", null)
                    notifyDone(no, deviceId, name, true, elsewhere = target?.elsewhere == true)
                }
            } catch (e: TransferException) {
                emit(no, deviceId, name, true, 0, size, "failed", e.why)
                notifyDone(no, deviceId, name, true, e.why)
            } catch (_: Exception) {
                emit(no, deviceId, name, true, 0, size, "failed", "closed")
                notifyDone(no, deviceId, name, true, "closed")
            } finally {
                active.remove(no)
                lastNotification.remove(no)
                count.decrementAndGet()
                releaseLocks()
            }
        }, "aesy-rx-$no").apply { isDaemon = true; start() }
    }

    fun enqueueOpenedSend(deviceId: String, files: List<OpenedShare>): String? {
        if (files.isEmpty()) return "io"
        val why = enqueue(deviceId, asked = false) { q -> FilesCore.addOwn(q, files.map { SendJob(deviceId, it) }) { it.asked != null } }
        if (why != null) {
            for (file in files) try { file.descriptor.close() } catch (_: IOException) {}
            emit(nextNo.getAndIncrement(), deviceId, files.first().name, false, 0, null, "failed", why)
            return why
        }
        pumpQueue(deviceId)
        return null
    }

    fun enqueueAsked(deviceId: String, items: List<Asked>) {
        var left = emptyList<Asked>()
        val why = enqueue(deviceId, asked = true) { q ->
            val (count, bytes) = waiting(q)
            val fits = FilesCore.fit(items.take((FilesCore.MAX_ASKED - count).coerceAtLeast(0)), FilesCore.MAX_ASKED_BYTES - bytes)
            for (item in fits) q.addLast(SendJob(deviceId, null, item))
            left = items.drop(fits.size)
        }
        if (why != null) return emit(nextNo.getAndIncrement(), deviceId, items.first().name, false, 0, null, "failed", why)
        for (item in left) snag(deviceId, item, "busy")
        pumpQueue(deviceId)
    }

    /** Cuántas cosas pedidas esperan, y cuánto pesan. */
    private fun waiting(q: ArrayDeque<SendJob>): Pair<Int, Long> {
        val asked = q.mapNotNull { it.asked }
        return asked.size to asked.sumOf { it.bytes }
    }

    /** `null` si entró; si no, por qué. */
    private fun enqueue(deviceId: String, asked: Boolean, add: (ArrayDeque<SendJob>) -> Unit): String? {
        val online = channelOf(deviceId) != null
        // `channelOf` espera al motor, que es quien cambia los permisos: nunca adentro de `permits`.
        return synchronized(permits) {
            val refused = if (!online) "offline" else if (FilesCore.mustCut(deviceId, asked, allowed, browsing)) "denied" else null
            if (refused == null) {
                val q = queues.getOrPut(deviceId) { ArrayDeque() }
                synchronized(q) { add(q) }
            }
            refused
        }
    }

    fun send(deviceId: String, packet: JsonObj): Boolean = sendPacket(deviceId, packet) { true }

    /** Una vez por cada nombre pedido, aunque fallen cien de adentro. */
    private fun snag(deviceId: String, item: Asked, why: String) {
        if (!item.told.getAndSet(true)) send(deviceId, FilesCore.folderReply(item.asked, why))
    }

    private fun pumpQueue(deviceId: String) {
        if (!sendingDevice.add(deviceId)) return
        Thread({
            // Abrir carpetas también tiene que seguir con la pantalla apagada.
            acquireLocks()
            try {
                while (true) {
                    val q = queues[deviceId] ?: break
                    // Lo pedido queda primero mientras se abre: si lo cortan, ya no está y lo abierto se descarta.
                    val job = synchronized(q) { q.firstOrNull()?.also { if (it.asked == null) q.removeFirst() } } ?: break
                    if (job.asked == null) sendOne(job, job.file!!) else openAsked(q, job, job.asked)
                }
            } finally {
                releaseLocks()
                sendingDevice.remove(deviceId)
                val q = queues[deviceId]
                val more = q != null && synchronized(q) { q.isNotEmpty() }
                if (more) pumpQueue(deviceId)
            }
        }, "aesy-txq-${deviceId.take(6)}").apply { isDaemon = true; start() }
    }

    private fun claim(q: ArrayDeque<SendJob>, job: SendJob): Boolean = synchronized(q) { FilesCore.replaceHead(q, job, emptyList()) }

    /**
     * CA-4: lo nombrado por el otro se busca desde la compartida, nombre por nombre; lo de adentro se abre con el identificador
     * que dio el proveedor al listarlo. Una carpeta se cambia por lo que hay adentro.
     */
    private fun openAsked(q: ArrayDeque<SendJob>, job: SendJob, item: Asked) {
        fun fail(why: String) { if (claim(q, job)) snag(job.deviceId, item, why) }
        val file = try {
            if (job.deviceId !in browsing) { claim(q, job); return }
            // Una compartida entera es lo único que se busca por su nombre.
            val whole = item.path.size == 1
            if (!whole && item.entry == null && !item.missing) {
                val parent = item.path.dropLast(1)
                // Lo que se pida mientras se busca y se lista puede no estar en esta lista: se resuelve con la suya.
                val waiting = synchronized(q) { q.mapNotNull { it.asked } }
                val dir = Shares.find(context, parent)?.takeIf { it.dir } ?: return fail("gone")
                val rows = Shares.entries(context, dir.uri).first
                synchronized(q) { FilesCore.resolve(waiting, parent, rows) }
            }
            val entry = item.entry
            val uri = if (whole) Shares.find(context, item.path)?.uri else entry?.let { Shares.document(context, item.share, it.id) }
            if (uri == null) return fail("gone")
            if (whole || entry?.size == null) {
                val (entries, more) = Shares.entries(context, uri)
                var why: String? = null
                val replaced = synchronized(q) {
                    // La carpeta que se abre deja su lugar.
                    val (count, bytes) = waiting(q)
                    val (inside, left) = FilesCore.unfold(item, entries, FilesCore.MAX_ASKED - count + 1, FilesCore.MAX_ASKED_BYTES - bytes + item.bytes)
                    why = left ?: if (more) "io" else null
                    FilesCore.replaceHead(q, job, inside.map { SendJob(job.deviceId, null, it) })
                }
                if (replaced) why?.let { snag(job.deviceId, item, it) }
                return
            }
            val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r") ?: return fail("io")
            // La fecha viaja para que el archivo llegue con la suya.
            OpenedShare(descriptor, item.name, descriptor.length.takeIf { it >= 0 }, entry?.modified?.takeIf { it > 0 }, folder = item.folder)
        } catch (_: SecurityException) {
            return fail("gone")
        } catch (_: FileNotFoundException) {
            return fail("gone")
        } catch (_: IllegalArgumentException) {
            // Así contesta el proveedor por algo que ya no está dentro del árbol.
            return fail("gone")
        } catch (_: Exception) {
            return fail("io")
        }
        sendOne(job, file) { claim(q, job) }
    }

    /** `claim` saca lo pedido de la cola, ya a la vista de quien corta; `false` si lo cortaron antes. */
    private fun sendOne(job: SendJob, file: OpenedShare, claim: () -> Boolean = { true }) {
        val channel = channelOf(job.deviceId)
        if (channel == null) {
            try { file.descriptor.close() } catch (_: IOException) {}
            if (claim()) emit(nextNo.getAndIncrement(), job.deviceId, file.name, false, 0, file.size, "failed", "offline")
            return
        }
        val no = nextNo.getAndIncrement()
        val name = file.name
        val knownSize = file.size
        var tempCache: File? = null
        var offered = false
        val share = job.asked?.share
        val tr = ActiveTransfer(no, job.deviceId, name, incoming = false, share = share, asked = job.asked != null, source = file.descriptor)
        active[no] = tr
        if (!claim()) {
            active.remove(no)
            try { file.descriptor.close() } catch (_: IOException) {}
            return
        }
        acquireLocks()
        val wanted = { !tr.cancelled.get() }
        fun offer(pkt: JsonObj) {
            if (!sendPacket(job.deviceId, pkt, wanted)) throw TransferException(if (wanted()) "denied" else "cancelled")
        }

        try {
            // CA-1, CA-2: pudo apagarse o dejar de compartirse antes de quedar a la vista de `recheckPermissions` y `unshared`.
            if (share != null && (job.deviceId !in browsing || !Shares.has(context, share))) throw TransferException("denied")
            val size: Long
            val inputStream = if (knownSize != null && knownSize >= 0L) {
                size = knownSize
                file.descriptor.createInputStream()
            } else {
                val tmp = File.createTempFile("aesy-send-", ".bin", context.cacheDir)
                tempCache = tmp
                val copied = file.descriptor.createInputStream().use { src ->
                    FileOutputStream(tmp).use { dst -> src.copyTo(dst) }
                }
                size = copied
                FileInputStream(tmp)
            }

            // La oferta también adentro: si la cortan antes de salir, el original se cierra igual.
            inputStream.use { inp ->
                if (size == 0L) {
                    val pkt = JsonObj()
                        .put("type", "kdeconnect.share.request")
                        .put("body", sendBody(file, channel.plus))
                    offer(pkt)
                    emit(no, job.deviceId, name, false, 0, 0, "done", null)
                    notifyDone(no, job.deviceId, name, false)
                    return
                }

                val server = FilesCore.bindDataPort()
                tr.serverSocket = server
                val body = sendBody(file, channel.plus)
                if (channel.plus) body.put("aesySum", true)
                file.lastModified?.let { body.put("lastModified", it) }
                val pkt = JsonObj()
                    .put("type", "kdeconnect.share.request")
                    .put("body", body)
                    .put("payloadSize", size)
                    .put("payloadTransferInfo", JsonObj().put("port", server.localPort))
                offer(pkt)
                offered = true

                emit(no, job.deviceId, name, false, 0, size, "active", null)
                notifyProgressThrottled(no, name, false, 0, size)
                val done = FilesCore.serveToPeer(
                    serverSocket = server,
                    expectedHost = channel.host,
                    identity = identity,
                    pinnedCert = channel.certificate,
                    input = inp,
                    size = size,
                    sendSum = channel.plus,
                    cancelled = tr.cancelled,
                    onSocket = tr::attach,
                    onProgress = { bytes ->
                        emit(no, job.deviceId, name, false, bytes, size, "active", null)
                        notifyProgressThrottled(no, name, false, bytes, size)
                    },
                )
                emit(no, job.deviceId, name, false, done, size, "done", null)
                notifyDone(no, job.deviceId, name, false)
            }
        } catch (e: TransferException) {
            emit(no, job.deviceId, name, false, 0, knownSize, "failed", e.why)
            notifyDone(no, job.deviceId, name, false, e.why)
        } catch (e: Exception) {
            // Cortarlo cierra el original, y eso llega acá como un error de lectura.
            val why = if (wanted()) "closed" else "cancelled"
            emit(no, job.deviceId, name, false, 0, knownSize, "failed", why)
            notifyDone(no, job.deviceId, name, false, why)
            // Sin ofrecerlo, quien lo pidió no se entera de otra forma.
            if (!offered && wanted()) job.asked?.let { snag(job.deviceId, it, if (e is java.net.BindException) "busy" else "io") }
        } finally {
            try { file.descriptor.close() } catch (_: IOException) {}
            try { tr.serverSocket?.close() } catch (_: IOException) {}
            tempCache?.delete()
            active.remove(no)
            lastNotification.remove(no)
            releaseLocks()
        }
    }

    private fun sendBody(file: OpenedShare, plus: Boolean): JsonObj = JsonObj().put("filename", file.name).apply {
        if (plus && file.folder.isNotEmpty()) put("aesyFolder", file.folder)
        file.into?.let { into -> put("aesyInto", JsonArray(into.map { JsonStr(it) }.toMutableList<JsonValue>())) }
    }

    fun cancel(transferNo: Long?, deviceId: String?): Boolean {
        var found = false
        // La cola primero: así nada pasa de ella a estar en curso sin que se lo vea.
        if (transferNo == null && deviceId != null) {
            val q = queues.remove(deviceId)
            if (q != null) synchronized(q) {
                if (q.isNotEmpty()) found = true
                closeQueued(q)
            }
        }
        for (tr in active.values) {
            val match = if (transferNo != null) tr.no == transferNo else tr.deviceId == deviceId
            if (match) {
                tr.cancelled.set(true)
                closeTransferSockets(tr)
                found = true
            }
        }
        return found
    }

    /** El otro equipo ya no quiere nada de lo que pidió. Lo que la persona manda por su cuenta sigue. */
    fun stopAsked(deviceId: String) = synchronized(permits) {
        queues[deviceId]?.let { q -> synchronized(q) { q.removeAll { it.asked != null } } }
        for (tr in active.values) {
            if (tr.deviceId == deviceId && tr.asked) {
                tr.cancelled.set(true)
                closeTransferSockets(tr)
            }
        }
    }

    fun recheckPermissions(files: Set<String>, browse: Set<String>) {
        synchronized(permits) {
            allowed = files
            browsing = browse
            cut { id, share -> FilesCore.mustCut(id, share != null, files, browse) }
        }
    }

    /** Dejó de compartirse: corta lo que salía de ella o iba a ella, y avisa lo que se había pedido de ahí. */
    fun unshared(name: String) {
        val gone = synchronized(permits) { cut { _, share -> share == name } }
        val asked = gone.mapNotNull { job -> job.asked?.let { job.deviceId to it } }
        for ((id, item) in FilesCore.notices(asked)) send(id, FilesCore.folderReply(item.asked, "gone"))
    }

    /** Lo que sacó de las colas. */
    private fun cut(drop: (deviceId: String, share: String?) -> Boolean): List<SendJob> {
        val gone = ArrayList<SendJob>()
        for (q in queues.values) synchronized(q) {
            val jobs = q.iterator()
            while (jobs.hasNext()) {
                val job = jobs.next()
                if (!drop(job.deviceId, job.asked?.share)) continue
                try { job.file?.descriptor?.close() } catch (_: IOException) {}
                jobs.remove()
                gone.add(job)
            }
        }
        for (tr in active.values) {
            if (drop(tr.deviceId, tr.share)) {
                tr.cancelled.set(true)
                closeTransferSockets(tr)
            }
        }
        return gone
    }

    override fun stop() {
        // Lo que el hilo de las carpetas esté abriendo ya no entra.
        synchronized(permits) {
            allowed = emptySet()
            browsing = emptySet()
        }
        empties.shutdownNow()
        for (tr in active.values) {
            tr.cancelled.set(true)
            closeTransferSockets(tr)
        }
        for (q in queues.values) synchronized(q) { closeQueued(q) }
        queues.clear()
        while (activeCount.get() > 0) releaseLocks()
        if (instance === this) instance = null
    }

    private fun saveEmptyFile(deviceId: String, name: String, folder: String, into: List<String>?) {
        val no = nextNo.getAndIncrement()
        var target: SavedTarget? = null
        try {
            if (into != null && deviceId !in browsing) throw TransferException("denied")
            FilesCore.keep(save = {
                val made = createTarget(name, folder, into).also { target = it }
                made.openOutput().close()
                made.commit()
                made
            }, abort = { target?.abort() }) { made ->
                emit(no, deviceId, name, true, 0, 0, "done", null)
                notifyDone(no, deviceId, name, true, elsewhere = made.elsewhere)
            }
        } catch (_: Exception) {
            emit(no, deviceId, name, true, 0, 0, "failed", "io")
        }
    }

    private fun closeTransferSockets(tr: ActiveTransfer) {
        try { tr.socket?.let { FilesCore.closeSocket(it, clean = false) } } catch (_: IOException) {}
        try { tr.serverSocket?.close() } catch (_: IOException) {}
        try { tr.source?.close() } catch (_: IOException) {}
    }

    private fun closeQuiet(socket: Socket) {
        try { FilesCore.closeSocket(socket, clean = false) } catch (_: IOException) {}
    }

    private fun closeQueued(q: ArrayDeque<SendJob>) {
        while (q.isNotEmpty()) try { q.removeFirst().file?.descriptor?.close() } catch (_: IOException) {}
    }

    private interface SavedTarget {
        fun openOutput(): OutputStream
        fun commit()
        fun abort()
        /** No se pudo usar la carpeta que eligió la persona. */
        val elsewhere: Boolean get() = false
    }

    private fun createChosen(name: String, folder: String): SavedTarget? = createIn(name, folder) { Landing.root(context) }

    /** CA-5: nada oculto, ni el nombre ni las carpetas que vengan con él. */
    private fun createShared(name: String, folder: String, into: List<String>): SavedTarget? {
        val hidden = !FilesCore.isOpenName(name) || folder.split('/').any { it.startsWith('.') }
        return if (hidden) null else createIn(name, folder) { Shares.find(context, into)?.takeIf { it.dir }?.uri }
    }

    private fun createIn(name: String, folder: String, root: () -> Uri?): SavedTarget? {
        val part = try {
            root()?.let { Landing.enter(context, it, folder) }?.let { Landing.reserve(context, it) }
        } catch (_: Exception) {
            null
        } ?: return null
        return object : SavedTarget {
            override fun openOutput(): OutputStream = context.contentResolver.openOutputStream(part) ?: throw TransferException("io")
            override fun commit() {
                if (!Landing.settle(context, part, name)) throw TransferException("io")
            }
            override fun abort() = Landing.discard(context, part)
        }
    }

    private fun createTarget(name: String, folder: String, into: List<String>?): SavedTarget =
        FilesCore.land(into, { createShared(name, folder, it) }, { createUsual(name, folder) })

    private fun createUsual(name: String, folder: String): SavedTarget {
        createChosen(name, folder)?.let { return it }
        val lost = Landing.label(context).isNotEmpty()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rel = if (folder.isEmpty()) "Download/Aesy" else "Download/Aesy/$folder"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.RELATIVE_PATH, rel)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw TransferException("io")
            return object : SavedTarget {
                override val elsewhere = lost
                override fun openOutput(): OutputStream =
                    resolver.openOutputStream(uri) ?: throw TransferException("io")
                override fun commit() {
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                }
                override fun abort() {
                    try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                }
            }
        } else {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            val dir = if (folder.isEmpty()) File(base, "Aesy") else File(File(base, "Aesy"), folder)
            dir.mkdirs()
            var target = File(dir, name)
            var idx = 1
            val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            while (target.exists() && idx < 1000) {
                target = File(dir, "${name.substring(0, dot)} ($idx)${name.substring(dot)}")
                idx++
            }
            if (!target.createNewFile()) throw TransferException("io")
            return object : SavedTarget {
                override val elsewhere = lost
                override fun openOutput(): OutputStream = FileOutputStream(target)
                override fun commit() {}
                override fun abort() { target.delete() }
            }
        }
    }

    private fun emit(no: Long, deviceId: String, name: String, incoming: Boolean, done: Long, total: Long?, state: String, why: String?) {
        val left = queues[deviceId]?.let { synchronized(it) { it.size } } ?: 0
        emitEvent(TransferProgress(no, deviceId, name, incoming, done, total, left, state, why).toEventJson())
    }

    private fun notifyProgress(no: Long, name: String, incoming: Boolean, done: Long, total: Long?) {
        val cancelIntent = PendingIntent.getBroadcast(
            context,
            no.toInt(),
            Intent(context, CancelTransferReceiver::class.java).putExtra("transfer", no),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = context.getString(if (incoming) R.string.aesy_transfer_receiving else R.string.aesy_transfer_sending, name)
        val b = Notification.Builder(context, CHANNEL_FILES)
            .setSmallIcon(if (incoming) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_upload)
            .setContentTitle(title)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.aesy_transfer_cancel), cancelIntent).build())
        if (total != null && total > 0) {
            b.setProgress(100, ((done * 100) / total).toInt().coerceIn(0, 100), false)
        } else {
            b.setProgress(0, 0, true)
        }
        nm.notify(NOTIF_BASE + no.toInt(), b.build())
    }

    private fun notifyProgressThrottled(no: Long, name: String, incoming: Boolean, done: Long, total: Long?) {
        val stamp = System.currentTimeMillis()
        val last = lastNotification.getOrPut(no) { AtomicLong(0) }
        wake.acquire(WAKE_TIMEOUT_MS)
        if (stamp - last.get() >= NOTIFICATION_INTERVAL_MS) {
            last.set(stamp)
            notifyProgress(no, name, incoming, done, total)
        }
    }

    private fun notifyDone(no: Long, deviceId: String, name: String, incoming: Boolean, why: String? = null, elsewhere: Boolean = false) {
        if (why == null) {
            nm.cancel(NOTIF_BASE + no.toInt())
            return tally(deviceId, name, incoming, elsewhere)
        }
        // Lo que la persona puede arreglar; el resto se ve en la app.
        val hint = when (why) {
            "denied" -> R.string.aesy_share_off
            "ignored" -> R.string.aesy_transfer_ignored
            "full" -> R.string.aesy_transfer_full
            else -> null
        }
        val note = Notification.Builder(context, CHANNEL_FILES)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(context.getString(R.string.aesy_transfer_failed, name))
            .setContentText(hint?.let(context::getString))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_BASE + no.toInt(), note)
    }

    /** Se publica como mucho dos veces por segundo: Android descarta lo que llega más seguido, y el último tiene que verse. */
    private fun tally(deviceId: String, name: String, incoming: Boolean, elsewhere: Boolean) = synchronized(tallies) {
        val tag = "$deviceId:$incoming"
        val t = tallies.getOrPut(tag) { Tally() }
        // Si la persona la descartó, se cuenta de nuevo.
        if (t.shown && nm.activeNotifications.none { it.tag == tag }) {
            t.count = 0
            t.elsewhere = false
            t.shown = false
        }
        t.count++
        t.name = name
        t.elsewhere = t.elsewhere || elsewhere
        if (!t.waiting) {
            t.waiting = true
            main.postDelayed({ summarize(tag, t, incoming) }, NOTIFICATION_INTERVAL_MS)
        }
    }

    private fun summarize(tag: String, t: Tally, incoming: Boolean) = synchronized(tallies) {
        t.waiting = false
        t.shown = true
        val plural = if (incoming) R.plurals.aesy_transfer_received else R.plurals.aesy_transfer_sent
        val note = Notification.Builder(context, CHANNEL_FILES)
            .setSmallIcon(if (incoming) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_sys_upload_done)
            .setContentTitle(context.resources.getQuantityString(plural, t.count, t.count))
            .setContentText(if (t.elsewhere) context.getString(R.string.aesy_transfer_elsewhere) else t.name)
            .setAutoCancel(true)
            .build()
        nm.notify(tag, NOTIF_BASE, note)
    }

    @Synchronized
    private fun acquireLocks() {
        if (activeCount.incrementAndGet() == 1) {
            if (!wake.isHeld) wake.acquire(30 * 60 * 1000L)
            if (wifiLock?.isHeld == false) wifiLock.acquire()
        }
    }

    @Synchronized
    private fun releaseLocks() {
        if (activeCount.decrementAndGet() <= 0) {
            activeCount.set(0)
            try { if (wake.isHeld) wake.release() } catch (_: RuntimeException) {}
            try { if (wifiLock?.isHeld == true) wifiLock.release() } catch (_: RuntimeException) {}
        }
    }

    companion object {
        const val CHANNEL_FILES = "aesy_files"
        private const val NOTIF_BASE = 1000
        private const val MAX_RECEIVES_PER_DEVICE = 8
        private const val MAX_EMPTIES = 1024
        private const val NOTIFICATION_INTERVAL_MS = 500L
        private const val WAKE_TIMEOUT_MS = 30 * 60 * 1000L
        @Volatile var instance: FilesPlugin? = null
    }
}

class CancelTransferReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val no = intent.getLongExtra("transfer", -1L)
        if (no > 0) FilesPlugin.instance?.cancel(no, null)
    }
}
