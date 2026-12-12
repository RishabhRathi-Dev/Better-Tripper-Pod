package dev.bettertripperpod.ble

/** Keeps an actual link's short deadlines runnable, with an independent platform timeout. */
internal class PodWakeLease(
    private val acquire: (timeoutMillis: Long) -> Unit,
    private val release: () -> Unit,
    private val isHeld: () -> Boolean,
) {
    private var expiresAt: Long? = null

    fun update(nowMillis: Long, requiredUntilMillis: Long?): Boolean {
        if (requiredUntilMillis == null || requiredUntilMillis <= nowMillis) {
            close()
            return true
        }
        val held = runCatching(isHeld).getOrDefault(false)
        val remaining = expiresAt?.minus(nowMillis) ?: 0L
        if (held && remaining > RENEW_BEFORE_MILLIS) return true
        val timeout = (requiredUntilMillis - nowMillis).coerceAtMost(MAX_TIMEOUT_MILLIS - DEADLINE_GRACE_MILLIS) + DEADLINE_GRACE_MILLIS
        return runCatching {
            acquire(timeout)
            isHeld().also { acquired -> expiresAt = if (acquired) nowMillis + timeout else null }
        }.getOrElse { expiresAt = null; false }
    }

    fun close() {
        expiresAt = null
        if (runCatching(isHeld).getOrDefault(false)) runCatching(release)
    }

    companion object {
        const val MAX_TIMEOUT_MILLIS = 15_000L
        private const val RENEW_BEFORE_MILLIS = 4_000L
        private const val DEADLINE_GRACE_MILLIS = 1_000L
    }
}
