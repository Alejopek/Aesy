package dev.aesy

data class MediaSnapshot(
    val player: String,
    val packageName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val canPlay: Boolean = false,
    val canPause: Boolean = false,
    val canGoNext: Boolean = false,
    val canGoPrevious: Boolean = false,
    val canSeek: Boolean = false,
    val canStop: Boolean = false,
    val positionMs: Long = 0,
    val lengthMs: Long = 0,
    val volume: Int? = null,
    val artKey: String? = null,
    val lastPositionUpdateTimeMs: Long = 0,
    val playbackSpeed: Double = 1.0,
)

sealed interface MediaEmission {
    data class PlayerList(val players: List<String>) : MediaEmission
    data class Delta(val player: String, val fields: Map<String, Any>) : MediaEmission
}

sealed interface MediaCommand {
    data object Play : MediaCommand
    data object Pause : MediaCommand
    data object Toggle : MediaCommand
    data object Stop : MediaCommand
    data object Next : MediaCommand
    data object Previous : MediaCommand
    data class SeekTo(val positionMs: Long) : MediaCommand
    data class Volume(val percent: Int) : MediaCommand
}

/** Pure MPRIS state diff, command authorization and per-player packet budget. */
class MediaPolicy(private val ownPackage: String? = null) {
    private val current = LinkedHashMap<String, MediaSnapshot>()
    private val lastSent = LinkedHashMap<String, MediaSnapshot>()
    private val sentAt = LinkedHashMap<String, java.util.ArrayDeque<Long>>()
    private val playerNamesBySession = LinkedHashMap<String, String>()

    @Synchronized
    fun assignPlayerNames(sessions: List<Pair<String, String>>): Map<String, String> {
        val unique = LinkedHashMap<String, String>()
        for ((session, application) in sessions.take(MAX_PLAYERS)) {
            if (session.isNotEmpty() && session !in unique) {
                unique[session] = application.trim().take(MAX_TEXT_CHARS).ifEmpty { "Media player" }
            }
        }
        playerNamesBySession.keys.retainAll(unique.keys)
        val occupied = playerNamesBySession.values.toMutableSet()
        for ((session, base) in unique) {
            if (session in playerNamesBySession) continue
            var name = base
            var suffix = 2
            while (name in occupied) {
                val tail = " $suffix"
                name = base.take(MAX_TEXT_CHARS - tail.length) + tail
                suffix++
            }
            playerNamesBySession[session] = name
            occupied.add(name)
        }
        return LinkedHashMap(playerNamesBySession)
    }

    @Synchronized
    fun update(snapshots: List<MediaSnapshot>, nowMs: Long): List<MediaEmission> {
        val next = LinkedHashMap<String, MediaSnapshot>()
        // Android pone primero al que suena: acá cada uno se queda en su lugar, y pausar no mueve la lista.
        val place = current.keys.withIndex().associate { (at, name) -> name to at }
        val ordered = snapshots.filterNot { ownPackage != null && it.packageName == ownPackage }
            .sortedBy { place[it.player.take(MAX_TEXT_CHARS)] ?: MAX_PLAYERS }
        for (snapshot in ordered.take(MAX_PLAYERS)) {
            val key = snapshot.player.take(MAX_TEXT_CHARS)
            if (key.isNotEmpty() && key !in next) next[key] = normalize(snapshot.copy(player = key), nowMs)
        }
        val output = mutableListOf<MediaEmission>()
        if (current.keys.toList() != next.keys.toList()) output.add(MediaEmission.PlayerList(next.keys.toList()))
        current.clear()
        current.putAll(next)
        lastSent.keys.retainAll(next.keys)
        sentAt.keys.retainAll(next.keys)
        for ((id, state) in next) emitIfAllowed(id, state, nowMs)?.let(output::add)
        return output
    }

    @Synchronized
    fun flush(nowMs: Long): List<MediaEmission> {
        val output = mutableListOf<MediaEmission>()
        for ((id, state) in current) emitIfAllowed(id, state, nowMs)?.let(output::add)
        return output
    }

    @Synchronized
    fun nextDueMs(): Long? {
        var due: Long? = null
        for ((id, state) in current) {
            if (diff(lastSent[id], state).isEmpty()) continue
            val oldest = sentAt[id]?.peekFirst() ?: continue
            val candidate = oldest + WINDOW_MS
            if (due == null || candidate < due) due = candidate
        }
        return due
    }

    @Synchronized
    fun playerList(): List<String> = current.keys.toList()

    @Synchronized
    fun nowPlaying(player: String, nowMs: Long): MediaEmission.Delta? {
        val state = current[player] ?: return null
        val fields = allFields(state)
        if (!allowPacket(player, nowMs)) return null
        return MediaEmission.Delta(player, fields)
    }

    @Synchronized
    fun accept(player: String, action: String?, seekUs: Long?, setPositionMs: Long?, setVolume: Long?): MediaCommand? {
        val state = current[player] ?: return null
        if (action != null) return when (action) {
            "Play" -> if (state.canPlay) MediaCommand.Play else null
            "Pause" -> if (state.canPause) MediaCommand.Pause else null
            "PlayPause" -> if (state.canPlay || state.canPause) MediaCommand.Toggle else null
            "Stop" -> if (state.canStop) MediaCommand.Stop else null
            "Next" -> if (state.canGoNext) MediaCommand.Next else null
            "Previous" -> if (state.canGoPrevious) MediaCommand.Previous else null
            else -> null
        }
        if (seekUs != null) {
            if (!state.canSeek) return null
            val deltaMs = seekUs / 1000L
            return MediaCommand.SeekTo(clampPosition(safeAdd(state.positionMs, deltaMs), state.lengthMs))
        }
        if (setPositionMs != null) {
            if (!state.canSeek) return null
            return MediaCommand.SeekTo(clampPosition(setPositionMs, state.lengthMs))
        }
        if (setVolume != null) {
            if (state.volume == null) return null
            return MediaCommand.Volume(setVolume.coerceIn(0, MAX_VOLUME.toLong()).toInt())
        }
        return null
    }

    private fun emitIfAllowed(id: String, state: MediaSnapshot, nowMs: Long): MediaEmission.Delta? {
        val fields = diff(lastSent[id], state)
        if (fields.isEmpty() || !allowPacket(id, nowMs)) return null
        lastSent[id] = state
        return MediaEmission.Delta(id, fields)
    }

    private fun allowPacket(id: String, nowMs: Long): Boolean {
        val times = sentAt.getOrPut(id) { java.util.ArrayDeque() }
        while (times.peekFirst()?.let { it <= nowMs - WINDOW_MS } == true) times.removeFirst()
        if (times.size >= MAX_PACKETS_PER_WINDOW) return false
        times.addLast(nowMs)
        while (sentAt.size > MAX_PLAYERS * 4) sentAt.remove(sentAt.keys.first())
        return true
    }

    private fun diff(previous: MediaSnapshot?, next: MediaSnapshot): Map<String, Any> {
        val all = allFields(next)
        if (previous == null) return all
        val old = allFields(previous)
        return all.filter { (key, value) -> old[key] != value }
    }

    private fun allFields(state: MediaSnapshot): Map<String, Any> = linkedMapOf(
        "title" to state.title,
        "artist" to state.artist,
        "album" to state.album,
        "isPlaying" to state.isPlaying,
        "canPlay" to state.canPlay,
        "canPause" to state.canPause,
        "canGoNext" to state.canGoNext,
        "canGoPrevious" to state.canGoPrevious,
        "canSeek" to state.canSeek,
        "pos" to state.positionMs,
        "length" to state.lengthMs,
    ).apply {
        state.volume?.let { put("volume", it) }
        put("aesyArt", state.artKey.orEmpty())
    }

    private fun normalize(state: MediaSnapshot, nowMs: Long): MediaSnapshot {
        val length = state.lengthMs.coerceIn(0, MAX_POSITION_MS)
        val maxPosition = if (length > 0) length else MAX_POSITION_MS
        val basePosition = state.positionMs.coerceIn(0, maxPosition)
        val elapsed = (nowMs - state.lastPositionUpdateTimeMs).coerceAtLeast(0L)
        val projected = if (state.isPlaying && state.playbackSpeed.isFinite()) {
            (basePosition.toDouble() + elapsed.toDouble() * state.playbackSpeed).coerceIn(0.0, maxPosition.toDouble()).toLong()
        } else basePosition
        return state.copy(
            title = state.title.take(MAX_TEXT_CHARS),
            artist = state.artist.take(MAX_TEXT_CHARS),
            album = state.album.take(MAX_TEXT_CHARS),
            positionMs = projected,
            lengthMs = length,
            volume = state.volume?.coerceIn(0, MAX_VOLUME),
        )
    }

    private fun clampPosition(value: Long, lengthMs: Long): Long = value.coerceIn(0, if (lengthMs > 0) lengthMs else MAX_POSITION_MS)

    private fun safeAdd(left: Long, right: Long): Long = when {
        right > 0 && left > Long.MAX_VALUE - right -> Long.MAX_VALUE
        right < 0 && left < Long.MIN_VALUE - right -> Long.MIN_VALUE
        else -> left + right
    }

    companion object {
        const val MAX_PLAYERS = 16
        const val MAX_TEXT_CHARS = 512
        const val MAX_VOLUME = 100
        const val MAX_POSITION_MS = 24 * 60 * 60 * 1000L
        const val MAX_PACKETS_PER_WINDOW = 4
        private const val WINDOW_MS = 1000L

        /** El volumen del teléfono tiene pocos pasos: redondeando, cada paso vuelve a ser el mismo al ir y venir. */
        fun percentOf(step: Int, steps: Int): Int = if (steps <= 0) 0 else ((step.coerceIn(0, steps) * 200 + steps) / (steps * 2))

        fun stepOf(percent: Int, steps: Int): Int = (percent.coerceIn(0, 100) * steps + 50) / 100
    }
}
