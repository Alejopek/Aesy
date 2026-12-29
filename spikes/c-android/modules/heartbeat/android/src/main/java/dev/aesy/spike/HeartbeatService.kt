package dev.aesy.spike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import kotlin.concurrent.thread

private object Core {
    init { System.loadLibrary("heartbeat") }

    external fun open(): Long
    external fun timeoutMs(): Int
    external fun step(id: Long, event: Int, now: Long): Int
    external fun close(id: Long): Int

    const val CONNECTED = 1
    const val RECEIVED = 2
    const val DISCONNECTED = 3
    const val TICK = 4
    const val WAIT = -1
    const val SEND = -2
    const val CUT = -3
}

class HeartbeatService : Service() {
    companion object {
        @Volatile private var active: HeartbeatService? = null
        @Volatile var idle = "Detenido"
        fun status() = active?.state ?: idle
    }

    @Volatile private var state = "Conectando…"
    private var worker: Thread? = null
    private lateinit var wake: PowerManager.WakeLock

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel("pulse", "Latidos", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        startForeground(1, Notification.Builder(this, channel.id)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Aesy C")
            .setContentText("Prueba de conexión con la PC")
            .setOngoing(true)
            .build())
        // El servicio en primer plano por sí solo no mantiene la CPU despierta.
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Aesy:Heartbeat")
        wake.acquire(40 * 60 * 1000L)
        active = this
        idle = "Detenido"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ip = intent?.getByteArrayExtra("ip")
        if (ip == null || ip.size != 4) {
            stopSelf()
        } else if (worker == null) {
            worker = thread(name = "heartbeat") {
                try {
                    runLoop(InetSocketAddress(InetAddress.getByAddress(ip), 41716))
                } catch (_: InterruptedException) {
                    // Detener también interrumpe la espera de reconexión.
                } catch (_: IllegalStateException) {
                    idle = "Error JNI"
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Log.i("AesyPulse", "onTaskRemoved")
    }

    override fun onDestroy() {
        active = null
        worker?.interrupt()
        if (wake.isHeld) wake.release()
        super.onDestroy()
    }

    private fun runLoop(address: InetSocketAddress) {
        // El handle de std.hot pertenece al hilo que lo creó.
        val id = Core.open()
        check(id != 0L)
        try {
            while (!Thread.currentThread().isInterrupted) {
                try {
                    SocketChannel.open().use { channel ->
                        channel.socket().connect(address, 5000)
                        channel.configureBlocking(false)
                        exchange(id, channel)
                    }
                } catch (_: IOException) {
                    // Tanto un error de transporte como el silencio pasan por la misma transición.
                }
                val delay = Core.step(id, Core.DISCONNECTED, SystemClock.elapsedRealtime())
                check(delay > 0)
                state = "Reconectando en $delay ms"
                Thread.sleep(delay.toLong())
            }
        } finally {
            Core.close(id)
        }
    }

    private fun exchange(id: Long, channel: SocketChannel) {
        val byte = ByteBuffer.allocate(1)
        val timeout = Core.timeoutMs().toLong()
        check(timeout > 0)
        var last = SystemClock.elapsedRealtime()
        check(Core.step(id, Core.CONNECTED, last) == Core.WAIT)
        Selector.open().use { selector ->
            channel.register(selector, SelectionKey.OP_READ)
            while (!Thread.currentThread().isInterrupted) {
                // Un despertar espurio no renueva el plazo. select(0) esperaría indefinidamente.
                val left = timeout - (SystemClock.elapsedRealtime() - last)
                var event = Core.TICK
                if (left > 0 && selector.select(left) > 0) {
                    selector.selectedKeys().clear()
                    byte.clear()
                    when (channel.read(byte)) {
                        -1 -> return
                        1 -> {
                            if (byte[0] != 'P'.code.toByte()) return
                            event = Core.RECEIVED
                        }
                    }
                }
                val now = SystemClock.elapsedRealtime()
                when (Core.step(id, event, now)) {
                    Core.SEND -> {
                        byte.clear()
                        byte.put(0, 'H'.code.toByte())
                        if (channel.write(byte) != 1) return
                        last = now
                        state = "Conectado"
                    }
                    Core.CUT -> return
                    Core.WAIT -> Unit
                    else -> error("JNI")
                }
            }
        }
    }
}
