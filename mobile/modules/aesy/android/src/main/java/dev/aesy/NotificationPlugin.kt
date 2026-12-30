package dev.aesy

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap

class NotificationPlugin(private val context: Context) : FeaturePlugin {
    private val listener get() = AesyNotificationListener.active
    private val policy = NotificationPolicy(context.packageName, PreferencesStore(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)))
    private val active = ConcurrentHashMap<String, StatusBarNotification>()

    fun posted(sbn: StatusBarNotification) {
        val n = sbn.notification
        val appName = try {
            val info = context.packageManager.getApplicationInfo(sbn.packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) { sbn.packageName }
        // El canal es de la otra app y no se puede leer: la importancia que vale, con lo que eligió la persona, es esta.
        val ranking = NotificationListenerService.Ranking()
        val importance = if (listener?.currentRanking?.getRanking(sbn.key, ranking) == true) ranking.importance else null
        val actions = n.actions.orEmpty()
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val ticker = n.tickerText?.toString().orEmpty()
        val media = n.category == Notification.CATEGORY_TRANSPORT || n.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true
        // Juntas: quien responde no puede encontrar el número nuevo con el aviso viejo, ni al revés.
        val result = synchronized(active) {
            policy.posted(
                NotificationInput(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    appName = appName,
                    title = title,
                    text = text,
                    ticker = ticker,
                    time = sbn.postTime.toString(),
                    clearable = sbn.isClearable,
                    silent = importance == NotificationManager.IMPORTANCE_LOW,
                    ongoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0 || (n.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0,
                    groupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0,
                    media = media,
                    minimumImportance = importance != null && importance in NotificationManager.IMPORTANCE_NONE..NotificationManager.IMPORTANCE_MIN,
                    // La que pide texto ya va como respuesta: sin texto no haría nada.
                    actions = actions.filter(::plain).mapNotNull { it.title?.toString() },
                    canReply = actions.any { action -> action.remoteInputs?.any { it.allowFreeFormInput } == true },
                    conversation = conversation(n, title),
                ),
            ).also { active[sbn.key] = sbn }
        }
        sendCancellations(result.cancellations)
        pruneActive()
        result.payload?.let(::broadcast)
    }

    fun removed(sbn: StatusBarNotification) {
        active.remove(sbn.key)
        sendCancellations(policy.removed(sbn.key))
    }

    override fun onPacket(deviceId: String, packet: JsonObj, send: (String, JsonObj) -> Unit) {
        val body = packet.obj("body") ?: return
        when (packet.str("type")) {
            "kdeconnect.notification.request" -> {
                val cancel = body.str("cancel")
                if (cancel != null) {
                    if (policy.wasSent(deviceId, cancel) && active.containsKey(cancel)) listener?.cancelNotification(cancel)
                } else if (body.bool("request") == true) {
                    for (notice in policy.sync(deviceId, SystemClock.elapsedRealtime())) sendNotice(deviceId, notice)
                }
            }
            "kdeconnect.notification.reply" -> {
                val replyId = body.str("requestReplyId") ?: return
                val message = body.str("message")?.take(NotificationPolicy.MAX_FIELD_CHARS) ?: return
                val sbn = synchronized(active) { policy.keyForReply(deviceId, replyId)?.let(active::get) } ?: return
                execute(sbn, null, message)
            }
            "kdeconnect.notification.action" -> {
                val key = body.str("key") ?: return
                val action = body.str("action")?.take(NotificationPolicy.MAX_FIELD_CHARS) ?: return
                if (policy.wasSent(deviceId, key)) execute(active[key] ?: return, action, null)
            }
        }
    }

    override fun onDeviceConnected(deviceId: String, send: (String, JsonObj) -> Unit) = policy.connected(deviceId)

    override fun stop() {
        active.clear()
    }

    fun listApps(): List<NotificationApp> = policy.applications()

    fun setApp(packageName: String, enabled: Boolean): Boolean {
        if (policy.applications().none { it.packageName == packageName }) return false
        sendCancellations(policy.setAppEnabled(packageName, enabled))
        pruneActive()
        if (enabled) listener?.activeNotifications?.forEach(::posted)
        return true
    }

    private fun broadcast(payload: NotificationPayload) {
        for ((deviceId, _) in AesyService.active?.onlinePairedDevices().orEmpty()) {
            val sent = AesyService.active?.sendPacket(deviceId, payload.toPacket()) ?: continue
            if (sent) policy.markSent(deviceId, payload.key)
        }
    }

    private fun sendNotice(deviceId: String, payload: NotificationPayload) {
        if (AesyService.active?.sendPacket(deviceId, payload.toPacket()) == true) policy.markSent(deviceId, payload.key)
    }

    private fun sendCancellations(cancellations: Map<String, Set<String>>) {
        for ((key, devices) in cancellations) {
            val packet = JsonObj().put("type", "kdeconnect.notification").put("body", JsonObj().put("id", key).put("isCancel", true))
            for (device in devices) AesyService.active?.sendPacket(device, packet)
        }
    }

    private fun pruneActive() {
        val kept = policy.current().mapTo(HashSet()) { it.key }
        active.keys.removeIf { it !in kept }
    }

    /**
     * El acceso directo identifica a una persona o grupo. Sin él, dos con el mismo nombre se ven iguales: ahí también
     * tiene que ser la misma la orden que manda la respuesta.
     */
    private fun conversation(n: Notification, title: String): Any {
        n.shortcutId?.takeIf { it.isNotBlank() }?.let { return listOf("shortcut", it) }
        val group = n.extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.takeIf { it.isNotBlank() }
        val reply = n.actions?.firstOrNull { action -> action.remoteInputs?.any { it.allowFreeFormInput } == true }?.actionIntent
        return listOf(if (group != null) "group" else "title", group ?: title, reply)
    }

    private fun plain(action: Notification.Action) = action.remoteInputs.isNullOrEmpty()

    private fun execute(sbn: StatusBarNotification, requested: String?, reply: String?) {
        val action = sbn.notification.actions.orEmpty().firstOrNull { candidate ->
            if (reply != null) candidate.remoteInputs?.any { it.allowFreeFormInput } == true
            else plain(candidate) && candidate.title?.toString() == requested
        } ?: return
        try {
            val fillIn = Intent()
            if (reply != null) {
                val inputs = action.remoteInputs.orEmpty().filter { it.allowFreeFormInput }
                val results = Bundle()
                inputs.forEach { results.putCharSequence(it.resultKey, reply) }
                if (inputs.isNotEmpty()) RemoteInput.addResultsToIntent(inputs.toTypedArray(), fillIn, results)
            }
            action.actionIntent?.send(context, 0, fillIn)
        } catch (_: PendingIntent.CanceledException) {}
    }

    private fun NotificationPayload.toPacket(): JsonObj {
        val body = JsonObj()
            .put("id", key)
            .put("appName", appName)
            .put("title", title)
            .put("text", text)
            .put("ticker", ticker)
            .put("time", time)
            .put("isClearable", clearable)
            .put("silent", silent)
            .put("actions", JsonArray(actions.map { JsonStr(it) }.toMutableList()))
        replyId?.let { body.put("requestReplyId", it) }
        return JsonObj().put("type", "kdeconnect.notification").put("body", body)
    }

    private class PreferencesStore(private val prefs: SharedPreferences) : NotificationAppStore {
        override fun load(): List<NotificationApp> {
            val raw = prefs.getString(KEY_APPS, null) ?: return emptyList()
            val array = Json.parseObj(raw)?.arr("apps")?.items ?: return emptyList()
            return array.mapNotNull { item ->
                val obj = item as? JsonObj ?: return@mapNotNull null
                val pkg = obj.str("package") ?: return@mapNotNull null
                NotificationApp(pkg, obj.str("name") ?: pkg, obj.bool("on") != false)
            }
        }

        override fun save(apps: List<NotificationApp>) {
            val json = JsonObj().put(
                "apps",
                JsonArray(apps.map { app ->
                    JsonObj().put("package", app.packageName).put("name", app.name).put("on", app.enabled)
                }.toMutableList()),
            ).toJson()
            prefs.edit().putString(KEY_APPS, json).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "aesy_notification_filter"
        private const val KEY_APPS = "apps"
    }
}

class AesyNotificationListener : NotificationListenerService() {
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    override fun onListenerConnected() {
        active = this
        getActiveNotifications()?.take(NotificationPolicy.MAX_NOTIFICATIONS)?.forEach { AesyService.active?.notificationsPlugin?.posted(it) }
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            AesyService.active?.mediaPlugin?.sessionsChanged(controllers.orEmpty())
        }
        sessionsListener = listener
        try {
            mediaSessionManager.addOnActiveSessionsChangedListener(listener, ComponentName(this, AesyNotificationListener::class.java), Handler(mainLooper))
            AesyService.active?.mediaPlugin?.sessionsChanged(activeSessions())
        } catch (_: SecurityException) {
            AesyService.active?.mediaPlugin?.sessionsChanged(emptyList())
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        AesyService.active?.notificationsPlugin?.posted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        AesyService.active?.notificationsPlugin?.removed(sbn)
    }

    override fun onListenerDisconnected() {
        sessionsListener?.let { mediaSessionManager.removeOnActiveSessionsChangedListener(it) }
        sessionsListener = null
        AesyService.active?.mediaPlugin?.sessionsChanged(emptyList())
        if (active === this) active = null
        requestRebind(ComponentName(this, AesyNotificationListener::class.java))
    }

    companion object {
        @Volatile var active: AesyNotificationListener? = null
    }

    fun activeSessions(): List<MediaController> = try {
        mediaSessionManager.getActiveSessions(ComponentName(this, AesyNotificationListener::class.java)).orEmpty()
    } catch (_: SecurityException) { emptyList() }

    private val mediaSessionManager: MediaSessionManager
        get() = getSystemService(MediaSessionManager::class.java)
}
