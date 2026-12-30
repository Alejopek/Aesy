package dev.aesy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!AesyService.hasPairedDevices(context)) return
        context.startForegroundService(Intent(context, AesyService::class.java))
    }
}
