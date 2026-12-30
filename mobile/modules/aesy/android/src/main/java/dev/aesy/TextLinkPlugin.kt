package dev.aesy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.aesy.module.R

class TextLinkPlugin(private val context: Context) : FeaturePlugin {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private var nextId = 500

    init {
        val ch = NotificationChannel(
            CHANNEL_SHARE,
            context.getString(R.string.aesy_channel_share),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        nm.createNotificationChannel(ch)
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        if (packet.str("type") != "kdeconnect.share.request") return
        val body = packet.obj("body") ?: return
        if (body.str("filename") != null) return
        val url = body.str("url")
        val text = url ?: body.str("text") ?: return
        val isLink = url != null && FilesCore.isWebUrl(url)

        val id = nextId++
        val copyIntent = PendingIntent.getBroadcast(
            context,
            id,
            Intent(context, CopyTextReceiver::class.java).putExtra("text", text),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = Notification.Builder(context, CHANNEL_SHARE)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(context.getString(if (isLink) R.string.aesy_share_received_link else R.string.aesy_share_received_text))
            .setContentText(text.take(200))
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.aesy_share_copy), copyIntent).build())

        // EN-1: solo se abre http o https al tocar.
        if (isLink) {
            val openIntent = PendingIntent.getActivity(
                context,
                id,
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            b.addAction(Notification.Action.Builder(null, context.getString(R.string.aesy_share_open), openIntent).build())
        }
        nm.notify(id, b.build())
    }

    companion object {
        const val CHANNEL_SHARE = "aesy_share"
    }
}

class CopyTextReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = intent.getStringExtra("text") ?: return
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Aesy", text))
    }
}
