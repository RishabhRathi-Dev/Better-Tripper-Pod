package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripState

/** One publication for the physical display owner; never combine separate current/next flows. */
internal data class MapsPodGuidance(
    val trip: MapsTripState,
    val following: EmbeddedFollowing? = null,
) {
    /** The secondary cue must belong to the same original-age boundary as the main cue. */
    val pairedFollowing: EmbeddedFollowing? get() = following?.takeIf {
        trip.generation != null && trip.guidance != null &&
            it.observedAtMillis >= 0 && it.observedAtMillis <= Long.MAX_VALUE - MAX_AGE_MILLIS &&
            trip.deadlineMillis == it.observedAtMillis + MAX_AGE_MILLIS
    }

    companion object { const val MAX_AGE_MILLIS = 30_000L }
}
