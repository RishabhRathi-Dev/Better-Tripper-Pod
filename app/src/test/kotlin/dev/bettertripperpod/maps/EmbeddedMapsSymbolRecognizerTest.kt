package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.*
import org.junit.Test

class EmbeddedMapsSymbolRecognizerTest {
    private val right = EmbeddedMapsStep(1, "ic_turn_right", false, "3", "2", "2")
    private val left = right.copy(index = 2, mirrored = true, side = "1")

    @Test fun pinnedDrawablesAndSemanticsResolveTheSameWayInEitherSlot() {
        val cases = listOf(
            right to Maneuver.RIGHT, left to Maneuver.LEFT,
            left.copy(drawable = "ic_turn_slight_right", subtype = "1") to Maneuver.SLIGHT_LEFT,
            right.copy(drawable = "ic_turn_sharp_right", subtype = "3") to Maneuver.SHARP_RIGHT,
            right.copy(drawable = "ic_straight", type = "2", side = "3", subtype = "0") to Maneuver.STRAIGHT,
            right.copy(drawable = "ic_arrive_right", type = "30", subtype = "0") to Maneuver.DESTINATION,
            left.copy(drawable = "ic_merge_right", type = "6") to Maneuver.EXIT_LEFT,
            right.copy(drawable = "ic_turn_slight_right", type = "6", subtype = "1") to Maneuver.EXIT_RIGHT,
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
        val unrecognized = listOf(right.copy(type = "5"), right.copy(mirrored = true), right.copy(subtype = "3"),
            right.copy(drawable = "ic_u_turn", type = "4"), right.copy(drawable = "da_turn_unknown"))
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
