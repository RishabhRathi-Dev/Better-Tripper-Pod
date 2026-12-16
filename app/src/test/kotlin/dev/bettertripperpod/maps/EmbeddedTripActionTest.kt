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

    @Test fun routeLaunchPreservesOnlyAnExplicitWatchAndRejectsQueuedEarlierNavigation() {
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        assertEquals(TripOffer.WAITING, source.tripOffer)
        source.accept(publication().copy(mode = 1), 100, 100)
        assertEquals(TripOffer.WATCH_NEXT, source.tripOffer)
        assertTrue(source.watchNextTrip(110))
        assertEquals(TripOffer.CANCEL_WATCH, source.tripOffer)
        source.routeOpened(200)
        source.accept(publication(2, 150), 170, 201)
        assertNull(source.state.generation)
        assertTrue(source.watchingNextTrip)
        source.accept(publication(3, 210), 210, 211)
        assertNotNull(source.state.generation)
        assertFalse(source.watchingNextTrip)
        assertEquals(TripOffer.DETACH, source.tripOffer)
        assertEquals(30_210L, source.state.deadlineMillis)

        // A second route must not inherit that attachment.
        source.routeOpened(220)
        source.accept(publication(4, 230).copy(routeId = 20), 230, 231)
        assertEquals(TripOffer.ATTACH, source.tripOffer)
        assertNull(source.state.generation)
        assertNull(source.state.guidance)
        assertNull(source.following)
    }

    @Test fun cancellingTheWatchOrStartingWithoutItLeavesNewRoutesDetached() {
        for (explicitlyCancelled in listOf(false, true)) {
            val source = EmbeddedMapsSource()
            source.accept(publication().copy(mode = 1), 100, 100)
            if (explicitlyCancelled) {
                assertTrue(source.watchNextTrip(110))
                source.cancelNextTripWatch()
            }
            source.routeOpened(120)
            source.accept(publication(2, 150), 150, 150)
            assertNull(source.state.generation)
            assertEquals(TripOffer.ATTACH, source.tripOffer)
        }
    }

    @Test fun unavailableFreeDriveAndErrorPublicationsDoNotOfferToSendATrip() {
        val source = EmbeddedMapsSource()
        source.accept(publication().copy(mode = 3), 100, 100)
        assertEquals(TripOffer.WAITING, source.tripOffer)
        source.accept(publication(2, 200).copy(error = "missing-guided-state"), 200, 200)
        assertEquals(TripOffer.WAITING, source.tripOffer)
        source.accept(publication(3, 300), 300, 300)
        assertEquals(TripOffer.ATTACH, source.tripOffer)
        source.unavailable(310)
        assertEquals(TripOffer.WAITING, source.tripOffer)
    }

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
