package dev.aesy

import kotlin.math.abs

/** De los grados del sensor a un cuarto de vuelta. Recién cambia a 60 grados del anterior: en diagonal no titubea. */
fun quarterTurn(degrees: Int, old: Int?): Int? {
    // Acostado sobre la mesa el sensor no sabe: queda como estaba.
    if (degrees !in 0..359) return old
    if (old != null && abs((degrees - old + 540) % 360 - 180) < 60) return old
    return (degrees + 45) / 90 * 90 % 360
}
