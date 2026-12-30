package dev.aesy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Al actualizarse la app, Android corta el servicio y no lo vuelve a prender.
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!AesyService.hasPairedDevices(context)) return
        context.startForegroundService(Intent(context, AesyService::class.java))
    }
}
