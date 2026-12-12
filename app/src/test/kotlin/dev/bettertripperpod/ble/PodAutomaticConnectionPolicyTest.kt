package dev.bettertripperpod.ble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodAutomaticConnectionPolicyTest {
    @Test fun stopDoesNotAllowTheSameVisibleSessionOrPresenceToImmediatelyReconnect() {
        val policy = PodAutomaticConnectionPolicy()
        assertTrue(policy.mayStartForeground())
        assertTrue(policy.acceptPresence(true))
        policy.stopCurrentSession()
        repeat(3) {
            assertFalse(policy.mayStartForeground())
            assertFalse(policy.acceptPresence(true))
        }
    }

    @Test fun nextAppOpeningRestoresForegroundEligibilityWithoutNeedingThePreferenceSavedAgain() {
        val policy = PodAutomaticConnectionPolicy()
        policy.stopCurrentSession()
        policy.newForegroundSession()
        assertTrue(policy.mayStartForeground())
        assertFalse(policy.acceptPresence(true)) // Still the same ignition indication.
    }

    @Test fun nextPresenceCycleRestoresOnlyPresenceEligibility() {
        val policy = PodAutomaticConnectionPolicy()
        policy.stopCurrentSession()
        assertFalse(policy.acceptPresence(false))
        assertTrue(policy.acceptPresence(true))
        assertFalse(policy.mayStartForeground())
    }

    @Test fun explicitConnectOrEnablingThePreferenceCanOverrideSessionStop() {
        val policy = PodAutomaticConnectionPolicy()
        policy.stopCurrentSession()
        policy.foregroundPreferenceEnabled()
        assertTrue(policy.mayStartForeground())
        assertFalse(policy.acceptPresence(true))
        policy.stopCurrentSession()
        policy.explicitConnect()
        assertTrue(policy.mayStartForeground())
        assertTrue(policy.acceptPresence(true))
    }

    @Test fun mapsToPodTransitionDoesNotTurnStopIntoANewAppOpening() {
        val session = PodAppOpenSession()
        val maps = Any(); val controls = Any()
        assertTrue(session.resumed(maps)) // Lazy payload missed Maps' original onStart.
        session.started(controls)
        assertFalse(session.resumed(controls))
        session.stopped(maps, changingConfiguration = false)
        session.destroyed(maps)
        assertFalse(session.resumed(controls))
        session.stopped(controls, changingConfiguration = false)
        session.started(controls)
        assertTrue(session.resumed(controls))
    }

    @Test fun recreationKeepsStopSuppressionButBackgroundReturnDoesNot() {
        val session = PodAppOpenSession()
        val first = Any(); val replacement = Any()
        session.started(first)
        assertTrue(session.resumed(first))
        session.stopped(first, changingConfiguration = true)
        session.destroyed(first)
        session.started(replacement)
        assertFalse(session.resumed(replacement))
        session.stopped(replacement, changingConfiguration = false)
        assertTrue(session.resumed(replacement))
        assertFalse(session.resumed(replacement)) // Host and payload may both report resume.
    }
}
