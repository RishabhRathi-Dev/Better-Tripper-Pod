package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.diagnostics.FollowingPreviewStatus
import org.junit.Assert.*
import org.junit.Test

class EmbeddedMapsSourceTest {
    private val right = EmbeddedMapsStep(1, "ic_turn_right", false, "3", "2", "2")
    private val left = right.copy(index = 2, mirrored = true, side = "1")
    private fun publication(sequence: Long = 1, at: Long = sequence * 100, session: String = "process-a") =
        EmbeddedMapsPublication(EmbeddedMapsSource.PROFILE, session, sequence, at, 2,
            routeGeneration = 1, routeId = 10, metersToCurrent = 120.0, current = right, following = left, onRoute = true)
    private fun approved() = EmbeddedMapsSource(approved = { it.suggestedManeuver })
    private fun guiding(source: EmbeddedMapsSource = approved()): EmbeddedMapsSource {
        source.accept(publication(), 100, 100)
        source.attach(100)
        return source
    }

    @Test fun passiveDataNeverAttachesOrArmsOutput() {
        val source = approved()
        source.accept(publication(), 100, 100)
        assertNull(source.state.generation); assertNull(source.state.guidance); assertNull(source.following)
        assertFalse(source.idleCompassAllowed)
        assertNotNull(source.attach(110))
        assertEquals(Guidance(Maneuver.RIGHT, 120), source.state.guidance)
        assertEquals(Maneuver.LEFT, source.following?.maneuver)
    }

    @Test fun attachingAnOldActiveSourceWaitsWithoutRenewingItsCue() {
        val source = approved()
        source.accept(publication(), 100, 100)
        assertNotNull(source.attach(30_100))
        assertEquals(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE, source.state.phase)
        assertNull(source.state.guidance); assertFalse(source.idleCompassAllowed)
        source.accept(publication(2, 30_200), 30_200, 30_200)
        assertNotNull(source.state.guidance)
    }

    @Test fun preAttachmentInboxWithdrawalsCannotLeaveTheAttachedCachedCueAuthorized() {
        val cases = listOf(
            publication(2, 200).copy(rerouting = true) to GuidanceUnavailableReason.REROUTING,
            publication(2, 200).copy(onRoute = false) to GuidanceUnavailableReason.SOURCE_LOST,
            publication(2, 200).copy(metersToCurrent = -1.0) to GuidanceUnavailableReason.INVALID_DISTANCE,
            publication(2, 200).copy(mode = 0, error = "capture-error") to GuidanceUnavailableReason.UNSUPPORTED_LAYOUT,
        )
        for ((queued, reason) in cases) {
            val source = approved()
            source.accept(publication(), 100, 100)
            val generation = source.attach(300)
            // This newer event reached the inbox before the queued Attach action
            // ran, but its drain runs afterwards. The symbol itself is unchanged.
            source.accept(queued, 200, 400)
            assertEquals(generation, source.state.generation)
            assertEquals(reason, source.state.unavailableReason)
            assertNull(source.state.guidance)
            assertNull(source.following)
            assertTrue(Maneuver.entries.none { source.allows(it, 400) || source.allowsFollowing(it, 400) })
        }
    }

    @Test fun preAttachmentInboxGuidanceSupersedesTheCacheWithoutRenewingObservationAge() {
        for (current in listOf(right, left.copy(index = 1))) {
            val source = approved()
            source.accept(publication(), 100, 100)
            val generation = source.attach(300)
            source.accept(publication(2, 200).copy(current = current, metersToCurrent = 950.0), 200, 400)
            val maneuver = checkNotNull(current.suggestedManeuver)
            assertEquals(generation, source.state.generation)
            assertEquals(Guidance(maneuver, 950), source.state.guidance)
            assertEquals(30_200L, source.state.deadlineMillis)
            assertTrue(source.allows(maneuver, 400))
            source.advanceTime(30_200)
            assertNull(source.state.guidance)
            assertFalse(source.allows(maneuver, 30_200))
        }
    }

    @Test fun preAttachmentInboxExpiryDoesNotRestartAtDrainTime() {
        val stale = approved()
        stale.accept(publication(), 100, 100)
        stale.attach(300)
        stale.accept(publication(2, 200), 200, 30_200)
        assertNull(stale.state.guidance)
        assertNull(stale.state.deadlineMillis)
        assertFalse(stale.allows(Maneuver.RIGHT, 30_200))
    }

    @Test fun terminalAndOverflowBatchesStayDisarmedWhenLaterGuidanceIsTheLatestEvent() {
        for (terminal in listOf(publication(2, 200).copy(mode = 1),
            publication(2, 200).copy(destinationReached = true),
            publication(2, 200).copy(mode = 0, error = "delivery-overflow"))) {
            val source = approved()
            source.accept(publication(), 100, 100)
            source.attach(300)
            // Model one owner drain: there is no UI/flow publication between events.
            source.accept(terminal, 200, 400)
            source.accept(publication(3, 300), 300, 400)
            assertEquals(3L, source.latest?.sequence)
            assertNull(source.state.generation)
            assertNull(source.state.guidance)
            assertNull(source.following)
            assertFalse(source.allows(Maneuver.RIGHT, 400))
            source.accept(publication(4, 500), 500, 500)
            assertNull(source.state.guidance)
            assertFalse(source.allows(Maneuver.RIGHT, 500))
        }
    }

    @Test fun rerouteBatchUsesOnlyTheFinalFreshPairWithItsOriginalDeadline() {
        val source = approved()
        source.accept(publication(), 100, 100)
        source.attach(300)
        source.accept(publication(2, 200).copy(rerouting = true), 200, 400)
        source.accept(publication(3, 250).copy(current = left.copy(index = 0), following = right,
            routeGeneration = 2, routeId = 20, metersToCurrent = 42.0), 250, 400)
        assertEquals(Guidance(Maneuver.LEFT, 42), source.state.guidance)
        assertEquals(30_250L, source.state.deadlineMillis)
        assertEquals(Maneuver.RIGHT, source.following?.maneuver)
        assertEquals(250L, source.following?.observedAtMillis)
        assertFalse(source.allows(Maneuver.RIGHT, 400))
        assertTrue(source.allows(Maneuver.LEFT, 400))
    }

    @Test fun unsupportedDepartureWaitsWithoutDisarmingAndKnownTurnRecoversAutomatically() {
        val source = approved()
        source.accept(publication().copy(current = right.copy(type = "8")), 100, 100)
        val generation = source.attach(110)
        assertEquals(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED, source.state.unavailableReason)
        assertNull(source.state.deadlineMillis)
        assertFalse(source.allows(Maneuver.RIGHT, 110))
        source.advanceTime(20_000)
        assertEquals(generation, source.state.generation)
        source.accept(publication(2, 20_100), 20_100, 20_100)
        assertEquals(generation, source.state.generation)
        assertEquals(Guidance(Maneuver.RIGHT, 120), source.state.guidance)
        assertEquals(Maneuver.LEFT, source.following?.maneuver)
        assertTrue(source.allows(Maneuver.RIGHT, 20_100))
    }

    @Test fun semanticsRequireExplicitApprovalAndReviewKeepsOriginalAge() {
        val source = guiding(EmbeddedMapsSource())
        assertEquals(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED, source.state.unavailableReason)
        val review = source.review(120)!!
        assertEquals(100L, review.observedAtMillis)
        assertTrue(source.matchesReview(review, 121))
        source.accept(publication(2), 200, 200)
        assertTrue(source.matchesReview(review, 200))
        assertNull(source.review(30_200))
    }

    @Test fun followingUnavailableNeverRemovesAValidCurrentDestination() {
        val source = approved()
        val destination = EmbeddedMapsStep(8, "ic_place", false, "30", "3", "0")
        source.accept(publication().copy(current = destination, following = null, metersToCurrent = 0.0), 100, 100)
        source.attach(100)
        assertEquals(Guidance(Maneuver.DESTINATION, 0), source.state.guidance)
        assertNull(source.following)
        assertTrue(source.allows(Maneuver.DESTINATION, 100))
        assertTrue(Maneuver.entries.none { source.allowsFollowing(it, 100) })
    }

    @Test fun unknownFollowingDoesNotBorrowOldArrow() {
        val source = guiding()
        source.accept(publication(2).copy(following = left.copy(drawable = "da_turn_unknown")), 200, 200)
        assertEquals(Maneuver.RIGHT, source.state.guidance?.maneuver)
        assertNull(source.following)
        assertTrue(source.allows(Maneuver.RIGHT, 200))
        assertFalse(source.allowsFollowing(Maneuver.LEFT, 200))
    }

    @Test fun arrowDiagnosticsDistinguishMissingFollowingFromRejectedPreview() {
        val source = guiding()
        assertEquals(Maneuver.LEFT, source.arrowDiagnostic()?.preview)
        val cases = listOf(
            publication(2).copy(following = null) to FollowingPreviewStatus.MISSING_FROM_MAPS,
            publication(3).copy(following = null, followingUnreadable = true) to FollowingPreviewStatus.UNREADABLE,
            publication(4).copy(following = left.copy(index = right.index)) to FollowingPreviewStatus.NOT_AFTER_CURRENT,
            publication(5).copy(following = left.copy(drawable = "da_turn_unknown")) to FollowingPreviewStatus.UNRECOGNIZED,
            publication(6).copy(metersToCurrent = -1.0) to FollowingPreviewStatus.WAITING_FOR_CURRENT,
        )
        for ((input, expected) in cases) {
            source.accept(input, input.observedAtMillis, input.observedAtMillis)
            val report = checkNotNull(source.arrowDiagnostic())
            assertEquals(expected, report.previewStatus)
            assertNull(report.preview)
            assertEquals(input.following != null, report.following != null)
            if (expected != FollowingPreviewStatus.WAITING_FOR_CURRENT) assertEquals(Maneuver.RIGHT, report.currentCue)
        }
        source.stop()
        assertNull(source.arrowDiagnostic())
    }

    @Test fun directRerouteReplacesWholePairWithinAttachment() {
        val source = guiding()
        val generation = source.state.generation
        source.accept(publication(2).copy(routeId = 21, routeGeneration = 2, current = left.copy(index = 0), following = right.copy(index = 1)), 200, 200)
        assertEquals(generation, source.state.generation)
        assertEquals(Maneuver.LEFT, source.state.guidance?.maneuver)
        assertEquals(Maneuver.RIGHT, source.following?.maneuver)
        assertFalse(source.allowsFollowing(Maneuver.LEFT, 200))
        assertTrue(source.allowsFollowing(Maneuver.RIGHT, 200))
        assertEquals(200L, source.following?.observedAtMillis)
    }

    @Test fun rerouteWarningWithdrawsAndFreshReplacementRecovers() {
        val source = guiding()
        val generation = source.state.generation
        source.accept(publication(2).copy(rerouting = true, current = null, following = null, metersToCurrent = -1.0), 200, 200)
        assertNull(source.state.guidance); assertNull(source.following); assertFalse(source.idleCompassAllowed)
        assertTrue(Maneuver.entries.none { source.allowsFollowing(it, 200) })
        source.accept(publication(3).copy(routeGeneration = 2, routeId = 11), 300, 300)
        assertEquals(generation, source.state.generation)
        assertNotNull(source.state.guidance)
        assertTrue(source.allowsFollowing(Maneuver.LEFT, 300))
    }

    @Test fun offAndArrivalEndAndLateNewGenerationCannotAutoRearm() {
        for (end in listOf(publication(2).copy(mode = 1), publication(2).copy(destinationReached = true))) {
            val source = guiding()
            val oldGeneration = source.state.generation
            source.accept(end, 200, 200)
            assertEquals(MapsTripPhase.TRIP_ENDED, source.state.phase)
            source.accept(publication(3).copy(routeGeneration = 2), 300, 300)
            assertNull(source.state.guidance); assertNull(source.state.generation); assertNull(source.following)
            assertNotEquals(oldGeneration, source.attach(310))
        }
    }

    @Test fun activeReroutingLongerThanNotificationRecoveryWindowResumesWithoutReattaching() {
        val source = guiding()
        val generation = source.state.generation
        for ((index, time) in listOf(200L, 8_000L, 16_000L, 24_000L).withIndex()) {
            source.accept(publication(index + 2L, time).copy(rerouting = true, onRoute = false,
                metersToCurrent = -1.0, current = null, following = null), time, time)
            assertEquals(generation, source.state.generation)
            assertEquals(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE, source.state.phase)
            assertNull(source.state.guidance)
            assertNull(source.following)
            assertTrue(Maneuver.entries.none { source.allows(it, time) })
        }
        source.accept(publication(6, 25_000).copy(routeGeneration = 2, routeId = 11), 25_000, 25_000)
        assertEquals(generation, source.state.generation)
        assertEquals(Maneuver.RIGHT, source.state.guidance?.maneuver)
        assertEquals(55_000L, source.state.deadlineMillis)
        source.advanceTime(55_000)
        assertNull(source.state.guidance)
    }

    @Test fun activeReroutingDoesNotSurviveAnOrderedEndOrProcessReplacement() {
        for (end in listOf(publication(3, 12_000).copy(mode = 1),
            publication(1, 12_000, "process-b"))) {
            val source = guiding()
            source.accept(publication(2, 200).copy(rerouting = true), 200, 200)
            source.accept(end, 12_000, 12_000)
            assertNull(source.state.generation)
            assertNull(source.state.guidance)
            source.accept(publication(4, 13_000, end.sourceSession), 13_000, 13_000)
            assertNull(source.state.guidance)
        }
    }

    @Test fun sourceProcessReplacementRequiresNewAttachment() {
        val source = guiding()
        source.accept(publication(1, 200, "process-b"), 200, 200)
        assertNull(source.state.generation)
        assertEquals("RETIRED_SESSION", source.accept(publication(2, 300), 300, 300))
        assertEquals("process-b", source.latest?.sourceSession)
    }

    @Test fun orderedTerminalBeforeWithdrawalBarrierStillRetiresAttachment() {
        for (terminal in listOf(publication(2).copy(mode = 1), publication(2).copy(destinationReached = true))) {
            val source = guiding()
            source.malformed(300)
            source.accept(terminal, 310, 310)
            assertEquals(MapsTripPhase.TRIP_ENDED, source.state.phase)
            assertNull(source.state.generation); assertFalse(source.idleCompassAllowed)
            source.accept(publication(3, 320), 320, 320)
            assertNull(source.state.generation); assertNull(source.state.guidance)
        }
    }

    @Test fun staleOrderedOffEndsAuthorizationWithoutEnablingIdleCompass() {
        val source = guiding()
        source.accept(publication(2).copy(mode = 1), 30_200, 30_200)
        assertEquals(MapsTripPhase.TRIP_ENDED, source.state.phase)
        assertFalse(source.idleCompassAllowed)
        source.accept(publication(3, 30_210), 30_210, 30_210)
        assertNull(source.state.generation); assertNull(source.state.guidance)
    }

    @Test fun duplicateAndReorderedPublicationsDoNotRenewAgeOrReplace() {
        val source = guiding()
        source.accept(publication(2), 200, 200)
        assertEquals("REORDERED", source.accept(publication().copy(current = left), 210, 210))
        assertEquals("DUPLICATE", source.accept(publication(2, 220), 220, 220))
        assertEquals(30_200L, source.state.deadlineMillis)
        source.advanceTime(30_200)
        assertNull(source.state.guidance); assertNull(source.following)
    }

    @Test fun futureSubmillisecondPublicationRemainsRejectedAndDoesNotPoisonRecovery() {
        val source = guiding()
        val future = publication(2, 200).copy(observedAtNanos = 200_900_000)
        assertEquals("FUTURE", source.accept(future, 200, 200, 200_100_000))
        assertEquals("DUPLICATE", source.accept(future, 201, 201))
        assertNull(source.state.guidance)
        source.accept(publication(3, 210), 210, 210)
        assertNotNull(source.state.guidance)
    }

    @Test fun malformedWithdrawalRejectsOlderPendingPublication() {
        val source = guiding()
        source.malformed(300)
        source.accept(publication(2, 200), 310, 310)
        assertNull(source.state.guidance)
        source.accept(publication(3, 320), 330, 330)
        assertNotNull(source.state.guidance)
    }

    @Test fun withdrawalRejectsEarlierPublicationsWithinTheSameMillisecond() {
        val source = guiding()
        source.malformed(200)
        source.accept(publication(2, 200).copy(observedAtNanos = 200_100_000), 201, 201)
        assertNull(source.state.guidance)
        source.accept(publication(3, 202), 202, 202)
        assertNotNull(source.state.guidance)
    }

    @Test fun onlyKnownOffStateAllowsCompassAndLossWithdrawsIt() {
        val source = approved()
        assertFalse(source.idleCompassAllowed)
        source.accept(publication().copy(mode = 1), 100, 100)
        assertTrue(source.idleCompassAllowed)
        source.advanceTime(60_000)
        assertTrue(source.idleCompassAllowed) // Same-process OFF is state, not a renewable heading.
        source.accept(publication(2, 60_010).copy(mode = 3), 60_010, 60_010)
        assertFalse(source.idleCompassAllowed)
        source.unavailable(60_020)
        assertFalse(source.sourceAvailable); assertFalse(source.idleCompassAllowed)
    }

    @Test fun freshNativeCompletionAllowsIdleCompassWithoutWaitingForOff() {
        for (terminal in listOf(publication(2).copy(completed = true), publication(2).copy(destinationReached = true))) {
            val source = guiding()
            assertEquals("COMPLETED", source.accept(terminal, 200, 200))
            assertEquals(MapsTripPhase.TRIP_ENDED, source.state.phase)
            assertNull(source.state.generation); assertNull(source.state.guidance); assertNull(source.following)
            assertTrue(source.idleCompassAllowed)
            source.advanceTime(60_000)
            assertTrue(source.idleCompassAllowed) // Accepted completion is state; heading still expires separately.
            source.stop()
            assertTrue(source.idleCompassAllowed)
            assertEquals(200L, source.latest?.observedAtMillis)
            source.accept(publication(3, 60_010), 60_010, 60_010)
            assertFalse(source.idleCompassAllowed)
            assertNull(source.state.generation) // A new route does not re-arm the old attachment.
        }
    }

    @Test fun uncertainOrStaleCompletionCannotAuthorizeCompassEvenAfterStop() {
        val completed = publication(2).copy(completed = true)
        for (terminal in listOf(
            completed.copy(error = "capture-error"), completed.copy(mode = 0), completed.copy(mode = 3),
            completed.copy(rerouting = true), completed.copy(newRouteRequested = true), completed,
        )) {
            val source = guiding()
            val now = if (terminal == completed) 30_200L else 200L
            source.accept(terminal, now, now)
            assertFalse(terminal.toString(), source.idleCompassAllowed)
            source.stop()
            assertFalse(source.idleCompassAllowed)
        }
    }

    @Test fun pausedIntermediateStopKeepsCompassBlockedUntilExplicitStopAfterCompletion() {
        for (terminal in listOf(publication(2).copy(completed = true), publication(2).copy(destinationReached = true))) {
            val source = guiding()
            val generation = source.state.generation
            assertTrue(source.pauseAtStop(150))
            assertEquals("PAUSED_AT_STOP", source.accept(terminal, 200, 200))
            assertEquals(generation, source.state.generation)
            assertFalse(source.idleCompassAllowed)
            source.advanceTime(60_000)
            assertFalse(source.idleCompassAllowed)
            source.stop()
            assertNull(source.state.generation)
            assertTrue(source.idleCompassAllowed)
        }
    }

    @Test fun sourceLossAndOlderTerminalCannotRestoreCompassAfterNewNavigation() {
        val source = guiding()
        source.accept(publication(2).copy(completed = true), 200, 200)
        assertTrue(source.idleCompassAllowed)
        source.unavailable(250)
        assertFalse(source.idleCompassAllowed)
        source.stop()
        assertFalse(source.idleCompassAllowed)
        source.accept(publication(3), 300, 300)
        assertFalse(source.idleCompassAllowed)
        assertEquals("REORDERED", source.accept(publication(2).copy(completed = true), 310, 310))
        assertFalse(source.idleCompassAllowed)
        source.accept(publication(4).copy(mode = 1), 400, 400)
        assertTrue(source.idleCompassAllowed)
    }

    @Test fun explicitOneShotNextTripWatcherDoesNotRestoreAfterStop() {
        val source = approved()
        assertFalse(source.watchNextTrip(0))
        source.accept(publication().copy(mode = 1), 100, 100)
        assertTrue(source.watchNextTrip(110))
        source.accept(publication(2), 200, 200)
        assertNotNull(source.state.generation); assertFalse(source.watchingNextTrip)
        source.stop()
        source.accept(publication(3), 300, 300)
        assertNull(source.state.generation)
    }

    @Test fun failedOrStalePublicationCancelsNextTripWatchWithoutAttaching() {
        val failures = listOf(
            publication(2).copy(mode = 0, error = "capture-error") to 200L,
            publication(2).copy(mode = 0, error = "enqueue-rejected") to 200L,
            publication(2).copy(error = "missing-guided-state") to 200L,
            publication(2, 210) to 200L,
            publication(2, 90) to 200L,
            publication(2) to 30_200L,
        )
        for ((input, now) in failures) {
            val source = approved()
            source.accept(publication().copy(mode = 1), 100, 100)
            assertTrue(source.watchNextTrip(110))
            source.accept(input, now, now)
            assertNull(source.state.generation)
            assertFalse(source.watchingNextTrip)
            assertFalse(source.idleCompassAllowed)
            source.accept(publication(3, now + 20), now + 20, now + 20)
            assertNull(source.state.generation)
            assertNull(source.state.guidance)
        }
    }

    @Test fun nextTripWatchSurvivesIdleAndAttachesWhileWaitingForLocation() {
        val source = approved()
        source.accept(publication().copy(mode = 1), 100, 100)
        assertTrue(source.watchNextTrip(110))
        source.accept(publication(2).copy(mode = 1), 200, 200)
        assertTrue(source.watchingNextTrip)
        source.accept(publication(3).copy(locationPending = true), 300, 300)
        val generation = checkNotNull(source.state.generation)
        assertFalse(source.watchingNextTrip)
        assertNull(source.state.guidance)
        source.accept(publication(4), 400, 400)
        assertEquals(generation, source.state.generation)
        assertEquals(Guidance(Maneuver.RIGHT, 120), source.state.guidance)
    }

    @Test fun continuationReviewRequiresAnObservationStrictlyAfterPause() {
        val source = guiding()
        assertTrue(source.pauseAtStop(150))
        assertNull(source.continuationReview(150))
        source.accept(publication(2, 140), 145, 160)
        assertNull(source.continuationReview(160))
        source.accept(publication(3, 150).copy(observedAtNanos = 150_100_000), 160, 161)
        assertNull(source.continuationReview(161))
        source.accept(publication(4, 170), 170, 170)
        val review = checkNotNull(source.continuationReview(180))
        assertTrue(source.confirmContinuation(review, 190))
        assertEquals(30_170L, source.state.deadlineMillis)
    }

    @Test fun pausedStopPreservesGenerationButContinuationNeedsNewReview() {
        val source = guiding()
        val generation = source.state.generation
        assertTrue(source.pauseAtStop(150))
        source.accept(publication(2).copy(mode = 1), 200, 200)
        assertEquals(MapsTripPhase.PAUSED_AT_STOP, source.state.phase)
        assertFalse(source.idleCompassAllowed)
        source.accept(publication(3).copy(routeGeneration = 2), 300, 300)
        assertNull(source.state.guidance)
        val review = source.continuationReview(310)!!
        assertTrue(source.confirmContinuation(review, 320))
        assertEquals(generation, source.state.generation)
        assertNotNull(source.state.guidance)
        assertFalse(source.confirmContinuation(review, 330))
    }

    @Test fun nextTripWatchCannotConsumeAnEarlierPublicationInItsArmingTick() {
        val source = approved()
        source.accept(publication().copy(mode = 1), 100, 100)
        assertTrue(source.watchNextTrip(200))
        source.accept(publication(2, 200).copy(observedAtNanos = 200_100_000), 201, 201)
        assertNull(source.state.generation); assertTrue(source.watchingNextTrip)
        source.accept(publication(3, 202), 202, 202)
        assertNotNull(source.state.generation); assertFalse(source.watchingNextTrip)
    }

    @Test fun overflowAndUnknownProfileDisarmAndNeverPermitCompass() {
        for (bad in listOf(publication(2).copy(error = "delivery-overflow", mode = 0), publication(2).copy(profile = "other"))) {
            val source = guiding()
            source.accept(bad, 200, 200)
            assertNull(source.state.generation); assertFalse(source.idleCompassAllowed)
            source.accept(publication(3), 300, 300)
            assertNull(source.state.generation)
        }
    }

    @Test fun numberedMappingsRequireActualMatchingExitAndConsistentRotation() {
        val step = left.copy(drawable = "ic_roundabout_right", type = "11", roundaboutExit = 3, drivingSide = "1")
        assertTrue(step.permitsMapping(Maneuver.CLOCKWISE_ROUNDABOUT_3))
        assertFalse(step.permitsMapping(Maneuver.CLOCKWISE_ROUNDABOUT_4))
        assertFalse(step.permitsMapping(Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_3))
        assertFalse(step.copy(mirrored = false).permitsMapping(Maneuver.CLOCKWISE_ROUNDABOUT_3))
        assertFalse(step.copy(roundaboutExit = null).permitsMapping(Maneuver.CLOCKWISE_ROUNDABOUT_3))
        assertFalse(step.copy(drivingSide = "0").permitsMapping(Maneuver.CLOCKWISE_ROUNDABOUT_3))
        assertEquals(Maneuver.CLOCKWISE_ROUNDABOUT_3, step.suggestedManeuver)
    }

    @Test fun symbolReviewSurvivesHeartbeatsAndDistanceChangesWithoutRenewingOfferedAge() {
        val source = guiding(EmbeddedMapsSource())
        val offered = source.review(120)!!
        source.accept(publication(2).copy(metersToCurrent = 110.0), 200, 200)
        assertTrue(source.matchesReview(offered, 210))
        source.accept(publication(3, 30_100).copy(metersToCurrent = 100.0), 30_100, 30_100)
        assertNotNull(source.review(30_100))
        assertFalse(source.matchesReview(offered, 30_100))
    }

    @Test fun symbolReviewRejectsMeaningfulChangesEvenWhenOriginalStepReturns() {
        val changes = listOf(
            publication(2).copy(current = left), publication(2).copy(routeId = 20),
            publication(2).copy(routeGeneration = 2), publication(2).copy(rerouting = true),
            publication(2).copy(locationPending = true), publication(2).copy(mode = 1),
            publication(2).copy(nativeGuidanceVisible = false),
            publication(2).copy(destinationReached = true), publication(2).copy(error = "delivery-overflow", mode = 0),
        )
        for (changed in changes) {
            val source = guiding(EmbeddedMapsSource())
            val offered = source.review(120)!!
            source.accept(changed, 200, 200)
            source.accept(publication(3), 300, 300)
            assertFalse(source.matchesReview(offered, 310))
        }
    }

    @Test fun malformedDataAndExplicitStopInvalidatePendingSymbolReviews() {
        val source = guiding(EmbeddedMapsSource())
        val offered = source.review(120)!!
        source.malformed(200)
        source.accept(publication(2, 300), 300, 300)
        assertFalse(source.matchesReview(offered, 310))
        val beforeStop = source.review(320)!!
        source.stop(); source.attach(330)
        assertFalse(source.matchesReview(beforeStop, 340))
        source.stop()
        val unattached = source.review(350)!!
        source.stop()
        assertFalse(source.matchesReview(unattached, 360))
    }

    private fun continuationSource(): EmbeddedMapsSource = guiding().also { source ->
        assertTrue(source.pauseAtStop(150))
        source.accept(publication(2).copy(mode = 1), 200, 200)
        source.accept(publication(3), 300, 300)
    }

    @Test fun continuationAcceptsIdenticalHeartbeatsButKeepsOfferedExpiry() {
        val source = continuationSource()
        val offered = source.continuationReview(310)!!
        source.accept(publication(4), 400, 400)
        assertTrue(source.confirmContinuation(offered, 410))
        assertEquals(30_300L, source.state.deadlineMillis)
        assertTrue(source.allows(Maneuver.RIGHT, 410))
        assertNull(source.following)
        assertFalse(source.allowsFollowing(Maneuver.LEFT, 410))
        assertEquals(FollowingPreviewStatus.WAITING_FOR_CURRENT, source.arrowDiagnostic()?.previewStatus)
        source.accept(publication(5), 500, 500)
        assertTrue(source.allowsFollowing(Maneuver.LEFT, 500))
    }

    @Test fun continuationCannotRenewAnOldReviewWithFreshHeartbeats() {
        val source = continuationSource()
        val offered = source.continuationReview(310)!!
        source.accept(publication(4, 30_300), 30_300, 30_300)
        assertNotNull(source.continuationReview(30_300))
        assertFalse(source.confirmContinuation(offered, 30_300))
    }

    @Test fun continuationRejectsMeaningfulChangesAndReverts() {
        val changes = listOf(
            publication(4).copy(current = left), publication(4).copy(routeId = 20),
            publication(4).copy(routeGeneration = 2), publication(4).copy(rerouting = true),
            publication(4).copy(mode = 1), publication(4).copy(destinationReached = true),
            publication(4).copy(metersToCurrent = 110.0),
            publication(4).copy(nativeGuidanceVisible = false),
        )
        for (changed in changes) {
            val source = continuationSource()
            val offered = source.continuationReview(310)!!
            source.accept(changed, 400, 400)
            source.accept(publication(5), 500, 500)
            assertFalse(source.confirmContinuation(offered, 510))
        }
    }

    @Test fun continuationReviewRejectsErrorRecoveryAndStopRearm() {
        val malformed = continuationSource()
        val beforeError = malformed.continuationReview(310)!!
        malformed.malformed(400)
        malformed.accept(publication(4, 500), 500, 500)
        assertNotNull(malformed.continuationReview(510))
        assertFalse(malformed.confirmContinuation(beforeError, 510))

        for (overflow in listOf(false, true)) {
            val source = continuationSource()
            val offered = source.continuationReview(310)!!
            if (overflow) source.accept(publication(4).copy(mode = 0, error = "delivery-overflow"), 400, 400)
            else source.stop()
            source.accept(publication(5), 500, 500)
            source.attach(510); assertTrue(source.pauseAtStop(520))
            source.accept(publication(6), 600, 600)
            assertNotNull(source.continuationReview(610))
            assertFalse(source.confirmContinuation(offered, 610))
        }
    }

    @Test fun explicitStopRestoresPreviouslyAcceptedOffAfterLongPausedStopWithoutRenewal() {
        val source = guiding()
        assertTrue(source.pauseAtStop(150))
        source.accept(publication(2).copy(mode = 1), 200, 200)
        assertFalse(source.idleCompassAllowed)
        source.advanceTime(60_000)
        assertFalse(source.idleCompassAllowed)
        source.stop()
        assertTrue(source.idleCompassAllowed); assertNull(source.state.generation)
        assertEquals(200L, source.latest?.observedAtMillis)
        assertEquals(200_000_000L, source.latest?.observedAtNanos)
        assertEquals(2L, source.latest?.sequence)
        assertTrue(source.watchNextTrip(60_010))
        source.stop()
        assertFalse(source.watchingNextTrip)
        source.accept(publication(3, 60_020), 60_020, 60_020)
        assertNull(source.state.generation); assertNull(source.state.guidance)
    }

    @Test fun stopCannotRestoreUncertainOrInitiallyStaleOff() {
        for (fault in listOf("active", "unavailable", "malformed", "error", "stale-first-off", "backwards-clock")) {
            val source = guiding()
            assertTrue(source.pauseAtStop(150))
            source.accept(publication(2).copy(mode = 1), if (fault == "stale-first-off") 30_200 else 200,
                if (fault == "stale-first-off") 30_200 else 200)
            when (fault) {
                "active" -> source.accept(publication(3), 300, 300)
                "unavailable" -> source.unavailable(300)
                "malformed" -> source.malformed(300)
                "error" -> source.accept(publication(3).copy(mode = 1, error = "capture-error"), 300, 300)
                "backwards-clock" -> source.advanceTime(199)
            }
            source.stop()
            assertFalse(fault, source.idleCompassAllowed)
            assertFalse(source.watchingNextTrip); assertNull(source.state.generation)
        }
    }

    @Test fun followingAuthorizationRequiresAttachmentAndExactReviewedPair() {
        val mappings = mapOf(right.symbolKey to Maneuver.RIGHT, left.symbolKey to Maneuver.LEFT)
        val source = EmbeddedMapsSource(approved = { mappings[it.symbolKey] })
        source.accept(publication(), 100, 100)
        assertFalse(source.allowsFollowing(Maneuver.LEFT, 100))
        source.attach(100)
        assertTrue(source.allows(Maneuver.RIGHT, 100))
        assertTrue(source.allowsFollowing(Maneuver.LEFT, 100))
        assertFalse(source.allowsFollowing(Maneuver.RIGHT, 100))
        assertFalse(source.allowsFollowing(Maneuver.DESTINATION, 100))
        assertEquals(left, source.following?.step)
        assertEquals(100L, source.following?.observedAtMillis)
        assertEquals(30_100L, source.state.deadlineMillis)
    }

    @Test fun followingAuthorizationRechecksMappingRevocationBeforeCachedPreviewRefresh() {
        for (revoked in listOf(right.symbolKey, left.symbolKey)) {
            val mappings = mutableMapOf(right.symbolKey to Maneuver.RIGHT, left.symbolKey to Maneuver.LEFT)
            val source = guiding(EmbeddedMapsSource(approved = { mappings[it.symbolKey] }))
            val preview = source.following
            assertTrue(source.allowsFollowing(Maneuver.LEFT, 110))
            mappings.remove(revoked)
            // No approvalChanged()/new publication has cleared the cached UI cue yet.
            assertSame(preview, source.following)
            assertFalse(revoked, source.allowsFollowing(Maneuver.LEFT, 120))
            assertSame(preview, source.following)
            if (revoked == left.symbolKey) assertTrue(source.allows(Maneuver.RIGHT, 120))
            else assertFalse(source.allows(Maneuver.RIGHT, 120))
        }
    }

    @Test fun changedFollowingMappingCannotAuthorizeEitherMeaningUntilPreviewRecomputed() {
        val mappings = mutableMapOf(right.symbolKey to Maneuver.RIGHT, left.symbolKey to Maneuver.LEFT)
        val source = guiding(EmbeddedMapsSource(approved = { mappings[it.symbolKey] }))
        mappings[left.symbolKey] = Maneuver.SHARP_LEFT
        assertEquals(Maneuver.LEFT, source.following?.maneuver)
        assertFalse(source.allowsFollowing(Maneuver.LEFT, 150))
        assertFalse(source.allowsFollowing(Maneuver.SHARP_LEFT, 150))
        assertTrue(source.allows(Maneuver.RIGHT, 150))
        source.approvalChanged(200)
        assertTrue(source.allowsFollowing(Maneuver.SHARP_LEFT, 200))
        assertFalse(source.allowsFollowing(Maneuver.LEFT, 200))
        assertEquals(100L, source.following?.observedAtMillis)
        assertEquals(30_100L, source.state.deadlineMillis)
    }

    @Test fun followingAuthorizationExpiresAtOriginalDeadlineDespiteDuplicateDelivery() {
        val source = guiding()
        assertEquals("DUPLICATE", source.accept(publication(1, 200), 200, 200))
        assertEquals(100L, source.following?.observedAtMillis)
        assertTrue(source.allowsFollowing(Maneuver.LEFT, 30_099))
        assertFalse(source.allowsFollowing(Maneuver.LEFT, 30_100))
        assertFalse(source.allows(Maneuver.RIGHT, 30_100))
        assertNull(source.following)
    }

    @Test fun terminalFollowingCannotResumeFromLateGuidanceWithoutNewAttachment() {
        for (terminal in listOf(
            publication(2).copy(mode = 1), publication(2).copy(destinationReached = true),
            publication(2).copy(completed = true),
        )) {
            val source = guiding()
            assertTrue(source.allowsFollowing(Maneuver.LEFT, 110))
            source.accept(terminal, 200, 200)
            assertFalse(source.allowsFollowing(Maneuver.LEFT, 200))
            source.accept(publication(3).copy(routeId = 99, routeGeneration = 2), 300, 300)
            assertFalse(source.allowsFollowing(Maneuver.LEFT, 300))
            assertNull(source.state.generation)
            source.attach(310)
            assertTrue(source.allowsFollowing(Maneuver.LEFT, 310))
        }
    }

    @Test fun withdrawalSourceLossAndStopImmediatelyRevokeFollowingAuthorization() {
        for (fault in listOf("unavailable", "overflow", "malformed", "new-route", "pending-location", "stop")) {
            val source = guiding()
            assertTrue(source.allowsFollowing(Maneuver.LEFT, 110))
            when (fault) {
                "unavailable" -> source.unavailable(200)
                "overflow" -> source.accept(publication(2).copy(mode = 0, error = "delivery-overflow"), 200, 200)
                "malformed" -> source.malformed(200)
                "new-route" -> source.accept(publication(2).copy(newRouteRequested = true), 200, 200)
                "pending-location" -> source.accept(publication(2).copy(locationPending = true), 200, 200)
                "stop" -> source.stop()
            }
            assertFalse(fault, source.allowsFollowing(Maneuver.LEFT, 200))
            assertNull(fault, source.following)
        }
    }

    @Test fun missingUnapprovedOrNonFollowingStepNeverSuppressesApprovedMain() {
        val candidates = listOf(null, left.copy(drawable = "da_turn_unknown"), left.copy(index = right.index),
            left.copy(index = right.index - 1), left.copy(subtype = "unreviewed"))
        for (candidate in candidates) {
            val mappings = mapOf(right.symbolKey to Maneuver.RIGHT, left.symbolKey to Maneuver.LEFT)
            val source = EmbeddedMapsSource(approved = { mappings[it.symbolKey] })
            source.accept(publication().copy(following = candidate), 100, 100)
            source.attach(100)
            assertTrue(source.allows(Maneuver.RIGHT, 100))
            assertFalse(source.allowsFollowing(Maneuver.LEFT, 100))
            assertNull(source.following)
        }
    }
}
