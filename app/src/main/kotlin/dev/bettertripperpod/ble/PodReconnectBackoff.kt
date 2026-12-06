package dev.bettertripperpod.ble

/** Delays between bounded scans for a previously established session. */
internal class PodReconnectBackoff {
    private var step = 0

    fun next(now: Long, readyAt: Long?): Long {
        if (readyAt != null && now - readyAt >= STABLE_MS) reset()
        val delay = DELAYS_MS[step]
        step = (step + 1).coerceAtMost(DELAYS_MS.lastIndex)
        return delay
    }

    fun reset() {
        step = 0
    }

    private companion object {
        const val STABLE_MS = 30_000L
        val DELAYS_MS = longArrayOf(1_000, 3_000, 8_000, 30_000, 60_000)
    }
}
