package dev.bettertripperpod.maps

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class MapsProbeStatus(val running: Boolean, val diagnosticText: String)

internal data class MapsProbeCallback(val elapsedMillis: Long, val category: String)

/** Bounded, in-memory diagnostics for native Maps updates. All calls run on the main thread. */
internal object MapsProbe {
    private const val SESSION_MILLIS = 15 * 60 * 1_000L
    private const val MAX_CALLBACKS = 64
    private val main = Handler(Looper.getMainLooper())
    private val callbacks = ArrayDeque<MapsProbeCallback>(MAX_CALLBACKS)
    private val expiration = Runnable { checkExpiration() }
    private var startedAt: Long? = null
    private val mutableState = MutableStateFlow(currentStatus())
    val state = mutableState.asStateFlow()

    fun start() {
        reset()
        startedAt = SystemClock.elapsedRealtime()
        main.postDelayed(expiration, SESSION_MILLIS)
        mutableState.value = currentStatus()
    }

    fun stop() {
        reset()
        mutableState.value = currentStatus()
    }

    fun checkExpiration() {
        val started = startedAt ?: return
        if (SystemClock.elapsedRealtime() - started >= SESSION_MILLIS) stop()
    }

    fun readTimeline(): List<MapsProbeCallback>? {
        checkExpiration()
        return if (startedAt != null) callbacks.toList() else null
    }

    fun snapshot(): String? {
        checkExpiration()
        return if (startedAt != null) EmbeddedMapsRuntime.summary() else null
    }

    private fun reset() {
        startedAt = null
        callbacks.clear()
        main.removeCallbacks(expiration)
    }

    private fun currentStatus() = MapsProbeStatus(
        running = startedAt != null,
        diagnosticText = if (startedAt != null) EmbeddedMapsRuntime.summary() else "Start the probe to inspect Maps guidance.",
    )

    internal fun embeddedPublication(reason: String) {
        checkExpiration()
        val started = startedAt ?: return
        if (callbacks.size >= MAX_CALLBACKS) callbacks.removeFirst()
        callbacks.addLast(MapsProbeCallback(SystemClock.elapsedRealtime() - started, reason))
        mutableState.value = currentStatus()
    }
}
