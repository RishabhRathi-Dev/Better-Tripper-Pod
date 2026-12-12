package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason

data class MapsTripCandidate(
    val sourceKey: String,
    val reading: GuidanceReading,
    /** Monotonic receipt time, or null when the active notification's age is uncertain. */
    val receivedAtMillis: Long?,
    val tripToken: MapsTripToken? = null,
)

/** An opaque trip identifier from a verified profile. A notification key is a source identifier. */
@JvmInline
value class MapsTripToken(private val value: String) {
    init {
        require(value.length in 1..128 && value.isNotBlank() && value.none(Char::isISOControl))
    }

    override fun toString(): String = "MapsTripToken"
}

sealed interface MapsTripObservation {
    data class Step(val reading: GuidanceReading, val tripToken: MapsTripToken? = null) : MapsTripObservation

    data class Lifecycle(val kind: MapsTripLifecycle, val tripToken: MapsTripToken) : MapsTripObservation
}

enum class MapsTripLifecycle {
    INTERMEDIATE_STOP,
    FINAL_ARRIVAL,
    CANCELLED,
}

enum class MapsTripPhase {
    IDLE,
    LISTENER_UNAVAILABLE,
    NO_ACTIVE_TRIP,
    AMBIGUOUS_SOURCE,
    UNREADABLE_SOURCE,
    WAITING_FOR_FRESH_GUIDANCE,
    GUIDING,
    RECOVERING,
    PAUSED_AT_STOP,
    TRIP_ENDED,
    REATTACH_REQUIRED,
}

data class MapsTripState(
    val phase: MapsTripPhase = MapsTripPhase.IDLE,
    val generation: Long? = null,
    val guidance: Guidance? = null,
    val unavailableReason: GuidanceUnavailableReason? = null,
    val deadlineMillis: Long? = null,
)

/** Call from one serialized owner with monotonic times in the same clock domain. */
class MapsTripSession(
    private val maxGuidanceAgeMillis: Long = 30_000,
    private val recoveryWindowMillis: Long = 10_000,
) {
    init {
        require(maxGuidanceAgeMillis > 0)
        require(recoveryWindowMillis > 0)
    }

    var state = MapsTripState()
        private set

    private var nextGeneration = 0L
    private var source: ArmedSource? = null

    /** Candidates identify active navigation sources independently of readable guidance. */
    fun attach(candidates: List<MapsTripCandidate>?, nowMillis: Long): Long? {
        if (source != null) return null
        val failure = when {
            candidates == null -> MapsTripPhase.LISTENER_UNAVAILABLE
            candidates.isEmpty() -> MapsTripPhase.NO_ACTIVE_TRIP
            candidates.size != 1 -> MapsTripPhase.AMBIGUOUS_SOURCE
            else -> null
        }
        if (failure != null) {
            clear(failure)
            return null
        }

        val candidate = checkNotNull(candidates).single()
        if (candidate.sourceKey.isBlank() || candidate.sourceKey.length > 512) {
            clear(MapsTripPhase.UNREADABLE_SOURCE, GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
            return null
        }

        val generation = ++nextGeneration
        source = ArmedSource(candidate.sourceKey, nowMillis, candidate.tripToken)
        val receivedAtMillis = candidate.receivedAtMillis
        when (val reading = candidate.reading) {
            is GuidanceReading.Available -> {
                if (receivedAtMillis != null && isFresh(receivedAtMillis, nowMillis)) {
                    state = guiding(generation, reading.guidance, receivedAtMillis)
                } else {
                    waitForGuidance(generation, GuidanceUnavailableReason.STALE)
                }
            }
            is GuidanceReading.Unavailable -> waitForGuidance(generation, reading.reason)
        }
        return generation
    }

    /**
     * Accepts classified input from a notification profile. A lifecycle event must carry the token
     * recorded at attach. A matching token also permits a fresh step from a replacement source.
     */
    fun observe(
        generation: Long,
        captureOrder: Long,
        sourceKey: String,
        observation: MapsTripObservation,
        receivedAtMillis: Long,
        nowMillis: Long,
        observedAtMillis: Long = receivedAtMillis,
    ) {
        advanceTime(nowMillis)
        val armed = source ?: return
        if (generation != state.generation || captureOrder <= armed.lastCaptureOrder) return
        val earliestObservation = maxOf(armed.lastObservedAtMillis, armed.continuationAfterMillis ?: armed.attachedAtMillis)
        if (receivedAtMillis !in armed.attachedAtMillis..nowMillis ||
            observedAtMillis !in earliestObservation..receivedAtMillis
        ) return

        when (observation) {
            is MapsTripObservation.Step -> {
                val sameTrip = armed.tripToken != null && armed.tripToken == observation.tripToken
                val freshFromTrackedSource = sourceKey == armed.key && isFresh(observedAtMillis, nowMillis)
                if (armed.tripToken != null && observation.tripToken != null && !sameTrip) {
                    if (freshFromTrackedSource) {
                        clear(MapsTripPhase.REATTACH_REQUIRED, GuidanceUnavailableReason.SOURCE_LOST)
                    }
                    return
                }
                if (state.phase == MapsTripPhase.PAUSED_AT_STOP && !sameTrip &&
                    freshFromTrackedSource && observation.reading is GuidanceReading.Available
                ) {
                    armed.lastCaptureOrder = captureOrder
                    armed.lastObservedAtMillis = observedAtMillis
                    recover(generation, GuidanceUnavailableReason.SOURCE_LOST, receivedAtMillis)
                    advanceTime(nowMillis)
                    return
                }
                update(
                    generation, captureOrder, sourceKey, observation.reading,
                    receivedAtMillis, nowMillis, sameTrip, observedAtMillis,
                )
            }
            is MapsTripObservation.Lifecycle -> {
                if (armed.tripToken != observation.tripToken || !isFresh(observedAtMillis, nowMillis)) return
                armed.lastCaptureOrder = captureOrder
                armed.lastObservedAtMillis = observedAtMillis
                when (observation.kind) {
                    MapsTripLifecycle.INTERMEDIATE_STOP -> pause(armed, generation, receivedAtMillis)
                    MapsTripLifecycle.FINAL_ARRIVAL, MapsTripLifecycle.CANCELLED -> clear(MapsTripPhase.TRIP_ENDED)
                }
            }
        }
    }

    /**
     * sameTripVerified comes from profile evidence of continuity across a source interruption.
     * observedAtMillis can precede callback receipt when the source supplies a publication time.
     * sourceActive is reserved for an authoritative in-process navigation lifecycle. It keeps
     * an unreadable active trip attached without extending the lifetime of any display cue.
     */
    fun update(
        generation: Long,
        captureOrder: Long,
        sourceKey: String,
        reading: GuidanceReading,
        receivedAtMillis: Long,
        nowMillis: Long,
        sameTripVerified: Boolean = false,
        observedAtMillis: Long = receivedAtMillis,
        sourceActive: Boolean = false,
    ) {
        advanceTime(nowMillis)
        val armed = source ?: return
        if (receivedAtMillis !in armed.attachedAtMillis..nowMillis || observedAtMillis !in 0..receivedAtMillis) return
        val matchesSource = sourceKey == armed.key
        if (!matchesSource && !sameTripVerified) return
        if (!acceptOrder(armed, generation, captureOrder)) return
        val fresh = isFresh(observedAtMillis, nowMillis)
        val continuationAfter = armed.continuationAfterMillis
        if ((!matchesSource || continuationAfter != null) &&
            (!sameTripVerified || reading !is GuidanceReading.Available ||
                !fresh || observedAtMillis < (continuationAfter ?: armed.attachedAtMillis))
        ) return

        armed.key = sourceKey
        armed.continuationAfterMillis = null
        armed.lastObservedAtMillis = maxOf(armed.lastObservedAtMillis, observedAtMillis)
        when (reading) {
            is GuidanceReading.Unavailable -> {
                if (sourceActive && matchesSource && fresh || state.phase == MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE ||
                    state.phase == MapsTripPhase.GUIDING && reading.reason != GuidanceUnavailableReason.REROUTING &&
                    reading.reason != GuidanceUnavailableReason.SOURCE_LOST
                ) {
                    waitForGuidance(generation, reading.reason)
                } else {
                    recover(generation, reading.reason, receivedAtMillis)
                }
            }
            is GuidanceReading.Available -> {
                if (fresh) {
                    state = guiding(generation, reading.guidance, observedAtMillis)
                } else if (state.phase != MapsTripPhase.RECOVERING) {
                    waitForGuidance(generation, GuidanceUnavailableReason.STALE)
                }
            }
        }
        advanceTime(nowMillis)
    }

    fun remove(generation: Long, captureOrder: Long, sourceKey: String, nowMillis: Long) {
        advanceTime(nowMillis)
        val armed = source ?: return
        if (armed.key != sourceKey || !acceptOrder(armed, generation, captureOrder)) return
        armed.continuationAfterMillis = nowMillis
        if (state.phase != MapsTripPhase.PAUSED_AT_STOP) {
            recover(generation, GuidanceUnavailableReason.SOURCE_LOST, nowMillis)
        }
    }

    fun disconnect(generation: Long, captureOrder: Long, nowMillis: Long) {
        advanceTime(nowMillis)
        val armed = source ?: return
        if (!acceptOrder(armed, generation, captureOrder)) return
        armed.continuationAfterMillis = nowMillis
        recover(generation, GuidanceUnavailableReason.SOURCE_LOST, nowMillis)
    }

    /** Only a verified intermediate stop may keep an attachment open without a deadline. */
    fun pauseAtVerifiedStop(generation: Long, captureOrder: Long, sourceKey: String, nowMillis: Long) {
        advanceTime(nowMillis)
        val armed = source ?: return
        if (armed.key != sourceKey || !acceptOrder(armed, generation, captureOrder)) return
        if (armed.continuationAfterMillis != null && state.phase != MapsTripPhase.PAUSED_AT_STOP) return
        pause(armed, generation, nowMillis)
    }

    /** This event requires a verified end for the tracked trip. Removal has its own event. */
    fun end(generation: Long, captureOrder: Long, sourceKey: String) {
        val armed = source ?: return
        if (armed.key != sourceKey || !acceptOrder(armed, generation, captureOrder)) return
        clear(MapsTripPhase.TRIP_ENDED)
    }

    fun advanceTime(nowMillis: Long) {
        val deadlineMillis = state.deadlineMillis ?: return
        if (nowMillis < deadlineMillis) return
        if (state.phase == MapsTripPhase.GUIDING) {
            waitForGuidance(checkNotNull(state.generation), GuidanceUnavailableReason.STALE)
            return
        }
        clear(MapsTripPhase.REATTACH_REQUIRED, state.unavailableReason)
    }

    fun stop() {
        clear(MapsTripPhase.IDLE)
    }

    private fun clear(phase: MapsTripPhase, reason: GuidanceUnavailableReason? = null) {
        source = null
        state = MapsTripState(phase = phase, unavailableReason = reason)
    }

    private fun pause(armed: ArmedSource, generation: Long, receivedAtMillis: Long) {
        armed.continuationAfterMillis = receivedAtMillis
        state = MapsTripState(phase = MapsTripPhase.PAUSED_AT_STOP, generation = generation)
    }

    private fun acceptOrder(armed: ArmedSource, generation: Long, captureOrder: Long): Boolean {
        if (generation != state.generation || captureOrder <= armed.lastCaptureOrder) return false
        armed.lastCaptureOrder = captureOrder
        return true
    }

    private fun isFresh(receivedAtMillis: Long, nowMillis: Long): Boolean =
        receivedAtMillis in 0..nowMillis && nowMillis < deadlineAfter(receivedAtMillis, maxGuidanceAgeMillis)

    private fun guiding(generation: Long, guidance: Guidance, receivedAtMillis: Long): MapsTripState =
        MapsTripState(
            phase = MapsTripPhase.GUIDING,
            generation = generation,
            guidance = guidance,
            deadlineMillis = deadlineAfter(receivedAtMillis, maxGuidanceAgeMillis),
        )

    private fun waitForGuidance(generation: Long, reason: GuidanceUnavailableReason) {
        state = MapsTripState(
            phase = MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE,
            generation = generation,
            unavailableReason = reason,
        )
    }

    private fun recover(generation: Long, reason: GuidanceUnavailableReason, lostAtMillis: Long) {
        val previousDeadline = state.deadlineMillis.takeIf { state.phase == MapsTripPhase.RECOVERING }
        val recoveryDeadline = deadlineAfter(lostAtMillis, recoveryWindowMillis)
        state = MapsTripState(
            phase = MapsTripPhase.RECOVERING,
            generation = generation,
            unavailableReason = reason,
            deadlineMillis = minOf(previousDeadline ?: recoveryDeadline, recoveryDeadline),
        )
    }

    private fun deadlineAfter(startMillis: Long, durationMillis: Long): Long =
        startMillis.coerceAtMost(Long.MAX_VALUE - durationMillis) + durationMillis

    private class ArmedSource(var key: String, val attachedAtMillis: Long, val tripToken: MapsTripToken?) {
        var lastCaptureOrder = Long.MIN_VALUE
        var lastObservedAtMillis = attachedAtMillis
        var continuationAfterMillis: Long? = null
    }
}
