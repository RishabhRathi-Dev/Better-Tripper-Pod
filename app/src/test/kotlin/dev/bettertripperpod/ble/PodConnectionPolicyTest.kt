package dev.bettertripperpod.ble

import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodConnectionPolicyTest {
    @Test
    fun failedAcceptedWriteClosesOnlyItsGenerationAndRecoversAnEligibleSession() {
        val old = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
        val command = PodCommand.KeepAlive
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, old.submit(command, command, PodCodec.encode(command), 1_000, 0) { true })
        assertEquals(PodBenchWriteScope.Completion.Failure.FAILED, old.complete(1_100, true, false))

        val actions = mutableListOf<String>()
        val failures = PodConnectionFailures({ true }, { actions += "recover" }, { actions += "stop" })
        failures.handle(PodConnectionFailures.Cause.PLATFORM, "write failed")
        assertEquals(listOf("recover"), actions)

        val replacement = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL).apply { discovered(2_000) }
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, replacement.submit(command, command, PodCodec.encode(command), 2_200, 0) { true })
        assertEquals(PodBenchWriteScope.Completion.Failure.STOPPED, old.complete(2_300, true, true))
        assertEquals(command, replacement.pending?.operation)
    }

    @Test
    fun platformAndTimeoutFailuresRecoverButPolicyPermissionAndIneligibleSessionsStop() {
        var eligible = true
        val actions = mutableListOf<String>()
        val failures = PodConnectionFailures({ eligible }, { actions += "recover:$it" }, { actions += "stop:$it" })
        failures.handle(PodConnectionFailures.Cause.PLATFORM, "write rejected")
        failures.handle(PodConnectionFailures.Cause.PLATFORM, "discovery failed")
        failures.handle(PodConnectionFailures.Cause.TIMEOUT, "callback missing")
        failures.handle(PodConnectionFailures.Cause.POLICY, "wrong profile")
        failures.handle(PodConnectionFailures.Cause.PERMISSION, "permission lost")
        eligible = false // Includes explicit Stop, first-use pairing and a pending system picker.
        failures.handle(PodConnectionFailures.Cause.PLATFORM, "late failure")
        assertEquals(listOf(
            "recover:write rejected", "recover:discovery failed", "recover:callback missing",
            "stop:wrong profile", "stop:permission lost", "stop:late failure",
        ), actions)
    }

    @Test
    fun delayedSetupProcessingRetainsTheAcceptedWriteTimeoutAndRecovery() {
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
        val clock = PodCommand.Clock(23, 59)
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, writes.submit(clock, clock, PodCodec.encode(clock), 1_000, 0) { true })
        val phaseDeadline = 6_000L
        assertEquals(PodDeadline.NONE, expiredPodDeadline(3_499, writes.pending?.expiresAt, phaseDeadline))
        assertEquals(PodDeadline.WRITE, expiredPodDeadline(3_500, writes.pending?.expiresAt, phaseDeadline))
        // Both timers elapsed while callbacks could not be processed. The earlier accepted-write
        // timeout must still recover, rather than taking the setup phase's terminal failure path.
        assertEquals(PodDeadline.WRITE, expiredPodDeadline(7_000, writes.pending?.expiresAt, phaseDeadline))
        assertTrue(writes.expireIfDue(7_000))
        val actions = mutableListOf<String>()
        PodConnectionFailures({ true }, { actions += "recover" }, { actions += "stop" })
            .handle(PodConnectionFailures.Cause.TIMEOUT, "setup write expired")
        assertEquals(listOf("recover"), actions)
        assertEquals(PodDeadline.PHASE, expiredPodDeadline(7_000, null, phaseDeadline))
    }

    @Test
    fun clockRequestsCoalesceAndNeverWriteAfterAScreenOnTheSameLink() {
        val clock = PodClockSync()
        clock.request(1_000, phoneTimeChanged = true)
        clock.request(1_100, phoneTimeChanged = true)
        assertEquals(1_250L, clock.dueAt)
        clock.request(1_150) // An explicit request need not wait for the broadcast debounce.
        assertEquals(1_150L, clock.dueAt)
        assertTrue(clock.eligible(rememberedReady = true, displayDesired = false))
        assertFalse(clock.eligible(rememberedReady = false, displayDesired = false))
        assertFalse(clock.eligible(rememberedReady = true, displayDesired = true))

        clock.displaySubmitted()
        assertFalse(clock.eligible(rememberedReady = true, displayDesired = false))
        clock.newLink()
        assertEquals(1_150L, clock.dueAt) // Recovery keeps the request until setup actually writes time.
        clock.clockSubmitted()
        assertNull(clock.dueAt)
        clock.request(2_000, phoneTimeChanged = true) // A later change during setup remains pending.
        assertTrue(clock.eligible(rememberedReady = true, displayDesired = false))
        clock.stop()
        assertNull(clock.dueAt)
        assertFalse(clock.eligible(rememberedReady = true, displayDesired = false))
    }

    @Test
    fun clockSyncWaitsForTheCurrentWriteAndRespectsTheGlobalPacingFloor() {
        val clock = PodClockSync()
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
        val ping = PodCommand.KeepAlive
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, writes.submit(ping, ping, PodCodec.encode(ping), 1_000, 0) { true })
        clock.request(1_050)
        assertEquals(ping, writes.pending?.operation)
        assertEquals(PodBenchWriteScope.Completion.Succeeded(ping), writes.complete(1_100, true, true))
        assertEquals(1_300L, writes.permittedAt(checkNotNull(clock.dueAt)))
        val time = PodCommand.Clock(23, 59)
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, writes.submit(time, time, PodCodec.encode(time), 1_300, checkNotNull(clock.dueAt),
            stillEligible = { clock.eligible(rememberedReady = true, displayDesired = false) },
        ) { clock.clockSubmitted(); true })
        assertNull(clock.dueAt)
    }

    @Test
    fun pairingConfirmationAloneCannotAuthorizeReferenceScreens() {
        assertFalse(rememberedReferenceAllowed(readyConfirmed = true, rememberedSetup = false, samePeer = true))
        assertFalse(rememberedReferenceAllowed(readyConfirmed = true, rememberedSetup = true, samePeer = false))
        assertFalse(rememberedReferenceAllowed(readyConfirmed = false, rememberedSetup = true, samePeer = true))
        assertTrue(rememberedReferenceAllowed(readyConfirmed = true, rememberedSetup = true, samePeer = true))
    }

    @Test
    fun expandedTypedNavigationCannotBypassTheRememberedReferencePhase() {
        for (maneuver in Maneuver.entries) {
            val sample = PodCommand.Navigation(Guidance(maneuver, 167))
            assertEquals(maneuver.isBaseline, samplePhaseAllowed(sample, rememberedSetup = false))
            assertTrue(samplePhaseAllowed(sample, rememberedSetup = true))
            assertEquals(maneuver.isBaseline, samplePhaseAllowed(sample.copy(appearance = PodAppearance.NIGHT), rememberedSetup = false))
        }
    }

    @Test
    fun smallSlotSamplesRequireRememberedSetupEvenWithBaselineLargeStraight() {
        for (maneuver in Maneuver.entries) {
            val sample = PodBenchFollowingSamples.command(maneuver)
            assertFalse(samplePhaseAllowed(sample, rememberedSetup = false))
            assertTrue(samplePhaseAllowed(sample, rememberedSetup = true))
        }
    }

    @Test
    fun associationStopsDiscoveryBeforeLaunchingAndRejectsLateResultsAfterStop() {
        val requests = PodAssociationRequestScope()
        var scanning = true
        var retryQueued = true
        var token = 0L
        var approvals = 0
        assertTrue(requests.begin(beforeRequest = {
            scanning = false
            retryQueued = false
        }) {
            assertFalse(scanning)
            assertFalse(retryQueued)
            token = it
        })
        assertFalse(requests.begin({ error("Second picker cannot suspend anything") }) { error("Second picker") })
        requests.cancel()
        assertFalse(requests.complete(token) { approvals++ })
        var next = 0L
        assertTrue(requests.begin({}) { next = it })
        assertFalse(requests.complete(token) { approvals++ })
        assertTrue(requests.complete(next) { approvals++ })
        assertFalse(requests.complete(next) { approvals++ })
        assertEquals(1, approvals)
    }

    @Test
    fun cancellationDuringDiscoveryTeardownCannotLaunchThePicker() {
        val requests = PodAssociationRequestScope()
        var launched = false
        requests.begin({ requests.cancel() }) { launched = true }
        assertFalse(launched)
    }

    @Test
    fun stoppingTheSessionRevokesWritesBeforeReentrantCompassWithdrawal() {
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.INITIAL)
        val clock = PodClockSync().apply { request(1_000) }
        val command = PodCommand.Clock(10, 30)
        var platformWrites = 0
        var guidanceCleared = false
        endPodSession(
            closeTransport = { writes.stop(); clock.stop() },
            stopCompass = {
                // Clearing Compass drives the owner immediately; an old clock request must be inert.
                assertNull(clock.dueAt)
                assertEquals(PodBenchWriteScope.Submission.BLOCKED, writes.submit(
                    command, command, PodCodec.encode(command), 1_000, 0,
                ) { platformWrites++; true })
            },
            clearGuidance = { guidanceCleared = true },
        )
        assertEquals(0, platformWrites)
        assertTrue(guidanceCleared)
    }
}
