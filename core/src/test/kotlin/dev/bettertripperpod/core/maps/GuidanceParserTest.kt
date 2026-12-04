package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GuidanceParserTest {
    @Test
    fun parsesSanitizedSyntheticCasesAtTheTypedInputBoundary() {
        val fixture = assertNotNull(javaClass.getResourceAsStream("/maps/synthetic-guidance.tsv"))
        fixture.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith('#') }.forEach { line ->
                val (id, languageTag, knownManeuver, stepDistance, tripDistance) = line.split('\t')
                val expected = line.substringAfterLast('\t')
                val maneuver = knownManeuver.takeUnless { it == "-" }?.let(Maneuver::valueOf)
                val locale = Locale.forLanguageTag(languageTag)
                val outcome = GuidanceParser.parse(maneuver, stepDistance.takeUnless { it == "-" }, locale)

                if (tripDistance != "-") assertNotNull(DistanceParser.parseMeters(tripDistance, locale), id)
                val expectedDistance = expected.toIntOrNull()
                val expectedOutcome = if (expectedDistance != null) {
                    GuidanceReading.Available(Guidance(assertNotNull(maneuver), expectedDistance))
                } else {
                    GuidanceReading.Unavailable(GuidanceUnavailableReason.valueOf(expected))
                }
                assertEquals(expectedOutcome, outcome, id)
            }
        }
    }

    @Test
    fun acceptsLocaleGroupingUnicodeDigitsAndDistancesWithinTheWireRange() {
        assertEquals(1200, DistanceParser.parseMeters("1,200 m", Locale.US))
        assertEquals(1200, DistanceParser.parseMeters("1\u202F200 m", Locale.FRANCE))
        assertEquals(1200, DistanceParser.parseMeters("١٫٢\u00A0km", Locale.forLanguageTag("ar-EG")))
        assertEquals(180, DistanceParser.parseMeters("१८०\u00A0m", Locale.forLanguageTag("en-IN")))
        assertEquals(1609, DistanceParser.parseMeters("1 MI", Locale.US))
        assertEquals(1, DistanceParser.parseMeters("0.5 m", Locale.US))
        assertEquals(0, DistanceParser.parseMeters("0m", Locale.US))
        assertEquals(Guidance.MAX_DISTANCE_METERS, DistanceParser.parseMeters("6553.599 km", Locale.US))
        val maxLengthToken = "0".repeat(DistanceParser.MAX_TOKEN_LENGTH - 2) + " m"
        assertEquals(0, DistanceParser.parseMeters(maxLengthToken, Locale.US))
        assertNull(DistanceParser.parseMeters("0$maxLengthToken", Locale.US))
    }

    @Test
    fun rejectsPartialMalformedOutOfRangeAndOversizedTokens() {
        val invalid = listOf(
            "",
            "-1 m",
            "+1 m",
            "1e3 m",
            "1,2 km",
            "1,,200 m",
            "1 200 m",
            "1. m",
            "0.1.2 mi",
            "2 m later",
            "2\u2028m",
            "2 Mİ",
            "2 yd",
            "NaN m",
            "6553.6 km",
            "99999999999999999999999999999999999999999999 km",
            " ".repeat(DistanceParser.MAX_TOKEN_LENGTH) + "1 m",
        )
        for (token in invalid) {
            assertNull(DistanceParser.parseMeters(token, Locale.US), token)
        }
        assertEquals(
            GuidanceReading.Unavailable(GuidanceUnavailableReason.INVALID_DISTANCE),
            GuidanceParser.parse(Maneuver.RIGHT, "x".repeat(65), Locale.US),
        )
    }
}
