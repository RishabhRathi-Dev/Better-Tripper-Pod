package dev.bettertripperpod.core.display

import kotlin.math.abs

/**
 * Calibrates an explicitly aligned, secured phone: its displayed top edge must point along the bike's forward
 * direction. Sensors check orientation stability and mount tilt, never that physical alignment or consent.
 */
class AssistedMountCalibration(private val sensorQuarterTurns: Int = 0) {
    init { require(sensorQuarterTurns in 0..3) }
    private var aligned = false
    private var anchor: MountOrientation? = null
    private var latest: MountOrientation? = null
    private var latestReceivedAtMillis: Long? = null
    private var observations = 0
    private var observationWatermark: Long? = null
    private var clockWatermark: Long? = null

    fun setAligned(value: Boolean) {
        if (!value || value != aligned) {
            reset()
            aligned = value
        }
    }

    /** Feed actual sensor observations; use [calibrationAt] for UI polling and again when saving. */
    fun update(sample: MountOrientation?, nowMillis: Long): MountCalibration? {
        if (!acceptClock(nowMillis) || !aligned) return null
        if (sample == null) {
            clearWindow()
            return null
        }
        val observedAt = sample.observedAtMillis
        if (observationWatermark?.let { observedAt <= it } == true) {
            clearWindow()
            return null
        }
        // Invalid new evidence supersedes earlier readings, but a future timestamp cannot fence
        // off subsequent real sensor observations.
        if (observedAt in 0..nowMillis) observationWatermark = observedAt
        if (sample.qualityAt(nowMillis) != BearingQuality.RELIABLE) {
            clearWindow()
            return null
        }
        val first = anchor
        val previous = latest
        val previousReceipt = latestReceivedAtMillis
        if (first == null || previous == null || previousReceipt == null ||
            observedAt - previous.observedAtMillis > MAX_SAMPLE_GAP_MS || nowMillis - previousReceipt > MAX_SAMPLE_GAP_MS ||
            angularDistance(first.azimuthDegrees, sample.azimuthDegrees) > MAX_MOVEMENT_DEGREES ||
            abs(first.pitchDegrees - sample.pitchDegrees) > MAX_MOVEMENT_DEGREES ||
            angularDistance(first.rollDegrees, sample.rollDegrees) > MAX_MOVEMENT_DEGREES
        ) {
            anchor = sample
            observations = 1
        } else {
            observations = (observations + 1).coerceAtMost(MIN_OBSERVATIONS)
        }
        latest = sample
        latestReceivedAtMillis = nowMillis
        return calibrationAt(nowMillis)
    }

    /** Readiness expires when observations stop; saving never relies on a previously rendered value. */
    fun calibrationAt(nowMillis: Long, expectedSensorQuarterTurns: Int = sensorQuarterTurns): MountCalibration? {
        if (expectedSensorQuarterTurns != sensorQuarterTurns) {
            reset()
            return null
        }
        if (!acceptClock(nowMillis) || !aligned) return null
        val sample = latest ?: return null
        val receivedAt = latestReceivedAtMillis ?: return null
        // Raw fusion timestamps the older component. Its observation may already predate the
        // callback, so delivery silence and the original observation's age are separate checks.
        if (sample.qualityAt(nowMillis) != BearingQuality.RELIABLE ||
            nowMillis - receivedAt > MAX_SAMPLE_GAP_MS
        ) {
            clearWindow()
            return null
        }
        val first = anchor ?: return null
        if (observations < MIN_OBSERVATIONS || sample.observedAtMillis - first.observedAtMillis < MIN_STABLE_MS) return null
        // All accepted values remain close to the initial anchor. Taking the latest validated
        // tilt avoids unbounded accumulation and circular-average errors around +/-180 degrees.
        return MountCalibration(offsetDegrees = 0.0, pitchDegrees = sample.pitchDegrees, rollDegrees = sample.rollDegrees,
            sensorQuarterTurns = sensorQuarterTurns)
    }

    /** Pause, deselection, or a new calibration session also withdraws the alignment assertion. */
    fun reset() {
        aligned = false
        clearWindow()
        observationWatermark = null
        clockWatermark = null
    }

    private fun clearWindow() {
        anchor = null
        latest = null
        latestReceivedAtMillis = null
        observations = 0
    }

    private fun acceptClock(nowMillis: Long): Boolean {
        if (nowMillis < 0 || clockWatermark?.let { nowMillis < it } == true) {
            clearWindow()
            return false
        }
        clockWatermark = nowMillis
        return true
    }

    private fun angularDistance(first: Double, second: Double): Double {
        val difference = abs(first - second) % 360.0
        return minOf(difference, 360.0 - difference)
    }

    companion object {
        const val MIN_STABLE_MS = 2_000L
        const val MIN_OBSERVATIONS = 8
        const val MAX_SAMPLE_GAP_MS = 500L
        const val MAX_MOVEMENT_DEGREES = 3.0
    }
}
