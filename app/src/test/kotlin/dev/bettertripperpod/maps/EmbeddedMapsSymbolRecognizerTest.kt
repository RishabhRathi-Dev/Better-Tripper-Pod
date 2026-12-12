package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.*
import org.junit.Test

class EmbeddedMapsSymbolRecognizerTest {
    private val right = EmbeddedMapsStep(1, "ic_turn_right", false, "3", "2", "2")
    private val left = right.copy(index = 2, mirrored = true, side = "1")

    @Test fun displayedDefaultsAreDistinctRegisteredRulesForAllProtocolManeuvers() {
        val defaults = EmbeddedMapsSymbolRecognizer.defaults
        assertEquals(Maneuver.entries, defaults.map { it.maneuver })
        assertEquals(32, defaults.map { it.symbolKey }.distinct().size)
        for (entry in defaults) {
            assertEquals(entry.maneuver, EmbeddedMapsSymbolRecognizer.recognize(entry.step))
            assertTrue(entry.step.permitsMapping(entry.maneuver))
            assertEquals(entry.maneuver, EmbeddedMapsSymbolRecognizer.recognize(entry.step.copy(index = 17)))
            assertNull(EmbeddedMapsSymbolRecognizer.resolve(entry.step, EmbeddedSymbolMapping(entry.symbolKey, entry.maneuver, false)))
        }
    }

    @Test fun nativeWildcardAndFallbackAliasesUseTheRegisteredRules() {
        val aliases = listOf(
            right.copy(drawable = "ic_straight", type = "2", subtype = "8") to Maneuver.STRAIGHT,
            right.copy(drawable = "ic_straight", subtype = "6") to Maneuver.STRAIGHT,
            left.copy(subtype = "0") to Maneuver.LEFT,
            right.copy(subtype = "7") to Maneuver.RIGHT,
            right.copy(drawable = "ic_straight", type = "5", subtype = "5") to Maneuver.STRAIGHT,
            right.copy(drawable = "ic_straight", type = "6", subtype = "0") to Maneuver.STRAIGHT,
            left.copy(drawable = "ic_merge_slight_right", type = "7", subtype = "8") to Maneuver.KEEP_LEFT,
        )
        for ((step, maneuver) in aliases) {
            assertEquals(maneuver, EmbeddedMapsSymbolRecognizer.recognize(step))
            assertEquals(maneuver, EmbeddedMapsSymbolRecognizer.recognize(step.copy(roundaboutExit = -1, drivingSide = "0")))
        }
    }

    @Test fun everyNativeCompleteRoundaboutArtworkRequiresConsistentExitAndRotation() {
        // Independently transcribed rmn table for unmirrored, driving-side 2.
        val shapes = listOf(
            Triple("ic_roundabout_sharp_right", "2", "3"), Triple("ic_roundabout_right", "2", "2"),
            Triple("ic_roundabout_slight_right", "2", "1"), Triple("ic_roundabout_straight", "3", "6"),
            Triple("ic_roundabout_slight_left", "1", "1"), Triple("ic_roundabout_left", "1", "2"),
            Triple("ic_roundabout_sharp_left", "1", "3"), Triple("ic_roundabout_u_turn", "3", "5"),
            Triple("ic_roundabout", "3", "0"),
        )
        for (exit in 1..9) for (mirrored in listOf(false, true)) for ((drawable, rawSide, subtype) in shapes) {
            val side = if (!mirrored || rawSide == "3") rawSide else if (rawSide == "1") "2" else "1"
            val step = EmbeddedMapsStep(1, drawable, mirrored, "11", side, subtype, exit, if (mirrored) "1" else "2")
            val expected = Maneuver.valueOf("${if (mirrored) "CLOCKWISE" else "COUNTERCLOCKWISE"}_ROUNDABOUT_$exit")
            assertEquals(step.symbolKey, expected, EmbeddedMapsSymbolRecognizer.recognize(step))
            assertTrue(step.permitsMapping(expected))
            for (invalid in listOf(step.copy(roundaboutExit = null), step.copy(roundaboutExit = 0),
                step.copy(roundaboutExit = 10), step.copy(drivingSide = null), step.copy(drivingSide = "0"),
                step.copy(mirrored = !mirrored), step.copy(drawable = "ic_turn_right"), step.copy(subtype = "8"))) {
                assertNull(invalid.symbolKey, EmbeddedMapsSymbolRecognizer.recognize(invalid))
            }
        }
    }

    @Test fun entryExitOnlyDirectionlessAndUnsupportedCuesNeverGetInventedDefaults() {
        val unsupported = listOf(
            right.copy(type = "1", drawable = "ic_depart"),
            right.copy(type = "8", side = "3", drawable = "ic_merge"),
            right.copy(type = "13", side = "3", drawable = "da_turn_ferry"),
            right.copy(type = "9", side = "3", subtype = "0", drawable = "ic_roundabout", roundaboutExit = 2, drivingSide = "2"),
            right.copy(type = "10", side = "3", subtype = "0", drawable = "ic_roundabout_exit", roundaboutExit = 2, drivingSide = "2"),
            right.copy(type = "99"), right.copy(side = "9"), right.copy(subtype = "99"),
        )
        for (step in unsupported) assertNull(step.symbolKey, EmbeddedMapsSymbolRecognizer.recognize(step))
    }

    @Test fun observedDepartureUsesForwardGlyphOnlyForItsReviewedShape() {
        val depart = EmbeddedMapsStep(0, "ic_depart", false, "1", "3", "0", -1, "1")
        assertEquals(Maneuver.STRAIGHT, EmbeddedMapsSymbolRecognizer.recognize(depart))
        assertEquals(Maneuver.STRAIGHT, EmbeddedMapsSymbolRecognizer.recognize(depart.copy(drivingSide = null)))
        for (unsupported in listOf(depart.copy(mirrored = true), depart.copy(type = "2"),
            depart.copy(side = "1"), depart.copy(side = "2"), depart.copy(subtype = "6"))) {
            assertNull(unsupported.symbolKey, EmbeddedMapsSymbolRecognizer.recognize(unsupported))
        }
        assertNull(EmbeddedMapsSymbolRecognizer.resolve(depart,
            EmbeddedSymbolMapping(depart.symbolKey, Maneuver.STRAIGHT, enabled = false)))
    }

    @Test fun pinnedDrawablesAndSemanticsResolveTheSameWayInEitherSlot() {
        val cases = listOf(
            right to Maneuver.RIGHT, left to Maneuver.LEFT,
            left.copy(drawable = "ic_turn_slight_right", subtype = "1") to Maneuver.SLIGHT_LEFT,
            right.copy(drawable = "ic_turn_sharp_right", subtype = "3") to Maneuver.SHARP_RIGHT,
            right.copy(drawable = "ic_straight", type = "2", side = "3", subtype = "0") to Maneuver.STRAIGHT,
            right.copy(drawable = "ic_arrive_right", type = "30", subtype = "0") to Maneuver.DESTINATION,
            left.copy(drawable = "ic_merge_right", type = "6") to Maneuver.EXIT_LEFT,
            right.copy(drawable = "ic_turn_slight_right", type = "6", subtype = "1") to Maneuver.EXIT_RIGHT,
            left.copy(drawable = "ic_merge_slight_right", subtype = "4") to Maneuver.KEEP_LEFT,
            right.copy(drawable = "ic_merge_slight_right", type = "7", subtype = "0") to Maneuver.KEEP_RIGHT,
            left.copy(type = "5") to Maneuver.LEFT,
            right.copy(drawable = "ic_turn_slight_right", type = "5", subtype = "1") to Maneuver.SLIGHT_RIGHT,
            right.copy(drawable = "ic_straight", type = "5", side = "3", subtype = "0") to Maneuver.STRAIGHT,
            right.copy(drawable = "ic_straight", type = "6", side = "3", subtype = "0") to Maneuver.STRAIGHT,
            right.copy(drawable = "ic_u_turn", mirrored = true, type = "4", subtype = "0") to Maneuver.CLOCKWISE_U_TURN,
            left.copy(drawable = "ic_u_turn", mirrored = false, type = "4", subtype = "0") to Maneuver.COUNTERCLOCKWISE_U_TURN,
            right.copy(drawable = "ic_u_turn", mirrored = true, subtype = "5") to Maneuver.CLOCKWISE_U_TURN,
            right.copy(drawable = "ic_u_turn", side = "3", subtype = "5") to Maneuver.COUNTERCLOCKWISE_U_TURN,
        )
        for ((step, expected) in cases) {
            val source = source()
            source.accept(publication(1, right, step.copy(index = 2)), 100, 100)
            assertNull(source.following)
            assertNull(source.state.guidance)
            assertNotNull(source.attach(100))
            assertEquals(expected, source.following?.maneuver)
            assertTrue(source.allowsFollowing(expected, 100))
            source.accept(publication(2, step.copy(index = 1), right.copy(index = 2)), 200, 200)
            assertEquals(expected, source.state.guidance?.maneuver)
            assertTrue(source.allows(expected, 200))
            assertEquals(30_200L, source.state.deadlineMillis)
            source.advanceTime(30_200)
            assertNull(source.state.guidance)
            assertNull(source.following)
        }
    }

    @Test fun reusedArtworkWrongSideAndWrongSubtypeDoNotGuessAReading() {
        val unrecognized = listOf(right.copy(type = "8"), right.copy(mirrored = true), right.copy(subtype = "3"),
            right.copy(drawable = "ic_u_turn", type = "4"), right.copy(drawable = "da_turn_unknown"),
            left.copy(drawable = "ic_u_turn", type = "4"), right.copy(type = "5", subtype = "1"),
            right.copy(drawable = "ic_merge_slight_right", type = "7", mirrored = true))
        for (step in unrecognized) assertNull(EmbeddedMapsSymbolRecognizer.recognize(step))

        val source = source()
        source.accept(publication(1, right, unrecognized.first().copy(index = 2)), 100, 100)
        source.attach(100)
        assertEquals(Maneuver.RIGHT, source.state.guidance?.maneuver)
        assertNull(source.following)
        source.accept(publication(2, unrecognized.first(), left), 200, 200)
        assertEquals(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED, source.state.unavailableReason)
        assertNotNull(source.review(200))
        assertNull(source.following)
    }

    @Test fun savedCorrectionsAndExplicitDisableTakePrecedenceInBothSlots() {
        val corrections = mutableMapOf(left.symbolKey to EmbeddedSymbolMapping(left.symbolKey, Maneuver.KEEP_LEFT))
        val source = source(corrections)
        source.accept(publication(1, right, left), 100, 100)
        source.attach(100)
        assertEquals(Maneuver.KEEP_LEFT, source.following?.maneuver)
        corrections[left.symbolKey] = corrections.getValue(left.symbolKey).copy(enabled = false)
        source.approvalChanged(101)
        assertEquals(Maneuver.RIGHT, source.state.guidance?.maneuver)
        assertNull(source.following)
        source.accept(publication(2, left.copy(index = 1), null), 200, 200)
        assertEquals(GuidanceUnavailableReason.PHONE_APPROVAL_REQUIRED, source.state.unavailableReason)
        corrections.clear()
        source.approvalChanged(201)
        assertEquals(Maneuver.LEFT, source.state.guidance?.maneuver)
        assertEquals(30_200L, source.state.deadlineMillis)
    }

    private fun source(corrections: Map<String, EmbeddedSymbolMapping> = emptyMap()) = EmbeddedMapsSource(
        approved = { EmbeddedMapsSymbolRecognizer.resolve(it, corrections[it.symbolKey]) },
    )

    private fun publication(sequence: Long, main: EmbeddedMapsStep, next: EmbeddedMapsStep?) = EmbeddedMapsPublication(
        EmbeddedMapsSource.PROFILE, "known-symbols", sequence, sequence * 100, mode = 2, routeGeneration = 1,
        routeId = 7, metersToCurrent = 80.0, current = main, following = next, onRoute = true,
    )
}
