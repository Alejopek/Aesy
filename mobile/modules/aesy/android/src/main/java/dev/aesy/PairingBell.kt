package dev.aesy

/**
 * Cuándo suena el aviso de emparejar. Va por equipo, para que uno no calle a otro, y con un tope, para que inventar
 * equipos o pedir y cancelar en bucle no haga sonar el teléfono sin fin.
 */
class PairingBell {
    private val rang = LinkedHashMap<String, Long>()

    fun rings(ids: Collection<String>, nowMs: Long): Boolean {
        rang.values.removeIf { nowMs - it >= QUIET_MS }
        if (rang.size >= MAX_RINGS || ids.all { it in rang }) return false
        for (id in ids) rang[id] = nowMs
        return true
    }

    companion object {
        const val QUIET_MS = 60_000L
        const val MAX_RINGS = 3
    }
}
