package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsPostClockTest {
    @Test
    fun aBackwardClockCorrectionStillAcceptsTheNextTurn() {
        val clock = MapsPostClock()
        assertEquals(100_000L, clock.capture(10_000_000, 100_000, 10_000_000).observedAtMillis)
        // Wall time moved back one hour; monotonic time still advanced one second.
        assertEquals(101_000L, clock.capture(6_401_000, 101_000, 6_401_000).observedAtMillis)
        assertEquals(102_000L, clock.capture(6_402_000, 102_000, 6_402_000).observedAtMillis)
    }

    @Test
    fun aDelayedOldClockCallbackDoesNotBlockFreshPostsInTheNewClockEpoch() {
        val clock = MapsPostClock()
        clock.capture(10_000_000, 100_000, 10_000_000)
        assertNull(clock.capture(10_000_000, 101_000, 6_401_000).observedAtMillis)
        assertEquals(102_000L, clock.capture(6_402_000, 102_000, 6_402_000).observedAtMillis)
        assertNull(clock.capture(6_401_000, 103_000, 6_403_000).observedAtMillis)
    }

    @Test
    fun duplicatesKeepTheirOriginalAgeIncludingSmallClockChanges() {
        val clock = MapsPostClock()
        clock.seed(10_000_000, 99_995, 100_000, 10_000_000)
        assertEquals(99_995L, clock.capture(10_000_000, 110_000, 10_010_000).observedAtMillis)
        assertEquals(99_995L, clock.capture(10_000_000, 111_000, 10_010_500).observedAtMillis)
        assertNull(clock.capture(10_000_000, 131_000, 10_030_500).observedAtMillis)
    }

    @Test
    fun aStaleAttachedSnapshotCannotAcquireANewAgeAfterClockRollback() {
        val clock = MapsPostClock()
        clock.seed(9_000_000, null, 100_000, 10_000_000)
        assertNull(clock.capture(9_000_000, 101_000, 9_001_000).observedAtMillis)
        assertNull(clock.capture(9_000_000, 102_000, 9_002_000).observedAtMillis)
        assertEquals(103_000L, clock.capture(9_003_000, 103_000, 9_003_000).observedAtMillis)
    }

    @Test
    fun aStaleFirstCallbackCannotAcquireANewAgeAfterClockRollback() {
        val clock = MapsPostClock()
        assertNull(clock.capture(9_000_000, 100_000, 10_000_000).observedAtMillis)
        assertNull(clock.capture(9_000_000, 101_000, 9_001_000).observedAtMillis)
        assertEquals(102_000L, clock.capture(9_002_000, 102_000, 9_002_000).observedAtMillis)
    }

    @Test
    fun aNewerStaleCallbackIsRememberedWithoutBlockingAFreshNewClockPublication() {
        val clock = MapsPostClock()
        clock.capture(9_000_000, 100_000, 9_000_000)
        assertNull(clock.capture(9_001_000, 132_000, 9_032_000).observedAtMillis)
        assertTrue(clock.capture(9_000_500, 132_001, 9_032_001).obsolete)
        assertNull(clock.capture(9_001_000, 133_000, 9_001_100).observedAtMillis)
        // A second rollback starts a fresh epoch even though this timestamp is lower.
        assertEquals(134_000L, clock.capture(8_000_000, 134_000, 8_000_000).observedAtMillis)
    }

    @Test
    fun futureAndPreBootRejectionsCannotPoisonThePublicationOrderingWatermark() {
        for (seed in listOf(false, true)) {
            val clock = MapsPostClock()
            if (seed) clock.seed(20_000_000, null, 100_000, 10_000_000)
            else assertNull(clock.capture(20_000_000, 100_000, 10_000_000).observedAtMillis)
            val fresh = clock.capture(10_001_000, 101_000, 10_001_000)
            assertFalse(fresh.obsolete)
            assertEquals(101_000L, fresh.observedAtMillis)
            assertTrue(clock.capture(20_000_000, 102_000, 20_001_000).obsolete)
        }
        val clock = MapsPostClock()
        assertNull(clock.capture(1_000, 100, 10_000).observedAtMillis)
        assertEquals(101L, clock.capture(10_001, 101, 10_001).observedAtMillis)
    }

    @Test
    fun anEarlierKnownPublicationCannotReplaceANewerCueAcrossClockRollback() {
        for (laterReceipt in listOf(102_000L, 130_500L)) {
            val clock = MapsPostClock()
            clock.capture(10_000_000, 100_000, 10_000_000)
            clock.capture(10_001_000, 101_000, 10_001_000)
            assertTrue(clock.capture(10_000_000, laterReceipt, 10_000_500).obsolete)
            assertEquals(laterReceipt + 1, clock.capture(9_000_000, laterReceipt + 1, 9_000_000).observedAtMillis)
        }
        val clock = MapsPostClock()
        clock.seed(10_000_000, null, 100_000, 10_100_000)
        clock.capture(10_101_000, 101_000, 10_101_000)
        assertTrue(clock.capture(10_000_000, 102_000, 10_000_500).obsolete)
    }

    @Test
    fun anUnseenPublicationInsideAPriorClockEpochSpanWithdrawsAmbiguousGuidance() {
        val clock = MapsPostClock()
        clock.capture(10_000_000, 100_000, 10_000_000)
        clock.capture(10_001_000, 101_000, 10_001_000)
        val ambiguous = clock.capture(10_000_250, 102_000, 10_000_500)
        assertNull(ambiguous.observedAtMillis)
        assertFalse(ambiguous.obsolete) // Withdraw rather than keep displaying B for an uncertain new post.
        assertNull(clock.capture(10_000_250, 102_100, 10_000_600).observedAtMillis)
        assertTrue(clock.capture(10_000_000, 102_200, 10_000_700).obsolete)
        assertEquals(103_000L, clock.capture(9_000_000, 103_000, 9_000_000).observedAtMillis)
    }

    @Test
    fun exactLatestPublicationRetainsItsAgeWhenTheOldEpochOverlaps() {
        val clock = MapsPostClock()
        clock.capture(10_000_000, 100_000, 10_000_000)
        clock.capture(10_001_000, 101_000, 10_001_000)
        val duplicate = clock.capture(10_001_000, 103_000, 10_001_500)
        assertFalse(duplicate.obsolete)
        assertEquals(101_000L, duplicate.observedAtMillis)
        assertEquals(104_000L, clock.capture(10_002_500, 104_000, 10_002_500).observedAtMillis)
    }

    @Test
    fun anOldEpochDuplicateCannotCloseTheEpochBeforeAFreshRollbackPostArrives() {
        val clock = MapsPostClock()
        clock.seed(10_001_000, 101_000, 101_000, 10_001_000)
        assertEquals(101_000L, clock.capture(10_001_000, 102_050, 10_001_050).observedAtMillis)
        val newEpochPost = clock.capture(10_000_100, 102_100, 10_001_100)
        assertFalse(newEpochPost.obsolete)
        assertEquals(101_100L, newEpochPost.observedAtMillis)
    }

    @Test
    fun anAmbiguousPublicationWithdrawsTheTripAndObsoletesThePrecedingCue() {
        val clock = MapsPostClock()
        val session = MapsTripSession()
        val left = GuidanceReading.Available(Guidance(Maneuver.LEFT, 120))
        val right = GuidanceReading.Available(Guidance(Maneuver.RIGHT, 80))
        val generation = checkNotNull(session.attach(listOf(MapsTripCandidate("maps", left, 1_000)), 1_000))
        var order = 0L
        fun deliver(posted: Long, elapsed: Long, wall: Long, reading: GuidanceReading): MapsPostClock.Stamp {
            val stamp = clock.capture(posted, elapsed, wall)
            if (!stamp.obsolete) {
                session.update(
                    generation, ++order, "maps",
                    if (stamp.observedAtMillis == null) GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE) else reading,
                    elapsed, elapsed, observedAtMillis = stamp.observedAtMillis ?: elapsed,
                )
            }
            return stamp
        }
        deliver(1_000_000, 1_000, 1_000_000, left)
        deliver(1_001_000, 2_000, 1_001_000, left)
        deliver(999_000, 3_000, 999_000, right)
        assertEquals(right.guidance, session.state.guidance)
        val ambiguous = deliver(1_000_500, 4_500, 1_000_500, left)
        assertFalse(ambiguous.obsolete)
        assertNull(session.state.guidance)
        assertEquals(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE, session.state.phase)
        assertTrue(deliver(999_000, 4_600, 1_000_600, right).obsolete)
        assertNull(session.state.guidance)
        assertTrue(deliver(999_100, 4_700, 1_000_700, left).obsolete)
        assertNull(session.state.guidance) // Unseen queued evidence preceding withdrawal is old too.
        assertEquals(5_000L, deliver(998_000, 5_000, 998_000, left).observedAtMillis)
        assertEquals(left.guidance, session.state.guidance)
    }

    @Test
    fun aFutureAmbiguousPostCannotFenceOffGenuinelyFreshLowerWallTime() {
        val clock = MapsPostClock()
        clock.capture(1_000_000, 1_000, 1_000_000)
        clock.capture(1_001_000, 2_000, 1_001_000)
        clock.capture(999_000, 3_000, 999_000)
        val futureAmbiguity = clock.capture(1_000_500, 3_500, 999_500)
        assertFalse(futureAmbiguity.obsolete)
        assertNull(futureAmbiguity.observedAtMillis)
        assertTrue(clock.capture(999_000, 3_550, 999_550).obsolete)
        assertEquals(3_600L, clock.capture(999_600, 3_600, 999_600).observedAtMillis)
    }

    @Test
    fun anAmbiguousMergedGapWithdrawsAndCannotBeUndoneByKnownOrUnseenOlderCues() {
        val clock = MapsPostClock()
        repeat(100) { index ->
            clock.capture(10_000_000L + index * 1_000, 100_000L + index * 1_000, 10_000_000L + index * 1_000)
        }
        clock.capture(9_000_000, 200_000, 9_000_000)
        val gap = clock.capture(10_000_500, 201_000, 10_000_500)
        assertFalse(gap.obsolete)
        assertNull(gap.observedAtMillis)
        assertTrue(clock.capture(9_000_000, 201_100, 10_000_600).obsolete)
        // A correction leaves an epoch open, but cannot make already queued evidence newer
        // than the monotonic withdrawal barrier merely because its timestamp is unambiguous.
        val queued = clock.capture(8_000_000, 202_000, 8_002_000)
        assertTrue(queued.obsolete)
        assertEquals(203_000L, clock.capture(8_003_000, 203_000, 8_003_000).observedAtMillis)
    }

    @Test
    fun anEvictedPublicationOrMergedHistoryGapCannotBecomeFreshAfterRollback() {
        val clock = MapsPostClock()
        repeat(100) { index ->
            val elapsed = 100_000L + index * 1_000
            clock.capture(10_000_000L + index * 1_000, elapsed, 10_000_000L + index * 1_000)
        }
        assertTrue(clock.capture(10_000_000, 200_000, 10_000_500).obsolete)
        // Retired exact timestamps have been compacted. An unknown timestamp in that old span
        // is ambiguous and must not invent an age; a fresh timestamp outside it remains viable.
        assertNull(clock.capture(10_000_001, 200_001, 10_000_501).observedAtMillis)
        assertEquals(201_000L, clock.capture(9_000_000, 201_000, 9_000_000).observedAtMillis)
    }

    @Test
    fun sourceReviewAndContinuationPromotionRetainEachSourcesOriginalAge() {
        val clocks = MapsSourceClocks()
        clocks.seed("attached", 10_000_000, 95_000, 100_000, 10_005_000)
        assertEquals(95_000L, clocks.capture("attached", 10_000_000, 110_000, 10_005_000).observedAtMillis)
        // A replacement can legitimately use the same wall timestamp; its source differs.
        assertEquals(111_000L, clocks.capture("replacement", 10_000_000, 111_000, 10_000_000).observedAtMillis)
        // Removal/disconnect do not reset clocks while the attachment awaits continuation.
        assertEquals(95_000L, clocks.capture("attached", 10_000_000, 112_000, 10_005_000).observedAtMillis)
        assertEquals(111_000L, clocks.capture("replacement", 10_000_000, 120_000, 10_000_000).observedAtMillis)
        clocks.capture("another-candidate", 10_001_000, 121_000, 10_001_000)
        assertNull(clocks.capture("attached", 10_000_000, 130_000, 10_000_000).observedAtMillis)
        assertNull(clocks.capture("replacement", 10_000_000, 141_000, 10_000_000).observedAtMillis)
        clocks.seed("replacement", 10_000_000, 150_000, 150_000, 10_000_000)
        assertEquals(150_000L, clocks.capture("replacement", 10_000_000, 150_001, 10_000_001).observedAtMillis)
    }

    @Test
    fun sourceHistoryBoundRejectsUnknownSourcesInsteadOfEvictingEvidence() {
        val clocks = MapsSourceClocks()
        repeat(8) { index ->
            assertEquals(100_000L, clocks.capture("source-$index", 10_000_000, 100_000, 10_000_000).observedAtMillis)
        }
        assertNull(clocks.capture("ninth", 10_000_000, 101_000, 10_000_000).observedAtMillis)
        assertNull(clocks.capture("source-0", 10_000_000, 130_000, 10_000_000).observedAtMillis)
        clocks.reset()
        assertNull(clocks.capture("x".repeat(513), 10_000_000, 140_000, 10_000_000).observedAtMillis)
        assertEquals(140_000L, clocks.capture("ninth", 10_000_000, 140_000, 10_000_000).observedAtMillis)
    }

    @Test
    fun confirmationUsesOriginalPublicationAgeAndAnOpenOfferStillExpiresWithoutAnAttachment() {
        val clocks = MapsSourceClocks()
        val session = MapsTripSession()
        val unapproved = GuidanceReading.Unavailable(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED)
        val generation = checkNotNull(session.attach(listOf(MapsTripCandidate("maps", unapproved, 95_000)), 100_000))
        clocks.seed("maps", 10_000_000, 95_000, 100_000, 10_005_000)
        val offeredAt = checkNotNull(clocks.capture("maps", 10_000_000, 110_000, 10_005_000).observedAtMillis)
        val approved = GuidanceReading.Available(Guidance(Maneuver.LEFT, 120))
        session.update(generation, 1, "maps", approved, 110_000, 110_000, observedAtMillis = offeredAt)
        assertEquals(125_000L, session.state.deadlineMillis)
        session.advanceTime(125_000)
        assertEquals(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE, session.state.phase)
        assertNull(clocks.capture("maps", 10_000_000, 130_000, 10_005_000).observedAtMillis)
        session.stop()
        clocks.reset()
        // A reset/new attachment may capture another source, but cannot renew an open dialog.
        assertFalse(freshMapsObservation(offeredAt, 130_000))
    }

    @Test
    fun forwardChangesAndStaleFutureOrPreBootPostsNeverBecomeFresh() {
        val clock = MapsPostClock()
        clock.capture(10_000_000, 100_000, 10_000_000)
        assertNull(clock.capture(10_000_000, 101_000, 13_601_000).observedAtMillis)
        assertEquals(102_000L, clock.capture(13_602_000, 102_000, 13_602_000).observedAtMillis)
        assertNull(MapsPostClock().capture(1_001, 100, 1_000).observedAtMillis)
        assertNull(MapsPostClock().capture(0, 100, 1_000).observedAtMillis)
    }

    @Test
    fun callbacksOlderThanTheAttachedSnapshotAreIgnoredInsteadOfClearingItsCue() {
        val clock = MapsPostClock()
        clock.seed(10_000_000, 100_000, 100_000, 10_000_000)
        assertTrue(clock.capture(9_999_999, 100_001, 10_000_001).obsolete)
        assertTrue(clock.capture(9_900_000, 100_002, 10_000_002).obsolete)
        val duplicate = clock.capture(10_000_000, 100_003, 10_000_003)
        assertFalse(duplicate.obsolete)
        assertEquals(100_000L, duplicate.observedAtMillis)
        val expiredCurrent = clock.capture(10_000_000, 130_000, 10_030_000)
        assertFalse(expiredCurrent.obsolete)
        assertNull(expiredCurrent.observedAtMillis)
    }

    @Test
    fun aNewPendingPostRemainsNewerThanADelayedCallbackInTheSameClockEpoch() {
        val clock = MapsPostClock()
        assertEquals(100_000L, clock.capture(10_000_000, 100_000, 10_000_000).observedAtMillis)
        assertEquals(101_000L, clock.capture(10_001_000, 101_000, 10_001_000).observedAtMillis)
        assertTrue(clock.capture(10_000_500, 101_001, 10_001_001).obsolete)
        assertEquals(102_000L, clock.capture(10_002_000, 102_000, 10_002_000).observedAtMillis)
        // A genuine clock rollback remains a new publication despite the smaller wall timestamp.
        val corrected = clock.capture(6_403_000, 103_000, 6_403_000)
        assertFalse(corrected.obsolete)
        assertEquals(103_000L, corrected.observedAtMillis)
    }

    @Test
    fun nextTripWatchRequiresAnIdleAuthorizedSnapshotAndNeverRearmsItself() {
        val watch = NextMapsTripWatch()
        assertFalse(watch.arm(100, true, false, 0))
        assertFalse(watch.arm(100, false, true, 0))
        assertFalse(watch.arm(100, true, true, null))
        assertFalse(watch.arm(100, true, true, 1))
        assertTrue(watch.arm(100, true, true, 0))
        assertFalse(watch.accepts(99, 101))
        assertFalse(watch.accepts(null, 101))
        assertFalse(watch.accepts(100, 30_100))
        assertTrue(watch.accepts(105, 106))
        watch.stop()
        assertFalse(watch.accepts(107, 108))
        assertNull(NextMapsTripWatch().armedAt)
    }

    @Test
    fun nextTripSnapshotMustStillMatchTheObservedNewSourceBeforeConsumingTheWatch() {
        val watch = NextMapsTripWatch()
        assertTrue(watch.arm(1_000, true, true, 0))
        assertTrue(watch.accepts(1_010, 1_020)) // The arriving callback initially qualifies.
        assertFalse(watch.acceptsSource("new-trip", "replacement-trip", 1_015, 1_020))
        assertFalse(watch.acceptsSource("new-trip", "new-trip", 999, 1_020))
        assertFalse(watch.acceptsSource("new-trip", null, null, 1_020))
        assertEquals(1_000L, watch.armedAt) // A raced or ambiguous snapshot does not consume consent.
        assertTrue(watch.acceptsSource("new-trip", "new-trip", 1_015, 1_020))
        watch.stop()
        assertFalse(watch.acceptsSource("new-trip", "new-trip", 1_015, 1_020))
    }
}
