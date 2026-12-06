package dev.bettertripperpod.ble

import dev.bettertripperpod.ble.PodBenchWriteScope.Submission
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodMirrorWriteStateTest {
    @Test
    fun acceptsOnlyTheCurrentGenerationAndEvidenceForTheSelectedPeer() {
        var verified = true
        val state = PodMirrorWriteState(20, "selected") { peer, maneuver ->
            peer == "selected" && maneuver == Maneuver.LEFT && verified
        }
        assertTrue(state.replace(20, left, 2_000, 1_000))
        assertFalse(state.replace(19, right, 2_000, 1_100))
        assertEquals(left, state.navigationAt(1_100))
        assertFalse(state.replace(21, null, null, 1_100))
        assertEquals(left, state.navigationAt(1_100))
        verified = false
        assertNull(state.navigationAt(1_200))
        verified = true
        assertNull(state.navigationAt(1_201))
        assertFalse(state.replace(20, right, 2_000, 1_300))
        assertNull(state.navigationAt(1_300))
    }

    @Test
    fun validatesTheFreshnessFenceAndClearsAWithdrawnDisplay() {
        val state = PodMirrorWriteState(20, "selected") { _, _ -> true }
        assertFalse(state.replace(20, left, 300, 300))
        assertFalse(state.replace(20, left, 30_301, 300))
        assertTrue(state.replace(20, left, 30_300, 300))
        assertEquals(left, state.navigationAt(30_299))
        assertNull(state.navigationAt(30_300))
        assertNull(state.displayDeadline)
        assertTrue(state.replace(20, right, 35_000, 31_000))
        assertTrue(state.replace(20, null, null, 31_001))
        assertNull(state.navigationAt(31_002))
    }

    @Test
    fun boundedRetriesKeepOnlyTheLatestEligibleDisplay() {
        val state = PodMirrorWriteState(20, "selected") { _, _ -> true }
        state.replace(20, left, 2_000, 1_000)
        assertEquals(1_000L, state.nextRetryDelay())
        assertNull(state.navigationAt(2_000))
        state.replace(20, right, 8_000, 2_001)
        assertEquals(3_000L, state.nextRetryDelay())
        assertEquals(right, state.navigationAt(5_001))
        assertEquals(8_000L, state.nextRetryDelay())
        assertNull(state.navigationAt(13_001))
        assertNull(state.nextRetryDelay())
    }

    @Test
    fun aPresenceConnectionCannotFallBackToRetryScans() {
        val state = PodMirrorWriteState(20, "selected", allowScanRetry = false) { _, _ -> true }
        assertNull(state.nextRetryDelay())
    }

    @Test
    fun candidateWithdrawnAtTheWriteBoundaryProducesZeroWritesAndKeepsTheConnection() {
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
        val state = PodMirrorWriteState(20, "selected") { _, _ -> true }
        state.replace(20, left, 1_001, 1_000)
        val command = PodCommand.Navigation(checkNotNull(state.navigationAt(1_000)))
        val frame = PodCodec.encode(command)
        var submissions = 0
        assertEquals(Submission.DISPLAY_WITHDRAWN, writes.submit(
            command, command, frame, 1_000, 1_000, stillEligible = { state.navigationAt(1_001) == command.guidance },
        ) { submissions++; true })
        assertNull(writes.pending)
        assertEquals(0, submissions)

        val keepalive = PodCommand.KeepAlive
        assertEquals(Submission.ACCEPTED, writes.submit(keepalive, keepalive, PodCodec.encode(keepalive), 1_100, 1_000) {
            submissions++
            true
        })
        assertEquals(1, submissions)
    }

    @Test
    fun identicalEncodedDistancesRetainTheWatchdogWithoutExtraWritesOrLosingTheLatestCue() {
        val state = PodMirrorWriteState(20, "selected") { _, _ -> true }
        val refresh = PodDisplayRefresh()
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.PARKED_DISPLAY)
        val submissions = mutableListOf<PodCommand.Navigation>()
        fun update(meters: Int, now: Long) {
            if (state.replace(20, Guidance(Maneuver.LEFT, meters), now + 10_000, now)) refresh.reset()
        }
        fun sendIfDue(now: Long) {
            if (now < writes.permittedAt(refresh.dueAt)) return
            val command = PodCommand.Navigation(state.navigationAt(now) ?: return)
            assertEquals(Submission.ACCEPTED, writes.submit(command, command,
                PodCodec.encode(command, PodProfile.PARKED_DISPLAY), now, refresh.dueAt,
                stillEligible = { state.navigationAt(now) == command.guidance },
            ) {
                submissions += command
                refresh.submitted(now)
                true
            })
            writes.complete(now + 1, matchesTarget = true, succeeded = true)
        }

        update(1_099, 1_000)
        sendIfDue(1_000)
        for ((index, now) in (1_250L..2_750L step 250L).withIndex()) {
            update(1_098 - index, now)
            sendIfDue(now)
        }
        assertEquals(1, submissions.size) // Eight input cues still produce only one initial screen.
        assertEquals(Guidance(Maneuver.LEFT, 1_092), state.navigationAt(2_750))
        assertEquals(12_750L, state.displayDeadline)
        assertEquals(3_000L, refresh.dueAt)

        sendIfDue(3_000) // The unchanged screen still receives its required watchdog refresh.
        assertEquals(2, submissions.size)
        assertEquals(1_092, submissions.last().guidance.distanceMeters)
        assertTrue(PodCodec.encode(submissions.first()).contentEquals(PodCodec.encode(submissions.last())))

        update(999, 3_100)
        sendIfDue(3_100) // A real unit/distance change is prompt, but keeps post-completion pacing.
        assertEquals(2, submissions.size)
        sendIfDue(3_201)
        assertEquals(3, submissions.size)
        assertEquals(999, submissions.last().guidance.distanceMeters)
    }

    @Test
    fun coalescingRetainsAppearanceApprovalAndFreshnessBoundaries() {
        var approved = true
        val state = PodMirrorWriteState(20, "selected") { _, _ -> approved }
        val first = Guidance(Maneuver.LEFT, 1_099)
        val latest = first.copy(distanceMeters = 1_001)
        assertTrue(state.replace(20, first, 2_000, 1_000))
        assertFalse(state.replace(20, latest, 2_100, 1_100))
        assertEquals(latest, state.navigationAt(1_100))
        assertTrue(state.replace(20, latest, 2_200, 1_200, PodAppearance.NIGHT))
        assertFalse(state.replace(20, latest, 2_300, 1_300, PodAppearance.NIGHT))
        assertTrue(state.replace(20, latest.copy(maneuver = Maneuver.RIGHT), 2_400, 1_400, PodAppearance.NIGHT))
        approved = false
        assertNull(state.navigationAt(1_401))
        approved = true
        assertNull(state.navigationAt(1_402))
        assertTrue(state.replace(20, latest, 2_500, 1_500, PodAppearance.NIGHT))
        assertNull(state.navigationAt(2_500))
        assertNull(state.displayDeadline)
    }

    private val left = Guidance(Maneuver.LEFT, 80)
    private val right = Guidance(Maneuver.RIGHT, 70)
}
