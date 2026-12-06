package dev.bettertripperpod.core.display

import kotlin.math.abs

enum class CompassMode { MOVING_GPS, FIXED_MOUNT }

/** Raw magnetic sensors provide qualitative status, not a measured angular error bound. */
enum class MagneticAccuracyEvidence { REPORTED_ANGLE, CHECKED_SENSOR_STATUS }

/** Magnetic-north orientation in the phone's natural, fixed sensor coordinates. */
data class MountOrientation(
    val azimuthDegrees: Double,
    val pitchDegrees: Double,
    val rollDegrees: Double,
    val accuracyDegrees: Double?,
    val sensorReliable: Boolean,
    val observedAtMillis: Long,
    val accuracyEvidence: MagneticAccuracyEvidence = MagneticAccuracyEvidence.REPORTED_ANGLE,
) {
    fun qualityAt(nowMillis: Long): BearingQuality = when {
        observedAtMillis !in 0..nowMillis || nowMillis - observedAtMillis >= MAX_AGE_MS -> BearingQuality.STALE
        azimuthDegrees !in 0.0..<360.0 || pitchDegrees !in -90.0..90.0 || rollDegrees !in -180.0..180.0 ||
            !validAccuracyEvidence() -> BearingQuality.INVALID
        // Near vertical, the phone's y-axis has no stable horizontal heading.
        abs(pitchDegrees) > 70.0 || !sensorReliable ||
            accuracyDegrees?.let { it > MAX_ACCURACY_DEGREES } == true -> BearingQuality.INACCURATE
        else -> BearingQuality.RELIABLE
    }

    private fun validAccuracyEvidence(): Boolean = when (accuracyEvidence) {
        MagneticAccuracyEvidence.REPORTED_ANGLE -> accuracyDegrees?.let { it.isFinite() && it >= 0.0 } == true
        MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS -> accuracyDegrees == null
    }

    companion object {
        const val MAX_AGE_MS = 2_000L
        const val MAX_ACCURACY_DEGREES = 15.0
    }
}

/** Stores only mount alignment, never a location or a sequence of heading samples. */
data class MountCalibration(val offsetDegrees: Double, val pitchDegrees: Double, val rollDegrees: Double) {
    init {
        require(offsetDegrees in 0.0..<360.0 && pitchDegrees in -70.0..70.0 && rollDegrees in -180.0..180.0)
    }

    fun matchesMount(sample: MountOrientation): Boolean =
        abs(sample.pitchDegrees - pitchDegrees) <= MAX_MOUNT_TILT_DEGREES &&
            angularDistance(sample.rollDegrees, rollDegrees) <= MAX_MOUNT_TILT_DEGREES

    companion object {
        private const val MAX_MOUNT_TILT_DEGREES = 15.0

        fun capture(sample: MountOrientation, bikeMagneticHeading: Double, nowMillis: Long): MountCalibration? {
            if (bikeMagneticHeading !in 0.0..<360.0 || sample.qualityAt(nowMillis) != BearingQuality.RELIABLE) return null
            return MountCalibration(normalized(bikeMagneticHeading - sample.azimuthDegrees), sample.pitchDegrees, sample.rollDegrees)
        }

        private fun angularDistance(first: Double, second: Double): Double {
            val difference = normalized(first - second)
            return minOf(difference, 360.0 - difference)
        }
    }
}

data class MountedBearing(
    val sample: MountOrientation,
    val calibration: MountCalibration,
    val mountConfirmed: Boolean,
) : CompassBearing {
    override val degrees: Double get() = normalized(sample.azimuthDegrees + calibration.offsetDegrees)
    override val observedAtMillis: Long get() = sample.observedAtMillis

    override fun qualityAt(nowMillis: Long): BearingQuality = when {
        !mountConfirmed || !calibration.matchesMount(sample) -> BearingQuality.INVALID
        else -> sample.qualityAt(nowMillis)
    }
}

private fun normalized(degrees: Double): Double = ((degrees % 360.0) + 360.0) % 360.0
