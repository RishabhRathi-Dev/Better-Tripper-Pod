package dev.bettertripperpod.diagnostics

import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.MountOrientation
import dev.bettertripperpod.core.display.MountedBearing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CompassAttitudeDiagnosticsTest {
    private fun bearing(at: Long, tilt: Double = 0.0, lean: Double = 0.0, accurate: Boolean = true) =
        MountedBearing(MountOrientation(123.0, -tilt, lean, 5.0, accurate, at), MountCalibration(0.0, 0.0, 0.0), true)

    @Test fun logsBikeAttitudeWithSignsAndQualityWithoutHeading() {
        val event = CompassAttitudeDiagnostics().sample(bearing(1_000, 7.2, -34.8), 1_000)!!
        assertEquals(7, event.tiltDegrees)
        assertEquals(-35, event.leanDegrees)
        assertEquals("Compass attitude · tilt=7° · lean=-35° · reliable", event.describe())
    }

    @Test fun highFrequencySensorUpdatesAreBoundedButMeaningfulLeanIsRecorded() {
        val log = CompassAttitudeDiagnostics()
        assertNotNull(log.sample(bearing(1_000), 1_000))
        for (at in 1_001L until 2_000L step 10) assertNull(log.sample(bearing(at, lean = 35.0), at))
        assertEquals(35, log.sample(bearing(2_000, lean = 35.0), 2_000)!!.leanDegrees)
        assertNull(log.sample(bearing(3_000, lean = 38.0), 3_000))
        assertEquals(40, log.sample(bearing(3_010, lean = 40.0), 3_010)!!.leanDegrees)
    }

    @Test fun stableReadingsProduceOnlyTenSecondHeartbeat() {
        val log = CompassAttitudeDiagnostics()
        assertNotNull(log.sample(bearing(1_000), 1_000))
        for (at in 2_000L until 11_000L step 1_000) assertNull(log.sample(bearing(at, tilt = 2.0), at))
        assertNotNull(log.sample(bearing(11_000, tilt = 2.0), 11_000))
    }

    @Test fun qualityChangesAndNewSamplingSessionAreVisible() {
        val log = CompassAttitudeDiagnostics()
        log.sample(bearing(1_000), 1_000)
        assertEquals(BearingQuality.INACCURATE, log.sample(bearing(2_000, accurate = false), 2_000)!!.quality)
        assertEquals(BearingQuality.RELIABLE, log.sample(bearing(3_000), 3_000)!!.quality)
        log.reset()
        assertNotNull(log.sample(bearing(3_001), 3_001))
    }

    @Test fun wraparoundDoesNotLookLikeALargeLeanChangeAndInvalidAnglesDoNotEnterLog() {
        val log = CompassAttitudeDiagnostics()
        assertNotNull(log.sample(bearing(1_000, lean = 179.0), 1_000))
        assertNull(log.sample(bearing(2_000, lean = -179.0), 2_000))
        assertNull(log.sample(bearing(3_000, tilt = Double.NaN), 3_000))
        assertNotNull(log.sample(bearing(3_001, lean = 160.0), 3_001))
    }
}
