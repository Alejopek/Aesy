package dev.aesy

class RingVolumePolicy {
    private var active = false
    private var savedVolume: Int? = null

    @Synchronized
    fun start(currentVolume: Int?): Boolean {
        if (active) return false
        active = true
        savedVolume = currentVolume?.coerceAtLeast(0)
        return true
    }

    @Synchronized
    fun stop(): RingStopResult {
        if (!active) return RingStopResult(false, null)
        active = false
        return RingStopResult(true, savedVolume.also { savedVolume = null })
    }

    @Synchronized
    fun isActive(): Boolean = active
}

data class RingStopResult(val changed: Boolean, val restoreVolume: Int?)
