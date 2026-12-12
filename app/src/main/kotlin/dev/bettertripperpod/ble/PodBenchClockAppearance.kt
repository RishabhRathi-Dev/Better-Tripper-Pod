package dev.bettertripperpod.ble

import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand

/** A completed write is an Android acknowledgement, not evidence of the Pod's appearance. */
internal data class PodClockAppearanceTestState(
    val available: Boolean = false,
    val pending: PodAppearance? = null,
    val completed: PodAppearance? = null,
)

/** Explicit parked experiment: only byte 6 and its checksum may differ from ordinary SET_TIME. */
internal object PodBenchClockAppearance {
    fun encode(clock: PodCommand.Clock, appearance: PodAppearance): ByteArray {
        val frame = PodCodec.encode(clock)
        frame[6] = if (appearance == PodAppearance.NIGHT) 0x01 else 0x00
        val checksum = PodCodec.crc16CcittFalse(frame, 18)
        frame[18] = (checksum ushr 8).toByte()
        frame[19] = checksum.toByte()
        return frame
    }

    fun allows(clock: PodCommand.Clock, appearance: PodAppearance, frame: ByteArray): Boolean =
        runCatching { encode(clock, appearance).contentEquals(frame) }.getOrDefault(false)
}
