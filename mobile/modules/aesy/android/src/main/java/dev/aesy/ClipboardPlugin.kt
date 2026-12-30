package dev.aesy

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService

class ClipboardPlugin(context: Context) : FeaturePlugin {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(ClipboardManager::class.java)
    private val policy = ClipboardPolicy()
    private val handler = Handler(Looper.getMainLooper())
    private var listening = false

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { readLocalClip(manual = false) }

    init {
        manager.addPrimaryClipChangedListener(clipListener)
        listening = true
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        handler.post { handlePacket(packet) }
    }

    private fun handlePacket(packet: JsonObj) {
        when (packet.str("type")) {
            "kdeconnect.clipboard" -> applyRemote(packet.obj("body")?.str("content"), null)
            "kdeconnect.clipboard.connect" -> {
                val body = packet.obj("body") ?: return
                val timestamp = body.long("timestamp") ?: return
                applyRemote(body.str("content"), timestamp)
            }
        }
    }

    fun sendCurrent(manual: Boolean, targetId: String? = null): LocalClipboardDecision = readLocalClip(manual, targetId)

    override fun stop() {
        if (Looper.myLooper() != handler.looper) {
            handler.post { stop() }
            return
        }
        if (listening) manager.removePrimaryClipChangedListener(clipListener)
        listening = false
    }

    private fun applyRemote(content: String?, timestamp: Long?) {
        when (val decision = policy.receive(content, timestamp, System.currentTimeMillis())) {
            RemoteClipboardDecision.Ignore -> Unit
            is RemoteClipboardDecision.Apply -> manager.setPrimaryClip(ClipData.newPlainText("Aesy", decision.content))
        }
    }

    private fun readLocalClip(manual: Boolean, targetId: String? = null): LocalClipboardDecision {
        val clip = try { manager.primaryClip } catch (_: SecurityException) { null }
        val item = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        val text = item?.text?.toString()
        // Los gestores de contraseñas ponen esta marca también en versiones anteriores a la 33.
        val sensitive = clip?.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
        val decision = policy.localText(text, sensitive, System.currentTimeMillis(), manual)
        if (decision is LocalClipboardDecision.Send) {
            val packet = JsonObj()
                .put("type", "kdeconnect.clipboard")
                .put("body", JsonObj().put("content", decision.content))
            val devices = AesyService.active?.onlinePairedDevices().orEmpty().filter { targetId == null || it.first == targetId }
            if (devices.isEmpty()) return LocalClipboardDecision.NoDevices
            val sent = devices.filter { (deviceId, _) -> AesyService.active?.sendPacket(deviceId, packet) == true }
            return if (sent.isEmpty()) LocalClipboardDecision.NoDevices else LocalClipboardDecision.Sent(sent.map { it.second })
        }
        return decision
    }
}

class ClipboardReadActivity : Activity() {
    private var attempts = 0
    private var startedRead = false

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (AesyService.active == null) startForegroundService(Intent(this, AesyService::class.java))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !startedRead) {
            startedRead = true
            window.decorView.post(::readWhenReady)
        }
    }

    private fun readWhenReady() {
        if (isFinishing) return
        val plugin = AesyService.active?.clipboardPlugin
        if (plugin == null && attempts++ < 40) {
            window.decorView.postDelayed(::readWhenReady, 50)
            return
        }
        val result = plugin?.sendCurrent(manual = true)
        if (result == LocalClipboardDecision.Sensitive) {
            android.widget.Toast.makeText(this, getString(dev.aesy.module.R.string.aesy_clipboard_sensitive), android.widget.Toast.LENGTH_SHORT).show()
        } else if (result == LocalClipboardDecision.TooLarge) {
            android.widget.Toast.makeText(this, getString(dev.aesy.module.R.string.aesy_clipboard_too_large), android.widget.Toast.LENGTH_SHORT).show()
        } else if (result == LocalClipboardDecision.NoDevices) {
            android.widget.Toast.makeText(this, getString(dev.aesy.module.R.string.aesy_clipboard_no_devices), android.widget.Toast.LENGTH_SHORT).show()
        } else if (result is LocalClipboardDecision.Sent) {
            android.widget.Toast.makeText(this, getString(dev.aesy.module.R.string.aesy_clipboard_sent, result.names.joinToString(", ")), android.widget.Toast.LENGTH_SHORT).show()
        } else if (result == LocalClipboardDecision.Empty) {
            android.widget.Toast.makeText(this, getString(dev.aesy.module.R.string.aesy_clipboard_empty), android.widget.Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}

class ClipboardTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, ClipboardReadActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = android.app.PendingIntent.getActivity(this, 3, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
