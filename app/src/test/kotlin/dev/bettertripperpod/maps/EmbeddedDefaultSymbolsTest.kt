package dev.bettertripperpod.maps

import dev.bettertripperpod.ble.PodHardwareRecord
import dev.bettertripperpod.ble.PodMirrorWriteState
import dev.bettertripperpod.ble.evidenceBit
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodProfile
import dev.bettertripperpod.core.protocol.PodWriteGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedDefaultSymbolsTest {
    @Test fun everyDefaultReachesBothWireSlotsWithoutAddingBenchEvidence() {
        val defaults = EmbeddedMapsSymbolRecognizer.defaults
        assertEquals(32, defaults.size)
        assertEquals(Maneuver.entries.toSet(), defaults.map { it.maneuver }.toSet())
        val record = PodHardwareRecord(PEER, Maneuver.STRAIGHT.evidenceBit())
        for ((index, main) in defaults.withIndex()) {
            val next = defaults[(index + 1) % defaults.size]
            val source = source()
            source.accept(publication(main.step, next.step), 100, 100)
            assertNull(source.state.guidance)
            assertNull(source.following)
            assertNotNull(source.attach(100))
            val pair = MapsPodGuidance(source.state, source.following)
            assertEquals(main.maneuver, pair.trip.guidance?.maneuver)
            assertEquals(next.maneuver, pair.pairedFollowing?.maneuver)
            assertEquals(30_100L, pair.trip.deadlineMillis)
            assertEquals(100L, pair.pairedFollowing?.observedAtMillis)

            val mirror = mirror(source, record)
            assertTrue(replace(mirror, pair, 100))
            val command = checkNotNull(mirror.commandAt(100))
            assertEquals(main.maneuver, command.guidance.maneuver)
            assertEquals(next.maneuver, command.following)
            val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
            assertEquals(main.maneuver.name, mainSelectors.getValue(main.maneuver), frame[2].toInt() and 255)
            assertEquals(next.maneuver.name, followingSelectors.getValue(next.maneuver), frame[7].toInt() and 255)
            assertTrue(PodCodec.hasValidChecksum(frame))
            assertTrue(PodWriteGuard.allows(command, frame, PodProfile.PARKED_DISPLAY))
            assertNull(mirror.commandAt(30_100))

            // Protocol defaults authorize output; they do not claim that the rider
            // observed any of these glyphs on either physical display slot.
            assertEquals(Maneuver.STRAIGHT.evidenceBit(), record.maneuvers)
            assertEquals(0L, record.followingManeuvers)
            assertEquals(main.maneuver == Maneuver.STRAIGHT, record.allowsCurrent(PEER, main.maneuver))
            assertFalse(record.allowsFollowing(PEER, next.maneuver))
        }
    }

    @Test fun defaultRecognitionCannotQualifyAnUnverifiedOrDifferentPod() {
        val records = listOf(
            PodHardwareRecord(PEER),
            PodHardwareRecord(OTHER_PEER, Maneuver.STRAIGHT.evidenceBit()),
            PodHardwareRecord(PEER, followingManeuvers = Maneuver.LEFT.evidenceBit()),
        )
        for (entry in EmbeddedMapsSymbolRecognizer.defaults) {
            val source = source()
            source.accept(publication(entry.step, entry.step), 100, 100)
            source.attach(100)
            val pair = MapsPodGuidance(source.state, source.following)
            assertNotNull(pair.trip.guidance)
            assertNotNull(pair.pairedFollowing)
            for (record in records) {
                val mirror = mirror(source, record)
                assertFalse(replace(mirror, pair, 100))
                assertNull(mirror.commandAt(100))
                assertNull(mirror.displayDeadline)
                assertNull(mirror.followingDeadline)
            }
        }
    }

    @Test fun disablingADefaultFollowingSymbolWithdrawsOnlyItsWireSlot() {
        val main = EmbeddedMapsSymbolRecognizer.defaults.single { it.maneuver == Maneuver.RIGHT }
        val next = EmbeddedMapsSymbolRecognizer.defaults.single { it.maneuver == Maneuver.LEFT }
        val corrections = mutableMapOf<String, EmbeddedSymbolMapping>()
        val source = source(corrections)
        source.accept(publication(main.step, next.step), 100, 100)
        source.attach(100)
        var now = 100L
        val mirror = mirror(source, PodHardwareRecord(PEER, Maneuver.STRAIGHT.evidenceBit())) { now }
        assertTrue(replace(mirror, MapsPodGuidance(source.state, source.following), 100))
        assertEquals(Maneuver.LEFT, mirror.commandAt(100)?.following)

        corrections[next.step.symbolKey] = EmbeddedSymbolMapping(next.step.symbolKey, Maneuver.LEFT, enabled = false)
        now = 101
        source.approvalChanged(101)
        val pair = MapsPodGuidance(source.state, source.following)
        assertEquals(Maneuver.RIGHT, pair.trip.guidance?.maneuver)
        assertNull(pair.pairedFollowing)
        replace(mirror, pair, 101)
        val command = checkNotNull(mirror.commandAt(101))
        assertEquals(Maneuver.RIGHT, command.guidance.maneuver)
        assertNull(command.following)
        val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
        assertEquals(0x15, frame[2].toInt() and 255)
        assertEquals(0xff, frame[7].toInt() and 255)
    }

    private fun source(corrections: Map<String, EmbeddedSymbolMapping> = emptyMap()) = EmbeddedMapsSource(
        approved = { EmbeddedMapsSymbolRecognizer.resolve(it, corrections[it.symbolKey]) },
    )

    private fun publication(main: EmbeddedMapsStep, following: EmbeddedMapsStep) = EmbeddedMapsPublication(
        EmbeddedMapsSource.PROFILE, "default-symbols", 1, 100, mode = 2, routeGeneration = 1, routeId = 7,
        metersToCurrent = 80.0, current = main.copy(index = 1), following = following.copy(index = 2), onRoute = true,
    )

    private fun mirror(source: EmbeddedMapsSource, record: PodHardwareRecord, now: () -> Long = { 100 }) = PodMirrorWriteState(
        CONNECTION, PEER,
        mayMirrorFollowing = { peer, maneuver ->
            source.allowsFollowing(maneuver, now()) && record.allowsFollowing(peer, maneuver, useProtocolDefaults = true)
        },
        mayMirror = { peer, maneuver ->
            source.allows(maneuver, now()) && record.allowsCurrent(peer, maneuver, useProtocolDefaults = true)
        },
    )

    private fun replace(mirror: PodMirrorWriteState, pair: MapsPodGuidance, now: Long): Boolean = mirror.replace(
        CONNECTION, pair.trip.guidance, pair.trip.deadlineMillis, now,
        following = pair.pairedFollowing?.maneuver,
        followingValidUntil = pair.pairedFollowing?.let { it.observedAtMillis + MapsPodGuidance.MAX_AGE_MILLIS },
    )

    companion object {
        private const val CONNECTION = 10L
        private const val PEER = "23:45:67:89:AB:CD"
        private const val OTHER_PEER = "23:45:67:89:AB:CE"
        // Independent wire expectations, including the small-slot keep/exit glyphs.
        private val mainSelectors = Maneuver.entries.zip(listOf(
            0x09, 0x14, 0x15, 0x00, 0x16, 0x17, 0x18, 0x19,
            0x28, 0x27, 0x2e, 0x2d, 0x1a, 0x3d,
        ) + (0x0b..0x13) + (0x32..0x3a)).toMap()
        private val followingSelectors = mainSelectors + mapOf(
            Maneuver.KEEP_LEFT to 0x2b, Maneuver.KEEP_RIGHT to 0x2c,
            Maneuver.EXIT_LEFT to 0x2b, Maneuver.EXIT_RIGHT to 0x2c,
        )
    }
}
