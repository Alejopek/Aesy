package dev.aesy

import android.app.Activity
import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

class AesyModule : Module() {
    private val leaving = LifecycleEventObserver { owner, event ->
        if (event == Lifecycle.Event.ON_STOP) AppIcon.wear((owner as Activity).applicationContext)
    }

    override fun definition() = ModuleDefinition {
        Name("Aesy")

        Events("onEvent")

        View(AesyTouchpad::class) {
            Prop("device") { view: AesyTouchpad, value: String? -> view.setDevice(value) }
            Prop("speed") { view: AesyTouchpad, value: Double? -> view.setSpeed(value) }
            Prop("keyboard") { view: AesyTouchpad, value: Boolean? -> view.setKeyboard(value) }
            Prop("modifiers") { view: AesyTouchpad, value: String? -> view.setModifiers(value) }
        }

        View(AesyInk::class) {
            Prop("art") { view: AesyInk, value: String? -> view.setArt(value) }
        }

        OnActivityEntersForeground {
            attach()
            AesyService.active?.broadcastAnnouncement()
        }

        OnActivityEntersBackground {
            AesyService.eventSink = null
        }

        Function("start") {
            // La pantalla ya puede estar al frente cuando se carga el módulo.
            attach()
            val context = appContext.reactContext ?: return@Function false
            val intent = Intent(context, AesyService::class.java).putExtra("announce", true)
            context.startForegroundService(intent)
            true
        }

        Function("request") { json: String ->
            val svc = AesyService.active ?: return@Function JsonObj()
                .put("ok", false)
                .put("why", AesyService.fatalError ?: "stopped")
                .toJson()
            svc.request(json)
        }
    }

    private fun attach() {
        AesyService.eventSink = { line -> sendEvent("onEvent", mapOf("line" to line)) }
        // Agregar dos veces el mismo no hace nada.
        appContext.currentActivity?.run { runOnUiThread { (this as? LifecycleOwner)?.lifecycle?.addObserver(leaving) } }
    }
}
