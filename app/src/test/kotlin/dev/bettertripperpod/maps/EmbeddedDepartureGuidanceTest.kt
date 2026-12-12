package dev.bettertripperpod.maps

import dev.bettertripperpod.ble.PodBenchWriteScope
import dev.bettertripperpod.ble.PodMirrorWriteState
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import org.junit.Assert.*
import org.junit.Test

/** Replays the reported r10 cue shapes through the actual parser and write guard.
 * Distances, indices and times are synthetic; the exported log redacts those values.
 */
class EmbeddedDepartureGuidanceTest {
    @Test fun attachmentWaitingAtDepartureRecoversIntoACompletePodWrite() {
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        accept(source, 1, meters = -1)
        val attachment = checkNotNull(source.attach(100))
        val mirror = mirror()
        updateMirror(source, mirror, 100)
        assertEquals(GuidanceUnavailableReason.INVALID_DISTANCE, source.state.unavailableReason)
        assertNull(mirror.commandAt(100))

        accept(source, 2, meters = -1, rerouting = true)
        updateMirror(source, mirror, 200)
        assertEquals(GuidanceUnavailableReason.REROUTING, source.state.unavailableReason)
        assertNull(mirror.commandAt(200))

        accept(source, 3, meters = 80)
        updateMirror(source, mirror, 300)
        assertEquals(attachment, source.state.generation)
        assertEquals(Maneuver.STRAIGHT, source.state.guidance?.maneuver)
        val command = checkNotNull(mirror.commandAt(300))
        assertEquals(80, command.guidance.distanceMeters)
        assertEquals(Maneuver.RIGHT, command.following)
        val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
        assertEquals(0x09, frame[2].toInt() and 0xff)
        assertEquals(80, frame[4].toInt() and 0xff)
        assertEquals(0x15, frame[7].toInt() and 0xff)
        assertTrue(PodCodec.hasValidChecksum(frame))
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.PARKED_DISPLAY)
        var sent = 0
        assertEquals(PodBenchWriteScope.Submission.ACCEPTED, writes.submit(
            command, command, frame, 300, 300, stillEligible = { mirror.commandAt(300) == command },
        ) { sent++; true })
        assertEquals(1, sent)

        // A later negative distance withdraws the just-sent cue instead of
        // retaining it. Another valid departure recovers the same attachment.
        accept(source, 4, meters = -1)
        updateMirror(source, mirror, 400)
        assertNull(mirror.commandAt(400))
        accept(source, 5, meters = 75)
        updateMirror(source, mirror, 500)
        assertEquals(attachment, source.state.generation)
        assertEquals(75, mirror.commandAt(500)?.guidance?.distanceMeters)
    }

    @Test fun departureWithdrawnAfterPreparationCannotReachThePodWrite() {
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        accept(source, 1, meters = 80)
        assertNotNull(source.attach(100))
        val mirror = mirror()
        updateMirror(source, mirror, 100)
        val prepared = checkNotNull(mirror.commandAt(100))
        accept(source, 2, meters = -1, rerouting = true)
        // Deliberately do not replace the mirror: the dispatch-time source
        // check must reject a queued frame even before service collection runs.
        var sent = 0
        val writes = PodBenchWriteScope<PodCommand>(PodProfile.PARKED_DISPLAY)
        assertEquals(PodBenchWriteScope.Submission.DISPLAY_WITHDRAWN, writes.submit(
            prepared, prepared, PodCodec.encode(prepared, PodProfile.PARKED_DISPLAY), 200, 100,
            stillEligible = { mirror.commandAt(200) == prepared },
        ) { sent++; true })
        assertEquals(0, sent)
        assertNull(mirror.commandAt(200))
    }

    private fun mirror() = PodMirrorWriteState(7, "selected-test-pod",
        mayMirrorFollowing = { _, _ -> true }, mayMirror = { _, _ -> true })

    private fun updateMirror(source: EmbeddedMapsSource, mirror: PodMirrorWriteState, now: Long) {
        val snapshot = MapsPodGuidance(source.state, source.following)
        mirror.replace(7, snapshot.trip.guidance, snapshot.trip.deadlineMillis, now,
            following = snapshot.pairedFollowing?.maneuver,
            followingValidUntil = snapshot.trip.deadlineMillis,
            stillCurrent = { MapsPodGuidance(source.state, source.following) == snapshot })
    }

    private fun accept(source: EmbeddedMapsSource, sequence: Long, meters: Int, rerouting: Boolean = false) {
        val now = sequence * 100
        val current = if (rerouting) "null" else
            """{"index":0,"drawable":"ic_depart","mirrored":false,"type":"1","side":"3","subtype":"0","drivingSide":"1"}"""
        val following = if (rerouting) "null" else
            """{"index":1,"drawable":"ic_turn_right","mirrored":false,"type":"3","side":"2","subtype":"2","drivingSide":"1"}"""
        val wire = """{"schema":1,"kind":"navigation","profile":"11.129.0103",
            "sourceSession":"parked-departure","sequence":$sequence,"sourceElapsedRealtimeNanos":${now * 1_000_000},
            "mode":2,"valid":${!rerouting && meters >= 0},"routeId":7,"routeGeneration":1,
            "metersToCurrent":$meters,"rerouting":$rerouting,"newRouteRequested":false,
            "destinationReached":false,"completed":false,"onRoute":false,"locationPending":false,
            "nativeGuidanceVisible":${!rerouting},"current":$current,"following":$following}"""
        source.accept(checkNotNull(EmbeddedMapsSnapshotParser.parse(wire)), now, now)
    }
}
