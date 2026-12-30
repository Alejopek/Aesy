package dev.aesy

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

class NotificationPlugin(private val context: Context) : FeaturePlugin {
    private val listener get() = AesyNotificationListener.active
    private val policy = NotificationPolicy(context.packageName, PreferencesStore(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)))
    /** Lo justo para responder. El aviso entero trae sus fotos, y con cien eran decenas de MB todo el día. */
    /** `who`: de quién es. Mientras no cambie, la cara que ya se calculó sirve. */
    private class Live(val time: Long, val actions: List<Notification.Action>, val who: Any)
    private val active = ConcurrentHashMap<String, Live>()
    private val main = Handler(Looper.getMainLooper())
    private val pictureWorker = ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(NotificationPolicy.MAX_NOTIFICATIONS), { r -> Thread(r, "aesy-notice-picture").apply { isDaemon = true } }, ThreadPoolExecutor.DiscardPolicy())
    private val imageKeys = ConcurrentHashMap<String, Map<String, String>>()
    private val processedPostTimes = ConcurrentHashMap<String, Long>()
    private val appBadgeKeys = ConcurrentHashMap<String, String>()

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
        val conversation = conversation(n, title)
        val sender = lastMessage(n)?.senderPerson
        val who = listOf(conversation, title, sender?.key ?: sender?.name?.toString(), sender?.icon != null, n.getLargeIcon() != null)
        // La foto es de la versión anterior, y la cara puede ser de otra persona: las nuevas salen apenas se calculen.
        if (processedPostTimes[sbn.key] != sbn.postTime) {
            val kept = if (active[sbn.key]?.who == who) setOf("badge", "photo") else setOf("badge")
            imageKeys.computeIfPresent(sbn.key) { _, keys -> keys.filterKeys(kept::contains) }
        }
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
                    conversation = conversation,
                    badgeKey = imageKeys[sbn.key]?.get("badge"),
                    photoKey = imageKeys[sbn.key]?.get("photo"),
                    pictureKey = imageKeys[sbn.key]?.get("picture"),
                ),
            ).also { active[sbn.key] = Live(sbn.postTime, actions.asList(), who) }
        }
        sendCancellations(result.cancellations)
        pruneActive()
        result.payload?.let(::broadcast)
        schedulePictures(sbn)
    }

    fun removed(sbn: StatusBarNotification) {
        active.remove(sbn.key)
        imageKeys.remove(sbn.key)
        processedPostTimes.remove(sbn.key)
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
                val live = synchronized(active) { policy.keyForReply(deviceId, replyId)?.let(active::get) } ?: return
                execute(live, null, message)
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
        pictureWorker.shutdownNow()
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
        for ((deviceId, _) in AesyService.active?.onlinePairedDevices().orEmpty()) sendNotice(deviceId, payload)
    }

    private fun sendNotice(deviceId: String, payload: NotificationPayload) {
        val service = AesyService.active ?: return
        // Antes de mandarla: la respuesta con el pedido puede llegar enseguida.
        for (key in listOfNotNull(payload.badgeKey, payload.photoKey, payload.pictureKey)) service.markPictureSent(deviceId, "notice", key)
        if (service.sendPacket(deviceId, payload.toPacket())) policy.markSent(deviceId, payload.key)
    }

    private fun sendCancellations(cancellations: Map<String, Set<String>>) {
        for ((key, devices) in cancellations) {
            val packet = JsonObj().put("type", "kdeconnect.notification").put("body", JsonObj().put("id", key).put("isCancel", true))
            for (device in devices) AesyService.active?.sendPacket(device, packet)
        }
    }

    private fun schedulePictures(sbn: StatusBarNotification) {
        // De lo que no se manda tampoco se guarda la imagen.
        if (!active.containsKey(sbn.key) || processedPostTimes.put(sbn.key, sbn.postTime) == sbn.postTime) return
        pictureWorker.execute {
            val keys = LinkedHashMap<String, String>()
            appBadgeKeys[badgeCacheKey(sbn.packageName)]?.takeIf { AesyService.active?.hasBadge(it) == true }?.let { keys["badge"] = it }
            if ("badge" !in keys) encodeBadge(sbn)?.let { encoded ->
                val kept = AesyService.active?.storePicture("notice", encoded.key, encoded.bytes, imageKeys.values.flatMap { it.values }.toSet() + encoded.key) == true
                if (kept) {
                    keys["badge"] = encoded.key
                    appBadgeKeys[badgeCacheKey(sbn.packageName)] = encoded.key
                    while (appBadgeKeys.size > MAX_OWN_IMAGES) appBadgeKeys.keys.firstOrNull()?.let(appBadgeKeys::remove) ?: break
                }
            }

            val notification = sbn.notification
            val last = lastMessage(notification)
            val photo = last?.senderPerson?.icon?.let(::loadIcon) ?: notification.getLargeIcon()?.let(::loadIcon)
            photo?.let { PictureCodec.encode(it, MAX_PHOTO_SIDE) }?.let { encoded ->
                if (AesyService.active?.storePicture("notice", encoded.key, encoded.bytes, imageKeys.values.flatMap { it.values }.toSet() + encoded.key) == true) keys["photo"] = encoded.key
            }

            val direct = pictureBitmap(notification) ?: pictureIcon(notification)?.let { loadIcon(it, MAX_PICTURE_SIDE) }
            val image = direct ?: if (last?.dataMimeType?.startsWith("image/") == true) {
                last.dataUri?.let { PictureCodec.readContentBitmap(context.contentResolver, it, MAX_PICTURE_SIDE) }
            } else null
            image?.let { PictureCodec.encode(it, MAX_PICTURE_SIDE) }?.let { encoded ->
                if (AesyService.active?.storePicture("notice", encoded.key, encoded.bytes, imageKeys.values.flatMap { it.values }.toSet() + encoded.key) == true) keys["picture"] = encoded.key
            }
            main.post {
                val current = active[sbn.key]
                if (current?.time != sbn.postTime) return@post
                if (keys.isNotEmpty() || imageKeys.containsKey(sbn.key)) {
                    imageKeys[sbn.key] = keys
                    posted(sbn)
                }
            }
        }
    }

    private fun encodeBadge(sbn: StatusBarNotification): EncodedPicture? {
        val drawable = try {
            context.packageManager.getApplicationIcon(sbn.packageName)
        } catch (_: Exception) {
            val builder = builderApplicationInfo(sbn.notification)
            val fromBuilder = builder?.let { try { context.packageManager.getApplicationIcon(it) } catch (_: Exception) { null } }
            fromBuilder ?: sbn.notification.smallIcon?.let(::loadDrawable)?.apply {
                if (sbn.notification.color != 0) setTint(sbn.notification.color)
            }
        } ?: return null
        val bitmap = PictureCodec.drawable(drawable, MAX_BADGE_SIDE)
        val encoded = bitmap?.let { PictureCodec.encode(it, MAX_BADGE_SIDE) }
        bitmap?.recycle()
        return encoded
    }

    private fun loadIcon(icon: Icon, maxSide: Int = MAX_PHOTO_SIDE): Bitmap? = try {
        icon.loadDrawable(context)?.let { PictureCodec.drawable(it, maxSide) }
    } catch (_: Exception) { null }

    private fun loadDrawable(icon: Icon): android.graphics.drawable.Drawable? = try { icon.loadDrawable(context) } catch (_: Exception) { null }

    private fun pictureBitmap(notification: Notification): Bitmap? = try {
        if (android.os.Build.VERSION.SDK_INT >= 33) notification.extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
        else {
            @Suppress("DEPRECATION")
            notification.extras.getParcelable(Notification.EXTRA_PICTURE)
        }
    } catch (_: Exception) { null }

    private fun pictureIcon(notification: Notification): Icon? = try {
        if (android.os.Build.VERSION.SDK_INT >= 33) notification.extras.getParcelable(Notification.EXTRA_PICTURE_ICON, Icon::class.java)
        else {
            @Suppress("DEPRECATION")
            notification.extras.getParcelable(Notification.EXTRA_PICTURE_ICON)
        }
    } catch (_: Exception) { null }

    private fun builderApplicationInfo(notification: Notification): android.content.pm.ApplicationInfo? = try {
        if (android.os.Build.VERSION.SDK_INT >= 33) notification.extras.getParcelable(EXTRA_BUILDER_APPLICATION_INFO, android.content.pm.ApplicationInfo::class.java)
        else {
            @Suppress("DEPRECATION")
            notification.extras.getParcelable(EXTRA_BUILDER_APPLICATION_INFO)
        }
    } catch (_: Exception) { null }

    /** Antes de Android 11 leerlos no es público, y pedirlo cerraría la app: el aviso va sin la cara de quien escribe. */
    @Suppress("DEPRECATION")
    private fun lastMessage(notification: Notification): Notification.MessagingStyle.Message? = if (android.os.Build.VERSION.SDK_INT < 30) null else
        notification.extras?.getParcelableArray(Notification.EXTRA_MESSAGES)?.let(Notification.MessagingStyle.Message::getMessagesFromBundleArray)?.lastOrNull()

    private fun badgeCacheKey(packageName: String): String {
        val version = try {
            val info = context.packageManager.getPackageInfo(packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        } catch (_: Exception) { 0L }
        return "$packageName:$version"
    }

    private fun pruneActive() {
        val kept = policy.current().mapTo(HashSet()) { it.key }
        active.keys.removeIf { it !in kept }
        imageKeys.keys.removeIf { it !in kept }
        processedPostTimes.keys.removeIf { it !in kept }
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

    private fun execute(live: Live, requested: String?, reply: String?) {
        val action = live.actions.firstOrNull { candidate ->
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
        badgeKey?.let { body.put("aesyBadge", it) }
        photoKey?.let { body.put("aesyPhoto", it) }
        pictureKey?.let { body.put("aesyPicture", it) }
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
        private const val MAX_BADGE_SIDE = 96
        private const val MAX_PHOTO_SIDE = 128
        private const val MAX_PICTURE_SIDE = 320
        private const val MAX_OWN_IMAGES = 128
        private const val EXTRA_BUILDER_APPLICATION_INFO = "android.appInfo"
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

        fun allowed(context: Context): Boolean =
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty().split(':')
                .any { ComponentName.unflattenFromString(it) == ComponentName(context, AesyNotificationListener::class.java) }

        /**
         * Después de actualizar la app, HyperOS a veces no vuelve a conectar el lector aunque el permiso siga dado, y `requestRebind`
         * solo sirve si antes se pidió desconectar. Apagar y prender el componente hace que Android lo revise de nuevo.
         */
        fun revive(context: Context) {
            if (active != null || !allowed(context)) return
            if (enable(context, false)) enable(context, true)
        }

        /** Si algo se cortó justo en el medio, quedó apagado. `false` si Android no dejó prenderlo. */
        fun heal(context: Context): Boolean = try {
            val state = context.packageManager.getComponentEnabledSetting(ComponentName(context, AesyNotificationListener::class.java))
            state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED || enable(context, true)
        } catch (_: RuntimeException) { false }

        private fun enable(context: Context, on: Boolean): Boolean = try {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, AesyNotificationListener::class.java),
                if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
            true
        } catch (_: RuntimeException) { false }
    }

    fun activeSessions(): List<MediaController> = try {
        mediaSessionManager.getActiveSessions(ComponentName(this, AesyNotificationListener::class.java)).orEmpty()
    } catch (_: SecurityException) { emptyList() }

    private val mediaSessionManager: MediaSessionManager
        get() = getSystemService(MediaSessionManager::class.java)
}
