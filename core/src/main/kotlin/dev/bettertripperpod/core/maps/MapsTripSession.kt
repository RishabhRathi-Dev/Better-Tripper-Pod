package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason

data class MapsTripCandidate(
    val sourceKey: String,
    val reading: GuidanceReading,
    /** Monotonic receipt time, or null when the active notification's age is uncertain. */
    val receivedAtMillis: Long?,
)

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

    /** Candidates are recognized navigation notifications for the current user and Maps profile. */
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
        val guidance = when (val reading = candidate.reading) {
            is GuidanceReading.Available -> reading.guidance
            is GuidanceReading.Unavailable -> {
                clear(MapsTripPhase.UNREADABLE_SOURCE, reading.reason)
                return null
            }
        }

        val generation = ++nextGeneration
        source = ArmedSource(candidate.sourceKey, nowMillis)
        val receivedAtMillis = candidate.receivedAtMillis
        state = if (receivedAtMillis != null && isFresh(receivedAtMillis, nowMillis)) {
            guiding(generation, guidance, receivedAtMillis)
        } else {
            MapsTripState(
                phase = MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE,
                generation = generation,
                deadlineMillis = deadlineAfter(nowMillis, maxGuidanceAgeMillis),
            )
        }
        return generation
    }

    /**
     * sameTripVerified comes from profile evidence of continuity across a source interruption.
     * observedAtMillis can precede callback receipt when the source supplies a publication time.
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
            (!sameTripVerified || !fresh || observedAtMillis < (continuationAfter ?: armed.attachedAtMillis))
        ) return
        if (state.phase == MapsTripPhase.PAUSED_AT_STOP && reading !is GuidanceReading.Available) return

        armed.key = sourceKey
        armed.continuationAfterMillis = null
        when (reading) {
            is GuidanceReading.Unavailable -> recover(generation, reading.reason, receivedAtMillis)
            is GuidanceReading.Available -> {
                if (fresh) {
                    state = guiding(generation, reading.guidance, observedAtMillis)
                } else {
                    val expiredAtMillis = deadlineAfter(observedAtMillis, maxGuidanceAgeMillis)
                    recover(generation, GuidanceUnavailableReason.STALE, expiredAtMillis)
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
        armed.continuationAfterMillis = nowMillis
        state = MapsTripState(phase = MapsTripPhase.PAUSED_AT_STOP, generation = generation)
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
            recover(checkNotNull(state.generation), GuidanceUnavailableReason.STALE, deadlineMillis)
            if (nowMillis < checkNotNull(state.deadlineMillis)) return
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

    private class ArmedSource(var key: String, val attachedAtMillis: Long) {
        var lastCaptureOrder = Long.MIN_VALUE
        var continuationAfterMillis: Long? = null
    }
}
