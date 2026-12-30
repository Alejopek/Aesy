package dev.aesy

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.OrientationEventListener

/** Mientras una PC muestra la cámara, le cuenta cómo está parado el teléfono. Si deja de preguntar, el sensor se apaga. */
class TurnPlugin(context: Context) : FeaturePlugin {
    private val main = Handler(Looper.getMainLooper())

    // Lo de acá para abajo se toca solo en el hilo principal.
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
        main.removeCallbacksAndMessages(null)
        val now = SystemClock.elapsedRealtime()
        until.values.removeIf { it <= now }
        if (until.isEmpty()) sensor.disable() else main.postDelayed(::check, until.values.min() - now)
    }

    private fun tell(deviceId: String) {
        val degrees = turn ?: return
        AesyService.active?.sendPacket(deviceId, JsonObj().put("type", "aesy.turn").put("body", JsonObj().put("turn", degrees)))
    }

    companion object {
        /** Lo mismo que `TURN_MS` en `core/`. */
        private const val ASK_MS = 60_000L
    }
}
