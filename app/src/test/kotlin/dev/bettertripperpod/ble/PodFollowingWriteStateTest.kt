package dev.bettertripperpod.ble

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.*
import org.junit.Test

class PodFollowingWriteStateTest {
    private val left = Guidance(Maneuver.LEFT, 75)

    @Test fun mainApprovalNeverApprovesTheSmallSlot() {
        val state = PodMirrorWriteState(20, "selected") { _, _ -> true }
        assertTrue(state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 5_000))
        assertEquals(PodCommand.Navigation(left), state.commandAt(1_000))
        assertNull(state.followingDeadline)
        assertEquals(0xff, wire(state, 1_000)[7].toInt() and 0xff)
    }

    @Test fun independentSmallSlotExpiryOrRevocationKeepsMainAndCannotResurrectTheOldArrow() {
        for (expire in listOf(false, true)) {
            var approved = true
            val state = PodMirrorWriteState(20, "selected", mayMirrorFollowing = { peer, maneuver ->
                peer == "selected" && maneuver == Maneuver.RIGHT && approved
            }) { _, _ -> true }
            state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 2_000)
            assertEquals(Maneuver.RIGHT, state.commandAt(1_000)?.following)
            if (!expire) approved = false
            val now = if (expire) 2_000L else 1_100L
            assertEquals(PodCommand.Navigation(left), state.commandAt(now))
            assertEquals(5_000L, state.displayDeadline)
            assertNull(state.followingDeadline)
            approved = true
            assertNull(state.commandAt(now + 1)?.following)
            assertTrue(state.replace(20, left, 5_100, now + 2, following = Maneuver.RIGHT, followingValidUntil = 4_000))
            assertEquals(Maneuver.RIGHT, state.commandAt(now + 2)?.following)
        }
    }

    @Test fun invalidFollowingDeadlinesLeaveAnEligibleMainArrow() {
        for (deadline in listOf(null, 999L, 1_000L, 5_001L, Long.MAX_VALUE)) {
            val state = newState()
            state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = deadline)
            assertEquals(PodCommand.Navigation(left), state.commandAt(1_000))
        }
    }

    @Test fun wholePairReplacementChangesOnlyWhenTheWireChangesAndClearsFollowingIndependently() {
        val state = newState()
        assertTrue(state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 5_000))
        val first = wire(state, 1_000)
        assertFalse(state.replace(20, left, 5_100, 1_100, following = Maneuver.RIGHT, followingValidUntil = 5_100))
        assertEquals(5_100L, state.followingDeadline)
        assertArrayEquals(first, wire(state, 1_100))
        assertTrue(state.replace(20, left, 5_200, 1_200, following = Maneuver.KEEP_LEFT, followingValidUntil = 5_200))
        assertEquals(0x2b, wire(state, 1_200)[7].toInt() and 0xff)
        assertTrue(state.replace(20, left, 5_300, 1_300))
        assertEquals(left, state.commandAt(1_300)?.guidance)
        assertEquals(0xff, wire(state, 1_300)[7].toInt() and 0xff)
        assertTrue(state.replace(20, null, null, 1_400))
        assertNull(state.commandAt(1_400))
        assertNull(state.followingDeadline)
    }

    @Test fun changedSourceAtDispatchProducesZeroWritesAndDoesNotRestoreWithoutReplacement() {
        val state = newState()
        var current = true
        state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 5_000,
            stillCurrent = { current })
        val command = checkNotNull(state.commandAt(1_000))
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.PARKED_DISPLAY)
        current = false
        var count = 0
        assertEquals(PodBenchWriteScope.Submission.DISPLAY_WITHDRAWN,
            writes.submit(command, command, PodCodec.encode(command, PodProfile.PARKED_DISPLAY), 1_100, 1_000,
                stillEligible = { state.commandAt(1_100) == command }) { count++; true })
        assertEquals(0, count)
        assertNull(writes.pending)
        current = true
        assertNull(state.commandAt(1_101))
        assertTrue(state.replace(20, left, 5_200, 1_200, following = Maneuver.RIGHT, followingValidUntil = 5_200,
            stillCurrent = { current }))
    }

    @Test fun changingOnlyFollowingAtDispatchRejectsThePreparedPair() {
        val state = newState()
        state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 5_000)
        val old = checkNotNull(state.commandAt(1_000))
        state.replace(20, left, 5_100, 1_100, following = Maneuver.DESTINATION, followingValidUntil = 5_100)
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.PARKED_DISPLAY)
        var count = 0
        assertEquals(PodBenchWriteScope.Submission.DISPLAY_WITHDRAWN,
            writes.submit(old, old, PodCodec.encode(old, PodProfile.PARKED_DISPLAY), 1_100, 1_000,
                stillEligible = { state.commandAt(1_100) == old }) { count++; true })
        assertEquals(0, count)
        assertEquals(Maneuver.DESTINATION, state.commandAt(1_100)?.following)
    }

    @Test fun retryUsesOnlyLatestPairAndNewSessionHasNoRetainedDisplay() {
        val state = newState()
        state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 5_000)
        assertEquals(1_000L, state.nextRetryDelay())
        val right = Guidance(Maneuver.RIGHT, 40)
        state.replace(20, right, 6_000, 2_000, PodAppearance.NIGHT, Maneuver.LEFT, 6_000)
        assertFalse(state.replace(19, left, 6_100, 2_100, following = Maneuver.DESTINATION, followingValidUntil = 6_100))
        assertEquals(PodCommand.Navigation(right, PodAppearance.NIGHT, Maneuver.LEFT), state.commandAt(2_100))
        assertEquals(3_000L, state.nextRetryDelay())
        assertNull(state.commandAt(6_000))
        assertNull(state.commandAt(6_001))
        assertNull(newState().commandAt(6_001))
        val wrongPeer = PodMirrorWriteState(21, "other", mayMirrorFollowing = { peer, _ -> peer == "selected" }) { _, _ -> true }
        wrongPeer.replace(21, left, 9_000, 7_000, following = Maneuver.RIGHT, followingValidUntil = 9_000)
        assertNull(wrongPeer.commandAt(7_000)?.following)
    }

    @Test fun bothApprovalsAndSourceChecksFailClosedOnExceptions() {
        val state = PodMirrorWriteState(20, "selected", mayMirrorFollowing = { _, _ -> error("unavailable") }) { _, _ -> true }
        state.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 5_000)
        assertEquals(PodCommand.Navigation(left), state.commandAt(1_000))
        assertTrue(state.replace(20, left, 5_100, 1_100, stillCurrent = { error("source lost") }))
        assertNull(state.commandAt(1_100))
        val mainUnavailable = PodMirrorWriteState(20, "selected", mayMirrorFollowing = { _, _ -> true }) { _, _ -> error("unavailable") }
        assertFalse(mainUnavailable.replace(20, left, 5_000, 1_000, following = Maneuver.RIGHT, followingValidUntil = 5_000))
        assertNull(mainUnavailable.commandAt(1_000))
    }

    private fun newState() = PodMirrorWriteState(20, "selected", mayMirrorFollowing = { _, _ -> true }) { _, _ -> true }
    private fun wire(state: PodMirrorWriteState, now: Long) = PodCodec.encode(checkNotNull(state.commandAt(now)), PodProfile.PARKED_DISPLAY)
}
