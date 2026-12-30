package dev.aesy

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Bridges Android media sessions to the bounded, Android-free MPRIS policy. */
class MediaPlugin(context: Context) : FeaturePlugin {
    private val appContext = context.applicationContext
    private val policy = MediaPolicy(context.packageName)
    private val handler = Handler(Looper.getMainLooper())
    private val controllers = LinkedHashMap<String, MediaController>()
    private val callbacks = LinkedHashMap<String, MediaController.Callback>()
    private val playerNames = LinkedHashMap<String, String>()
    /** La vuelta de la última carátula pedida. `metadata` es un objeto nuevo en cada lectura: no sirve para saber si cambió. */
    private val artTokens = LinkedHashMap<String, Int>()
    private var artTurn = 0
    private val audio = appContext.getSystemService(AudioManager::class.java)
    private val artKeys = LinkedHashMap<String, String>()
    private val artWorker = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(16), { r -> Thread(r, "aesy-media-art").apply { isDaemon = true } }, ThreadPoolExecutor.DiscardOldestPolicy())
    private var flushPosted = false
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == "android.media.VOLUME_CHANGED_ACTION") refreshSessions()
        }
    }

    init {
        val volume = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= 33) appContext.registerReceiver(volumeReceiver, volume, Context.RECEIVER_NOT_EXPORTED)
        else appContext.registerReceiver(volumeReceiver, volume)
    }

    fun sessionsChanged(sessions: List<MediaController>) {
        if (Looper.myLooper() != handler.looper) {
            handler.post { sessionsChanged(sessions) }
            return
        }
        val accepted = sessions.take(MediaPolicy.MAX_PLAYERS)
        val next = LinkedHashMap<String, MediaController>()
        val identities = accepted.map { sessionId(it) to appName(it.packageName) }
        val names = policy.assignPlayerNames(identities)
        accepted.forEach { fresh ->
            val id = sessionId(fresh)
            next[id] = controllers[id] ?: fresh
        }
        for ((id, controller) in controllers.toMap()) {
            if (id !in next) {
                callbacks.remove(id)?.let { controller.unregisterCallback(it) }
            }
        }
        for ((id, controller) in next) {
            if (callbacks[id] == null) {
                val callback = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) = refreshSessions()
                    override fun onMetadataChanged(metadata: MediaMetadata?) {
                        artTokens.remove(id)
                        refreshSessions()
                    }
                    override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = refreshSessions()
                }
                callbacks[id] = callback
                try { controller.registerCallback(callback, handler) } catch (_: RuntimeException) {}
            }
        }
        controllers.clear()
        controllers.putAll(next)
        artTokens.keys.retainAll(next.keys)
        artKeys.keys.retainAll(next.keys)
        playerNames.clear()
        playerNames.putAll(names)
        publish(policy.update(next.map { (id, controller) -> snapshot(controller, names[id].orEmpty()) }, SystemClock.elapsedRealtime()))
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        handler.post { handlePacket(deviceId, packet) }
    }

    private fun handlePacket(deviceId: String, packet: JsonObj) {
        if (deviceId !in AesyService.active?.onlinePairedDevices().orEmpty().map { it.first }.toSet()) return
        if (packet.str("type") != "kdeconnect.mpris.request") return
        val body = packet.obj("body") ?: return
        if (body.bool("requestPlayerList") == true) {
            refreshSessions()
            AesyService.active?.sendPacket(deviceId, playerListPacket(policy.playerList()))
            for (player in policy.playerList()) {
                policy.nowPlaying(player, SystemClock.elapsedRealtime())?.let { sendDelta(deviceId, it) }
            }
            return
        }
        val player = body.str("player")?.take(MediaPolicy.MAX_TEXT_CHARS) ?: return
        val now = SystemClock.elapsedRealtime()
        if (body.bool("requestNowPlaying") == true || body.bool("requestVolume") == true) {
            refreshSessions()
            policy.nowPlaying(player, now)?.let { sendDelta(deviceId, it) }
            return
        }
        val command = policy.accept(
            player = player,
            action = body.str("action"),
            seekUs = body.long("Seek"),
            setPositionMs = body.long("SetPosition"),
            setVolume = body.long("setVolume"),
        ) ?: return
        val session = playerNames.entries.firstOrNull { it.value == player }?.key ?: return
        val controller = controllers[session] ?: return
        try {
            when (command) {
                MediaCommand.Play -> controller.transportControls.play()
                MediaCommand.Pause -> controller.transportControls.pause()
                MediaCommand.Toggle -> if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) controller.transportControls.pause() else controller.transportControls.play()
                MediaCommand.Stop -> controller.transportControls.stop()
                MediaCommand.Next -> controller.transportControls.skipToNext()
                MediaCommand.Previous -> controller.transportControls.skipToPrevious()
                is MediaCommand.SeekTo -> controller.transportControls.seekTo(command.positionMs)
                is MediaCommand.Volume -> {
                    val info = controller.playbackInfo ?: return
                    if (info.maxVolume > 0 && info.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL) {
                        val stream = streamOf(info)
                        audio.setStreamVolume(stream, MediaPolicy.stepOf(command.percent, info.maxVolume), 0)
                        AesyService.active?.sendPacket(deviceId, JsonObj().put("type", "kdeconnect.mpris").put("body", JsonObj()
                            .put("player", player).put("volume", MediaPolicy.percentOf(audio.getStreamVolume(stream), info.maxVolume))))
                        publish(policy.update(controllers.map { (id, c) -> snapshot(c, playerNames[id].orEmpty()) }, SystemClock.elapsedRealtime()))
                    } else if (info.volumeControl == VolumeProvider.VOLUME_CONTROL_ABSOLUTE && info.maxVolume > 0) {
                        controller.setVolumeTo(MediaPolicy.stepOf(command.percent, info.maxVolume), 0)
                    }
                }
            }
        } catch (_: RuntimeException) {}
    }

    override fun stop() {
        if (Looper.myLooper() != handler.looper) {
            handler.post { stop() }
            return
        }
        handler.removeCallbacksAndMessages(null)
        artWorker.shutdownNow()
        try { appContext.unregisterReceiver(volumeReceiver) } catch (_: IllegalArgumentException) {}
        for ((id, controller) in controllers) callbacks[id]?.let { controller.unregisterCallback(it) }
        callbacks.clear()
        controllers.clear()
        playerNames.clear()
        artTokens.clear()
        artKeys.clear()
        policy.update(emptyList(), SystemClock.elapsedRealtime())
    }

    private fun refreshSessions() {
        AesyNotificationListener.active?.let { sessionsChanged(it.activeSessions()) }
            ?: sessionsChanged(emptyList())
    }

    private fun snapshot(controller: MediaController, player: String): MediaSnapshot {
        val metadata = controller.metadata
        scheduleArtwork(controller, metadata)
        val state = controller.playbackState
        val actions = state?.actions ?: 0L
        val info = controller.playbackInfo
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val position = state?.position ?: 0L
        val volume = info?.takeIf { it.maxVolume > 0 && (it.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL || it.volumeControl == VolumeProvider.VOLUME_CONTROL_ABSOLUTE) }?.let {
            val local = it.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
            MediaPolicy.percentOf(if (local) audio.getStreamVolume(streamOf(it)) else it.currentVolume, it.maxVolume)
        }
        return MediaSnapshot(
            player = player,
            packageName = controller.packageName,
            title = metadata?.getText(MediaMetadata.METADATA_KEY_TITLE)?.toString().orEmpty(),
            artist = metadata?.getText(MediaMetadata.METADATA_KEY_ARTIST)?.toString().orEmpty(),
            album = metadata?.getText(MediaMetadata.METADATA_KEY_ALBUM)?.toString().orEmpty(),
            isPlaying = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING,
            canPlay = actions and (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L,
            canPause = actions and (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE) != 0L,
            canGoNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
            canGoPrevious = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
            canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            canStop = actions and PlaybackState.ACTION_STOP != 0L,
            positionMs = position,
            lengthMs = duration,
            volume = volume,
            artKey = artKeys[sessionId(controller)],
            lastPositionUpdateTimeMs = state?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            playbackSpeed = state?.playbackSpeed?.toDouble() ?: 1.0,
        )
    }

    /** Una sesión puede no decir su flujo, y ese valor no se le puede preguntar a `AudioManager`. */
    private fun streamOf(info: MediaController.PlaybackInfo): Int =
        info.audioAttributes?.volumeControlStream?.takeIf { it >= 0 } ?: AudioManager.STREAM_MUSIC

    private fun sessionId(controller: MediaController): String = controller.sessionToken.toString()

    private fun appName(packageName: String): String = try {
        appContext.packageManager.getApplicationLabel(appContext.packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) { packageName }

    private fun publish(emissions: List<MediaEmission>) {
        emissions.forEach { emission ->
            for ((device, _) in AesyService.active?.onlinePairedDevices().orEmpty()) when (emission) {
                is MediaEmission.PlayerList -> AesyService.active?.sendPacket(device, playerListPacket(emission.players))
                is MediaEmission.Delta -> sendDelta(device, emission)
            }
        }
        scheduleFlush()
    }

    private fun MediaEmission.Delta.packet(): JsonObj {
        val body = JsonObj().put("player", player)
        for ((key, value) in fields) when (value) {
            is String -> body.put(key, value)
            is Boolean -> body.put(key, value)
            is Long -> body.put(key, value)
            is Int -> body.put(key, value)
        }
        return JsonObj().put("type", "kdeconnect.mpris").put("body", body)
    }

    private fun playerListPacket(players: List<String>): JsonObj = JsonObj()
        .put("type", "kdeconnect.mpris")
        .put("body", JsonObj().put("playerList", JsonArray(players.map { JsonStr(it) }.toMutableList())))

    private fun sendDelta(device: String, delta: MediaEmission.Delta) {
        // Antes de mandarlo: la respuesta con el pedido puede llegar enseguida.
        (delta.fields["aesyArt"] as? String)?.takeIf { it.isNotEmpty() }?.let { AesyService.active?.markPictureSent(device, "player", it) }
        AesyService.active?.sendPacket(device, delta.packet())
    }

    private fun scheduleArtwork(controller: MediaController, metadata: MediaMetadata?) {
        val id = sessionId(controller)
        if (metadata == null) {
            artTokens.remove(id)
            artKeys.remove(id)
            return
        }
        if (id in artTokens) return
        val token = ++artTurn
        artTokens[id] = token
        val direct = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val uri = sequenceOf(
            metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI),
            metadata.getString(MediaMetadata.METADATA_KEY_ART_URI),
            metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI),
        ).mapNotNull { it?.let(Uri::parse) }.firstOrNull { it.scheme == "content" }
        if (direct == null && uri == null) {
            artKeys.remove(id)
            return
        }
        artWorker.execute {
            val bitmap = direct ?: uri?.let { PictureCodec.readContentBitmap(appContext.contentResolver, it, MAX_ART_SIDE) }
            val encoded = bitmap?.let { PictureCodec.encode(it, MAX_ART_SIDE) }
            if (direct == null) bitmap?.recycle()
            handler.post {
                if (id !in controllers || artTokens[id] != token) return@post
                val previous = artKeys[id]
                if (encoded == null || AesyService.active?.storePicture("player", encoded.key, encoded.bytes, (artKeys - id).values.toSet() + encoded.key) != true) artKeys.remove(id) else {
                    artKeys[id] = encoded.key
                }
                if (previous != artKeys[id]) publish(policy.update(controllers.map { (session, c) -> snapshot(c, playerNames[session].orEmpty()) }, SystemClock.elapsedRealtime()))
            }
        }
    }

    private fun scheduleFlush() {
        if (flushPosted) return
        val due = policy.nextDueMs() ?: return
        flushPosted = true
        handler.postDelayed({
            flushPosted = false
            publish(policy.flush(SystemClock.elapsedRealtime()))
        }, (due - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
    }

    companion object {
        private const val MAX_ART_SIDE = 320
    }
}
