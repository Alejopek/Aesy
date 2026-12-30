package dev.aesy

import android.content.Intent
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

class AesyModule : Module() {
    override fun definition() = ModuleDefinition {
        Name("Aesy")

        Events("onEvent")

        OnCreate {
            AesyService.eventSink = { line ->
                sendEvent("onEvent", mapOf("line" to line))
            }
        }

        OnActivityEntersForeground {
            AesyService.active?.broadcastAnnouncement()
        }

        Function("start") {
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

        Function("drain") {
            AesyService.events.drainJson()
        }
    }
}
