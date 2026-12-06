package dev.bettertripperpod.core.protocol

import dev.bettertripperpod.core.model.Maneuver

object PodCodec {
    const val FRAME_SIZE = 20
    private const val PAYLOAD_SIZE = FRAME_SIZE - 2
    private const val BLANK: Byte = -1

    fun encode(command: PodCommand, profile: PodProfile = PodProfile.INITIAL): ByteArray {
        require(command !is PodCommand.Display || profile.allowsDisplay(command))
        return encodeFrame(command, profile)
    }

    /** Produces candidate frames for simulated displays, outside the physical write allowlist. */
    fun encodeDisplayPreview(command: PodCommand.Display): ByteArray = encodeFrame(command, PodProfile.INITIAL)

    private fun encodeFrame(command: PodCommand, profile: PodProfile): ByteArray {
        val frame = ByteArray(FRAME_SIZE)
        when (command) {
            PodCommand.ShowPin -> {
                frame[0] = 0x21
                frame[1] = 0x01
            }
            is PodCommand.SubmitPin -> {
                require(command.digits.length == profile.pinLength)
                require(command.digits.all { it in '0'..'9' })
                frame[0] = 0x20
                command.digits.forEachIndexed { index, char -> frame[index + 1] = char.code.toByte() }
            }
            PodCommand.Resume -> frame[0] = 0x21
            is PodCommand.Clock -> {
                require(command.hour in 0..23 && command.minute in 0..59)
                frame[0] = 0x50
                frame[1] = command.hour.toByte()
                frame[2] = command.minute.toByte()
            }
            PodCommand.KeepAlive -> frame[0] = 0x03
            is PodCommand.Display -> encodeDisplay(frame, command)
        }

        val crc = crc16CcittFalse(frame, PAYLOAD_SIZE)
        frame[18] = (crc ushr 8).toByte()
        frame[19] = crc.toByte()
        return frame
    }

    fun hasValidChecksum(frame: ByteArray): Boolean {
        if (frame.size != FRAME_SIZE) return false
        val crc = crc16CcittFalse(frame, PAYLOAD_SIZE)
        return frame[18] == (crc ushr 8).toByte() && frame[19] == crc.toByte()
    }

    fun crc16CcittFalse(bytes: ByteArray, length: Int = bytes.size): Int {
        require(length in 0..bytes.size)
        var crc = 0xFFFF
        for (index in 0 until length) {
            crc = crc xor ((bytes[index].toInt() and 0xFF) shl 8)
            repeat(8) {
                val polynomial = if (crc and 0x8000 != 0) 0x1021 else 0
                crc = ((crc shl 1) xor polynomial) and 0xFFFF
            }
        }
        return crc
    }

    private fun encodeDisplay(frame: ByteArray, command: PodCommand.Display) {
        frame[0] = 0x10
        frame[1] = 0x11
        frame[6] = command.appearance.flag
        frame[7] = BLANK
        frame.fill(BLANK, fromIndex = 11, toIndex = 14)
        when (command) {
            is PodCommand.Navigation -> {
                encodeNavigation(frame, icon(command.guidance.maneuver), command.guidance.distanceMeters)
                frame[7] = command.following?.let(PodFollowingManeuver::selector) ?: BLANK
            }
            is PodCommand.ExpandedNavigation -> encodeNavigation(frame, icon(command.maneuver), command.distanceMeters)
            is PodCommand.LanePreview -> {
                encodeNavigation(frame, icon(Maneuver.STRAIGHT), meters = 75)
                frame[7] = command.cue.selector
            }
            is PodCommand.Compass -> {
                frame[2] = 0x41
                frame[14] = command.sector.selector
            }
        }
    }

    private fun icon(maneuver: Maneuver): Byte = when (maneuver) {
        Maneuver.STRAIGHT -> 0x09
        Maneuver.LEFT -> 0x14
        Maneuver.RIGHT -> 0x15
        Maneuver.DESTINATION -> 0x00
        Maneuver.SHARP_LEFT -> 0x16
        Maneuver.SHARP_RIGHT -> 0x17
        Maneuver.SLIGHT_LEFT -> 0x18
        Maneuver.SLIGHT_RIGHT -> 0x19
        Maneuver.KEEP_LEFT -> 0x28
        Maneuver.KEEP_RIGHT -> 0x27
        Maneuver.EXIT_LEFT -> 0x2E
        Maneuver.EXIT_RIGHT -> 0x2D
        Maneuver.CLOCKWISE_U_TURN -> 0x1A
        Maneuver.COUNTERCLOCKWISE_U_TURN -> 0x3D
        Maneuver.CLOCKWISE_ROUNDABOUT_1 -> 0x0B
        Maneuver.CLOCKWISE_ROUNDABOUT_2 -> 0x0C
        Maneuver.CLOCKWISE_ROUNDABOUT_3 -> 0x0D
        Maneuver.CLOCKWISE_ROUNDABOUT_4 -> 0x0E
        Maneuver.CLOCKWISE_ROUNDABOUT_5 -> 0x0F
        Maneuver.CLOCKWISE_ROUNDABOUT_6 -> 0x10
        Maneuver.CLOCKWISE_ROUNDABOUT_7 -> 0x11
        Maneuver.CLOCKWISE_ROUNDABOUT_8 -> 0x12
        Maneuver.CLOCKWISE_ROUNDABOUT_9 -> 0x13
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_1 -> 0x32
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_2 -> 0x33
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_3 -> 0x34
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_4 -> 0x35
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_5 -> 0x36
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_6 -> 0x37
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_7 -> 0x38
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_8 -> 0x39
        Maneuver.COUNTERCLOCKWISE_ROUNDABOUT_9 -> 0x3A
    }

    private fun icon(maneuver: ExpandedManeuver): Byte = when (maneuver) {
        is ExpandedManeuver.Arrow -> maneuver.selector
        is ExpandedManeuver.CatalogIcon -> maneuver.selector
        is ExpandedManeuver.RoundaboutDirection -> maneuver.baseSelector.toByte()
        is ExpandedManeuver.NumberedRoundabout -> (maneuver.direction.baseSelector + maneuver.exit).toByte()
    }

    private fun encodeNavigation(frame: ByteArray, icon: Byte, meters: Int) {
        frame[2] = icon
        val useKilometers = meters >= 1000
        val distance = if (useKilometers) meters / 100 else meters
        frame[3] = (distance ushr 8).toByte()
        frame[4] = distance.toByte()
        frame[5] = if (useKilometers) 0x02 else 0x01
        frame.fill(BLANK, fromIndex = 8, toIndex = 10)
        frame[10] = 0x41
    }
}
