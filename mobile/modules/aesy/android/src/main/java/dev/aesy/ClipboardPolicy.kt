package dev.aesy

sealed interface LocalClipboardDecision {
    data object Ignore : LocalClipboardDecision
    data object Empty : LocalClipboardDecision
    data object Sensitive : LocalClipboardDecision
    data object TooLarge : LocalClipboardDecision
    data object NoDevices : LocalClipboardDecision
    data class Sent(val names: List<String>) : LocalClipboardDecision
    data class Send(val content: String, val timestamp: Long) : LocalClipboardDecision
}

sealed interface RemoteClipboardDecision {
    data object Ignore : RemoteClipboardDecision
    data class Apply(val content: String) : RemoteClipboardDecision
}

/** Clipboard filtering and freshness rules, kept independent of Android. */
class ClipboardPolicy {
    private var latestOwnChangeMs = 0L
    private var latestRemoteTimestampMs = 0L
    private var lastSentText: String? = null
    /** Lo último que quedó igual en los dos lados, lo haya copiado quien lo haya copiado. */
    private var shared: String? = null
    private var remoteTextToSuppress: String? = null
    private var remoteSuppressionUntilMs = 0L

    @Synchronized
    fun localText(content: String?, sensitive: Boolean, timestampMs: Long, manual: Boolean): LocalClipboardDecision {
        if (content == null) {
            if (manual) {
                shared = null
                return LocalClipboardDecision.Empty
            }
            if (!manual && remoteTextToSuppress != null && timestampMs <= remoteSuppressionUntilMs) {
                remoteTextToSuppress = null
                return LocalClipboardDecision.Ignore
            }
            if (!manual) latestOwnChangeMs = maxOf(latestOwnChangeMs, timestampMs)
            remoteTextToSuppress = null
            shared = null
            return LocalClipboardDecision.Ignore
        }
        if (!manual && content == remoteTextToSuppress && timestampMs <= remoteSuppressionUntilMs) {
            remoteTextToSuppress = null
            return LocalClipboardDecision.Ignore
        }
        // Si acá hay otra cosa, el eco de lo que llegó ya no va a venir.
        if (content != remoteTextToSuppress || timestampMs > remoteSuppressionUntilMs) remoteTextToSuppress = null
        if (!manual) latestOwnChangeMs = maxOf(latestOwnChangeMs, timestampMs)
        // Hasta que salga, lo que hay acá no es lo que hay allá.
        if (content != shared) shared = null
        if (sensitive) return LocalClipboardDecision.Sensitive
        if (content.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return LocalClipboardDecision.TooLarge
        if (!manual && content == lastSentText) return LocalClipboardDecision.Ignore
        lastSentText = content
        shared = content
        return LocalClipboardDecision.Send(content, timestampMs)
    }

    @Synchronized
    fun receive(content: String?, timestampMs: Long?, observedAtMs: Long): RemoteClipboardDecision {
        if (content == null || content.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return RemoteClipboardDecision.Ignore
        if (timestampMs != null) {
            if (timestampMs <= maxOf(latestOwnChangeMs, latestRemoteTimestampMs)) return RemoteClipboardDecision.Ignore
            latestRemoteTimestampMs = timestampMs
            // Al unirse, la PC repite lo último con su hora: volver a copiarlo muestra el globo de Android sin motivo.
            if (content == shared) return RemoteClipboardDecision.Ignore
        }
        shared = content
        // Lo último que salió ya no está en ningún lado: copiarlo de nuevo es una copia nueva.
        lastSentText = null
        remoteTextToSuppress = content
        remoteSuppressionUntilMs = observedAtMs + ECHO_WINDOW_MS
        return RemoteClipboardDecision.Apply(content)
    }

    @Synchronized
    fun latestOwnChangeMs(): Long = latestOwnChangeMs

    companion object {
        const val MAX_BYTES = 256 * 1024
        private const val ECHO_WINDOW_MS = 1500L
    }
}
