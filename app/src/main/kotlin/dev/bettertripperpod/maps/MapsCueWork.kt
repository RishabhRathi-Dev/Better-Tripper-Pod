package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason

/** A parked stop resumes only through explicit continuation review, never an unconfirmed post. */
internal fun shouldParseLiveMapsPost(phase: MapsTripPhase): Boolean = phase != MapsTripPhase.PAUSED_AT_STOP

/** Queueing cannot make an expired publication worth decoding or renew its original age. */
internal fun decodeFreshMapsCue(
    observedAtMillis: Long?,
    startedAtMillis: Long,
    decode: () -> EmulatorMapsProfile.Cue,
): EmulatorMapsProfile.Cue =
    if (freshMapsObservation(observedAtMillis, startedAtMillis)) decode()
    else EmulatorMapsProfile.Cue(GuidanceReading.Unavailable(GuidanceUnavailableReason.STALE))
