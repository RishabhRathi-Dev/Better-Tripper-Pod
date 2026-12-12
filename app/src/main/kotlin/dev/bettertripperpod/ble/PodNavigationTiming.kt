package dev.bettertripperpod.ble

/** Bounded timing counters for changed navigation frames; no route values or identifiers. */
internal class PodNavigationTiming {
    data class Input(val sourceAgeMillis: Long, val queueWaitMillis: Long)
    data class Report(
        val samples: Int,
        val maxSourceAgeMillis: Long,
        val maxQueueWaitMillis: Long,
        val maxCallbackMillis: Long,
    )

    private data class Pending(val submittedAt: Long, val input: Input)

    private var pending: Pending? = null
    private var lastReportedAt: Long? = null
    private var finishAfterPending = false
    private var samples = 0
    private var maxSourceAge = 0L
    private var maxQueueWait = 0L
    private var maxCallback = 0L

    fun submitted(now: Long, input: Input) {
        pending = Pending(now, input)
        finishAfterPending = false
    }

    /** Only a successful callback contributes. Failed/incomplete writes retain their existing errors. */
    fun completed(now: Long): Report? {
        val completed = pending ?: return null
        pending = null
        if (now < completed.submittedAt) return null
        samples = (samples + 1).coerceAtMost(MAX_SAMPLES)
        maxSourceAge = maxOf(maxSourceAge, completed.input.sourceAgeMillis.coerceIn(0, MAX_AGE_MILLIS))
        maxQueueWait = maxOf(maxQueueWait, completed.input.queueWaitMillis.coerceIn(0, MAX_AGE_MILLIS))
        maxCallback = maxOf(maxCallback, (now - completed.submittedAt).coerceIn(0, MAX_CALLBACK_MILLIS))
        return if (finishAfterPending || lastReportedAt?.let { now - it >= REPORT_INTERVAL_MILLIS } != false) flush(now) else null
    }

    /** Keep the final short window, including a successful callback still in flight at withdrawal. */
    fun finish(now: Long): Report? {
        finishAfterPending = true
        return flush(now)
    }

    private fun flush(now: Long): Report? {
        if (samples == 0) return null
        val report = Report(samples, maxSourceAge, maxQueueWait, maxCallback)
        samples = 0
        maxSourceAge = 0L
        maxQueueWait = 0L
        maxCallback = 0L
        lastReportedAt = now
        return report
    }

    private companion object {
        const val REPORT_INTERVAL_MILLIS = 30_000L
        const val MAX_AGE_MILLIS = 30_000L
        const val MAX_CALLBACK_MILLIS = 2_500L
        const val MAX_SAMPLES = 1_000
    }
}
