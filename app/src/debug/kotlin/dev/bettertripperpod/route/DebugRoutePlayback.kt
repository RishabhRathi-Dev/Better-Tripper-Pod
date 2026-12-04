package dev.bettertripperpod.route

import dev.bettertripperpod.core.maps.GuidanceParser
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
)

internal data class DebugRouteFrame(
    val step: DebugRouteStep,
    val stepNumber: Int,
    val stepCount: Int,
    val stepStartMillis: Long,
    val elapsedMillis: Long,
    val finished: Boolean,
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
            Maneuver.STRAIGHT, "420 m", "4.6 km",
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
        ),
        stage(
            "Delayed old update", "An update from the removed source arrives late. Its cue stays cleared.", 5,
            reason = GuidanceUnavailableReason.STALE,
        ),
        guidance(
            "Replacement notification", "The replacement source has a fresh cue for the same synthetic trip.", 6,
            Maneuver.LEFT, "160 m", "2.9 km", source = "B",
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
            source = "B",
        ),
        guidance(
            "Resume trip 1", "The next leg continues under the same attachment.", 7,
            Maneuver.STRAIGHT, "240 m", "1.2 km", source = "B",
        ),
        guidance(
            "Final arrival", "Check the destination cue as trip 1 reaches its final stop.", 5,
            Maneuver.DESTINATION, "0 m", "0 m", source = "B",
        ),
        stage(
            "Trip 1 ended", "The first attachment and its current cue are cleared.", 5,
            tripNumber = null, source = null,
        ),
        guidance(
            "Attach to trip 2", "A separate explicit attachment establishes a new source.", 6,
            Maneuver.RIGHT, "220 m", "3.1 km", tripNumber = 2, source = "C",
        ),
        stage(
            "Trip 2 cancelled", "Cancellation clears the attachment and the current cue.", 5,
            tripNumber = null, source = null,
        ),
    )

    val durationMillis: Long = steps.sumOf { it.durationMillis }

    fun frameAt(elapsedMillis: Long): DebugRouteFrame {
        val elapsed = elapsedMillis.coerceIn(0, durationMillis)
        var index = 0
        var stepStart = 0L
        while (index < steps.lastIndex && elapsed >= stepStart + steps[index].durationMillis) {
            stepStart += steps[index].durationMillis
            index++
        }
        return DebugRouteFrame(steps[index], index + 1, steps.size, stepStart, elapsed, elapsed == durationMillis)
    }

    private fun stage(
        title: String,
        detail: String,
        seconds: Long,
        tripNumber: Int? = 1,
        source: String? = "A",
        reason: GuidanceUnavailableReason? = null,
    ): DebugRouteStep = DebugRouteStep(
        title = title,
        detail = detail,
        durationMillis = seconds * 1_000,
        tripNumber = tripNumber,
        source = source,
        reading = reason?.let { GuidanceReading.Unavailable(it) },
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
    ): DebugRouteStep = DebugRouteStep(
        title = title,
        detail = detail,
        durationMillis = seconds * 1_000,
        tripNumber = tripNumber,
        source = source,
        stepDistance = stepDistance,
        tripDistance = tripDistance,
        reading = GuidanceParser.parse(maneuver, stepDistance, Locale.US),
    )
}
