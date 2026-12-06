package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.maps.MapsTripSession
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason

/** A review never grants approval or continuity. Returns true when the owner must publish withdrawal. */
internal fun applyReviewedMapsSnapshot(
    session: MapsTripSession,
    trackedSource: String?,
    reviewedSource: String,
    stamp: MapsPostClock.Stamp,
    now: Long,
    clearPending: () -> Unit,
    nextCaptureOrder: () -> Long,
    enqueue: (generation: Long, captureOrder: Long, observedAt: Long) -> Unit,
): Boolean {
    val state = session.state
    val generation = state.generation ?: return false
    if (stamp.obsolete || trackedSource != reviewedSource ||
        state.phase !in setOf(MapsTripPhase.GUIDING, MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE)
    ) return false
    clearPending()
    val order = nextCaptureOrder()
    val observedAt = stamp.observedAtMillis
    if (freshMapsObservation(observedAt, now)) {
        enqueue(generation, order, checkNotNull(observedAt))
        return false
    }
    session.update(
        generation, order, reviewedSource, GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE), now, now,
    )
    return true
}

internal fun currentMapsCapture(
    generation: Long,
    captureOrder: Long,
    source: String,
    currentGeneration: Long?,
    currentOrder: Long,
    currentSource: String?,
): Boolean = generation == currentGeneration && captureOrder == currentOrder && source == currentSource
