package dev.bettertripperpod.guidance

import dev.bettertripperpod.core.display.AutomaticPodAppearance
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodWriteGuard
import dev.bettertripperpod.core.protocol.PodProfile
import java.time.LocalTime

internal fun interface GuidanceSink {
    fun setGuidance(guidance: Guidance?)
}

/** Holds the latest candidate display frame in memory for phone-side diagnostics. */
internal class FakeGuidanceSink(private val localTime: () -> LocalTime = { LocalTime.now() }) : GuidanceSink {
    @Volatile
    var snapshot = Snapshot(guidance = null, revision = 0, localTime = localTime)
        private set

    @Synchronized
    override fun setGuidance(guidance: Guidance?) {
        if (snapshot.guidance == guidance) return
        snapshot = Snapshot(guidance, revision = snapshot.revision + 1, localTime = localTime)
    }

    class Snapshot internal constructor(val guidance: Guidance?, val revision: Long, private val localTime: () -> LocalTime) {
        /** A new owned frame also picks up a clock boundary without changing the raw guidance. */
        fun copyFrame(): ByteArray? = guidance?.let { step ->
            val command = PodCommand.Navigation(step, AutomaticPodAppearance.resolve(localTime()))
            PodCodec.encode(command, PodProfile.PARKED_DISPLAY).also {
                check(PodWriteGuard.allows(command, it, PodProfile.PARKED_DISPLAY))
            }
        }
    }
}
