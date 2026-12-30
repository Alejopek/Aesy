package dev.aesy

/** Retains only the bounded live state the foreground UI needs to rebuild its view. */
class SnapshotState {
    private var devices: String? = "{\"event\":\"devices\",\"devices\":[]}"
    private var hosts = JsonObj().put("event", "hosts").put("hosts", JsonArray())
    /** Con qué conexión: si cambia, lo que dijo el otro lado antes ya no vale. */
    private val online = LinkedHashMap<String, Long>()
    private val packets = LinkedHashMap<Pair<String, String>, String>()
    private val transfers = LinkedHashMap<Long, String>()
    private var ringing = JsonObj().put("event", "ringing").put("on", false)

    @Synchronized
    fun devices(line: String) {
        val obj = Json.parseObj(line) ?: return
        val now = LinkedHashMap<String, Long>()
        for (item in obj.arr("devices")?.items.orEmpty()) {
            val d = item as? JsonObj ?: continue
            if (d.bool("online") == true && d.bool("paired") == true) d.str("id")?.let { now[it] = d.long("link") ?: 0 }
        }
        for ((id, link) in online) if (now[id] != link) packets.keys.removeAll { it.first == id }
        online.clear()
        online.putAll(now)
        devices = line
    }

    @Synchronized
    fun hosts(lines: List<String>) {
        hosts = JsonObj().put("event", "hosts")
            .put("hosts", JsonArray(lines.map { JsonStr(it) }.toMutableList()))
    }

    @Synchronized
    fun packet(id: String, packet: JsonObj) {
        val type = packet.str("type") ?: return
        if (type == "kdeconnect.battery" || type == "aesy.theme" || type == "aesy.ringing") {
            packets[id to type] = JsonObj().put("event", "packet").put("id", id).put("packet", packet).toJson()
        }
    }

    /** Este teléfono suena porque se lo pidieron. Lo de los otros equipos llega como `aesy.ringing`. */
    @Synchronized
    fun ringing(on: Boolean, by: String): JsonObj {
        ringing = JsonObj().put("event", "ringing").put("on", on).put("by", by)
        return ringing
    }

    @Synchronized
    fun transfer(line: String) {
        val event = Json.parseObj(line) ?: return
        if (event.str("event") != "transfer") return
        val no = event.long("no") ?: return
        transfers.remove(no)
        transfers[no] = line
        while (transfers.size > 40) transfers.remove(transfers.keys.first())
    }

    @Synchronized
    fun snapshotJson(): String {
        val out = mutableListOf<JsonValue>()
        devices?.let { Json.parseObj(it)?.let(out::add) }
        out.add(hosts)
        out.add(ringing)
        for (id in online.keys) {
            packets[id to "kdeconnect.battery"]?.let { Json.parseObj(it)?.let(out::add) }
            packets[id to "aesy.theme"]?.let { Json.parseObj(it)?.let(out::add) }
            packets[id to "aesy.ringing"]?.let { Json.parseObj(it)?.let(out::add) }
        }
        for (line in transfers.values) Json.parseObj(line)?.let(out::add)
        return JsonObj().put("ok", true).put("events", JsonArray(out)).toJson()
    }
}

class ManualHosts(initial: Collection<String> = emptyList()) {
    private val addresses = LinkedHashSet<String>().apply {
        initial.filter(::validIpv4).take(16).forEach(::add)
    }

    @Synchronized
    fun update(host: String, on: Boolean): Boolean {
        if (!validIpv4(host)) return false
        if (on && host !in addresses && addresses.size >= 16) return false
        if (on) addresses.add(host) else addresses.remove(host)
        return true
    }

    @Synchronized
    fun all(): List<String> = addresses.toList()

    companion object {
        fun validIpv4(ip: String): Boolean {
            val parts = ip.split('.')
            return parts.size == 4 && parts.all {
                it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toIntOrNull() in 0..255
            }
        }
    }
}
