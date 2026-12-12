package dev.bettertripperpod.route

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.MountOrientation

/** In-memory ride-session assertion; radio retries retain it, explicit session end revokes it. */
internal object MountConfirmation {
    private var confirmed: MountCalibration? = null
    fun allows(calibration: MountCalibration?) = calibration != null && confirmed == calibration
    fun confirm(calibration: MountCalibration) { confirmed = calibration }
    fun revoke() { confirmed = null }

    fun sampleFailure(calibration: MountCalibration, sample: MountOrientation): CompassFailure? = when {
        !allows(calibration) -> CompassFailure.MOUNT_CONFIRMATION_REQUIRED
        calibration.matchesMount(sample) -> null
        calibration.substantiallyChanged(sample) -> {
            revoke()
            CompassFailure.MOUNT_CHANGED
        }
        else -> CompassFailure.MOUNT_TILTED
    }
}

/** Magnetic heading only. Hardware/format fallback never enables GPS or a drifting game vector. */
internal class MountedCompassSource(context: Context) {
    private val manager = context.applicationContext.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var active: Subscription? = null
    private var expiration: Runnable? = null
    private var generation = 0L

    fun available(): Boolean = candidates(manager).isNotEmpty()

    fun start(sensorQuarterTurns: Int = 0, onSample: (MountOrientation?, CompassFailure?) -> Unit): CompassFailure? {
        stop()
        if (sensorQuarterTurns !in 0..3) return CompassFailure.CALIBRATION_REQUIRED
        return if (registerNext(candidates(manager), generation, sensorQuarterTurns, onSample)) null else CompassFailure.ORIENTATION_UNAVAILABLE
    }

    private data class Candidate(val kind: MagneticSensorKind, val sensors: List<Sensor>)

    private fun registerNext(
        remaining: List<Candidate>,
        owner: Long,
        sensorQuarterTurns: Int,
        onSample: (MountOrientation?, CompassFailure?) -> Unit,
    ): Boolean {
        for (index in remaining.indices) {
            if (generation != owner) return false
            val subscription = Subscription(remaining[index], remaining.drop(index + 1), owner, sensorQuarterTurns, onSample)
            active = subscription
            val registered = try {
                subscription.candidate.sensors.all { sensor ->
                    active === subscription && manager?.registerListener(subscription, sensor, 200_000, handler) == true
                }
            } catch (_: RuntimeException) {
                false
            }
            if (registered && active === subscription && generation == owner) {
                subscription.watchSilence()
                return true
            }
            release(subscription)
        }
        return false
    }

    private inner class Subscription(
        val candidate: Candidate,
        val remaining: List<Candidate>,
        val owner: Long,
        val sensorQuarterTurns: Int,
        val onSample: (MountOrientation?, CompassFailure?) -> Unit,
    ) : SensorEventListener {
        private val accuracy = mutableMapOf<Int, Int>()
        private val lastAt = mutableMapOf<Int, Long>()
        private val registeredAt = SystemClock.elapsedRealtime()
        private val receivedAt = mutableMapOf<Int, Long>()
        private var silenceCheck: Runnable? = null
        private val rawSamples = MagneticSensorSamples(sensorQuarterTurns)
        private var deliveredAt = Long.MIN_VALUE
        private val matrix = FloatArray(9)

        /** Registration success is not proof that this backend actually produces events. */
        fun watchSilence() {
            silenceCheck?.let(handler::removeCallbacks)
            val due = candidate.sensors.minOf { receivedAt[it.type] ?: registeredAt } + MountOrientation.MAX_AGE_MS
            silenceCheck = Runnable {
                if (active !== this || generation != owner) return@Runnable
                val now = SystemClock.elapsedRealtime()
                val quiet = candidate.sensors.any { now - (receivedAt[it.type] ?: registeredAt) >= MountOrientation.MAX_AGE_MS }
                if (quiet) nextBackend() else watchSilence()
            }.also { handler.postDelayed(it, (due - SystemClock.elapsedRealtime()).coerceAtLeast(0)) }
        }

        fun cancelSilenceWatch() {
            silenceCheck?.let(handler::removeCallbacks)
            silenceCheck = null
        }

        private fun nextBackend() {
            release(this)
            val replaced = registerNext(remaining, owner, sensorQuarterTurns, onSample)
            if (generation == owner) onSample(null,
                if (replaced) CompassFailure.WAITING_FOR_FIX else CompassFailure.ORIENTATION_UNAVAILABLE)
        }

        override fun onAccuracyChanged(sensor: Sensor?, newAccuracy: Int) {
            if (active !== this || sensor !in candidate.sensors) return
            accuracy[checkNotNull(sensor).type] = newAccuracy
            if (newAccuracy != SensorManager.SENSOR_STATUS_ACCURACY_HIGH) {
                rawSamples.clear()
                reject(CompassFailure.MAGNETIC_INTERFERENCE)
            }
        }

        override fun onSensorChanged(event: SensorEvent) {
            if (active !== this || event.sensor !in candidate.sensors) return
            val now = SystemClock.elapsedRealtime()
            val at = event.timestamp / 1_000_000L
            val type = event.sensor.type
            receivedAt[type] = now
            val highAccuracy = event.accuracy == SensorManager.SENSOR_STATUS_ACCURACY_HIGH &&
                (accuracy[type] ?: event.accuracy) == SensorManager.SENSOR_STATUS_ACCURACY_HIGH
            if (candidate.kind == MagneticSensorKind.MAGNETOMETER) {
                val vector = MagneticVector(
                    event.values.getOrNull(0)?.toDouble() ?: Double.NaN,
                    event.values.getOrNull(1)?.toDouble() ?: Double.NaN,
                    event.values.getOrNull(2)?.toDouble() ?: Double.NaN,
                    at, highAccuracy,
                )
                when (val reading = rawSamples.update(type == Sensor.TYPE_ACCELEROMETER, vector, now)) {
                    is MagneticReading.Ready -> deliver(reading.sample, now)
                    is MagneticReading.Rejected -> reject(reading.reason)
                    null -> Unit
                }
                return
            }
            if (lastAt[type]?.let { at <= it } == true) return
            // A future/malformed timestamp must not become an ordering fence for the sensor.
            if (at !in 0..now || now - at >= MountOrientation.MAX_AGE_MS) {
                reject(CompassFailure.STALE_FIX)
                return
            }
            lastAt[type] = at
            val uncertainty = event.values.getOrNull(4)?.toDouble()
            if (uncertainty == null || !uncertainty.isFinite() || uncertainty < 0.0) {
                // Missing angular evidence is a format/capability failure, not permission to
                // label an inaccurate vector reliable. Try another magnetic backend once.
                if (remaining.isEmpty()) {
                    reject(CompassFailure.ORIENTATION_ACCURACY_UNKNOWN)
                    return
                }
                nextBackend()
                return
            }
            if (!highAccuracy) {
                reject(CompassFailure.MAGNETIC_INTERFERENCE)
                return
            }
            if (event.values.size < 4 || event.values.take(4).any { !it.isFinite() }) {
                reject(CompassFailure.INVALID_FIX)
                return
            }
            val norm = event.values.take(4).sumOf { it.toDouble() * it }
            if (norm !in 0.95..1.05) {
                reject(CompassFailure.INVALID_FIX)
                return
            }
            SensorManager.getRotationMatrixFromVector(matrix, event.values)
            val sample = MountOrientation.fromRotationMatrix(matrix.map(Float::toDouble).toDoubleArray(),
                sensorQuarterTurns, Math.toDegrees(checkNotNull(uncertainty)), true, at)
                ?: return reject(CompassFailure.INVALID_FIX)
            deliver(sample, now)
        }

        private fun deliver(sample: MountOrientation, now: Long) {
            val failure = when (sample.qualityAt(now)) {
                BearingQuality.RELIABLE -> null
                BearingQuality.STALE -> CompassFailure.STALE_FIX
                BearingQuality.INACCURATE -> CompassFailure.MAGNETIC_INTERFERENCE
                else -> CompassFailure.INVALID_FIX
            }
            if (failure != null) return reject(failure)
            // Only valid emissions are throttled; a bad field/status always withdraws promptly.
            if (deliveredAt != Long.MIN_VALUE && now - deliveredAt < 250L) return
            deliveredAt = now
            expiration?.let(handler::removeCallbacks)
            expiration = Runnable {
                if (active === this) reject(CompassFailure.STALE_FIX)
            }.also { handler.postDelayed(it, MountOrientation.MAX_AGE_MS - (now - sample.observedAtMillis)) }
            onSample(sample, null)
        }

        private fun reject(reason: CompassFailure) {
            expiration?.let(handler::removeCallbacks)
            expiration = null
            deliveredAt = Long.MIN_VALUE
            onSample(null, reason)
        }
    }

    private fun release(subscription: Subscription) {
        subscription.cancelSilenceWatch()
        if (active === subscription) {
            active = null
            expiration?.let(handler::removeCallbacks)
            expiration = null
        }
        runCatching { manager?.unregisterListener(subscription) }
    }

    fun stop() {
        generation++
        val previous = active
        active = null
        expiration?.let(handler::removeCallbacks)
        expiration = null
        previous?.let(::release)
    }

    companion object {
        fun available(context: Context): Boolean = candidates(
            context.applicationContext.getSystemService(SensorManager::class.java),
        ).isNotEmpty()

        private fun candidates(manager: SensorManager?): List<Candidate> {
            manager ?: return emptyList()
            val rotation = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            val geomagnetic = manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            val magnetic = manager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
            val acceleration = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            return magneticSensorOrder(rotation != null, geomagnetic != null, magnetic != null && acceleration != null).map { kind ->
                Candidate(kind, when (kind) {
                    MagneticSensorKind.ROTATION -> listOf(checkNotNull(rotation))
                    MagneticSensorKind.GEOMAGNETIC_ROTATION -> listOf(checkNotNull(geomagnetic))
                    MagneticSensorKind.MAGNETOMETER -> listOf(checkNotNull(magnetic), checkNotNull(acceleration))
                })
            }
        }
    }
}
