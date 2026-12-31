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
import android.os.Build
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
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import okhttp3.HttpUrl.Companion.toHttpUrl

class AesyService : Service() {
    companion object {
        private const val TAG = "AesyService"
        private const val CHANNEL_SERVICE = "aesy_service"
        private const val CHANNEL_PAIRING = "aesy_pairing"
        private const val NOTE_PAIRING = 9
        private const val NOTIF_ID = 1
        private const val STATE_FILE = "devices.json"
        private const val PREFS_HOSTS = "aesy_hosts"
        private const val KEY_HOSTS = "manual_hosts"
        private const val PREFS_REMOTE_MEDIA = "aesy_remote_media"
        private const val KEY_REMOTE_MEDIA = "on"
        private const val KEY_WEB_COVERS = "covers"
        /** Lo que Android puede tardar por su cuenta en conectar el lector de avisos. */
        private const val LISTENER_GRACE_MS = 10_000L

        val ACCEPTS = PluginContracts.ACCEPTS
        val SENDS = PluginContracts.SENDS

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
    private val askingRelease = AtomicBoolean()
    private lateinit var handler: Handler
    private var engine: Engine? = null
    private var serverSocket: ServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    private var acceptThread: Thread? = null
    private var udpThread: Thread? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val manualHosts = ManualHosts()
    private val snapshotState = SnapshotState()
    private val connectedIds = LinkedHashMap<String, Long>()
    private val onlineNamesById = LinkedHashMap<String, String>()
    private val plugins = mutableListOf<FeaturePlugin>()
    private lateinit var batteryPlugin: BatteryPlugin
    private lateinit var filesPlugin: FilesPlugin
    lateinit var notificationsPlugin: NotificationPlugin
        private set
    lateinit var mediaPlugin: MediaPlugin
        private set
    lateinit var remoteMediaPlugin: RemoteMediaPlugin
        private set
    private lateinit var picturePlugin: PicturePlugin
    private var sounds: Sounds? = null
    lateinit var clipboardPlugin: ClipboardPlugin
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
        Landing.tidy(this)
        filesPlugin = FilesPlugin(
            context = this,
            identity = identity,
            channelOf = { id -> engine?.channelSync(id) },
            emitEvent = { line ->
                snapshotState.transfer(line)
                eventSink?.invoke(line)
            },
            sendPacket = { id, p, wanted -> engine?.sendPacket(id, p, wanted = wanted) == true },
            useLocalNetwork = ::useLocalNetwork,
        )
        notificationsPlugin = NotificationPlugin(this)
        mediaPlugin = MediaPlugin(this)
        picturePlugin = PicturePlugin { line -> eventSink?.invoke(line) }
        picturePlugin.webCovers = getSharedPreferences(PREFS_REMOTE_MEDIA, Context.MODE_PRIVATE).getBoolean(KEY_WEB_COVERS, true)
        remoteMediaPlugin = RemoteMediaPlugin(this).also {
            it.setEnabled(getSharedPreferences(PREFS_REMOTE_MEDIA, Context.MODE_PRIVATE).getBoolean(KEY_REMOTE_MEDIA, true))
        }
        clipboardPlugin = ClipboardPlugin(this)
        plugins.add(batteryPlugin)
        plugins.add(PingPlugin(this))
        plugins.add(FindMyPhonePlugin(this))
        plugins.add(TextLinkPlugin(this))
        plugins.add(filesPlugin)
        plugins.add(FoldersPlugin(this, filesPlugin))
        plugins.add(notificationsPlugin)
        plugins.add(mediaPlugin)
        plugins.add(picturePlugin)
        plugins.add(remoteMediaPlugin)
        plugins.add(clipboardPlugin)
        plugins.add(TurnPlugin(this))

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
                val out = try { stateFile.startWrite() } catch (_: IOException) {
                    Log.e(TAG, "save failed")
                    return
                }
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
                    if (isDevices) {
                        snapshotState.devices(line)
                        updateDevicesState(line)
                    } else {
                        Json.parseObj(line)?.let { event ->
                            if (event.str("event") == "packet") {
                                val id = event.str("id")
                                val packet = event.obj("packet")
                                if (id != null && packet != null && packet.str("type") != "aesy.picture") snapshotState.packet(id, packet)
                                if (packet?.str("type") == "aesy.picture") return
                                packet?.let(picturePlugin::noteLink)
                            }
                            if (event.str("event") == "transfer") snapshotState.transfer(line)
                        }
                    }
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
                override fun onActionFailed(act: String) {
                    Log.e(TAG, "action failed: $act")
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
                // Sin ningún equipo nadie más cambia el «Iniciando…».
                nm.notify(NOTIF_ID, buildNotification(getString(R.string.aesy_status_no_devices)))
                startTcpAccept(tcp, eng)
                startUdpListener(eng)
                registerNetworkCallback()
                broadcastAnnouncement()
            }
        }
        healReader()
        handler.postDelayed({
            if (!shuttingDown) {
                AesyNotificationListener.revive(this)
                healReader()
            }
        }, LISTENER_GRACE_MS)
    }

    /** El lector de avisos no puede quedar apagado: se insiste hasta que Android lo prenda. */
    private fun healReader() {
        if (!shuttingDown && !AesyNotificationListener.heal(this)) handler.postDelayed(::healReader, LISTENER_GRACE_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            RemoteMediaPlugin.ACTION_DISMISS_REMOTE -> remoteMediaPlugin.dismiss()
            RemoteMediaPlugin.ACTION_MEDIA -> intent.getStringExtra("media_action")?.let(remoteMediaPlugin::performAction)
        }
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
        sounds?.release()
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
        if (parsed.str("do") == "status") return statusJson()
        if (parsed.str("do") == "icons") return JsonObj().put("ok", true).put("icons", AppIcon.pictures(this)).toJson()
        if (parsed.str("do") == "icon") {
            return if (AppIcon.choose(this, parsed.str("id").orEmpty())) JsonObj().put("ok", true).toJson()
            else JsonObj().put("ok", false).put("why", "bad").toJson()
        }
        if (parsed.str("do") == "picture") {
            val id = parsed.str("id") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            val of = parsed.str("of") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            val key = parsed.str("key") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            if (onlinePairedDevices().none { it.first == id }) return JsonObj().put("ok", false).put("why", "offline").toJson()
            val bytes = picturePlugin.cached(of, key) ?: picturePlugin.request(id, of, key)
            return JsonObj().put("ok", true).put("key", key).apply { bytes?.let { put("data", java.util.Base64.getEncoder().encodeToString(it)) } }.toJson()
        }
        if (parsed.str("do") == "hush") {
            FindMyPhonePlugin.instance?.stopAlarm()
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "cue") {
            (sounds ?: Sounds(this).also { sounds = it }).play(parsed.str("cue").orEmpty())
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "remote_media") {
            val on = parsed.bool("on") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            getSharedPreferences(PREFS_REMOTE_MEDIA, Context.MODE_PRIVATE).edit().putBoolean(KEY_REMOTE_MEDIA, on).apply()
            remoteMediaPlugin.setEnabled(on)
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "web_covers") {
            val on = parsed.bool("on") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            getSharedPreferences(PREFS_REMOTE_MEDIA, Context.MODE_PRIVATE).edit().putBoolean(KEY_WEB_COVERS, on).apply()
            picturePlugin.webCovers = on
            remoteMediaPlugin.recover()
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "folder_usual") {
            Landing.choose(this, null)
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "unshare") {
            val name = parsed.str("name") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            if (!Shares.remove(this, name)) return JsonObj().put("ok", false).put("why", "unknown").toJson()
            filesPlugin.unshared(name)
            return JsonObj().put("ok", true).toJson()
        }
        // Solo cuando la persona toca el botón. Se entera GitHub, que ve la dirección de internet del teléfono y nada más.
        if (parsed.str("do") == "release") {
            // De a una: si ya se está preguntando, esa respuesta vale para los dos toques.
            if (askingRelease.compareAndSet(false, true)) thread {
                val to = try { WebCovers.redirect(AccessActivity.RELEASES.toHttpUrl()) } finally { askingRelease.set(false) }
                handler.post { eventSink?.invoke(JsonObj().put("event", "release").put("to", to.orEmpty()).toJson()) }
            }
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "open") {
            val what = parsed.str("what") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            if (what !in setOf("notifications", "post", "battery", "autostart", "app", "release", "folder", "share_folder")) {
                return JsonObj().put("ok", false).put("why", "bad").toJson()
            }
            startActivity(Intent(this, AccessActivity::class.java)
                .putExtra("what", what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "pick") {
            val id = parsed.str("id") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            if (onlinePairedDevices().none { it.first == id }) return JsonObj().put("ok", false).put("why", "offline").toJson()
            val pick = Intent(this, PickActivity::class.java).putExtra("id", id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            parsed["into"]?.let { value ->
                val into = FilesCore.parts(value)?.takeIf { it.isNotEmpty() } ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
                pick.putStringArrayListExtra("into", ArrayList(into))
            }
            startActivity(pick)
            return JsonObj().put("ok", true).toJson()
        }
        if (parsed.str("do") == "clip") {
            val id = parsed.str("id") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            if (onlinePairedDevices().none { it.first == id }) return JsonObj().put("ok", false).put("why", "offline").toJson()
            return when (val result = clipboardPlugin.sendCurrent(manual = true, targetId = id)) {
                LocalClipboardDecision.Sensitive -> JsonObj().put("ok", false).put("why", "sensitive").toJson()
                LocalClipboardDecision.Ignore -> JsonObj().put("ok", false).put("why", "empty").toJson()
                LocalClipboardDecision.NoDevices -> JsonObj().put("ok", false).put("why", "offline").toJson()
                LocalClipboardDecision.Empty -> JsonObj().put("ok", false).put("why", "empty").toJson()
                LocalClipboardDecision.TooLarge -> JsonObj().put("ok", false).put("why", "big").toJson()
                else -> JsonObj().put("ok", true).toJson()
            }
        }
        if (parsed.str("do") == "app") {
            val pkg = parsed.str("package") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            val on = parsed.bool("on") ?: return JsonObj().put("ok", false).put("why", "bad").toJson()
            return if (notificationsPlugin.setApp(pkg, on)) JsonObj().put("ok", true).toJson()
            else JsonObj().put("ok", false).put("why", "unknown").toJson()
        }
        if (parsed.str("do") == "connect") {
            val host = parsed.str("host")?.trim().orEmpty()
            val on = parsed.bool("on") != false
            val before = manualHosts.all()
            if (manualHosts.update(host, on)) {
                val after = manualHosts.all()
                if (after != before) {
                    saveManualHosts()
                    snapshotState.hosts(after)
                    if (on) broadcastAnnouncement()
                    eventSink?.invoke(JsonObj().put("event", "hosts")
                        .put("hosts", JsonArray(after.map { JsonStr(it) }.toMutableList())).toJson())
                }
                return JsonObj().put("ok", true).toJson()
            }
            return JsonObj().put("ok", false).put("why", "bad").toJson()
        }
        if (parsed.str("do") == "cancel") {
            val ok = filesPlugin.cancel(parsed.long("transfer"), parsed.str("id"))
            return if (ok) JsonObj().put("ok", true).toJson() else JsonObj().put("ok", false).put("why", "refused").toJson()
        }
        if (parsed.str("do") == "snapshot") return snapshotState.snapshotJson()
        return engine?.requestSync(json) ?: JsonObj().put("ok", false).put("why", "stopped").toJson()
    }

    fun onlinePairedDevices(): List<Pair<String, String>> = synchronized(connectedIds) {
        onlineNamesById.entries.map { it.key to it.value }
    }

    /** Por qué no se pudo, o `null` si quedaron en la cola. */
    fun sendOpenedFiles(deviceId: String, files: List<FilesPlugin.OpenedShare>): String? =
        filesPlugin.enqueueOpenedSend(deviceId, files)

    fun sendPacket(deviceId: String, packet: JsonObj): Boolean = engine?.sendPacket(deviceId, packet) == true

    fun requestPicture(deviceId: String, of: String, key: String): ByteArray? = picturePlugin.request(deviceId, of, key)

    fun storePicture(of: String, key: String, bytes: ByteArray, current: Set<String>): Boolean = picturePlugin.keepOwn(of, key, bytes, current)

    fun hasBadge(key: String): Boolean = picturePlugin.ownBadge(key)

    fun markPictureSent(deviceId: String, of: String, key: String) = picturePlugin.markSent(deviceId, of, key)

    fun ringing(on: Boolean, by: String) {
        val event = snapshotState.ringing(on, by).toJson()
        eventSink?.invoke(event)
    }

    private fun statusJson(): String {
        val notificationAccess = AesyNotificationListener.allowed(this)
        val post = Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val locale = if (Build.VERSION.SDK_INT >= 24) resources.configuration.locales[0] else {
            @Suppress("DEPRECATION")
            resources.configuration.locale
        }
        val accent = if (Build.VERSION.SDK_INT >= 31) resources.getColor(android.R.color.system_accent1_500, theme) and 0x00ffffff else null
        val out = JsonObj().put("ok", true)
            .put("notifications", notificationAccess)
            .put("post", post)
            .put("battery", battery)
            .put("maker", Build.MANUFACTURER.lowercase(java.util.Locale.ROOT))
            .put("language", locale?.language ?: "")
            .put("sdk", Build.VERSION.SDK_INT)
            .put("remote_media", getSharedPreferences(PREFS_REMOTE_MEDIA, Context.MODE_PRIVATE).getBoolean(KEY_REMOTE_MEDIA, true))
            .put("web_covers", picturePlugin.webCovers)
            .put("icon", AppIcon.current(this))
            .put("folder", Landing.label(this))
            .put("folder_ok", Landing.root(this) != null)
        val shares = Shares.list(this).map { JsonObj().put("name", it.first).put("ok", it.second) as JsonValue }
        out.put("shares", JsonArray(shares.toMutableList()))
        out.put("accent", accent?.let { JsonNum(it.toString()) } ?: JsonNull)
        return out.toJson()
    }

    private val trustedNetworks = CopyOnWriteArraySet<Network>()
    @Volatile private var missingPaired = false

    fun broadcastAnnouncement(targetNetwork: Network? = null) {
        val eng = engine ?: return
        val targets = if (targetNetwork != null) {
            listOf(targetNetwork)
        } else {
            trustedNetworks.toList()
        }
        if (targets.isEmpty()) return
        Thread({
            announceOnce(eng, targets)
            // Por Wi-Fi lo que va a toda la red se puede perder y nadie lo reintenta.
            repeat(2) {
                try { Thread.sleep(1000L) } catch (_: InterruptedException) { return@Thread }
                if (!missingPaired || shuttingDown) return@Thread
                announceOnce(eng, targets)
            }
        }, "aesy-announce").apply { isDaemon = true; start() }
    }

    private fun announceOnce(eng: Engine, targets: List<Network>) {
        val data = eng.announcementBytesSync() ?: return
        for (net in targets) {
            try {
                DatagramSocket().use { sock ->
                    sock.broadcast = true
                    try { net.bindSocket(sock) } catch (_: IOException) {} // Ver `useLocalNetwork`.
                    try {
                        Net.sendUdp(sock, "255.255.255.255", Net.FIRST_PORT, data)
                    } catch (_: IOException) {}
                    for (h in manualHosts.all()) {
                        try {
                            Net.sendUdp(sock, h, Net.FIRST_PORT, data)
                        } catch (_: IOException) {}
                    }
                }
            } catch (_: IOException) {}
        }
    }

    private fun startTcpAccept(tcp: ServerSocket, eng: Engine) {
        acceptThread = Thread({
            while (!shuttingDown && !tcp.isClosed) {
                try {
                    val client = tcp.accept()
                    val remote = client.inetAddress?.takeUnless(::isSelf)?.hostAddress ?: run { client.close(); continue }
                    eng.accepted(remote, client)
                } catch (_: IOException) {
                    if (shuttingDown || tcp.isClosed) break
                    try { Thread.sleep(1000L) } catch (_: InterruptedException) { break }
                }
            }
        }, "aesy-accept").apply { isDaemon = true; start() }
    }

    /** El KDE Connect de este mismo teléfono no es otro equipo. */
    private fun isSelf(address: InetAddress): Boolean = try { NetworkInterface.getByInetAddress(address) != null } catch (_: IOException) { false }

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
                    val remote = pkt.address?.takeUnless(::isSelf)?.hostAddress ?: continue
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

    /**
     * Por la red donde está ese equipo, aunque el Wi-Fi no tenga internet y Android prefiera los datos móviles.
     * Una VPN que no se deja saltear (Tailscale) prohíbe elegir: ahí decide el sistema, que igual usa el Wi-Fi.
     */
    private fun useLocalNetwork(socket: Socket, address: InetAddress) {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val network = trustedNetworks.firstOrNull { net -> cm.getLinkProperties(net)?.routes?.any { it.matches(address) } == true } ?: return
        try { network.bindSocket(socket) } catch (_: IOException) {}
    }

    private fun dialOnTrustedNetwork(host: String, port: Int): Socket {
        val address = InetAddress.getByName(host)
        val socket = Socket()
        try {
            useLocalNetwork(socket, address)
            socket.connect(InetSocketAddress(address, port), Net.DIAL_TIMEOUT_MS)
            socket.tcpNoDelay = true
            return socket
        } catch (t: Exception) {
            try { socket.close() } catch (_: IOException) {}
            throw t
        }
    }

    private var pairingShown = emptyList<String>()
    private val pairingBell = PairingBell()

    /** Con la app cerrada, avisa que otro equipo quiere emparejar. El código se compara y se acepta adentro (PA-1). */
    private fun notifyPairing(devices: List<JsonValue>) {
        val asking = if (eventSink != null) emptyList()
        else devices.mapNotNull { item -> (item as? JsonObj)?.takeIf { it.obj("asking")?.bool("theirs") == true } }
        val ids = asking.map { it.str("id").orEmpty() }
        if (ids == pairingShown) return
        val fresh = ids - pairingShown.toSet()
        pairingShown = ids
        if (ids.isEmpty()) {
            nm.cancel(NOTE_PAIRING)
            return
        }
        nm.createNotificationChannel(NotificationChannel(CHANNEL_PAIRING, getString(R.string.aesy_channel_pairing), NotificationManager.IMPORTANCE_HIGH))
        val ring = fresh.isNotEmpty() && pairingBell.rings(fresh, SystemClock.elapsedRealtime())
        // PA-4: el motor ya limpió y recortó el nombre.
        val title = if (ids.size > 1) getString(R.string.aesy_pairing_many, ids.size)
        else getString(R.string.aesy_pairing_title, asking[0].str("name").orEmpty().replace('"', '\''))
        nm.notify(
            NOTE_PAIRING,
            Notification.Builder(this, CHANNEL_PAIRING)
                .setSmallIcon(R.drawable.aesy_mark)
                .setContentTitle(title)
                .setContentText(getString(R.string.aesy_pairing_text))
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .apply { if (!ring) setGroup(CHANNEL_PAIRING).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY) }
                .build(),
        )
    }

    private fun openApp() = AppIcon.open(this, 4)

    private fun updateDevicesState(line: String) {
        val obj = Json.parseObj(line) ?: return
        val list = obj.arr("devices")?.items ?: return
        notifyPairing(list)
        val onlineNames = mutableListOf<String>()
        val onlinePaired = LinkedHashMap<String, Long>()
        val newNames = LinkedHashMap<String, String>()
        val allowedFileDevices = LinkedHashSet<String>()
        val browseDevices = LinkedHashSet<String>()
        val mediaDevices = LinkedHashSet<String>()
        var hasDisconnectedPairedDevice = false
        for (item in list) {
            val d = item as? JsonObj ?: continue
            if (d.bool("paired") == true && d.bool("online") != true) hasDisconnectedPairedDevice = true
            if (d.bool("paired") == true) {
                val id = d.str("id")
                val allowed = d.arr("allowed")?.items?.mapNotNull { (it as? JsonStr)?.value }.orEmpty()
                if (id != null && "files" in allowed) allowedFileDevices.add(id)
                if (id != null && "browse" in allowed) browseDevices.add(id)
                if (id != null && "media" in allowed && d.bool("online") == true) mediaDevices.add(id)
            }
            if (d.bool("online") == true && d.bool("paired") == true) {
                val id = d.str("id") ?: continue
                onlinePaired[id] = d.long("link") ?: 0
                val name = d.str("name")?.takeIf { it.isNotBlank() } ?: id.take(6)
                onlineNames.add(name)
                newNames[id] = name
            }
        }
        missingPaired = hasDisconnectedPairedDevice
        synchronized(this) {
            if (hasDisconnectedPairedDevice && multicastLock?.isHeld != true) multicastLock?.acquire()
            if (!hasDisconnectedPairedDevice && multicastLock?.isHeld == true) multicastLock?.release()
        }
        filesPlugin.recheckPermissions(allowedFileDevices, browseDevices)
        // Antes que la música: ella pide carátulas por la conexión nueva.
        picturePlugin.devicesChanged(onlinePaired)
        remoteMediaPlugin.devicesChanged(mediaDevices)
        val newlyConnected: List<String>
        synchronized(connectedIds) {
            // Otra conexión con el mismo equipo es empezar de nuevo, aunque acá nunca se lo haya visto irse.
            newlyConnected = onlinePaired.filter { (id, link) -> connectedIds[id] != link }.keys.toList()
            connectedIds.clear()
            connectedIds.putAll(onlinePaired)
            onlineNamesById.clear()
            onlineNamesById.putAll(newNames)
        }
        batteryPlugin.setConnected(onlinePaired.keys)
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
        val clipboardIntent = Intent(this, ClipboardReadActivity::class.java)
        val clipboardPending = android.app.PendingIntent.getActivity(
            this,
            2,
            clipboardIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.aesy_mark)
            .setContentTitle(getString(R.string.aesy_app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp())
            .addAction(android.R.drawable.ic_menu_set_as, getString(R.string.aesy_clipboard_send), clipboardPending)
            .build()
    }

    private fun loadManualHosts() {
        val prefs = getSharedPreferences(PREFS_HOSTS, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(KEY_HOSTS, emptySet()) ?: emptySet()
        manualHosts.all().forEach { manualHosts.update(it, false) }
        for (host in saved) manualHosts.update(host, true)
        snapshotState.hosts(manualHosts.all())
    }

    private fun saveManualHosts() {
        getSharedPreferences(PREFS_HOSTS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_HOSTS, manualHosts.all().toSet())
            .apply()
    }

}
