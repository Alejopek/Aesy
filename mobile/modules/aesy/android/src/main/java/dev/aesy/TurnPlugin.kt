package dev.aesy

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.OrientationEventListener

/** Mientras una PC muestra la cámara, le cuenta cómo está parado el teléfono y cuál es, porque por el cable puede haber otro. Si deja de preguntar, el sensor se apaga. */
class TurnPlugin(context: Context) : FeaturePlugin {
    private val main = Handler(Looper.getMainLooper())

    // Lo de acá para abajo se toca solo en el hilo principal.
    private val expire = Runnable(::check)
    private val until = HashMap<String, Long>()
    private var turn: Int? = null
    private val sensor = object : OrientationEventListener(context) {
        override fun onOrientationChanged(degrees: Int) {
            val now = quarterTurn(degrees, turn)
            if (now == turn) return
            turn = now
            until.keys.forEach(::tell)
        }
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        if (packet.str("type") != "aesy.turn.request") return
        val on = packet.obj("body")?.bool("on") ?: return
        main.post {
            if (on) {
                if (until.isEmpty()) { turn = null; sensor.enable() }
                until[deviceId] = SystemClock.elapsedRealtime() + ASK_MS
                tell(deviceId)
            } else until.remove(deviceId)
            check()
        }
    }

    override fun stop() {
        main.post { until.clear(); check() }
    }

    private fun check() {
        main.removeCallbacks(expire)
        val now = SystemClock.elapsedRealtime()
        until.values.removeIf { it <= now }
        if (until.isEmpty()) sensor.disable() else main.postDelayed(expire, until.values.min() - now)
    }

    private fun tell(deviceId: String) {
        // Acostado no se sabe, pero la PC igual tiene que saber cuál contesta.
        val body = JsonObj().put("model", Build.MODEL)
        turn?.let { body.put("turn", it) }
        AesyService.active?.sendPacket(deviceId, JsonObj().put("type", "aesy.turn").put("body", body))
    }

    companion object {
        /** Lo mismo que `TURN_MS` en `core/`. */
        private const val ASK_MS = 60_000L
    }
}
