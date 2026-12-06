package dev.bettertripperpod.ble

import dev.bettertripperpod.core.display.CompassMode
import org.junit.Assert.assertEquals
import org.junit.Test

class PodCompassPreferenceTest {
    @Test
    fun missingOrUnrecognizedChoiceUsesGpsForCarriedPhones() {
        for (saved in listOf(null, "", "unrecognized")) {
            assertEquals(CompassMode.MOVING_GPS, resolveCompassMode(saved))
        }
    }

    @Test
    fun explicitChoiceIncludingMagneticIsPreserved() {
        for (mode in CompassMode.entries) {
            assertEquals(mode, resolveCompassMode(mode.name))
        }
    }
}
