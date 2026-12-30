package dev.aesy

import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.security.auth.x500.X500Principal

data class IdentityMaterial(
    val id: String,
    val name: String,
    val kind: String,
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
)

fun randomHexId(rng: SecureRandom = SecureRandom()): String {
    val bytes = ByteArray(16)
    rng.nextBytes(bytes)
    val hex = CharArray(32)
    val digits = "0123456789abcdef"
    for (i in bytes.indices) {
        val v = bytes[i].toInt() and 0xFF
        hex[i * 2] = digits[v ushr 4]
        hex[i * 2 + 1] = digits[v and 0x0F]
    }
    return String(hex)
}

fun extractCn(cert: X509Certificate): String {
    val dn = cert.subjectX500Principal.getName(X500Principal.RFC2253)
    var i = 0
    while (i < dn.length) {
        while (i < dn.length && (dn[i] == ' ' || dn[i] == ',' || dn[i] == '+')) i++
        val keyStart = i
        while (i < dn.length && dn[i] != '=') i++
        if (i >= dn.length) break
        val key = dn.substring(keyStart, i).trim()
        i++ // '='
        val sb = StringBuilder()
        while (i < dn.length && dn[i] != ',' && dn[i] != '+') {
            if (dn[i] == '\\' && i + 1 < dn.length) {
                i++
                val c = dn[i]
                if (c.isDigit() || c in 'a'..'f' || c in 'A'..'F') {
                    if (i + 1 < dn.length) {
                        val b = dn.substring(i, i + 2).toIntOrNull(16)
                        if (b != null) { sb.append(b.toChar()); i += 2; continue }
                    }
                }
                sb.append(c)
                i++
            } else {
                sb.append(dn[i++])
            }
        }
        if (key.equals("CN", ignoreCase = true)) return sb.toString()
    }
    return ""
}
