package dev.aesy.spike

import android.content.Intent
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

class HeartbeatModule : Module() {
    override fun definition() = ModuleDefinition {
        Name("Heartbeat")

        Function("start") { ip: String ->
            val parts = ip.split('.')
            if (parts.size != 4 || parts.any { it.toIntOrNull() !in 0..255 || it.length > 3 || !it.all(Char::isDigit) }) {
                HeartbeatService.idle = "IPv4 inválida"
            } else {
                val context = requireNotNull(appContext.reactContext)
                val bytes = ByteArray(4) { parts[it].toInt().toByte() }
                context.startForegroundService(
                    Intent(context, HeartbeatService::class.java).putExtra("ip", bytes)
                )
            }
            Unit
        }

        Function("stop") {
            val context = requireNotNull(appContext.reactContext)
            HeartbeatService.idle = "Detenido"
            context.stopService(Intent(context, HeartbeatService::class.java))
        }

        Function("status") { HeartbeatService.status() }
    }
}
