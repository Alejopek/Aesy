package dev.aesy

interface NotificationAppStore {
    fun load(): List<NotificationApp>
    fun save(apps: List<NotificationApp>)
}

data class NotificationApp(val packageName: String, val name: String, val enabled: Boolean)

data class NotificationInput(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val ticker: String,
    val time: String,
    val clearable: Boolean,
    val silent: Boolean,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val media: Boolean = false,
    val minimumImportance: Boolean = false,
    val actions: List<String> = emptyList(),
    val canReply: Boolean = false,
    val badgeKey: String? = null,
    val photoKey: String? = null,
    val pictureKey: String? = null,
    /** Con quién se habla: se compara entera. Hay apps que usan el mismo aviso para conversaciones distintas. */
    val conversation: Any = title,
)

data class NotificationPayload(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val ticker: String,
    val time: String,
    val clearable: Boolean,
    val silent: Boolean,
    val actions: List<String>,
    val replyId: String?,
    val badgeKey: String? = null,
    val photoKey: String? = null,
    val pictureKey: String? = null,
) {
    /** Sin texto, la PC muestra `ticker`. */
    val shown get() = text.ifEmpty { ticker }
}

data class NotificationPostResult(
    val payload: NotificationPayload?,
    val cancellations: Map<String, Set<String>>,
)

/** Content-free notification selection and recipient state. */
class NotificationPolicy(
    private val ownPackage: String,
    private val appStore: NotificationAppStore,
    private val makeReplyId: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    private data class Entry(
        var payload: NotificationPayload,
        var conversation: Any,
        var sentTo: LinkedHashSet<String> = LinkedHashSet(),
    )

    private val apps = LinkedHashMap<String, NotificationApp>()
    private val entries = LinkedHashMap<String, Entry>()
    private val synced = HashMap<String, Long>()

    init {
        for (app in appStore.load().takeLast(MAX_APPS)) apps[app.packageName] = app
    }

    @Synchronized
    fun posted(input: NotificationInput): NotificationPostResult {
        rememberApp(input.packageName, input.appName)
        if (input.packageName == ownPackage || input.ongoing || input.groupSummary || input.media || input.minimumImportance) {
            return NotificationPostResult(null, removeEntry(input.key))
        }
        if (apps[input.packageName]?.enabled == false) return NotificationPostResult(null, removeEntry(input.key))

        val old = entries[input.key]
        val actions = input.actions.take(MAX_ACTIONS).map { it.take(MAX_FIELD_CHARS) }
        // PE-2: el número vale para una conversación. Lo escrito para una no puede salir hacia otra.
        val known = old?.takeIf { it.conversation == input.conversation }?.payload?.replyId
        val replyId = if (input.canReply) known ?: makeReplyId() else null
        val payload = NotificationPayload(
            key = input.key,
            packageName = input.packageName,
            appName = input.appName.take(MAX_FIELD_CHARS),
            title = input.title.take(MAX_FIELD_CHARS),
            text = input.text.take(MAX_FIELD_CHARS),
            ticker = input.ticker.take(MAX_FIELD_CHARS),
            time = input.time.take(MAX_FIELD_CHARS),
            clearable = input.clearable,
            silent = input.silent,
            actions = actions,
            replyId = replyId,
            badgeKey = input.badgeKey?.takeIf(::validPictureKey),
            photoKey = input.photoKey?.takeIf(::validPictureKey),
            pictureKey = input.pictureKey?.takeIf(::validPictureKey),
        )
        if (old != null) {
            val previous = old.payload
            val same = previous.title == payload.title && previous.shown == payload.shown && previous.replyId == replyId
            val quiet = previous.badgeKey != payload.badgeKey || previous.photoKey != payload.photoKey || previous.pictureKey != payload.pictureKey || previous.clearable != payload.clearable
            old.payload = payload
            old.conversation = input.conversation
            if (same && !quiet) return NotificationPostResult(null, emptyMap())
            if (same) return NotificationPostResult(payload.copy(silent = true), emptyMap())
        }
        // Al final: el que cambió es el más nuevo.
        entries.remove(input.key)
        entries[input.key] = old ?: Entry(payload, input.conversation)
        val cancellations = LinkedHashMap<String, Set<String>>()
        while (entries.size > MAX_NOTIFICATIONS) {
            val oldest = entries.entries.iterator().next()
            cancellations.putAll(removeEntry(oldest.key))
        }
        return NotificationPostResult(payload, cancellations)
    }

    @Synchronized
    fun removed(key: String): Map<String, Set<String>> = removeEntry(key)

    @Synchronized
    fun current(): List<NotificationPayload> = entries.values.map { it.payload }

    /** LI-1: un pedido corto trae hasta 200 avisos, así que repetirlo no puede repetir el trabajo. */
    @Synchronized
    fun sync(deviceId: String, nowMs: Long): List<NotificationPayload> {
        val last = synced[deviceId]
        if (last != null && nowMs - last < SYNC_QUIET_MS) return emptyList()
        synced[deviceId] = nowMs
        // Los más nuevos que entren: la tanda entera se arma antes de salir y no puede pasar lo que admite una conexión.
        var room = SYNC_BYTES
        return current().asReversed().takeWhile { n ->
            // `core` escribe dos veces lo que se muestra: también adentro de `ticker`.
            room -= 2 * (encoded(n.title) + encoded(n.shown)) + encoded(n.key) + encoded(n.appName) +
                n.actions.sumOf(::encoded) + (n.badgeKey?.let(::encoded) ?: 0) +
                (n.photoKey?.let(::encoded) ?: 0) + (n.pictureKey?.let(::encoded) ?: 0) + NOTICE_BYTES
            room >= 0
        }.asReversed().map { it.copy(silent = true) } // Ya sonaron acá: a la lista de la PC, sin cartel.
    }

    /** Quien recién se une no tiene nada: puede pedir enseguida. */
    @Synchronized
    fun connected(deviceId: String) { synced.remove(deviceId) }

    @Synchronized
    fun markSent(deviceId: String, key: String): Boolean {
        val entry = entries[key] ?: return false
        entry.sentTo.add(deviceId)
        return true
    }

    @Synchronized
    fun wasSent(deviceId: String, key: String): Boolean = entries[key]?.sentTo?.contains(deviceId) == true

    @Synchronized
    fun keyForReply(deviceId: String, replyId: String): String? =
        entries.values.firstOrNull { it.payload.replyId == replyId && deviceId in it.sentTo }?.payload?.key

    @Synchronized
    fun setAppEnabled(packageName: String, enabled: Boolean): Map<String, Set<String>> {
        val app = apps[packageName] ?: return emptyMap()
        apps[packageName] = app.copy(enabled = enabled)
        appStore.save(apps.values.toList())
        if (enabled) return emptyMap()
        val cancellations = LinkedHashMap<String, Set<String>>()
        val keys = entries.values.filter { it.payload.packageName == packageName }.map { it.payload.key }
        for (key in keys) cancellations.putAll(removeEntry(key))
        return cancellations
    }

    @Synchronized
    fun applications(): List<NotificationApp> = apps.values.toList()

    private fun rememberApp(packageName: String, name: String) {
        if (packageName.isBlank() || packageName == ownPackage) return
        val old = apps[packageName]
        val app = NotificationApp(packageName.take(MAX_FIELD_CHARS), name.take(MAX_FIELD_CHARS), old?.enabled ?: true)
        if (app == old) return
        apps[packageName] = app
        // Una app silenciada no se olvida mientras haya otra para sacar: olvidarla la volvería a mostrar.
        while (apps.size > MAX_APPS) apps.remove((apps.values.firstOrNull { it.enabled } ?: apps.values.first()).packageName)
        appStore.save(apps.values.toList())
    }

    private fun removeEntry(key: String): Map<String, Set<String>> {
        val entry = entries.remove(key) ?: return emptyMap()
        if (entry.sentTo.isEmpty()) return emptyMap()
        return mapOf(key to entry.sentTo.toSet())
    }

    companion object {
        const val MAX_NOTIFICATIONS = 200
        const val MAX_ACTIONS = 8
        const val MAX_FIELD_CHARS = 4096
        const val MAX_APPS = 512
        const val SYNC_QUIET_MS = 1000L
        /** La mitad de lo que admite `LinkConnection`: queda lugar para lo demás. */
        const val SYNC_BYTES = 2 * 1024 * 1024
        /** Los nombres de los campos, la hora y el número de respuesta. */
        private const val NOTICE_BYTES = 512

        private fun validPictureKey(value: String): Boolean = value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' }

        /** Lo que ocupa a lo sumo escrito en JSON y UTF-8. */
        private fun encoded(s: String): Int = s.sumOf { c ->
            when {
                c < ' ' -> 6
                c == '"' || c == '\\' -> 2
                c.code < 0x80 -> 1
                else -> 3
            }.toInt()
        }
    }
}
