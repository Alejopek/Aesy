package dev.aesy

import android.content.Context
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Bridges Android media sessions to the bounded, Android-free MPRIS policy. */
class MediaPlugin(context: Context) : FeaturePlugin {
    private val appContext = context.applicationContext
    private val policy = MediaPolicy()
    private val handler = Handler(Looper.getMainLooper())
    private val controllers = LinkedHashMap<String, MediaController>()
    private val callbacks = LinkedHashMap<String, MediaController.Callback>()
    private val playerNames = LinkedHashMap<String, String>()
    private var flushPosted = false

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
                    override fun onMetadataChanged(metadata: MediaMetadata?) = refreshSessions()
                    override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = refreshSessions()
                }
                callbacks[id] = callback
                try { controller.registerCallback(callback, handler) } catch (_: RuntimeException) {}
            }
        }
        controllers.clear()
        controllers.putAll(next)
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
                policy.nowPlaying(player, SystemClock.elapsedRealtime())?.let { AesyService.active?.sendPacket(deviceId, it.packet()) }
            }
            return
        }
        val player = body.str("player")?.take(MediaPolicy.MAX_TEXT_CHARS) ?: return
        val now = SystemClock.elapsedRealtime()
        if (body.bool("requestNowPlaying") == true || body.bool("requestVolume") == true) {
            refreshSessions()
            policy.nowPlaying(player, now)?.let { AesyService.active?.sendPacket(deviceId, it.packet()) }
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
                    if (info.volumeControl == VolumeProvider.VOLUME_CONTROL_ABSOLUTE && info.maxVolume > 0) {
                        controller.setVolumeTo((command.percent * info.maxVolume / 100).coerceIn(0, info.maxVolume), 0)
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
        for ((id, controller) in controllers) callbacks[id]?.let { controller.unregisterCallback(it) }
        callbacks.clear()
        controllers.clear()
        playerNames.clear()
        policy.update(emptyList(), SystemClock.elapsedRealtime())
    }

    private fun refreshSessions() {
        AesyNotificationListener.active?.let { sessionsChanged(it.activeSessions()) }
            ?: sessionsChanged(emptyList())
    }

    private fun snapshot(controller: MediaController, player: String): MediaSnapshot {
        val metadata = controller.metadata
        val state = controller.playbackState
        val actions = state?.actions ?: 0L
        val info = controller.playbackInfo
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        val position = state?.position ?: 0L
        val volume = info?.takeIf { it.maxVolume > 0 && it.volumeControl == VolumeProvider.VOLUME_CONTROL_ABSOLUTE }
            ?.let { (it.currentVolume * 100 / it.maxVolume).coerceIn(0, 100) }
        return MediaSnapshot(
            player = player,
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
            lastPositionUpdateTimeMs = state?.lastPositionUpdateTime ?: SystemClock.elapsedRealtime(),
            playbackSpeed = state?.playbackSpeed?.toDouble() ?: 1.0,
        )
    }

    private fun sessionId(controller: MediaController): String = controller.sessionToken.toString()

    private fun appName(packageName: String): String = try {
        appContext.packageManager.getApplicationLabel(appContext.packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: Exception) { packageName }

    private fun publish(emissions: List<MediaEmission>) {
        emissions.forEach { emission ->
            val packet = when (emission) {
                is MediaEmission.PlayerList -> playerListPacket(emission.players)
                is MediaEmission.Delta -> emission.packet()
            }
            for ((device, _) in AesyService.active?.onlinePairedDevices().orEmpty()) {
                AesyService.active?.sendPacket(device, packet)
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

    private fun scheduleFlush() {
        if (flushPosted) return
        val due = policy.nextDueMs() ?: return
        flushPosted = true
        handler.postDelayed({
            flushPosted = false
            publish(policy.flush(SystemClock.elapsedRealtime()))
        }, (due - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
    }
}
