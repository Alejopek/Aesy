package dev.aesy

// JSON mínimo sin dependencias externas para compartir el mismo código entre Android y la JVM.
sealed interface JsonValue {
    fun encode(sb: StringBuilder)
}

object JsonNull : JsonValue {
    override fun encode(sb: StringBuilder) { sb.append("null") }
}

data class JsonBool(val value: Boolean) : JsonValue {
    override fun encode(sb: StringBuilder) { sb.append(if (value) "true" else "false") }
}

data class JsonNum(val raw: String) : JsonValue {
    val asLong: Long? get() = raw.toLongOrNull() ?: raw.toDoubleOrNull()?.takeIf { it in -9e15..9e15 }?.toLong()
    override fun encode(sb: StringBuilder) { sb.append(raw) }
}

data class JsonStr(val value: String) : JsonValue {
    override fun encode(sb: StringBuilder) = encodeJsonString(sb, value)
}

class JsonArray(val items: MutableList<JsonValue> = mutableListOf()) : JsonValue {
    val size: Int get() = items.size
    fun add(v: JsonValue) { items.add(v) }
    override fun encode(sb: StringBuilder) {
        sb.append('[')
        for (i in items.indices) {
            if (i > 0) sb.append(',')
            items[i].encode(sb)
        }
        sb.append(']')
    }
}

class JsonObj(val fields: LinkedHashMap<String, JsonValue> = LinkedHashMap()) : JsonValue {
    operator fun get(key: String): JsonValue? = fields[key]
    fun str(key: String): String? = (fields[key] as? JsonStr)?.value
    fun bool(key: String): Boolean? = (fields[key] as? JsonBool)?.value
    fun long(key: String): Long? = (fields[key] as? JsonNum)?.asLong
    fun obj(key: String): JsonObj? = fields[key] as? JsonObj
    fun arr(key: String): JsonArray? = fields[key] as? JsonArray

    fun put(key: String, v: JsonValue): JsonObj = apply { fields[key] = v }
    fun put(key: String, v: String?): JsonObj = apply { fields[key] = if (v == null) JsonNull else JsonStr(v) }
    fun put(key: String, v: Boolean): JsonObj = apply { fields[key] = JsonBool(v) }
    fun put(key: String, v: Long): JsonObj = apply { fields[key] = JsonNum(v.toString()) }
    fun put(key: String, v: Int): JsonObj = apply { fields[key] = JsonNum(v.toString()) }

    override fun encode(sb: StringBuilder) {
        sb.append('{')
        var first = true
        for ((k, v) in fields) {
            if (!first) sb.append(',')
            first = false
            encodeJsonString(sb, k)
            sb.append(':')
            v.encode(sb)
        }
        sb.append('}')
    }
}

fun JsonValue.toJson(): String = StringBuilder().also { encode(it) }.toString()

fun encodeJsonString(sb: StringBuilder, s: String) {
    sb.append('"')
    for (ch in s) {
        when (ch) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\b' -> sb.append("\\b")
            '\u000C' -> sb.append("\\f")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (ch.code < 0x20) {
                sb.append("\\u")
                sb.append(ch.code.toString(16).padStart(4, '0'))
            } else {
                sb.append(ch)
            }
        }
    }
    sb.append('"')
}

object Json {
    const val MAX_DEPTH = 32
    const val MAX_BYTES = 2 * 1024 * 1024

    fun parseObj(text: String): JsonObj? = parse(text) as? JsonObj

    fun parse(text: String): JsonValue? {
        if (text.length > MAX_BYTES) return null
        val p = Parser(text)
        p.skipWs()
        val v = p.value(0) ?: return null
        p.skipWs()
        return if (p.pos == text.length) v else null
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length) {
                when (s[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun value(depth: Int): JsonValue? {
            if (depth > MAX_DEPTH || pos >= s.length) return null
            return when (s[pos]) {
                '{' -> obj(depth + 1)
                '[' -> arr(depth + 1)
                '"' -> string()?.let { JsonStr(it) }
                't' -> if (lit("true")) JsonBool(true) else null
                'f' -> if (lit("false")) JsonBool(false) else null
                'n' -> if (lit("null")) JsonNull else null
                '-', in '0'..'9' -> number()
                else -> null
            }
        }

        private fun lit(w: String): Boolean {
            if (!s.startsWith(w, pos)) return false
            pos += w.length
            return true
        }

        private fun obj(depth: Int): JsonObj? {
            pos++ // '{'
            val out = JsonObj()
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return out }
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') return null
                val key = string() ?: return null
                skipWs()
                if (pos >= s.length || s[pos] != ':') return null
                pos++
                skipWs()
                val v = value(depth) ?: return null
                out.put(key, v)
                skipWs()
                if (pos >= s.length) return null
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return out }
                    else -> return null
                }
            }
            return null
        }

        private fun arr(depth: Int): JsonArray? {
            pos++ // '['
            val out = JsonArray()
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return out }
            while (pos < s.length) {
                skipWs()
                val v = value(depth) ?: return null
                out.add(v)
                skipWs()
                if (pos >= s.length) return null
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return out }
                    else -> return null
                }
            }
            return null
        }

        private fun string(): String? {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= s.length) return null
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) return null
                                val code = s.substring(pos, pos + 4).toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> return null
                        }
                    }
                    ch.code < 0x20 -> return null
                    else -> sb.append(ch)
                }
            }
            return null
        }

        private fun number(): JsonNum? {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length || s[pos] !in '0'..'9') return null
            if (s[pos] == '0') pos++ else while (pos < s.length && s[pos] in '0'..'9') pos++
            if (pos < s.length && s[pos] == '.') {
                pos++
                if (pos >= s.length || s[pos] !in '0'..'9') return null
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (pos >= s.length || s[pos] !in '0'..'9') return null
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            return JsonNum(s.substring(start, pos))
        }
    }
}
