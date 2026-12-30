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
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import dev.aesy.module.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class FilesPlugin(
    private val context: Context,
    private val identity: IdentityMaterial,
    private val channelOf: (String) -> EngineChannel?,
    private val emitEvent: (String) -> Unit,
    private val sendPacket: (String, JsonObj) -> Boolean,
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
    private val active = ConcurrentHashMap<Long, ActiveTransfer>()
    private val queues = ConcurrentHashMap<String, ArrayDeque<SendJob>>()
    private val sendingDevice = ConcurrentHashMap.newKeySet<String>()
    private val receiveCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val lastNotification = ConcurrentHashMap<Long, AtomicLong>()

    private class ActiveTransfer(
        val no: Long,
        val deviceId: String,
        val name: String,
        val incoming: Boolean,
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
    )

    private class SendJob(val deviceId: String, val file: OpenedShare)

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
        val sum = body.bool("aesySum") == true
        val payloadInfo = packet.obj("payloadTransferInfo")
        val port = payloadInfo?.long("port")?.toInt()
        val sizeRaw = packet.long("payloadSize")
        val size = if (sizeRaw != null && sizeRaw >= 0) sizeRaw else null

        if (port == null) {
            saveEmptyFile(deviceId, name, folder)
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
        val tr = ActiveTransfer(no, deviceId, name, incoming = true)
        active[no] = tr
        acquireLocks()

        Thread({
            var target: SavedTarget? = null
            try {
                target = createTarget(name, folder)
                emit(no, deviceId, name, true, 0, size, "active", null)
                notifyProgressThrottled(no, name, true, 0, size)
                val done = target.openOutput().use { out ->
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
                            target?.commit() ?: throw TransferException("io")
                        },
                        onProgress = { bytes ->
                            emit(no, deviceId, name, true, bytes, size, "active", null)
                            notifyProgressThrottled(no, name, true, bytes, size)
                        },
                    )
                }
                emit(no, deviceId, name, true, done, size ?: done, "done", null)
                notifyDone(no, name, elsewhere = target.elsewhere)
            } catch (e: TransferException) {
                target?.abort()
                emit(no, deviceId, name, true, 0, size, "failed", e.why)
                notifyDone(no, name, e.why)
            } catch (_: Exception) {
                target?.abort()
                emit(no, deviceId, name, true, 0, size, "failed", "closed")
                notifyDone(no, name, "closed")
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
        val why = if (channelOf(deviceId) == null) "offline" else if (deviceId !in allowed) "denied" else null
        if (why != null) {
            for (file in files) try { file.descriptor.close() } catch (_: IOException) {}
            emit(nextNo.getAndIncrement(), deviceId, files.first().name, false, 0, null, "failed", why)
            return why
        }
        val q = queues.getOrPut(deviceId) { ArrayDeque() }
        synchronized(q) {
            for (file in files) q.addLast(SendJob(deviceId, file))
        }
        pumpQueue(deviceId)
        return null
    }

    private fun pumpQueue(deviceId: String) {
        if (!sendingDevice.add(deviceId)) return
        Thread({
            try {
                while (true) {
                    val q = queues[deviceId] ?: break
                    val job = synchronized(q) { if (q.isEmpty()) null else q.removeFirst() } ?: break
                    sendOne(job)
                }
            } finally {
                sendingDevice.remove(deviceId)
                val q = queues[deviceId]
                val more = q != null && synchronized(q) { q.isNotEmpty() }
                if (more) pumpQueue(deviceId)
            }
        }, "aesy-txq-${deviceId.take(6)}").apply { isDaemon = true; start() }
    }

    private fun sendOne(job: SendJob) {
        val channel = channelOf(job.deviceId)
        if (channel == null) {
            try { job.file.descriptor.close() } catch (_: IOException) {}
            emit(nextNo.getAndIncrement(), job.deviceId, job.file.name, false, 0, job.file.size, "failed", "offline")
            return
        }
        val no = nextNo.getAndIncrement()
        val file = job.file
        val name = file.name
        val knownSize = file.size
        var tempCache: File? = null
        val tr = ActiveTransfer(no, job.deviceId, name, incoming = false, source = file.descriptor)
        active[no] = tr
        acquireLocks()

        try {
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

            if (size == 0L) {
                inputStream.close()
                val pkt = JsonObj()
                    .put("type", "kdeconnect.share.request")
                    .put("body", JsonObj().put("filename", name))
                if (!sendPacket(job.deviceId, pkt)) throw TransferException("denied")
                emit(no, job.deviceId, name, false, 0, 0, "done", null)
                notifyDone(no, name)
                return
            }

            val server = FilesCore.bindDataPort()
            tr.serverSocket = server
            val body = JsonObj().put("filename", name)
            if (channel.plus) body.put("aesySum", true)
            file.lastModified?.let { body.put("lastModified", it) }
            val pkt = JsonObj()
                .put("type", "kdeconnect.share.request")
                .put("body", body)
                .put("payloadSize", size)
                .put("payloadTransferInfo", JsonObj().put("port", server.localPort))
            if (!sendPacket(job.deviceId, pkt)) throw TransferException("denied")

            emit(no, job.deviceId, name, false, 0, size, "active", null)
            notifyProgressThrottled(no, name, false, 0, size)
            val done = inputStream.use { inp ->
                FilesCore.serveToPeer(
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
            }
            emit(no, job.deviceId, name, false, done, size, "done", null)
            notifyDone(no, name)
        } catch (e: TransferException) {
            emit(no, job.deviceId, name, false, 0, knownSize, "failed", e.why)
            notifyDone(no, name, e.why)
        } catch (_: Exception) {
            emit(no, job.deviceId, name, false, 0, knownSize, "failed", "closed")
            notifyDone(no, name, "closed")
        } finally {
            try { file.descriptor.close() } catch (_: IOException) {}
            try { tr.serverSocket?.close() } catch (_: IOException) {}
            tempCache?.delete()
            active.remove(no)
            lastNotification.remove(no)
            releaseLocks()
        }
    }

    fun cancel(transferNo: Long?, deviceId: String?): Boolean {
        var found = false
        for (tr in active.values) {
            val match = if (transferNo != null) tr.no == transferNo else tr.deviceId == deviceId
            if (match) {
                tr.cancelled.set(true)
                closeTransferSockets(tr)
                found = true
            }
        }
        if (transferNo == null && deviceId != null) {
            val q = queues.remove(deviceId)
            if (q != null) synchronized(q) {
                if (q.isNotEmpty()) found = true
                closeQueued(q)
            }
        }
        return found
    }

    fun recheckPermissions(allowedFileDevices: Set<String>) {
        allowed = allowedFileDevices
        for (tr in active.values) {
            if (tr.deviceId !in allowedFileDevices) {
                tr.cancelled.set(true)
                closeTransferSockets(tr)
            }
        }
        for ((id, q) in queues.entries) {
            if (id !in allowedFileDevices && queues.remove(id, q)) synchronized(q) { closeQueued(q) }
        }
    }

    override fun stop() {
        for (tr in active.values) {
            tr.cancelled.set(true)
            closeTransferSockets(tr)
        }
        for (q in queues.values) synchronized(q) { closeQueued(q) }
        queues.clear()
        while (activeCount.get() > 0) releaseLocks()
        if (instance === this) instance = null
    }

    private fun saveEmptyFile(deviceId: String, name: String, folder: String) {
        val no = nextNo.getAndIncrement()
        var target: SavedTarget? = null
        try {
            target = createTarget(name, folder)
            target.openOutput().close()
            target.commit()
            emit(no, deviceId, name, true, 0, 0, "done", null)
        } catch (_: Exception) {
            target?.abort()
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
        while (q.isNotEmpty()) try { q.removeFirst().file.descriptor.close() } catch (_: IOException) {}
    }

    private interface SavedTarget {
        fun openOutput(): OutputStream
        fun commit()
        fun abort()
        /** No se pudo usar la carpeta que eligió la persona. */
        val elsewhere: Boolean get() = false
    }

    private fun createChosen(name: String, folder: String): SavedTarget? {
        val part = try {
            Landing.root(context)?.let { Landing.enter(context, it, folder) }?.let { Landing.reserve(context, it) }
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

    private fun createTarget(name: String, folder: String): SavedTarget {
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

    private fun notifyDone(no: Long, name: String, why: String? = null, elsewhere: Boolean = false) {
        val ok = why == null
        // Lo que la persona puede arreglar; el resto se ve en la app.
        val hint = when (why) {
            "denied" -> R.string.aesy_share_off
            "ignored" -> R.string.aesy_transfer_ignored
            "full" -> R.string.aesy_transfer_full
            else -> if (elsewhere) R.string.aesy_transfer_elsewhere else null
        }
        val title = context.getString(if (ok) R.string.aesy_transfer_done else R.string.aesy_transfer_failed, name)
        val note = Notification.Builder(context, CHANNEL_FILES)
            .setSmallIcon(if (ok) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(hint?.let(context::getString))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_BASE + no.toInt(), note)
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
