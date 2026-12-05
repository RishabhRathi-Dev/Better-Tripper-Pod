package dev.bettertripperpod.route

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.bettertripperpod.core.display.MovingBearing

/** The visible preview owns this subscription. Only course samples leave the callback. */
internal class ForegroundCourse(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(LocationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var listener: LocationListener? = null
    private var expiration: Runnable? = null

    fun authorized() = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(onSample: (MovingBearing?) -> Unit): Boolean {
        stop()
        val gps = manager ?: return false
        if (!authorized() || !gps.hasProvider(LocationManager.GPS_PROVIDER)) return false
        val active = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (listener !== this) return
                expiration?.let(handler::removeCallbacks)
                expiration = null
                if (!authorized()) {
                    stop()
                    onSample(null)
                    return
                }
                val now = SystemClock.elapsedRealtime()
                val observedAt = location.elapsedRealtimeNanos / 1_000_000
                val age = now - observedAt
                val sample = if (observedAt > 0 && age in 0 until SAMPLE_AGE_MILLIS &&
                    location.hasBearing() && location.hasSpeed() && location.hasBearingAccuracy()
                ) {
                    MovingBearing(
                        location.bearing.toDouble(), location.speed.toDouble(),
                        location.bearingAccuracyDegrees.toDouble(), observedAt,
                    )
                } else {
                    null
                }
                if (sample != null) {
                    expiration = Runnable { if (listener === this) onSample(null) }.also {
                        handler.postDelayed(it, SAMPLE_AGE_MILLIS - age)
                    }
                }
                onSample(sample)
            }

            override fun onProviderDisabled(provider: String) {
                if (listener === this) onSample(null)
            }
        }
        listener = active
        return try {
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, active, Looper.getMainLooper())
            true
        } catch (_: SecurityException) {
            stop()
            false
        } catch (_: IllegalArgumentException) {
            stop()
            false
        }
    }

    fun stop() {
        expiration?.let(handler::removeCallbacks)
        expiration = null
        val active = listener ?: return
        listener = null
        manager?.removeUpdates(active)
    }

    private companion object {
        const val SAMPLE_AGE_MILLIS = 3_000L
    }
}
