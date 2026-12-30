package dev.aesy

data class RemotePlayerId(val deviceId: String, val player: String)

data class RemotePlayerState(
    val id: RemotePlayerId,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val positionUpdateTimeMs: Long = 0,
    val lengthMs: Long = 0,
    val canPlay: Boolean = false,
    val canPause: Boolean = false,
    val canGoNext: Boolean = false,
    val canGoPrevious: Boolean = false,
    val canSeek: Boolean = false,
    val canStop: Boolean = false,
    val volume: Int? = null,
    val artKey: String? = null,
) {
    /** Dónde va ahora: entre un paquete y otro la música sigue. */
    fun positionAt(now: Long): Long {
        val played = if (isPlaying) (now - positionUpdateTimeMs).coerceAtLeast(0) else 0
        return (positionMs + played).coerceIn(0, if (lengthMs > 0) lengthMs else RemotePlayers.MAX_POSITION_MS)
    }
}

/** El volumen que se está moviendo: a lo sumo un paquete por ventana, siempre el último, y cada uno a su reproductor. */
class PendingVolume(private val later: (() -> Unit) -> Unit, private val send: (RemotePlayerId, Int) -> Unit) {
    private var last: Pair<RemotePlayerId, Int>? = null
    val moving get() = last != null

    fun move(id: RemotePlayerId, level: Int) {
        if (last?.first != id) flush()
        val first = last == null
        last = id to level
        if (first) later(::flush)
    }

    private fun flush() {
        val (id, level) = last ?: return
        last = null
        send(id, level)
    }
}

/** Qué suena en la PC y cuál se muestra. Sin nada de Android. */
class RemotePlayers {
    private val lists = LinkedHashMap<String, List<String>>()
    private val states = LinkedHashMap<RemotePlayerId, RemotePlayerState>()
    private var selected: RemotePlayerId? = null
    private var dismissed = false

    /** Devuelve los que todavía no contaron qué suena: hay que preguntarles. */
    @Synchronized
    fun playerList(deviceId: String, names: List<String>): List<String> {
        val next = names.asSequence().filter { it.isNotBlank() }.map { it.take(MAX_TEXT_CHARS) }.distinct().take(MAX_PLAYERS).toList()
        val old = lists.put(deviceId, next).orEmpty()
        states.keys.removeAll { it.deviceId == deviceId && it.player !in next }
        if (selected?.deviceId == deviceId && selected?.player !in next) selected = null
        // Que cambie el primero es que lo eligieron en la PC, salvo que el de antes se haya cerrado.
        if (!dismissed && old.isNotEmpty() && next.isNotEmpty() && next[0] != old[0] && old[0] in next) selected = RemotePlayerId(deviceId, next[0])
        if (selected == null && !dismissed) selected = another()
        return next.filter { RemotePlayerId(deviceId, it) !in states }
    }

    /** Lo ausente en `patch` no cambió. */
    @Synchronized
    fun update(deviceId: String, player: String, patch: Map<String, Any>, now: Long) {
        val name = player.take(MAX_TEXT_CHARS)
        if (name !in lists[deviceId].orEmpty()) return
        val id = RemotePlayerId(deviceId, name)
        val old = states[id] ?: RemotePlayerState(id)
        val playing = patch["isPlaying"] as? Boolean ?: old.isPlaying
        val position = (patch["pos"] as? Number)?.toLong()?.coerceIn(0, MAX_POSITION_MS)
        val moved = position != null || playing != old.isPlaying
        states[id] = old.copy(
            title = text(patch, "title", old.title),
            artist = text(patch, "artist", old.artist),
            album = text(patch, "album", old.album),
            isPlaying = playing,
            positionMs = position ?: if (moved) old.positionAt(now) else old.positionMs,
            positionUpdateTimeMs = if (moved) now else old.positionUpdateTimeMs,
            lengthMs = (patch["length"] as? Number)?.toLong()?.coerceIn(0, MAX_POSITION_MS) ?: old.lengthMs,
            canPlay = patch["canPlay"] as? Boolean ?: old.canPlay,
            canPause = patch["canPause"] as? Boolean ?: old.canPause,
            canGoNext = patch["canGoNext"] as? Boolean ?: old.canGoNext,
            canGoPrevious = patch["canGoPrevious"] as? Boolean ?: old.canGoPrevious,
            canSeek = patch["canSeek"] as? Boolean ?: old.canSeek,
            canStop = patch["canStop"] as? Boolean ?: old.canStop,
            volume = (patch["volume"] as? Number)?.toInt()?.coerceIn(0, 100) ?: old.volume,
            artKey = if ("aesyArt" in patch) (patch["aesyArt"] as? String)?.takeIf(PictureMemory::validKey) else old.artKey,
        )
        if (playing && !old.isPlaying && selected?.let { states[it]?.isPlaying } != true) {
            selected = id
            dismissed = false
        }
    }

    @Synchronized
    fun disconnected(deviceId: String) {
        lists.remove(deviceId)
        states.keys.removeAll { it.deviceId == deviceId }
        if (selected?.deviceId == deviceId) selected = another()
    }

    /** Vuelve sola cuando algo empiece a sonar. */
    @Synchronized
    fun dismiss() {
        selected = null
        dismissed = true
    }

    /** Vacío si hay uno elegido que todavía no contó qué suena. */
    @Synchronized
    fun selected(): RemotePlayerState? = selected?.let(states::get)

    @Synchronized
    fun has(id: RemotePlayerId): Boolean = id.player in lists[id.deviceId].orEmpty()

    @Synchronized
    fun currentId(): RemotePlayerId? = selected

    @Synchronized
    fun deviceIds(): Set<String> = lists.keys.toSet()

    private fun another(): RemotePlayerId? = states.values.firstOrNull { it.isPlaying }?.id
        ?: lists.entries.firstNotNullOfOrNull { (device, players) -> players.firstOrNull()?.let { RemotePlayerId(device, it) } }

    private fun text(patch: Map<String, Any>, field: String, old: String) = (patch[field] as? String ?: old).take(MAX_TEXT_CHARS)

    companion object {
        const val MAX_PLAYERS = 16
        const val MAX_TEXT_CHARS = 512
        const val MAX_POSITION_MS = 24 * 60 * 60 * 1000L
        private const val VOLUME_STEP = 5

        /** Lo que hace una tecla: el próximo múltiplo de cinco para ese lado. */
        fun stepVolume(current: Int, direction: Int): Int = when {
            direction > 0 -> (current / VOLUME_STEP + 1) * VOLUME_STEP
            direction < 0 -> ((current + VOLUME_STEP - 1) / VOLUME_STEP - 1) * VOLUME_STEP
            else -> current
        }.coerceIn(0, 100)
    }
}
