package dev.aesy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.LinkProperties
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import dev.aesy.module.R
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.CopyOnWriteArraySet

class AesyService : Service() {
    companion object {
        private const val TAG = "AesyService"
        private const val CHANNEL_SERVICE = "aesy_service"
        private const val NOTIF_ID = 1
        private const val STATE_FILE = "devices.json"
        private const val PREFS_HOSTS = "aesy_hosts"
        private const val KEY_HOSTS = "manual_hosts"

        val ACCEPTS = listOf(
            "kdeconnect.ping",
            "kdeconnect.battery",
            "kdeconnect.findmyphone.request",
            "kdeconnect.share.request",
            "kdeconnect.notification",
            "kdeconnect.notification.request",
            "kdeconnect.notification.reply",
            "kdeconnect.notification.action",
            "kdeconnect.mpris.request",
            "aesy.beat",
            "aesy.files",
        )
        val SENDS = listOf(
            "kdeconnect.battery",
            "kdeconnect.share.request",
            "kdeconnect.notification",
            "kdeconnect.mpris",
            "aesy.beat",
            "aesy.files",
        )

        val events = EventBuffer(256)
        @Volatile var active: AesyService? = null
        @Volatile var fatalError: String? = null
        @Volatile var eventSink: ((String) -> Unit)? = null

        fun hasPairedDevices(context: Context): Boolean {
            val f = File(context.filesDir, STATE_FILE)
            if (!f.exists()) return false
            return try {
                val txt = f.readText(Charsets.UTF_8)
                val obj = Json.parseObj(txt) ?: return false
                (obj.arr("devices")?.size ?: 0) > 0
            } catch (_: Exception) {
                false
            }
        }
    }

    private lateinit var nm: NotificationManager
    private lateinit var wake: PowerManager.WakeLock
    private var multicastLock: WifiManager.MulticastLock? = null
    private lateinit var handlerThread: HandlerThread
    private lateinit var handler: Handler
    private var engine: Engine? = null
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var acceptThread: Thread? = null
    private var udpThread: Thread? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val manualHosts = CopyOnWriteArraySet<String>()
    private val connectedIds = LinkedHashSet<String>()
    private val onlineNamesById = LinkedHashMap<String, String>()
    private val plugins = mutableListOf<FeaturePlugin>()
    private lateinit var batteryPlugin: BatteryPlugin
    private lateinit var filesPlugin: FilesPlugin
    lateinit var notificationsPlugin: NotificationPlugin
        private set
    lateinit var mediaPlugin: MediaPlugin
        private set
    @Volatile private var shuttingDown = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, getString(R.string.aesy_channel_service), NotificationManager.IMPORTANCE_LOW),
        )
        startForeground(NOTIF_ID, buildNotification(getString(R.string.aesy_status_starting)))

        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Aesy:Work")
        wake.setReferenceCounted(true)

        val wifi = applicationContext.getSystemService(WifiManager::class.java)
        multicastLock = wifi?.createMulticastLock("Aesy:Discovery")?.apply {
            setReferenceCounted(false)
        }

        loadManualHosts()

        Core.loadAndroid()
        val identity = try {
            KeystoreIdentity.loadOrCreate(this)
        } catch (t: Throwable) {
            fatalError = "keystore"
            Log.e(TAG, "keystore init failed")
            stopSelf()
            return
        }

        val tcp = try {
            Net.bindFirstFree()
        } catch (_: IOException) {
            fatalError = "tcp_bind"
            Log.e(TAG, "tcp bind failed")
            stopSelf()
            return
        }
        serverSocket = tcp

        batteryPlugin = BatteryPlugin(this)
        filesPlugin = FilesPlugin(
            context = this,
            identity = identity,
            channelOf = { id -> engine?.channelSync(id) },
            emitEvent = { line ->
                events.push(line, isDevices = false)
                eventSink?.invoke(line)
            },
            sendPacket = { id, p -> engine?.sendPacket(id, p) },
        )
        notificationsPlugin = NotificationPlugin(this)
        mediaPlugin = MediaPlugin()
        plugins.add(batteryPlugin)
        plugins.add(PingPlugin(this))
        plugins.add(FindMyPhonePlugin(this))
        plugins.add(TextLinkPlugin(this))
        plugins.add(filesPlugin)
        plugins.add(notificationsPlugin)
        plugins.add(mediaPlugin)

        handlerThread = HandlerThread("aesy-engine").apply { start() }
        handler = Handler(handlerThread.looper)

        val scheduler = object : EngineScheduler {
            private var pending: Runnable? = null
            override fun post(block: () -> Unit) { handler.post(block) }
            override fun postDelayed(delayMs: Long, block: () -> Unit) {
                clearDelayed()
                val r = Runnable { block() }
                pending = r
                handler.postDelayed(r, delayMs)
            }
            override fun clearDelayed() {
                pending?.let { handler.removeCallbacks(it) }
                pending = null
            }
            override fun quit() { handlerThread.quitSafely() }
        }

        val stateFile = AtomicFile(File(filesDir, STATE_FILE))
        val storage = object : EngineStorage {
            override fun loadState(): String {
                if (!stateFile.baseFile.exists()) return ""
                return try {
                    stateFile.readFully().toString(Charsets.UTF_8)
                } catch (_: IOException) {
                    "invalid"
                }
            }

            override fun saveState(state: String) {
                val out = stateFile.startWrite()
                try {
                    out.write(state.toByteArray(Charsets.UTF_8))
                    stateFile.finishWrite(out)
                } catch (e: IOException) {
                    stateFile.failWrite(out)
                    Log.e(TAG, "save failed")
                }
            }
        }

        val eng = Engine(
            object : EngineHost {
                override val scheduler = scheduler
                override val storage = storage
                override val identity = identity
                override val tcpPort = tcp.localPort
                override val accepts = ACCEPTS
                override val sends = SENDS
                override fun dialSocket(host: String, port: Int): Socket = dialOnTrustedNetwork(host, port)
                override fun monoMs() = SystemClock.elapsedRealtime()
                override fun wallMs() = System.currentTimeMillis()
                override fun onEvent(line: String, isDevices: Boolean) {
                    if (isDevices) updateDevicesState(line)
                    events.push(line, isDevices)
                    eventSink?.invoke(line)
                }
                override fun onPacket(deviceId: String, packet: JsonObj) {
                    val send: (String, JsonObj) -> Unit = { id, p -> engine?.sendPacket(id, p) }
                    for (plugin in plugins) plugin.onPacket(deviceId, packet, send)
                }
                override fun onFatalState(reason: String) {
                    fatalError = reason
                    Log.e(TAG, "fatal state")
                    stopSelf()
                }
                override fun onCoreCrash(backoffMs: Long) {
                    Log.w(TAG, "core restart in ${backoffMs}ms")
                }
                override fun acquireWorkLock() {
                    if (!shuttingDown) wake.acquire(10_000L)
                }
                override fun releaseWorkLock() {
                    try {
                        if (wake.isHeld) wake.release()
                    } catch (_: RuntimeException) {}
                }
            },
        )
        engine = eng
        batteryPlugin.start { id, p -> eng.sendPacket(id, p) }

        active = this
        AesyNotificationListener.active?.activeNotifications?.take(NotificationPolicy.MAX_NOTIFICATIONS)
            ?.forEach(notificationsPlugin::posted)
        AesyNotificationListener.active?.let { mediaPlugin.sessionsChanged(it.activeSessions()) }
        eng.start { ok ->
            if (ok) {
                fatalError = null
                startTcpAccept(tcp, eng)
                startUdpListener(eng)
                registerNetworkCallback()
                broadcastAnnouncement()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra("announce", false) == true) {
            broadcastAnnouncement()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        shuttingDown = true
        active = null
        unregisterNetworkCallback()
        try { serverSocket?.close() } catch (_: IOException) {}
        try { udpSocket?.close() } catch (_: IOException) {}
        acceptThread?.interrupt()
        udpThread?.interrupt()
        for (p in plugins) p.stop()
        engine?.stop()
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: RuntimeException) {}
        while (wake.isHeld) {
            try { wake.release() } catch (_: RuntimeException) { break }
        }
        super.onDestroy()
    }

    fun request(json: String): String {
        val parsed = Json.parseObj(json) ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
        if (parsed.str("do") == "apps") {
            val apps = notificationsPlugin.listApps().map { app ->
                JsonObj().put("package", app.packageName).put("name", app.name).put("on", app.enabled)
            }
            return JsonObj().put("ok", true).put("apps", JsonArray(apps.toMutableList())).toJson()
        }
        if (parsed.str("do") == "app") {
            val pkg = parsed.str("package") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            val on = parsed.bool("on") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            return if (notificationsPlugin.setApp(pkg, on)) JsonObj().put("ok", true).toJson()
            else JsonObj().put("ok", false).put("why", "unknown").toJson()
        }
        if (parsed.str("do") == "connect") {
            val host = parsed.str("host")?.trim().orEmpty()
            if (isValidIpv4(host)) {
                manualHosts.add(host)
                saveManualHosts()
                broadcastAnnouncement()
                return JsonObj().put("ok", true).toJson()
            }
            return JsonObj().put("ok", false).put("why", "bad").toJson()
        }
        if (parsed.str("do") == "cancel") {
            val ok = filesPlugin.cancel(parsed.long("transfer"), parsed.str("id"))
            return if (ok) JsonObj().put("ok", true).toJson() else JsonObj().put("ok", false).put("why", "refused").toJson()
        }
        return engine?.requestSync(json) ?: JsonObj().put("ok", false).put("why", "stopped").toJson()
    }

    fun onlinePairedDevices(): List<Pair<String, String>> = synchronized(connectedIds) {
        onlineNamesById.entries.map { it.key to it.value }
    }

    fun sendOpenedFiles(deviceId: String, files: List<FilesPlugin.OpenedShare>): Boolean =
        filesPlugin.enqueueOpenedSend(deviceId, files)

    fun sendPacket(deviceId: String, packet: JsonObj): Boolean = engine?.sendPacket(deviceId, packet) == true

    private val trustedNetworks = CopyOnWriteArraySet<Network>()

    fun broadcastAnnouncement(targetNetwork: Network? = null) {
        val eng = engine ?: return
        val targets = if (targetNetwork != null) {
            listOf(targetNetwork)
        } else {
            trustedNetworks.toList()
        }
        if (targets.isEmpty()) return
        Thread({
            val data = eng.announcementBytesSync() ?: return@Thread
            for (net in targets) {
                try {
                    DatagramSocket().use { sock ->
                        sock.broadcast = true
                        net.bindSocket(sock)
                        try {
                            Net.sendUdp(sock, "255.255.255.255", Net.FIRST_PORT, data)
                        } catch (_: IOException) {}
                        for (h in manualHosts) {
                            try {
                                Net.sendUdp(sock, h, Net.FIRST_PORT, data)
                            } catch (_: IOException) {}
                        }
                    }
                } catch (_: IOException) {}
            }
        }, "aesy-announce").apply { isDaemon = true; start() }
    }

    private fun startTcpAccept(tcp: ServerSocket, eng: Engine) {
        acceptThread = Thread({
            while (!shuttingDown && !tcp.isClosed) {
                try {
                    val client = tcp.accept()
                    val remote = client.inetAddress?.hostAddress ?: run { client.close(); continue }
                    eng.accepted(remote, client)
                } catch (_: IOException) {
                    if (shuttingDown || tcp.isClosed) break
                    try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                }
            }
        }, "aesy-accept").apply { isDaemon = true; start() }
    }

    private fun startUdpListener(eng: Engine) {
        val sock = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(Net.FIRST_PORT))
            }
        } catch (_: IOException) {
            Log.w(TAG, "udp bind failed")
            return
        }
        udpSocket = sock
        udpThread = Thread({
            val buf = ByteArray(Net.MAX_UDP_BYTES + 1)
            while (!shuttingDown && !sock.isClosed) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    if (pkt.length > Net.MAX_UDP_BYTES) continue
                    val remote = pkt.address?.hostAddress ?: continue
                    eng.announced(remote, buf.copyOf(pkt.length))
                } catch (_: IOException) {
                    if (shuttingDown || sock.isClosed) break
                    try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                }
            }
        }, "aesy-udp").apply { isDaemon = true; start() }
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        // Quitar NOT_VPN e INTERNET que NetworkRequest.Builder agrega por defecto.
        val req = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trustedNetworks.add(network)
                broadcastAnnouncement(network)
            }

            override fun onLost(network: Network) {
                trustedNetworks.remove(network)
            }
        }
        networkCallback = cb
        try {
            cm.registerNetworkCallback(req, cb)
        } catch (_: SecurityException) {}
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        trustedNetworks.clear()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        try { cm.unregisterNetworkCallback(cb) } catch (_: IllegalArgumentException) {}
        networkCallback = null
    }

    private fun dialOnTrustedNetwork(host: String, port: Int): Socket {
        val address = try { InetAddress.getByName(host) } catch (_: Exception) { return Net.dial(host, port) }
        val cm = getSystemService(ConnectivityManager::class.java)
        val network = trustedNetworks.firstOrNull { net ->
            val props: LinkProperties? = cm?.getLinkProperties(net)
            props?.routes?.any { it.matches(address) } == true
        } ?: return Net.dial(host, port)
        val socket = Socket()
        try {
            network.bindSocket(socket)
            socket.connect(InetSocketAddress(address, port), 5000)
            return socket
        } catch (t: Exception) {
            try { socket.close() } catch (_: IOException) {}
            throw t
        }
    }

    private fun updateDevicesState(line: String) {
        val obj = Json.parseObj(line) ?: return
        val list = obj.arr("devices")?.items ?: return
        val onlineNames = mutableListOf<String>()
        val onlinePaired = LinkedHashSet<String>()
        val newNames = LinkedHashMap<String, String>()
        val allowedFileDevices = LinkedHashSet<String>()
        var hasDisconnectedPairedDevice = false
        for (item in list) {
            val d = item as? JsonObj ?: continue
            if (d.bool("paired") == true && d.bool("online") != true) hasDisconnectedPairedDevice = true
            if (d.bool("paired") == true) {
                val id = d.str("id")
                val allowed = d.arr("allowed")?.items?.mapNotNull { (it as? JsonStr)?.value }.orEmpty()
                if (id != null && "files" in allowed) allowedFileDevices.add(id)
            }
            if (d.bool("online") == true && d.bool("paired") == true) {
                val id = d.str("id") ?: continue
                onlinePaired.add(id)
                val name = d.str("name")?.takeIf { it.isNotBlank() } ?: id.take(6)
                onlineNames.add(name)
                newNames[id] = name
            }
        }
        synchronized(this) {
            if (hasDisconnectedPairedDevice && multicastLock?.isHeld != true) multicastLock?.acquire()
            if (!hasDisconnectedPairedDevice && multicastLock?.isHeld == true) multicastLock?.release()
        }
        filesPlugin.recheckPermissions(allowedFileDevices)
        val newlyConnected: List<String>
        synchronized(connectedIds) {
            newlyConnected = onlinePaired.filter { it !in connectedIds }
            connectedIds.clear()
            connectedIds.addAll(onlinePaired)
            onlineNamesById.clear()
            onlineNamesById.putAll(newNames)
        }
        batteryPlugin.setConnected(onlinePaired)
        val send: (String, JsonObj) -> Unit = { id, p -> engine?.sendPacket(id, p) }
        for (id in newlyConnected) {
            for (plugin in plugins) plugin.onDeviceConnected(id, send)
        }
        val text = if (onlineNames.isEmpty()) {
            getString(R.string.aesy_status_no_devices)
        } else {
            getString(R.string.aesy_status_connected, onlineNames.joinToString(", "))
        }
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        return Notification.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(getString(R.string.aesy_app_name))
            .setContentText(text)
            .setOngoing(true)
            .build()
    }

    private fun loadManualHosts() {
        val prefs = getSharedPreferences(PREFS_HOSTS, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(KEY_HOSTS, emptySet()) ?: emptySet()
        manualHosts.addAll(saved.filter(::isValidIpv4))
    }

    private fun saveManualHosts() {
        getSharedPreferences(PREFS_HOSTS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_HOSTS, manualHosts.toSet())
            .apply()
    }

    private fun isValidIpv4(ip: String): Boolean {
        val parts = ip.split('.')
        return parts.size == 4 && parts.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toIntOrNull() in 0..255 }
    }
}
