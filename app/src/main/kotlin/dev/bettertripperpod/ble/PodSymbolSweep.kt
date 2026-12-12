package dev.bettertripperpod.ble

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCommand

/** Parked display exercise only. A completed Android write never certifies rendering. */
internal class PodSymbolSweep {
    enum class Slot { CURRENT, FOLLOWING, COMPASS }
    enum class Phase { RUNNING, COMPLETED, STOPPED }
    enum class WriteOutcome { NOT_ATTEMPTED, SUBMITTED, COMPLETED, FAILED, INTERRUPTED }
    enum class VisualOutcome { NOT_REVIEWED, MISSING_OR_WRONG }
    enum class StopReason {
        USER_STOPPED, LEFT_BENCH, LINK_LOST, WRITE_FAILED, DEADLINE_EXCEEDED, CONNECTION_CHANGED, CLOCK_INVALID,
    }

    /** Reference identity prevents a prior run/connection's callback from matching a new case. */
    class Token internal constructor(val runId: Long, val sampleIndex: Int)

    data class Sample(
        val index: Int,
        val slot: Slot,
        val maneuver: Maneuver?,
        val sector: CompassSector?,
        val command: PodCommand.Display,
    )

    data class Result(
        val sample: Sample,
        val token: Token,
        val writeOutcome: WriteOutcome = WriteOutcome.NOT_ATTEMPTED,
        val visualOutcome: VisualOutcome = VisualOutcome.NOT_REVIEWED,
        val submittedAtMillis: Long? = null,
        val completedAtMillis: Long? = null,
    )

    data class State(
        val runId: Long,
        val appearance: PodAppearance,
        val phase: Phase,
        val results: List<Result>,
        val activeIndex: Int?,
        val startedAtMillis: Long,
        val endedAtMillis: Long? = null,
        val stopReason: StopReason? = null,
    ) {
        val active: Boolean get() = phase == Phase.RUNNING
        val current: Result? get() = if (active) activeIndex?.let(results::getOrNull) else null
        val nextAdvanceAtMillis: Long? get() = current?.completedAtMillis?.takeIf {
            it <= Long.MAX_VALUE - DWELL_MILLIS
        }?.plus(DWELL_MILLIS)
    }

    var state: State? = null
        private set
    private var nextRunId = 0L
    private var lastNowMillis = -1L

    /** Duplicate start taps leave an active run intact. Appearance is frozen for the whole run. */
    fun start(appearance: PodAppearance, nowMillis: Long): State {
        state?.takeIf { it.active }?.let { return it }
        require(nowMillis >= 0)
        check(nextRunId < Long.MAX_VALUE)
        val runId = ++nextRunId
        lastNowMillis = nowMillis
        return State(runId, appearance, Phase.RUNNING,
            samples(appearance).map { Result(it, Token(runId, it.index)) }, 0, nowMillis).also { state = it }
    }

    fun onWriteSubmitted(token: Token, nowMillis: Long): Boolean {
        val current = matching(token) ?: return false
        if (!acceptTime(nowMillis)) return false
        // Periodic refreshes retain the original completion and dwell deadline.
        if (current.writeOutcome != WriteOutcome.NOT_ATTEMPTED) return false
        replaceCurrent(current.copy(writeOutcome = WriteOutcome.SUBMITTED, submittedAtMillis = nowMillis))
        return true
    }

    fun onWriteCompleted(token: Token, nowMillis: Long): Boolean {
        val current = matching(token) ?: return false
        if (!acceptTime(nowMillis)) return false
        if (current.writeOutcome != WriteOutcome.SUBMITTED || current.completedAtMillis != null) return false
        replaceCurrent(current.copy(writeOutcome = WriteOutcome.COMPLETED, completedAtMillis = nowMillis))
        return true
    }

    /** Advances at most one case. The next case must receive its own matching completion. */
    fun tick(nowMillis: Long): Boolean {
        val before = state?.takeIf { it.active } ?: return false
        if (!acceptTime(nowMillis)) return state != before
        val completed = before.current?.completedAtMillis ?: return false
        if (nowMillis - completed < DWELL_MILLIS) return false
        val next = checkNotNull(before.activeIndex) + 1
        state = if (next < before.results.size) before.copy(activeIndex = next)
            else before.copy(phase = Phase.COMPLETED, activeIndex = null, endedAtMillis = nowMillis)
        return true
    }

    /** A transport rejection/failure ends this run; reconnect never resumes the old sample. */
    fun fail(token: Token, nowMillis: Long): Boolean {
        val current = matching(token) ?: return false
        if (!acceptTime(nowMillis)) return false
        replaceCurrent(current.copy(writeOutcome = WriteOutcome.FAILED))
        finish(StopReason.WRITE_FAILED, nowMillis)
        return true
    }

    fun stop(reason: StopReason, nowMillis: Long): Boolean {
        if (state?.active != true) return false
        if (!acceptTime(nowMillis)) return true
        finish(reason, nowMillis)
        return true
    }

    /** Captured UI tokens cannot mark a newer case after automatic advancement. */
    fun markFailed(token: Token): Boolean {
        val current = matching(token) ?: return false
        if (current.completedAtMillis == null || current.visualOutcome == VisualOutcome.MISSING_OR_WRONG) return false
        replaceCurrent(current.copy(visualOutcome = VisualOutcome.MISSING_OR_WRONG))
        return true
    }

    private fun matching(token: Token): Result? = state?.current?.takeIf { it.token === token }

    private fun replaceCurrent(result: Result) {
        val before = checkNotNull(state)
        state = before.copy(results = before.results.mapIndexed { index, previous ->
            if (index == before.activeIndex) result else previous
        })
    }

    private fun acceptTime(nowMillis: Long): Boolean {
        if (nowMillis < 0 || nowMillis < lastNowMillis) {
            finish(StopReason.CLOCK_INVALID, maxOf(lastNowMillis, 0))
            return false
        }
        lastNowMillis = nowMillis
        return true
    }

    private fun finish(reason: StopReason, nowMillis: Long) {
        val before = state?.takeIf { it.active } ?: return
        val current = before.current
        val results = if (current?.writeOutcome == WriteOutcome.SUBMITTED) before.results.mapIndexed { index, result ->
            if (index == before.activeIndex) result.copy(writeOutcome = WriteOutcome.INTERRUPTED) else result
        } else before.results
        state = before.copy(phase = Phase.STOPPED, results = results, activeIndex = null,
            endedAtMillis = nowMillis, stopReason = reason)
    }

    companion object {
        const val DWELL_MILLIS = 3_000L

        // The rider's Pod shows no exit number in the small slot. Keep numbered
        // roundabouts in the main-slot test only; live following cues stay intact.
        val followingManeuvers: List<Maneuver> = listOf(
            Maneuver.STRAIGHT, Maneuver.LEFT, Maneuver.RIGHT, Maneuver.DESTINATION,
            Maneuver.SHARP_LEFT, Maneuver.SHARP_RIGHT, Maneuver.SLIGHT_LEFT, Maneuver.SLIGHT_RIGHT,
            Maneuver.KEEP_LEFT, Maneuver.KEEP_RIGHT, Maneuver.EXIT_LEFT, Maneuver.EXIT_RIGHT,
            Maneuver.CLOCKWISE_U_TURN, Maneuver.COUNTERCLOCKWISE_U_TURN,
        )

        fun samples(appearance: PodAppearance): List<Sample> = buildList {
            for (maneuver in Maneuver.entries) add(Sample(size, Slot.CURRENT, maneuver, null,
                PodCommand.Navigation(Guidance(maneuver, 167), appearance)))
            for (maneuver in followingManeuvers) add(Sample(size, Slot.FOLLOWING, maneuver, null,
                PodCommand.Navigation(Guidance(Maneuver.STRAIGHT, 75), appearance, maneuver)))
            for (sector in CompassSector.entries) add(Sample(size, Slot.COMPASS, null, sector,
                PodCommand.Compass(sector, appearance)))
        }
    }
}
