package dev.bettertripperpod.route

import dev.bettertripperpod.core.maps.GuidanceParser
import dev.bettertripperpod.core.maps.MapsTripCandidate
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.maps.MapsTripState
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import java.util.Locale

internal data class DebugRouteStep(
    val title: String,
    val detail: String,
    val durationMillis: Long,
    val tripNumber: Int?,
    val source: String?,
    val stepDistance: String? = null,
    val tripDistance: String? = null,
    val reading: GuidanceReading? = null,
    val event: RouteFixtureEvent = RouteFixtureEvent.UPDATE,
)

internal enum class RouteFixtureEvent { UPDATE, ATTACH, REMOVE, DELAYED, CONTINUE, PAUSE, END, STOP }

internal data class DebugRouteFrame(
    val step: DebugRouteStep,
    val stepNumber: Int,
    val stepCount: Int,
    val stepStartMillis: Long,
    val elapsedMillis: Long,
    val finished: Boolean,
    val mirror: MapsTripState,
)

/** A scripted local reference run. It uses only synthetic fixtures and the real Kotlin parser. */
internal object DebugRoutePlayback {
    val steps: List<DebugRouteStep> = listOf(
        stage(
            "Route preview", "The synthetic Maps trip is ready to start.", 4,
            tripNumber = null, source = null,
        ),
        guidance(
            "Attach to trip 1", "Check the step distance against the separate remaining trip distance.", 6,
            Maneuver.STRAIGHT, "420 m", "4.6 km", event = RouteFixtureEvent.ATTACH,
        ),
        guidance(
            "Steady leg", "Lock the screen briefly here to check how the playback clock behaves on return.", 14,
            Maneuver.STRAIGHT, "420 m", "4.6 km",
        ),
        guidance(
            "Straight countdown", "The same arrow now has a shorter distance to the turn.", 6,
            Maneuver.STRAIGHT, "260 m", "4.4 km",
        ),
        guidance(
            "Left turn", "Compare the left cue and current step distance.", 6,
            Maneuver.LEFT, "85 m", "4.2 km",
        ),
        guidance(
            "Right turn", "This step uses feet. The Kotlin parser converts it to metres.", 6,
            Maneuver.RIGHT, "350 ft", "3.8 km",
        ),
        stage(
            "Wrong turn", "The synthetic route goes off course at the junction. Clear the current cue.", 5,
            reason = GuidanceUnavailableReason.REROUTING,
        ),
        stage(
            "Rerouting", "Wait for a fresh step while Maps recalculates.", 6,
            reason = GuidanceUnavailableReason.REROUTING,
        ),
        stage(
            "Notification removed", "The current guidance source drops during recalculation.", 5,
            source = null, reason = GuidanceUnavailableReason.SOURCE_LOST,
            event = RouteFixtureEvent.REMOVE,
        ),
        stage(
            "Delayed old update", "An update from the removed source arrives late. Its cue stays cleared.", 5,
            reason = GuidanceUnavailableReason.STALE, event = RouteFixtureEvent.DELAYED,
        ),
        guidance(
            "Replacement notification", "The replacement source has a fresh cue for the same synthetic trip.", 6,
            Maneuver.LEFT, "160 m", "2.9 km", source = "B", event = RouteFixtureEvent.CONTINUE,
        ),
        stage(
            "Unsupported layout", "The layout changes and the probe reports guidance unavailable.", 5,
            source = "B", reason = GuidanceUnavailableReason.UNSUPPORTED_LAYOUT,
        ),
        guidance(
            "Step distance missing", "The fixture still has its remaining trip distance.", 5,
            Maneuver.LEFT, null, "2.1 km", source = "B",
        ),
        guidance(
            "Malformed distance", "The parser rejects the malformed step token.", 5,
            Maneuver.LEFT, "1,,2 km", "2.0 km", source = "B",
        ),
        guidance(
            "Unsupported maneuver", "A verified step distance arrives with an unrecognized arrow.", 5,
            null, "120 m", "1.9 km", source = "B",
        ),
        stage(
            "Intermediate stop", "Trip 1 pauses at a stop and waits for the next leg.", 9,
            source = "B", event = RouteFixtureEvent.PAUSE,
        ),
        guidance(
            "Resume trip 1", "The next leg continues under the same attachment.", 7,
            Maneuver.STRAIGHT, "240 m", "1.2 km", source = "B", event = RouteFixtureEvent.CONTINUE,
        ),
        stage(
            "Second intermediate stop", "The same attachment waits through a longer stop with the display cleared.", 27,
            source = "B", event = RouteFixtureEvent.PAUSE,
        ),
        guidance(
            "Resume final leg", "Verified continuity permits a replacement source on the final leg.", 7,
            Maneuver.RIGHT, "85 m", "0.5 km", source = "C", event = RouteFixtureEvent.CONTINUE,
        ),
        guidance(
            "Final arrival", "Check the destination cue as trip 1 reaches its final stop.", 5,
            Maneuver.DESTINATION, "0 m", "0 m", source = "C",
        ),
        stage(
            "Trip 1 ended", "The first attachment and its current cue are cleared.", 5,
            tripNumber = null, source = null, event = RouteFixtureEvent.END,
        ),
        guidance(
            "Attach to trip 2", "A separate explicit attachment establishes a new source.", 6,
            Maneuver.RIGHT, "220 m", "3.1 km", tripNumber = 2, source = "C", event = RouteFixtureEvent.ATTACH,
        ),
        stage(
            "Trip 2 cancelled", "Cancellation clears the attachment and the current cue.", 5,
            tripNumber = null, source = null, event = RouteFixtureEvent.STOP,
        ),
    )

    val durationMillis: Long = steps.sumOf { it.durationMillis }
    private val mirrors = simulateAttachment()

    fun frameAt(elapsedMillis: Long): DebugRouteFrame {
        val elapsed = elapsedMillis.coerceIn(0, durationMillis)
        var index = 0
        var stepStart = 0L
        while (index < steps.lastIndex && elapsed >= stepStart + steps[index].durationMillis) {
            stepStart += steps[index].durationMillis
            index++
        }
        return DebugRouteFrame(
            steps[index], index + 1, steps.size, stepStart, elapsed, elapsed == durationMillis, mirrors[index],
        )
    }

    private fun simulateAttachment(): List<MapsTripState> {
        // The fixture's reroute spans several scripted observations before continuity is supplied.
        val session = MapsTripSession(recoveryWindowMillis = 25_000)
        var time = 0L
        var trackedKey: String? = null
        return steps.mapIndexed { index, step ->
            session.advanceTime(time)
            val order = index.toLong() + 1
            val source = step.source
            val reading = step.reading
            val generation = session.state.generation
            when (step.event) {
                RouteFixtureEvent.ATTACH -> {
                    val candidate = MapsTripCandidate(checkNotNull(source), checkNotNull(reading), time)
                    session.attach(listOf(candidate), time)
                    trackedKey = source
                }
                RouteFixtureEvent.UPDATE -> if (generation != null && source != null && reading != null) {
                    session.update(generation, order, source, reading, time, time)
                }
                RouteFixtureEvent.REMOVE -> session.remove(checkNotNull(generation), order, checkNotNull(trackedKey), time)
                RouteFixtureEvent.DELAYED -> session.update(
                    checkNotNull(generation), order - 2, checkNotNull(trackedKey), checkNotNull(reading), time, time,
                )
                RouteFixtureEvent.CONTINUE -> {
                    session.update(
                        checkNotNull(generation), order, checkNotNull(source), checkNotNull(reading), time, time,
                        sameTripVerified = true,
                    )
                    trackedKey = source
                }
                RouteFixtureEvent.PAUSE ->
                    session.pauseAtVerifiedStop(checkNotNull(generation), order, checkNotNull(trackedKey), time)
                RouteFixtureEvent.END -> session.end(checkNotNull(generation), order, checkNotNull(trackedKey))
                RouteFixtureEvent.STOP -> session.stop()
            }
            time += step.durationMillis
            session.state
        }
    }

    private fun stage(
        title: String,
        detail: String,
        seconds: Long,
        tripNumber: Int? = 1,
        source: String? = "A",
        reason: GuidanceUnavailableReason? = null,
        event: RouteFixtureEvent = RouteFixtureEvent.UPDATE,
    ): DebugRouteStep = DebugRouteStep(
        title = title,
        detail = detail,
        durationMillis = seconds * 1_000,
        tripNumber = tripNumber,
        source = source,
        reading = reason?.let { GuidanceReading.Unavailable(it) },
        event = event,
    )

    private fun guidance(
        title: String,
        detail: String,
        seconds: Long,
        maneuver: Maneuver?,
        stepDistance: String?,
        tripDistance: String,
        tripNumber: Int = 1,
        source: String = "A",
        event: RouteFixtureEvent = RouteFixtureEvent.UPDATE,
    ): DebugRouteStep = DebugRouteStep(
        title = title,
        detail = detail,
        durationMillis = seconds * 1_000,
        tripNumber = tripNumber,
        source = source,
        stepDistance = stepDistance,
        tripDistance = tripDistance,
        reading = GuidanceParser.parse(maneuver, stepDistance, Locale.US),
        event = event,
    )
}
