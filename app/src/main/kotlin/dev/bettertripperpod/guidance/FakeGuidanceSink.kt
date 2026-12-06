package dev.bettertripperpod.guidance

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodWriteGuard
import dev.bettertripperpod.core.protocol.PodProfile

internal fun interface GuidanceSink {
    fun setGuidance(guidance: Guidance?)
}

/** Holds the latest candidate display frame in memory for phone-side diagnostics. */
internal class FakeGuidanceSink : GuidanceSink {
    @Volatile
    var snapshot = Snapshot(guidance = null, revision = 0)
        private set

    @Synchronized
    override fun setGuidance(guidance: Guidance?) {
        if (snapshot.guidance == guidance) return
        snapshot = Snapshot(guidance, revision = snapshot.revision + 1)
    }

    class Snapshot internal constructor(val guidance: Guidance?, val revision: Long) {
        private val frame = guidance?.let { step ->
            val command = PodCommand.Navigation(step)
            PodCodec.encode(command, PodProfile.PARKED_DISPLAY).also {
                check(PodWriteGuard.allows(command, it, PodProfile.PARKED_DISPLAY))
            }
        }

        fun copyFrame(): ByteArray? = frame?.copyOf()
    }
}
