package dev.bettertripperpod.diagnostics

import dev.bettertripperpod.core.display.MountedBearing
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Limits attitude logging independently of sensor and Pod display update frequency. */
internal class CompassAttitudeDiagnostics {
    private var previous: RideDiagnosticEvent.CompassAttitude? = null
    private var recordedAt = 0L

    fun sample(bearing: MountedBearing, nowMillis: Long): RideDiagnosticEvent.CompassAttitude? {
        val tilt = bearing.bikeTiltDegrees
        val lean = bearing.bikeLeanDegrees
        if (!tilt.isFinite() || !lean.isFinite() || tilt !in -90.0..90.0 || lean !in -180.0..180.0) return null
        val next = RideDiagnosticEvent.CompassAttitude(tilt.roundToInt(), lean.roundToInt(), bearing.qualityAt(nowMillis))
        previous?.let { last ->
            val elapsed = nowMillis - recordedAt
            if (elapsed in 0 until MIN_INTERVAL_MILLIS) return null
            val leanDelta = abs(next.leanDegrees - last.leanDegrees)
            val changed = abs(next.tiltDegrees - last.tiltDegrees) >= MIN_CHANGE_DEGREES ||
                min(leanDelta, 360 - leanDelta) >= MIN_CHANGE_DEGREES || next.quality != last.quality
            if (elapsed >= 0 && !changed && elapsed < HEARTBEAT_MILLIS) return null
        }
        previous = next
        recordedAt = nowMillis
        return next
    }

    fun reset() { previous = null }

    companion object {
        private const val MIN_INTERVAL_MILLIS = 1_000L
        private const val HEARTBEAT_MILLIS = 10_000L
        private const val MIN_CHANGE_DEGREES = 5
    }
}
