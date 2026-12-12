package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.*
import org.junit.Test

class EmbeddedTripActionTest {
    private val right = EmbeddedMapsStep(1, "ic_turn_right", false, "3", "2", "2")
    private fun publication(sequence: Long = 1, at: Long = 100) = EmbeddedMapsPublication(
        EmbeddedMapsSource.PROFILE, "process-a", sequence, at, 2,
        routeGeneration = 1, routeId = 10, metersToCurrent = 120.0, current = right,
        following = right.copy(index = 2, mirrored = true, side = "1"), onRoute = true,
    )

    @Test fun explicitSendAttachesAndArmsTheSameCurrentPairWithoutRenewingItsAge() {
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        source.accept(publication(), 100, 100)
        assertNull(source.state.generation)
        var armed: Long? = null
        EmbeddedTripAction.SEND_TO_POD.start(attach = { source.attach(500) }, arm = { armed = it })

        assertNotNull(armed)
        assertEquals(source.state.generation, armed)
        assertEquals(Maneuver.RIGHT, source.state.guidance?.maneuver)
        assertEquals(Maneuver.LEFT, source.following?.maneuver)
        assertEquals(30_100L, source.state.deadlineMillis)
        assertTrue(source.allows(Maneuver.RIGHT, 500))
        source.advanceTime(30_100)
        assertNull(source.state.guidance)
        assertFalse(source.allows(Maneuver.RIGHT, 30_100))
    }

    @Test fun previewStillAttachesWithoutArming() {
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        source.accept(publication(), 100, 100)
        EmbeddedTripAction.PREVIEW.start(attach = { source.attach(500) }, arm = { fail("Preview must not arm output") })
        assertNotNull(source.state.generation)
        assertEquals(Maneuver.RIGHT, source.state.guidance?.maneuver)
    }

    @Test fun missingOffLostOrAlreadyAttachedSourceCannotArmANewTrip() {
        val missing = EmbeddedMapsSource()
        val off = EmbeddedMapsSource().apply { accept(publication().copy(mode = 1), 100, 100) }
        val lost = EmbeddedMapsSource().apply { accept(publication(), 100, 100); unavailable(200) }
        val attached = EmbeddedMapsSource().apply { accept(publication(), 100, 100); attach(200) }
        for (source in listOf(missing, off, lost, attached)) {
            EmbeddedTripAction.SEND_TO_POD.start(
                attach = { source.attach(500) }, arm = { fail("No newly admitted attachment may be armed") },
            )
        }
    }

    @Test fun explicitSendWhileCueIsUnavailableKeepsTheAttachmentReadyForFreshGuidance() {
        for (unavailable in listOf(publication().copy(metersToCurrent = -1.0),
            publication().copy(current = right.copy(drawable = "unknown-artwork")))) {
            val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
            source.accept(unavailable, 100, 100)
            var armed: Long? = null
            EmbeddedTripAction.SEND_TO_POD.start(attach = { source.attach(500) }, arm = { armed = it })
            assertNotNull(armed)
            assertEquals(source.state.generation, armed)
            assertNull(source.state.guidance)
            assertFalse(source.allows(Maneuver.RIGHT, 500))

            source.accept(publication(2, 600), 600, 600)
            assertEquals(armed, source.state.generation)
            assertTrue(source.allows(Maneuver.RIGHT, 600))
        }
    }

    @Test fun sendingAStaleActiveTripDoesNotResurrectItsOldTurn() {
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        source.accept(publication(), 100, 100)
        var armed: Long? = null
        EmbeddedTripAction.SEND_TO_POD.start(attach = { source.attach(30_100) }, arm = { armed = it })
        assertNotNull(armed)
        assertNull(source.state.guidance)
        assertEquals(GuidanceUnavailableReason.STALE, source.state.unavailableReason)
        assertFalse(source.allows(Maneuver.RIGHT, 30_100))
    }
}
