package dev.bettertripperpod.core.protocol

object PodWriteGuard {
    /** Verifies the checksum and all bytes against the canonical typed command. */
    fun allows(
        command: PodCommand,
        frame: ByteArray,
        profile: PodProfile = PodProfile.INITIAL,
    ): Boolean {
        if (!PodCodec.hasValidChecksum(frame)) return false
        val expected = try {
            PodCodec.encode(command, profile)
        } catch (_: IllegalArgumentException) {
            return false
        }
        return try {
            frame.contentEquals(expected)
        } finally {
            if (command is PodCommand.SubmitPin) expected.fill(0)
        }
    }
}
