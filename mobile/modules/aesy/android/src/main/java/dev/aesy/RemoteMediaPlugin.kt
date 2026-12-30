package dev.aesy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.aesy.module.R

/** Lo que suena en la PC como si sonara en el teléfono: pantalla de bloqueo, ajustes rápidos, auriculares y teclas de volumen. */
class RemoteMediaPlugin(private val context: Context) : FeaturePlugin {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val players = RemotePlayers()
    private val session = MediaSession(context, "Aesy")
    @Volatile private var enabled = true

    // Lo de acá para abajo se toca solo en el hilo principal.
    private var shown: RemotePlayerState? = null
    private var redraw = false
    private var cover: Bitmap? = null
    private var coverKey: String? = null
    private var volume: VolumeProvider? = null
    private var volumeOf: RemotePlayerId? = null
    private val pending = PendingVolume({ main.postDelayed(it, VOLUME_WINDOW_MS) }) { id, level ->
        ask(id.deviceId) { put("player", id.player).put("setVolume", level) }
    }

    init {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.aesy_channel_remote_media), NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
        })
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = performAction("Play")
            override fun onPause() = performAction("Pause")
            override fun onStop() = performAction("Stop")
            override fun onSkipToNext() = performAction("Next")
            override fun onSkipToPrevious() = performAction("Previous")
            override fun onSeekTo(pos: Long) {
                val id = shown?.id ?: return
                ask(id.deviceId) { put("player", id.player).put("SetPosition", pos.coerceIn(0, RemotePlayers.MAX_POSITION_MS)) }
            }
        }, main)
    }

    fun setEnabled(on: Boolean) {
        enabled = on
        if (on) AesyService.active?.onlinePairedDevices()?.forEach { (id, _) -> askList(id) } else players.deviceIds().forEach(players::disconnected)
        refresh()
    }

    override fun onDeviceConnected(deviceId: String, send: (String, JsonObj) -> Unit) {
        if (enabled) askList(deviceId)
    }

    /** Los conectados que tienen permitida la multimedia. */
    fun devicesChanged(ids: Set<String>) {
        val known = players.deviceIds()
        if (known == ids) return
        (known - ids).forEach(players::disconnected)
        if (enabled) (ids - known).forEach(::askList)
        refresh()
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        if (!enabled || packet.str("type") != "kdeconnect.mpris") return
        val body = packet.obj("body") ?: return
        val list = body.arr("playerList")
        if (list != null) {
            val names = list.items.asSequence().take(RemotePlayers.MAX_PLAYERS).mapNotNull { (it as? JsonStr)?.value }.toList()
            for (player in players.playerList(deviceId, names)) {
                ask(deviceId) { put("player", player).put("requestNowPlaying", true).put("requestVolume", true) }
            }
        } else {
            val patch = HashMap<String, Any>()
            for (field in FIELDS) when (val value = body[field]) {
                is JsonStr -> patch[field] = value.value
                is JsonBool -> patch[field] = value.value
                is JsonNum -> value.raw.toLongOrNull()?.let { patch[field] = it }
                else -> Unit
            }
            players.update(deviceId, body.str("player") ?: return, patch, SystemClock.elapsedRealtime())
        }
        refresh()
    }

    fun dismiss() {
        players.dismiss()
        refresh()
    }

    /** Sobre lo que se ve: el elegido puede no haber contado todavía qué suena. */
    fun performAction(action: String) {
        if (action !in ACTIONS) return
        val id = shown?.id ?: return
        ask(id.deviceId) { put("player", id.player).put("action", action) }
    }

    /** Cambió si se bajan o no: la que se muestra se vuelve a pedir. */
    fun recover() {
        main.post { coverKey = null; redraw = true; render() }
    }

    fun pictureReady(key: String, bytes: ByteArray) {
        main.post {
            if (key != coverKey) return@post
            cover = decode(bytes)
            redraw = true
            render()
        }
    }

    override fun stop() {
        enabled = false
        main.post {
            main.removeCallbacksAndMessages(null)
            hide()
            session.release()
        }
    }

    private fun refresh() {
        main.post { render() }
    }

    private fun render() {
        if (!enabled || players.currentId() == null) {
            hide()
            return
        }
        // El elegido todavía no contó qué suena: queda lo de antes hasta que conteste.
        val state = players.selected()
        if (state == null) {
            // Salvo que lo de antes ya no exista: los botones no serían de lo que se ve.
            if (shown?.let { players.has(it.id) } == false) hide()
            return
        }
        // Lo que ya estaba en pausa al conectarse no aparece solo.
        if (!session.isActive && !state.isPlaying) return
        // Sin ella se vuelve a pedir: con otra conexión, lo que se esperaba por la anterior no llega.
        if (coverKey != state.artKey || cover == null) {
            coverKey = state.artKey
            cover = state.artKey?.let { AesyService.active?.requestPicture(state.id.deviceId, "player", it) }?.let(::decode)
            if (cover != null) redraw = true
        }
        val was = shown
        val changed = redraw || was?.copy(positionMs = state.positionMs, positionUpdateTimeMs = state.positionUpdateTimeMs, volume = state.volume) != state
        shown = state
        redraw = false
        if (changed) {
            session.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, state.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, state.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, state.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, state.lengthMs)
                    .apply { cover?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
                    .build(),
            )
        }
        var actions = 0L
        if (state.canPlay) actions = actions or PlaybackState.ACTION_PLAY
        if (state.canPause) actions = actions or PlaybackState.ACTION_PAUSE
        if (state.canPlay || state.canPause) actions = actions or PlaybackState.ACTION_PLAY_PAUSE
        if (state.canStop) actions = actions or PlaybackState.ACTION_STOP
        if (state.canGoNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if (state.canGoPrevious) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (state.canSeek) actions = actions or PlaybackState.ACTION_SEEK_TO
        val now = SystemClock.elapsedRealtime()
        session.setPlaybackState(
            PlaybackState.Builder().setActions(actions)
                .setState(if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, state.positionAt(now), if (state.isPlaying) 1f else 0f, now)
                .build(),
        )
        setVolume(state)
        if (!session.isActive) session.isActive = true
        if (changed) nm.notify(NOTIFICATION_ID, buildNotification(state))
    }

    private fun setVolume(state: RemotePlayerState) {
        val level = state.volume
        if (level == null) {
            if (volume != null || !session.isActive) localVolume()
            return
        }
        val provider = volume
        if (provider != null && volumeOf == state.id) {
            // Mientras se está moviendo desde acá, lo que contesta la PC ya es viejo.
            if (!pending.moving && provider.currentVolume != level) provider.currentVolume = level
            return
        }
        volumeOf = state.id
        volume = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, level) {
            override fun onSetVolumeTo(volume: Int) = move(volume.coerceIn(0, 100))
            override fun onAdjustVolume(direction: Int) {
                if (direction != 0) move(RemotePlayers.stepVolume(currentVolume, direction))
            }

            private fun move(to: Int) {
                currentVolume = to
                pending.move(state.id, to)
            }
        }.also(session::setPlaybackToRemote)
    }

    private fun localVolume() {
        volume = null
        volumeOf = null
        session.setPlaybackToLocal(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
    }

    private fun askList(deviceId: String) = ask(deviceId) { put("requestPlayerList", true) }

    private fun ask(deviceId: String, body: JsonObj.() -> Unit) {
        AesyService.active?.sendPacket(deviceId, JsonObj().put("type", "kdeconnect.mpris.request").put("body", JsonObj().apply(body)))
    }

    private fun buildNotification(state: RemotePlayerState): Notification {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.let { PendingIntent.getActivity(context, 71, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        val service = { request: Int, intent: Intent -> PendingIntent.getService(context, request, intent.setClass(context, AesyService::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        val button = { request: Int, icon: Int, label: Int, action: String ->
            Notification.Action.Builder(Icon.createWithResource(context, icon), context.getString(label), service(request, Intent(ACTION_MEDIA).putExtra("media_action", action))).build()
        }
        val buttons = buildList {
            if (state.canGoPrevious) add(button(73, android.R.drawable.ic_media_previous, R.string.aesy_media_previous, "Previous"))
            if (state.isPlaying && state.canPause) add(button(74, android.R.drawable.ic_media_pause, R.string.aesy_media_pause, "Pause"))
            if (!state.isPlaying && state.canPlay) add(button(75, android.R.drawable.ic_media_play, R.string.aesy_media_play, "Play"))
            if (state.canGoNext) add(button(76, android.R.drawable.ic_media_next, R.string.aesy_media_next, "Next"))
        }
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.aesy_mark)
            .setLargeIcon(cover)
            .setContentTitle(state.title.ifBlank { state.id.player })
            .setContentText(listOf(state.artist, state.album).filter { it.isNotBlank() }.joinToString(" · "))
            .setSubText(AesyService.active?.onlinePairedDevices()?.firstOrNull { it.first == state.id.deviceId }?.second)
            .setContentIntent(open)
            .setDeleteIntent(service(72, Intent(ACTION_DISMISS_REMOTE)))
            .setOngoing(state.isPlaying)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(*buttons.indices.toList().toIntArray()))
            .apply { buttons.forEach(::addAction) }
            .build()
    }

    private fun hide() {
        if (!session.isActive) return
        // Apagada no se queda con los botones de los auriculares ni con las teclas de volumen.
        session.isActive = false
        nm.cancel(NOTIFICATION_ID)
        localVolume()
        shown = null
        cover = null
        coverKey = null
    }

    private fun decode(bytes: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)

    companion object {
        const val CHANNEL = "aesy_remote_media"
        const val NOTIFICATION_ID = 43
        const val ACTION_DISMISS_REMOTE = "dev.aesy.action.DISMISS_REMOTE_MEDIA"
        const val ACTION_MEDIA = "dev.aesy.action.REMOTE_MEDIA"
        private const val VOLUME_WINDOW_MS = 60L
        private val ACTIONS = setOf("Play", "Pause", "Stop", "Next", "Previous")
        private val FIELDS = listOf("title", "artist", "album", "isPlaying", "canPlay", "canPause", "canGoNext", "canGoPrevious", "canSeek", "canStop", "pos", "length", "volume", "aesyArt")
    }
}
