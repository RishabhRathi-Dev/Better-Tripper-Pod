package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MapsTripObservationTest {
    private val first = GuidanceReading.Available(Guidance(Maneuver.RIGHT, 30))
    private val next = GuidanceReading.Available(Guidance(Maneuver.LEFT, 167))
    private val last = GuidanceReading.Available(Guidance(Maneuver.RIGHT, 40))
    private val trip = MapsTripToken("synthetic-trip-a")
    private val separateTrip = MapsTripToken("synthetic-trip-b")

    @Test
    fun verifiedEventsCarryOneAttachmentThroughTwoStopsAndFinalArrival() {
        val session = MapsTripSession(maxGuidanceAgeMillis = 30, recoveryWindowMillis = 10)
        val generation = assertNotNull(session.attach(listOf(candidate(trip)), nowMillis = 100))

        session.observe(generation, 1, "stop-card", lifecycle(MapsTripLifecycle.INTERMEDIATE_STOP), 105, 105)
        assertEquals(MapsTripPhase.PAUSED_AT_STOP, session.state.phase)
        assertNull(session.state.guidance)
        session.remove(generation, 2, "navigation", 106)
        session.advanceTime(200)
        session.observe(generation, 3, "navigation", MapsTripObservation.Step(next), 201, 201)
        session.observe(generation, 4, "replacement", MapsTripObservation.Step(next, separateTrip), 202, 202)
        session.observe(generation, 5, "replacement", MapsTripObservation.Step(next, trip), 203, 203, observedAtMillis = 105)
        assertEquals(MapsTripPhase.RECOVERING, session.state.phase)
        assertNull(session.state.guidance)

        session.observe(generation, 6, "replacement", MapsTripObservation.Step(next, trip), 204, 204)
        assertEquals(generation, session.state.generation)
        assertEquals(next.guidance, session.state.guidance)

        session.remove(generation, 7, "replacement", 209)
        session.observe(generation, 8, "stop-card", lifecycle(MapsTripLifecycle.INTERMEDIATE_STOP), 210, 210)
        assertEquals(MapsTripPhase.PAUSED_AT_STOP, session.state.phase)
        assertNull(session.state.guidance)
        session.observe(generation, 9, "replacement", MapsTripObservation.Step(last, trip), 301, 301)
        assertEquals(generation, session.state.generation)
        assertEquals(last.guidance, session.state.guidance)

        session.observe(generation, 10, "arrival-card", lifecycle(MapsTripLifecycle.FINAL_ARRIVAL), 305, 305)
        session.observe(generation, 11, "replacement", MapsTripObservation.Step(first, separateTrip), 306, 306)
        assertEquals(MapsTripPhase.TRIP_ENDED, session.state.phase)
        assertNull(session.state.generation)
        assertNull(session.state.guidance)
    }

    @Test
    fun unknownStaleAndOutOfOrderLifecycleEventsDoNotChangeTheTrip() {
        val session = MapsTripSession(maxGuidanceAgeMillis = 30, recoveryWindowMillis = 10)
        val generation = assertNotNull(session.attach(listOf(candidate(trip)), nowMillis = 100))
        session.observe(generation, 2, "navigation", MapsTripObservation.Step(next, trip), 112, 112)

        session.observe(generation, 1, "cancel", lifecycle(MapsTripLifecycle.CANCELLED), 113, 113)
        session.observe(
            generation, 3, "cancel",
            MapsTripObservation.Lifecycle(MapsTripLifecycle.CANCELLED, separateTrip), 114, 114,
        )
        session.observe(generation, 4, "cancel", lifecycle(MapsTripLifecycle.CANCELLED), 115, 115, observedAtMillis = 111)
        assertEquals(next.guidance, session.state.guidance)

        session.observe(generation, 5, "cancel", lifecycle(MapsTripLifecycle.CANCELLED), 116, 116)
        assertEquals(MapsTripPhase.TRIP_ENDED, session.state.phase)
        assertNull(session.state.guidance)
    }

    @Test
    fun aReusedSourceWithADifferentVerifiedTripClearsInsteadOfSwitchingTrips() {
        val session = MapsTripSession()
        val generation = assertNotNull(session.attach(listOf(candidate(trip)), nowMillis = 100))
        session.observe(generation, 1, "navigation", MapsTripObservation.Step(next, separateTrip), 101, 101)

        assertEquals(MapsTripPhase.REATTACH_REQUIRED, session.state.phase)
        assertEquals(GuidanceUnavailableReason.SOURCE_LOST, session.state.unavailableReason)
        assertNull(session.state.generation)
        assertNull(session.state.guidance)
    }

    @Test
    fun anAmbiguousRereadAfterAVerifiedStopHasABoundedRecoveryWindow() {
        val session = MapsTripSession(maxGuidanceAgeMillis = 30, recoveryWindowMillis = 10)
        val generation = assertNotNull(session.attach(listOf(candidate(trip)), nowMillis = 100))
        session.observe(generation, 1, "stop-card", lifecycle(MapsTripLifecycle.INTERMEDIATE_STOP), 105, 105)
        session.remove(generation, 2, "navigation", 106)
        session.advanceTime(200)
        assertEquals(MapsTripPhase.PAUSED_AT_STOP, session.state.phase)

        session.observe(generation, 3, "navigation", MapsTripObservation.Step(next), 205, 205)
        session.observe(generation, 4, "navigation", MapsTripObservation.Step(next), 210, 210)
        assertEquals(215L, session.state.deadlineMillis)
        assertNull(session.state.guidance)
        session.observe(generation, 5, "replacement", MapsTripObservation.Step(next, trip), 215, 215)
        assertEquals(MapsTripPhase.REATTACH_REQUIRED, session.state.phase)
        assertNull(session.state.generation)
    }

    @Test
    fun capturedEmulatorCallbacksCannotEstablishContinuityWithoutTripEvidence() {
        val captures = checkNotNull(javaClass.getResourceAsStream("/maps/emulator-trip-callbacks.tsv")).bufferedReader()
            .useLines { lines ->
                lines.filter { it.isNotBlank() && !it.startsWith('#') }.map { line ->
                    val (checkpoint, order, elapsed, kind, source) = line.split('\t')
                    Capture(checkpoint, order.toLong(), elapsed.toLong(), kind, source)
                }.groupBy { it.checkpoint }
            }
        assertEquals(setOf("continue-first", "continue-second", "done-and-new-trip", "cancel-at-stop"), captures.keys)
        for ((checkpoint, events) in captures) {
            val session = MapsTripSession()
            val start = events.first().elapsedMillis - 1
            // Use readable synthetic guidance so the fixture isolates the captured source transitions.
            val generation = assertNotNull(
                session.attach(listOf(candidate(receivedAtMillis = start)), nowMillis = start),
            )
            for (event in events) {
                if (event.kind == "remove") {
                    session.remove(generation, event.order, event.source, event.elapsedMillis)
                } else {
                    session.observe(
                        generation, event.order, event.source, MapsTripObservation.Step(next),
                        event.elapsedMillis, event.elapsedMillis,
                    )
                }
            }
            assertNull(session.state.guidance, checkpoint)
            session.advanceTime(events.last().elapsedMillis + 10_000)
            assertEquals(MapsTripPhase.REATTACH_REQUIRED, session.state.phase, checkpoint)
            assertNull(session.state.generation, checkpoint)
        }
    }

    private fun candidate(token: MapsTripToken? = null, receivedAtMillis: Long = 99) =
        MapsTripCandidate("navigation", first, receivedAtMillis, token)

    private fun lifecycle(kind: MapsTripLifecycle) = MapsTripObservation.Lifecycle(kind, trip)

    private data class Capture(
        val checkpoint: String,
        val order: Long,
        val elapsedMillis: Long,
        val kind: String,
        val source: String,
    )
}
