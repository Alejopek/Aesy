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
)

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
        var sentTo: LinkedHashSet<String> = LinkedHashSet(),
    )

    private val apps = LinkedHashMap<String, NotificationApp>()
    private val entries = LinkedHashMap<String, Entry>()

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
        val replyId = if (input.canReply) old?.payload?.replyId ?: makeReplyId() else null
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
        )
        if (old != null) {
            val same = old.payload.title == payload.title && old.payload.text == payload.text
            old.payload = payload
            if (same) return NotificationPostResult(null, emptyMap())
        }
        entries[input.key] = old ?: Entry(payload)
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
        if (packageName.isBlank()) return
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
    }
}
