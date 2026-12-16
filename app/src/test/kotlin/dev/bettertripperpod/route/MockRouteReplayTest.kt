package dev.bettertripperpod.route

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MockRouteReplayTest {
    @Test
    fun replayCannotReplaceOngoingNavigationOrConsumeNextTripConsent() {
        assertTrue(canPrepareReplay(mapsIdle = true, tripAttached = false, watchingNextTrip = false))
        assertFalse(canPrepareReplay(mapsIdle = false, tripAttached = false, watchingNextTrip = false))
        assertFalse(canPrepareReplay(mapsIdle = true, tripAttached = true, watchingNextTrip = false))
        assertFalse(canPrepareReplay(mapsIdle = true, tripAttached = false, watchingNextTrip = true))
    }

    @Test
    fun mapLaunchSurvivesReopeningControlsOnlyForThePreparedReplay() {
        val preparing = MockRouteReplayState(MockRoutePhase.Preparing, MockRouteMode.Direct, readyToOpenMaps = true)
        try {
            MockRouteReplay.publish(MockRouteReplayState(MockRoutePhase.Starting, MockRouteMode.Direct))
            MockRouteReplay.recordMapOpened()
            assertFalse(MockRouteReplay.state.value.mapsOpened)

            MockRouteReplay.publish(preparing)
            assertFalse(MockRouteReplay.state.value.readyToDrive)
            MockRouteReplay.recordMapOpened()
            MockRouteReplay.publish(MockRouteReplay.state.value.copy(secondsRemaining = 30))
            assertTrue(MockRouteReplay.state.value.readyToDrive)
            MockRouteReplay.publish(MockRouteReplay.state.value.copy(readyToOpenMaps = false))
            assertFalse(MockRouteReplay.state.value.readyToDrive)

            MockRouteReplay.publish(preparing.copy(mode = MockRouteMode.Reroute))
            assertFalse(MockRouteReplay.state.value.readyToDrive)
        } finally {
            MockRouteReplay.publish(MockRouteReplayState())
        }
    }
}
