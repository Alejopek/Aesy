package dev.aesy

/** Packet types emitted and handled by the Android feature modules. */
object PluginContracts {
    val SENDS = listOf(
        "kdeconnect.battery", "kdeconnect.share.request", "kdeconnect.notification",
        "kdeconnect.mpris", "kdeconnect.clipboard",
        "kdeconnect.mpris.request", "kdeconnect.systemvolume.request", "kdeconnect.ping",
        "kdeconnect.mousepad.request", "kdeconnect.findmyphone.request", "aesy.beat", "aesy.files",
        "aesy.ringing", "aesy.picture", "aesy.picture.request", "aesy.turn",
        "aesy.clips.request", "aesy.folder", "aesy.folder.request",
    )
    val ACCEPTS = listOf(
        "kdeconnect.ping", "kdeconnect.battery", "kdeconnect.findmyphone.request",
        "kdeconnect.share.request", "kdeconnect.notification", "kdeconnect.notification.request",
        "kdeconnect.notification.reply", "kdeconnect.notification.action", "kdeconnect.mpris.request",
        "kdeconnect.clipboard", "kdeconnect.clipboard.connect", "kdeconnect.mpris",
        "kdeconnect.systemvolume", "kdeconnect.mousepad.keyboardstate", "aesy.theme", "aesy.beat", "aesy.files",
        "aesy.ring", "aesy.ringing", "aesy.picture", "aesy.picture.request", "aesy.turn.request",
        "aesy.clips", "aesy.folder", "aesy.folder.request",
    )
}
