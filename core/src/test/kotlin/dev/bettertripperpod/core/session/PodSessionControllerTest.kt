package dev.bettertripperpod.core.session

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCommand
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PodSessionControllerTest {
    @Test
    fun scanningMatchesTheRememberedPeerAndStopsAfterBoundedBackoff() {
        val harness = Harness()
        val session = harness.session
        session.setForegroundAutoConnect(true, 0)
        session.openApp(0)
        session.advertised(1, "another-pod", 100)
        assertEquals(PodLinkPhase.SCANNING, session.state.phase)
        assertTrue(harness.connections.isEmpty())

        for ((expiredAt, retryAt) in listOf(15_000L to 16_000L, 31_000L to 34_000L, 49_000L to 57_000L)) {
            session.tick(expiredAt)
            assertEquals(PodLinkPhase.RETRY_WAIT, session.state.phase)
            assertEquals(retryAt, session.state.nextElapsedAtMillis)
            session.tick(retryAt)
            assertEquals(PodLinkPhase.SCANNING, session.state.phase)
        }
        session.tick(72_000)
        assertEquals(PodLinkPhase.FAILED, session.state.phase)
        assertEquals(PodLinkFault.SCAN_TIMEOUT, session.state.fault)
        assertNull(session.state.nextElapsedAtMillis)
        assertEquals(listOf(1L, 2L, 3L, 4L), harness.scans)

        session.openApp(73_000)
        assertEquals(PodLinkPhase.FAILED, session.state.phase)
        session.start(74_000)
        assertEquals(PodLinkPhase.SCANNING, session.state.phase)
    }

    @Test
    fun associationPresenceStartsOneDirectAttemptAndDisablesOnStopOrForget() {
        val harness = Harness()
        val session = harness.session
        session.presenceChanged(ASSOCIATION, PEER, true, 0)
        session.setPresenceAutoConnect(true, 50)
        session.presenceChanged(ASSOCIATION, "wrong-pod", true, 60)
        session.presenceChanged(ASSOCIATION + 1, PEER, true, 70)
        assertTrue(harness.connections.isEmpty())
        session.presenceChanged(ASSOCIATION, PEER, true, 100)
        session.presenceChanged(ASSOCIATION, PEER, true, 150)
        assertEquals(listOf(1L), harness.connections)
        assertTrue(harness.scans.isEmpty())

        session.disconnected(1, 200)
        assertEquals(PodLinkPhase.FAILED, session.state.phase)
        assertNull(session.state.nextElapsedAtMillis)
        session.presenceChanged(ASSOCIATION, PEER, true, 250)
        assertEquals(listOf(1L), harness.connections)
        session.presenceChanged(ASSOCIATION, PEER, false, 300)
        session.presenceChanged(ASSOCIATION, PEER, true, 350)
        assertEquals(listOf(1L, 2L), harness.connections)

        session.stop()
        session.presenceChanged(ASSOCIATION, PEER, false, 400)
        session.presenceChanged(ASSOCIATION, PEER, true, 450)
        assertEquals(PodLinkPhase.STOPPED, session.state.phase)
        assertEquals(listOf(1L, 2L), harness.connections)
        session.forget()
        assertFalse(session.state.rememberedPod)
        assertFalse(session.state.presenceAutoConnect)
    }

    @Test
    fun stopForgetAndEligibilityLossClearPendingEventsAndDisplay() {
        val session = FakePodSession()
        session.selectRememberedPod()
        session.setForegroundAutoConnect(true, 100)
        session.openApp(100)
        assertEquals(PodLinkPhase.SCANNING, session.state.connection.phase)
        session.setAvailable(false, 125)
        assertEquals(PodLinkPhase.UNAVAILABLE, session.state.connection.phase)
        assertNull(session.state.nextElapsedAtMillis)
        session.advance(1_000)
        assertEquals(0, session.state.submittedWrites)

        session.setAvailable(true, 1_500)
        session.openApp(1_500)
        assertEquals(PodLinkPhase.IDLE, session.state.connection.phase)
        session.start(1_600)
        drainUntil(session) { it.connection.phase == PodLinkPhase.READY }
        val writes = session.state.submittedWrites
        session.stop()
        session.openApp(10_000)
        session.advance(12_000)
        assertEquals(writes, session.state.submittedWrites)
        assertNull(session.state.nextElapsedAtMillis)
        session.forget()
        session.start(13_000)
        assertFalse(session.state.connection.rememberedPod)
        assertFalse(session.state.connection.foregroundAutoConnect)
        assertEquals(PodLinkPhase.STOPPED, session.state.connection.phase)
    }

    @Test
    fun writeTimeoutInvalidatesOldCallbacksAndProfileMismatchIsTerminal() {
        val harness = Harness()
        val session = harness.session
        session.start(0)
        session.advertised(1, PEER, 100)
        session.discovered(1, PEER, matchesProfile = true, nowMillis = 200)
        session.tick(399)
        assertTrue(harness.writes.isEmpty())
        session.tick(400)
        assertEquals(listOf(Write(1, 1, PodCommand.Resume)), harness.writes)
        session.completed(1, 2, succeeded = true, nowMillis = 450)
        session.tick(2_900)
        assertEquals(PodLinkFault.WRITE_TIMEOUT, session.state.fault)
        session.completed(1, 1, succeeded = true, nowMillis = 3_000)
        session.tick(3_900)
        session.advertised(2, PEER, 4_000)
        session.discovered(1, PEER, matchesProfile = true, nowMillis = 4_100)
        session.discovered(2, PEER, matchesProfile = false, nowMillis = 4_100)
        assertEquals(PodLinkPhase.FAILED, session.state.phase)
        assertEquals(PodLinkFault.UNSUPPORTED_PROFILE, session.state.fault)
        assertNull(session.state.nextElapsedAtMillis)
        assertEquals(listOf(1L, 2L), harness.closed)
        assertEquals(1, harness.writes.size)
    }

    @Test
    fun clockSetupUsesCurrentLocalTimeAndDeferredRequestsCoalesce() {
        var clock = LocalTime.of(23, 58)
        val session = FakePodSession { clock }
        session.selectRememberedPod()
        session.start(0)
        drainUntil(session) { it.lastCommand == PodCommand.Resume }
        clock = LocalTime.of(23, 59)
        drainUntil(session) { it.lastCommand is PodCommand.Clock }
        assertEquals(PodCommand.Clock(23, 59), session.state.lastCommand)
        drainUntil(session) { it.connection.phase == PodLinkPhase.READY }
        assertEquals(4, session.state.submittedWrites)

        val navigation = PodCommand.Navigation(Guidance(Maneuver.LEFT, 90))
        session.display(navigation, validUntilMillis = 6_000, nowMillis = 2_000)
        session.advance(2_100)
        assertEquals(navigation, session.state.currentDisplay)
        session.requestClockSync(2_200)
        session.phoneClockChanged(2_300)
        session.phoneClockChanged(2_400)
        assertTrue(session.state.connection.clockSyncPending)
        assertEquals(5, session.state.submittedWrites)
        clock = LocalTime.MIDNIGHT
        session.display(null, null, 2_500)
        assertEquals(PodCommand.Clock(0, 0), session.state.lastCommand)
        assertEquals(6, session.state.submittedWrites)
        assertFalse(session.state.connection.clockSyncPending)
        assertNull(session.state.currentDisplay)
    }

    @Test
    fun clockAndTimeZoneChangeEventsOnTheClockScreenUseOneFreshWrite() {
        var clock = LocalTime.of(9, 15)
        val session = FakePodSession { clock }
        session.selectRememberedPod()
        session.start(0)
        drainUntil(session) { it.connection.phase == PodLinkPhase.READY }

        session.phoneClockChanged(2_000)
        session.phoneClockChanged(2_100)
        clock = LocalTime.of(15, 45)
        assertEquals(2_250L, session.state.nextElapsedAtMillis)
        session.advance(2_249)
        assertEquals(4, session.state.submittedWrites)
        session.advance(2_250)
        assertEquals(PodCommand.Clock(15, 45), session.state.lastCommand)
        assertEquals(5, session.state.submittedWrites)
        assertFalse(session.state.connection.clockSyncPending)
    }

    @Test
    fun reconnectAndWatchdogNeverReplayExpiredGuidance() {
        val session = FakePodSession()
        session.selectRememberedPod()
        session.start(0)
        drainUntil(session) { it.connection.phase == PodLinkPhase.READY }
        val old = PodCommand.Navigation(Guidance(Maneuver.RIGHT, 100))
        val latest = PodCommand.Navigation(Guidance(Maneuver.LEFT, 73))
        session.display(old, validUntilMillis = 7_000, nowMillis = 2_000)
        session.advance(2_100)
        session.display(latest, validUntilMillis = 7_000, nowMillis = 2_200)
        drainUntil(session) { it.currentDisplay == latest }
        assertEquals(2, session.state.submittedDisplayWrites)
        drainUntil(session) { it.submittedDisplayWrites == 3 }
        assertEquals(latest, session.state.lastCommand)
        session.dropLink(5_900)
        assertEquals(PodLinkPhase.RETRY_WAIT, session.state.connection.phase)
        drainUntil(session) { it.connection.phase == PodLinkPhase.READY }
        assertNull(session.state.currentDisplay)
        assertEquals(3, session.state.submittedDisplayWrites)
        assertEquals(2, session.state.scanAttempts)
    }

    @Test
    fun presenceLinkRunsClockSetupWithoutScanningOrArmingDisplay() {
        val session = FakePodSession { LocalTime.of(8, 15) }
        session.selectRememberedPod()
        session.setPresenceAutoConnect(true, 0)
        session.onPresence(0)
        val navigation = PodCommand.Navigation(Guidance(Maneuver.RIGHT, 200))
        session.display(navigation, validUntilMillis = 60_000, nowMillis = 300)
        drainUntil(session) { it.connection.phase == PodLinkPhase.READY }
        assertEquals(0, session.state.scanAttempts)
        assertEquals(1, session.state.connectionAttempts)
        assertEquals(4, session.state.submittedWrites)
        assertEquals(0, session.state.submittedDisplayWrites)
        assertNull(session.state.currentDisplay)

        session.start(2_000)
        session.display(navigation, validUntilMillis = 60_000, nowMillis = 2_000)
        drainUntil(session) { it.currentDisplay == navigation }
        assertEquals(1, session.state.connectionAttempts)
    }

    private fun drainUntil(session: FakePodSession, condition: (FakePodSessionState) -> Boolean) {
        repeat(40) {
            if (condition(session.state)) return
            session.advance(checkNotNull(session.state.nextElapsedAtMillis))
        }
        error("Session phase did not reach the expected state: ${session.state}")
    }

    private data class Write(val generation: Long, val id: Long, val command: PodCommand)

    private class Harness : PodSessionTransport {
        val scans = mutableListOf<Long>()
        val connections = mutableListOf<Long>()
        val closed = mutableListOf<Long>()
        val writes = mutableListOf<Write>()
        val session = PodSessionController(this) { LocalTime.of(7, 10) }.apply { remember(PEER, ASSOCIATION) }

        override fun scan(generation: Long, expectedPeer: String) {
            assertEquals(PEER, expectedPeer)
            scans.add(generation)
        }

        override fun connect(generation: Long, peer: String) {
            assertEquals(PEER, peer)
            connections.add(generation)
        }

        override fun close(generation: Long) {
            closed.add(generation)
        }

        override fun write(generation: Long, writeId: Long, command: PodCommand): Boolean =
            writes.add(Write(generation, writeId, command))
    }

    private companion object {
        const val PEER = "test-peer"
        const val ASSOCIATION = 38
    }
}
