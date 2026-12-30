package dev.aesy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import dev.aesy.module.R

class BatteryPlugin(private val context: Context) : FeaturePlugin {
    @Volatile private var lastPercent = -1
    @Volatile private var lastCharging = false
    @Volatile var remotePercent: Int? = null
        private set
    @Volatile var remoteCharging: Boolean = false
        private set

    private var sendFn: ((String, JsonObj) -> Unit)? = null
    private val connectedIds = LinkedHashSet<String>()
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val (percent, charging) = readBattery(intent)
            if (percent == lastPercent && charging == lastCharging) return
            lastPercent = percent
            lastCharging = charging
            val send = sendFn ?: return
            val pkt = batteryPacket(percent, charging)
            synchronized(connectedIds) {
                for (id in connectedIds) send(id, pkt)
            }
        }
    }

    fun start(send: (String, JsonObj) -> Unit) {
        sendFn = send
        if (!receiverRegistered) {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            receiverRegistered = true
        }
    }

    override fun onDeviceConnected(deviceId: String, send: (String, JsonObj) -> Unit) {
        sendFn = send
        synchronized(connectedIds) { connectedIds.add(deviceId) }
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (sticky != null) {
            val (percent, charging) = readBattery(sticky)
            lastPercent = percent
            lastCharging = charging
            send(deviceId, batteryPacket(percent, charging))
        }
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        if (packet.str("type") != "kdeconnect.battery") return
        val body = packet.obj("body") ?: return
        val charge = body.long("currentCharge")?.toInt()
        remotePercent = if (charge != null && charge in 0..100) charge else null
        remoteCharging = body.bool("isCharging") == true
    }

    fun setConnected(ids: Set<String>) {
        synchronized(connectedIds) {
            connectedIds.clear()
            connectedIds.addAll(ids)
        }
    }

    override fun stop() {
        if (receiverRegistered) {
            try { context.unregisterReceiver(receiver) } catch (_: IllegalArgumentException) {}
            receiverRegistered = false
        }
    }

    private fun readBattery(intent: Intent): Pair<Int, Boolean> {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return percent to charging
    }

    private fun batteryPacket(percent: Int, charging: Boolean): JsonObj {
        val body = JsonObj()
            .put("currentCharge", percent)
            .put("isCharging", charging)
            .put("thresholdEvent", if (percent in 0..15 && !charging) 1 else 0)
        return JsonObj().put("type", "kdeconnect.battery").put("body", body)
    }
}

class PingPlugin(private val context: Context) : FeaturePlugin {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private var nextId = 100

    init {
        val ch = NotificationChannel(CHANNEL_PING, context.getString(R.string.aesy_channel_ping), NotificationManager.IMPORTANCE_DEFAULT)
        nm.createNotificationChannel(ch)
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        if (packet.str("type") != "kdeconnect.ping") return
        val msg = packet.obj("body")?.str("message")?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.aesy_ping_default)
        val note = Notification.Builder(context, CHANNEL_PING)
            .setSmallIcon(R.drawable.aesy_mark)
            .setContentTitle(context.getString(R.string.aesy_app_name))
            .setContentText(msg)
            .setAutoCancel(true)
            .build()
        nm.notify(nextId++, note)
    }

    companion object {
        const val CHANNEL_PING = "aesy_ping"
    }
}

class FindMyPhonePlugin(private val context: Context) : FeaturePlugin {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private val volumePolicy = RingVolumePolicy()
    private val timeoutStop = Runnable { stopAlarm() }

    init {
        val ch = NotificationChannel(CHANNEL_ALARM, context.getString(R.string.aesy_channel_alarm), NotificationManager.IMPORTANCE_HIGH)
        nm.createNotificationChannel(ch)
        instance = this
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        when (packet.str("type")) {
            "aesy.ring" -> {
                val on = packet.obj("body")?.bool("on") ?: return
                main.post { if (on) startAlarm(deviceId) else stopAlarm() }
            }
            "kdeconnect.findmyphone.request" -> main.post {
                if (volumePolicy.isActive()) stopAlarm() else startAlarm(deviceId)
            }
        }
    }

    override fun onDeviceConnected(deviceId: String, send: (String, JsonObj) -> Unit) {
        if (volumePolicy.isActive()) send(deviceId, ringPacket(true))
    }

    @Synchronized
    private fun startAlarm(by: String) {
        val currentVolume = try { audio.getStreamVolume(AudioManager.STREAM_ALARM) } catch (_: SecurityException) { null }
        val changed = volumePolicy.start(currentVolume)
        try {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            audio.setStreamVolume(AudioManager.STREAM_ALARM, max, 0)
        } catch (_: SecurityException) {
            // No molestar puede impedir cambiar el volumen de alarma.
        }

        player?.release()
        player = null

        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
            player = mp
        } catch (_: Exception) {
            player = null
        }

        vibrate(true)

        val stopIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, StopAlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val note = Notification.Builder(context, CHANNEL_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(context.getString(R.string.aesy_alarm_title))
            .setContentText(context.getString(R.string.aesy_alarm_text))
            .setOngoing(true)
            .setContentIntent(stopIntent)
            .setDeleteIntent(stopIntent)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.aesy_alarm_stop), stopIntent).build())
            .build()
        nm.notify(NOTIF_ID, note)

        main.removeCallbacks(timeoutStop)
        main.postDelayed(timeoutStop, 60_000L)
        if (changed) publishRing(true, by)
    }

    @Synchronized
    fun stopAlarm() {
        main.removeCallbacks(timeoutStop)
        try {
            player?.stop()
        } catch (_: IllegalStateException) {}
        player?.release()
        player = null
        vibrate(false)
        val stopped = volumePolicy.stop()
        stopped.restoreVolume?.let { vol ->
            try { audio.setStreamVolume(AudioManager.STREAM_ALARM, vol, 0) } catch (_: SecurityException) {}
        }
        nm.cancel(NOTIF_ID)
        if (stopped.changed) publishRing(false, "")
    }

    override fun stop() {
        main.post { stopAlarm() }
        if (instance === this) instance = null
    }

    private fun vibrate(on: Boolean) {
        val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        } ?: return
        if (on) {
            vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 300), 0))
        } else {
            vib.cancel()
        }
    }

    private fun publishRing(on: Boolean, by: String) {
        val service = AesyService.active ?: return
        service.ringing(on, by)
        for ((id, _) in service.onlinePairedDevices()) service.sendPacket(id, ringPacket(on))
    }

    private fun ringPacket(on: Boolean): JsonObj = JsonObj()
        .put("type", "aesy.ringing")
        .put("body", JsonObj().put("on", on))

    companion object {
        const val CHANNEL_ALARM = "aesy_alarm"
        const val NOTIF_ID = 42
        @Volatile var instance: FindMyPhonePlugin? = null
    }
}

class StopAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        FindMyPhonePlugin.instance?.stopAlarm()
    }
}
