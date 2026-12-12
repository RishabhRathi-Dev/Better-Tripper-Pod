package dev.bettertripperpod.ble

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PodBenchFollowingSampleTest {
    @Test
    fun automaticFollowingSampleCanChangeThemeWithoutChangingItsReviewIdentityOrSlots() {
        val day = PodBenchFollowingSamples.command(Maneuver.RIGHT)
        val night = PodBenchFollowingSamples.command(Maneuver.RIGHT, PodAppearance.NIGHT)
        val bench = PodBenchDisplay().apply { select(day, null, automaticAppearance = true, referenceScreen = false) }
        assertEquals(night, bench.commandAt(PodAppearance.NIGHT))
        assertTrue(bench.isCurrent(night, 1_000, PodAppearance.NIGHT))
        assertFalse(bench.isCurrent(day, 1_000, PodAppearance.NIGHT))
        bench.submitted(night)
        bench.completed()
        val review = checkNotNull(bench.followingConfirmable)
        assertEquals(Maneuver.RIGHT, review.maneuver)
        bench.submitted(day)
        bench.completed()
        assertSame(review, bench.followingConfirmable)
        assertNull(bench.confirmable)
        bench.select(day.copy(following = Maneuver.LEFT), null, automaticAppearance = true, referenceScreen = false)
        assertFalse(bench.recordConfirmedFollowingSample(review))
    }

    @Test
    fun eachSmallSlotSampleKeepsLargeStraight75AndRequiresItsOwnRiderReview() {
        val record = PodHardwareRecord(PEER, Maneuver.STRAIGHT.evidenceBit())
        for (maneuver in Maneuver.entries) {
            val bench = PodBenchDisplay()
            val command = PodBenchFollowingSamples.command(maneuver)
            assertEquals(Guidance(Maneuver.STRAIGHT, 75), command.guidance)
            assertEquals(PodAppearance.DAY, command.appearance)
            assertEquals(maneuver, command.following)
            bench.select(command)
            assertNull(bench.followingConfirmable)
            bench.submitted(command)
            assertNull(bench.followingConfirmable)
            bench.completed()
            val review = checkNotNull(bench.followingConfirmable)
            assertEquals(maneuver, review.maneuver)
            assertNull(bench.confirmable) // The fixed large arrow grants no large-slot approval.
            assertFalse(record.allowsFollowing(PEER, maneuver)) // A callback is not a rider observation.
            assertTrue(bench.recordConfirmedFollowingSample(review))
            assertNull(bench.followingConfirmable)
            assertFalse(bench.recordConfirmedFollowingSample(review))
            bench.submitted(command)
            bench.completed()
            assertNull(bench.followingConfirmable)
        }
    }

    @Test
    fun staleOrDifferentConnectionReviewCannotConfirmAReselectedSample() {
        val command = PodBenchFollowingSamples.command(Maneuver.LEFT)
        val firstLink = PodBenchDisplay().apply { select(command); submitted(command); completed() }
        val oldReview = checkNotNull(firstLink.followingConfirmable)
        firstLink.select(command)
        firstLink.completed()
        assertNull(firstLink.followingConfirmable)
        assertFalse(firstLink.recordConfirmedFollowingSample(oldReview))
        firstLink.submitted(command)
        firstLink.completed()
        assertFalse(firstLink.recordConfirmedFollowingSample(oldReview))
        val secondLink = PodBenchDisplay().apply { select(command); submitted(command); completed() }
        assertFalse(secondLink.recordConfirmedFollowingSample(oldReview))
        assertFalse(secondLink.recordConfirmedFollowingSample(PodBenchFollowingConfirmation(Maneuver.LEFT)))
        assertTrue(secondLink.recordConfirmedFollowingSample(checkNotNull(secondLink.followingConfirmable)))
    }

    @Test
    fun matchingWatchdogRefreshKeepsTheSameReviewAndWithdrawalInvalidatesIt() {
        val command = PodBenchFollowingSamples.command(Maneuver.RIGHT)
        val bench = PodBenchDisplay().apply { select(command); submitted(command); completed() }
        val review = checkNotNull(bench.followingConfirmable)
        bench.submitted(command)
        bench.completed()
        assertSame(review, bench.followingConfirmable)
        bench.select(null)
        assertFalse(bench.recordConfirmedFollowingSample(review))
        bench.completed()
        assertNull(bench.followingConfirmable)
    }

    @Test
    fun differentLayoutAppearanceOrTimedPreviewCannotApproveEitherSlot() {
        val command = PodBenchFollowingSamples.command(Maneuver.LEFT)
        for (other in listOf(
            command.copy(guidance = Guidance(Maneuver.RIGHT, 75)),
            command.copy(guidance = Guidance(Maneuver.STRAIGHT, 167)),
            command.copy(appearance = PodAppearance.NIGHT),
        )) {
            val bench = PodBenchDisplay().apply { select(other); submitted(other); completed() }
            assertNull(bench.followingConfirmable)
            assertNull(bench.confirmable)
        }
        val timed = PodBenchDisplay().apply { select(command, 2_000); submitted(command); completed() }
        assertNull(timed.followingConfirmable)
        assertTrue(timed.expireIfDue(2_000))
        assertNull(timed.command)
        val large = PodCommand.Navigation(Guidance(Maneuver.LEFT, 167))
        val main = PodBenchDisplay().apply { select(large); submitted(large); completed() }
        assertEquals(Maneuver.LEFT, main.confirmable)
        assertNull(main.followingConfirmable)
    }

    @Test
    fun rejectedWrongTargetAndLateWritesCannotProduceAReview() {
        val command = PodBenchFollowingSamples.command(Maneuver.LEFT)
        val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
        for (failure in listOf("rejected", "wrong-target", "late")) {
            val bench = PodBenchDisplay().apply { select(command) }
            val writes = PodBenchWriteScope<PodCommand>(PodProfile.PARKED_DISPLAY)
            val accepted = writes.submit(command, command, frame, 1_000, 0) {
                if (failure == "rejected") false else { bench.submitted(command); true }
            }
            if (failure == "rejected") {
                assertEquals(PodBenchWriteScope.Submission.PLATFORM_REJECTED, accepted)
            } else {
                val result = writes.complete(if (failure == "late") 3_500 else 1_001, failure != "wrong-target", true)
                assertTrue(result is PodBenchWriteScope.Completion.Failure)
                // Transport closes this connection on failure; completed() is only called on success.
                bench.select(null)
            }
            assertNull(bench.followingConfirmable)
            assertNull(bench.confirmable)
        }
    }

    private companion object { const val PEER = "23:45:67:89:AB:CD" }
}
