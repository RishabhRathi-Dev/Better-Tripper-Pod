package dev.bettertripperpod.core.display

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class CompassMode { MOVING_GPS, FIXED_MOUNT }

/** Raw magnetic sensors provide qualitative status, not a measured angular error bound. */
enum class MagneticAccuracyEvidence { REPORTED_ANGLE, CHECKED_SENSOR_STATUS }

/** Magnetic-north orientation in the fixed phone axes chosen during mount calibration. */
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

        /** Android device-to-world matrix, remapped once to the saved screen-top mount axis.
         * Rotation 90 maps screen top to natural +X; 270 maps it to natural -X.
         * Read the selected axis before deriving angles, including when natural +Y is vertical.
         */
        fun fromRotationMatrix(
            matrix: DoubleArray,
            sensorQuarterTurns: Int,
            accuracyDegrees: Double?,
            sensorReliable: Boolean,
            observedAtMillis: Long,
            accuracyEvidence: MagneticAccuracyEvidence = MagneticAccuracyEvidence.REPORTED_ANGLE,
        ): MountOrientation? {
            if (matrix.size != 9 || matrix.any { !it.isFinite() } || sensorQuarterTurns !in 0..3) return null
            val forwardColumn = if (sensorQuarterTurns % 2 == 0) 1 else 0
            val forwardSign = if (sensorQuarterTurns < 2) 1.0 else -1.0
            val rightColumn = if (sensorQuarterTurns % 2 == 0) 0 else 1
            val rightSign = if (sensorQuarterTurns == 0 || sensorQuarterTurns == 3) 1.0 else -1.0
            return MountOrientation(
                normalized(Math.toDegrees(atan2(forwardSign * matrix[forwardColumn], forwardSign * matrix[3 + forwardColumn]))),
                Math.toDegrees(asin((-forwardSign * matrix[6 + forwardColumn]).coerceIn(-1.0, 1.0))),
                Math.toDegrees(atan2(-rightSign * matrix[6 + rightColumn], matrix[8])),
                accuracyDegrees, sensorReliable, observedAtMillis, accuracyEvidence,
            )
        }
    }
}

/** Stores only mount alignment, never a location or a sequence of heading samples. */
data class MountCalibration(
    val offsetDegrees: Double,
    val pitchDegrees: Double,
    val rollDegrees: Double,
    val sensorQuarterTurns: Int = 0,
) {
    init {
        require(offsetDegrees in 0.0..<360.0 && pitchDegrees in -70.0..70.0 && rollDegrees in -180.0..180.0 && sensorQuarterTurns in 0..3)
    }

    fun matchesMount(sample: MountOrientation): Boolean =
        gravityDot(sample) >= cos(Math.toRadians(MAX_MOUNT_TILT_DEGREES)) - 1e-12

    /** Ordinary lean only suspends output; a major orientation change revokes the assertion. */
    fun substantiallyChanged(sample: MountOrientation): Boolean =
        gravityDot(sample) < cos(Math.toRadians(MAX_SESSION_TILT_DEGREES))

    private fun gravityDot(sample: MountOrientation): Double {
        val pitch = Math.toRadians(pitchDegrees)
        val currentPitch = Math.toRadians(sample.pitchDegrees)
        val rollDifference = Math.toRadians(sample.rollDegrees - rollDegrees)
        return cos(pitch) * cos(currentPitch) * cos(rollDifference) + sin(pitch) * sin(currentPitch)
    }

    companion object {
        private const val MAX_MOUNT_TILT_DEGREES = 15.0
        private const val MAX_SESSION_TILT_DEGREES = 75.0

        fun basisForScreenEdge(displayQuarterTurns: Int, edgeQuarterTurns: Int): Int {
            require(displayQuarterTurns in 0..3 && edgeQuarterTurns in 0..3)
            return (displayQuarterTurns + edgeQuarterTurns) % 4
        }

        fun capture(sample: MountOrientation, bikeMagneticHeading: Double, nowMillis: Long, sensorQuarterTurns: Int = 0): MountCalibration? {
            if (bikeMagneticHeading !in 0.0..<360.0 || sensorQuarterTurns !in 0..3 || sample.qualityAt(nowMillis) != BearingQuality.RELIABLE) return null
            return MountCalibration(normalized(bikeMagneticHeading - sample.azimuthDegrees), sample.pitchDegrees, sample.rollDegrees, sensorQuarterTurns)
        }

        /** The original three-field alignment always used natural sensor axes. */
        fun decode(value: String?): MountCalibration? {
            val fields = value?.split(',') ?: return null
            if (fields.size !in 3..4) return null
            val values = fields.take(3).map { it.toDoubleOrNull() ?: return null }
            val rotation = if (fields.size == 4) fields[3].toIntOrNull() ?: return null else 0
            return runCatching { MountCalibration(values[0], values[1], values[2], rotation) }.getOrNull()
        }
    }

    fun encode(): String = "$offsetDegrees,$pitchDegrees,$rollDegrees,$sensorQuarterTurns"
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
