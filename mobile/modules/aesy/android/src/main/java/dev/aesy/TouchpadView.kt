package dev.aesy

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.graphics.Color
import android.os.SystemClock
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import dev.aesy.module.R
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import kotlin.math.hypot

class AesyTouchpad(context: Context, appContext: AppContext) : ExpoView(context, appContext) {
    private val density = resources.displayMetrics.density
    private val gestures = TouchpadGestures(ViewConfiguration.get(context).scaledTouchSlop.toFloat())
    private var sender: TouchpadPacketQueue? = null
    private var deviceId = ""
    private var speed = 1f
    private var keyboard = false
    private var modifiers = ""
    private var held = false
    private var heldDevice = ""
    private var framePending = false
    private var moveX = 0f
    private var moveY = 0f
    private var scrollX = 0f
    private var scrollY = 0f
    private val frame = Choreographer.FrameCallback { _ ->
        framePending = false
        flushMoves()
    }
    private val touchpadKeyboard = TouchpadKeyboard(this, ::sendText, ::sendSpecial)
    private val connectionCheck = object : Runnable {
        override fun run() {
            if (!held) return
            if (AesyService.active?.onlinePairedDevices()?.none { it.first == heldDevice } != false) {
                gestures.cancel()
                consumeActions()
            } else postDelayed(this, 300)
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = context.getString(R.string.aesy_touchpad_description)
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun setDevice(value: String?) {
        val next = value.orEmpty()
        if (next != deviceId) { gestures.cancel(); consumeActions() }
        deviceId = next
    }

    fun setSpeed(value: Double?) { speed = (value ?: 1.0).toFloat().coerceIn(0.1f, 10f) }

    /** Las teclas que la interfaz deja apretadas: "ctrl", "alt", "shift" y "super", separadas por comas. */
    fun setModifiers(value: String?) {
        modifiers = value.orEmpty().split(',').filter { it in MODIFIERS }.joinToString("") { ",\"$it\":true" }
    }

    fun setKeyboard(value: Boolean?) {
        if (keyboard == (value == true)) return
        keyboard = value == true
        val input = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        if (keyboard) {
            requestFocus()
            post { input.restartInput(this); input.showSoftInput(this, 0) }
        } else input.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor(): Boolean = keyboard

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? = if (keyboard) touchpadKeyboard.configure(outAttrs) else null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val points = points(event, if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1)
        val now = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> gestures.down(points, now)
            MotionEvent.ACTION_MOVE -> gestures.move(points, now)
            MotionEvent.ACTION_POINTER_UP -> gestures.up(points, now)
            MotionEvent.ACTION_UP -> gestures.up(emptyList(), now)
            MotionEvent.ACTION_CANCEL -> gestures.cancel()
        }
        consumeActions()
        if (event.actionMasked == MotionEvent.ACTION_UP) postDelayed({ gestures.advance(SystemClock.uptimeMillis()); consumeActions() }, TouchpadGestures.DOUBLE_MS)
        return true
    }

    private fun points(event: MotionEvent, omit: Int): List<TouchPoint> = (0 until event.pointerCount).filter { it != omit }.map {
        TouchPoint(event.getPointerId(it), event.getX(it), event.getY(it))
    }

    private fun consumeActions() {
        for (action in gestures.drain()) when (action) {
            is TouchpadAction.Move -> { moveX += action.dx; moveY += action.dy; scheduleFrame() }
            is TouchpadAction.Scroll -> { scrollX += action.dx; scrollY += action.dy; scheduleFrame() }
            // Lo que falta mover va antes que el botón: si no, el clic cae en otro lugar.
            is TouchpadAction.Click -> { flushMoves(); sendClick(action.button) }
            TouchpadAction.Hold -> {
                flushMoves()
                held = true
                heldDevice = deviceId
                sendFlag("singlehold", heldDevice)
                removeCallbacks(connectionCheck)
                postDelayed(connectionCheck, 300)
            }
            TouchpadAction.Release -> { flushMoves(); release() }
        }
    }

    private fun scheduleFrame() {
        if (!framePending) { framePending = true; Choreographer.getInstance().postFrameCallback(frame) }
    }

    private fun flushMoves() {
        if (deviceId.isEmpty()) { moveX = 0f; moveY = 0f; scrollX = 0f; scrollY = 0f; return }
        if (moveX != 0f || moveY != 0f) {
            val (dx, dy) = moveX / density to moveY / density
            val gain = (1f + (hypot(dx, dy) / 29f).coerceAtMost(1.5f)) * BASE * speed
            sender?.move(deviceId, dx * gain, dy * gain)
            moveX = 0f
            moveY = 0f
        }
        if (scrollX != 0f || scrollY != 0f) {
            sender?.move(deviceId, scrollX / density * speed, scrollY / density * speed, scroll = true)
            scrollX = 0f
            scrollY = 0f
        }
    }

    private fun sendClick(button: Button) {
        val flag = when (button) { Button.LEFT -> "singleclick"; Button.DOUBLE -> "doubleclick"; Button.RIGHT -> "rightclick"; Button.MIDDLE -> "middleclick" }
        sendFlag(flag)
    }

    private fun sendFlag(flag: String, target: String = deviceId) {
        if (target.isNotEmpty()) sender?.packet(target, "{\"$flag\":true}")
    }

    private fun release() {
        if (held) {
            held = false
            removeCallbacks(connectionCheck)
            sendFlag("singlerelease", heldDevice)
            heldDevice = ""
        }
    }

    private fun sendText(text: String) {
        if (deviceId.isNotEmpty()) sender?.packet(deviceId, "{\"key\":${JsonStr(text).toJson()}$modifiers}")
    }

    private fun sendSpecial(key: Int, meta: Int) {
        if (deviceId.isEmpty()) return
        var with = modifiers
        for ((name, bit) in META) if (meta and bit != 0 && name !in with) with += ",\"$name\":true"
        sender?.packet(deviceId, "{\"specialKey\":$key$with}")
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (!gainFocus) { gestures.cancel(); consumeActions() }
    }

    // Otra pantalla encima desmonta la vista y después la vuelve a montar.
    /** Sin esto el Wi-Fi del teléfono duerme entre paquetes y el puntero llega a los saltos. Gasta: solo mientras se usa. */
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        ?.createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Aesy:Touchpad")
        ?.apply { setReferenceCounted(false) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        wifi?.acquire()
        sender = TouchpadPacketQueue { id, body ->
            AesyService.active?.sendPacket(id, JsonObj().put("type", "kdeconnect.mousepad.request").put("body", Json.parseObj(body) ?: JsonObj()))
        }
    }

    override fun onDetachedFromWindow() {
        wifi?.release()
        gestures.cancel()
        consumeActions()
        Choreographer.getInstance().removeFrameCallback(frame)
        framePending = false
        removeCallbacks(connectionCheck)
        sender?.close()
        sender = null
        super.onDetachedFromWindow()
    }

    companion object {
        /** Puntos de la PC por dp del teléfono, yendo despacio. */
        private const val BASE = 1.6f
        private val META = listOf("ctrl" to KeyEvent.META_CTRL_ON, "alt" to KeyEvent.META_ALT_ON, "shift" to KeyEvent.META_SHIFT_ON, "super" to KeyEvent.META_META_ON)
        private val MODIFIERS = META.map { it.first }
    }
}
