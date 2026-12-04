package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.maps.DistanceTokenPosition.EMBEDDED
import dev.bettertripperpod.core.maps.DistanceTokenPosition.LEADING
import dev.bettertripperpod.core.maps.DistanceTokenPosition.WHOLE_FIELD
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DistanceTokenProbeTest {
    @Test
    fun reportsCandidatePositionsWithoutTreatingTripSummaryAsStepDistance() {
        assertEquals(listOf(DistanceTokenHint(250, WHOLE_FIELD)), inspect(" 250 m "))
        assertEquals(listOf(DistanceTokenHint(250, LEADING)), inspect("250 m · Turn left onto King Street"))
        assertEquals(listOf(DistanceTokenHint(2400, EMBEDDED)), inspect("5 min · 2.4 km"))
        assertEquals(
            listOf(DistanceTokenHint(152, LEADING), DistanceTokenHint(3219, EMBEDDED)),
            inspect("500 ft · turn left · 2 mi remaining"),
        )
    }

    @Test
    fun reusesLocaleAwareConversionForCandidatesInText() {
        assertEquals(listOf(DistanceTokenHint(1250, LEADING)), inspect("1,250 m · Continue straight"))
        assertEquals(
            listOf(DistanceTokenHint(1250, LEADING)),
            DistanceTokenProbe.inspect("1\u202F250\u00A0m · À droite", Locale.FRANCE),
        )
        assertEquals(
            listOf(DistanceTokenHint(1200, EMBEDDED)),
            DistanceTokenProbe.inspect("التالي · ١٫٢\u00A0km", Locale.forLanguageTag("ar-EG")),
        )
    }

    @Test
    fun ignoresInvalidNumericRunsAndWordFragmentsWithoutRecoveringTheirSuffixes() {
        val invalidFields = listOf(
            "− 250 m · Turn left",
            "Route -250 m",
            "Route+ 250 m",
            "1,,250 m · Continue",
            "1\t250 m · Continue",
            "1/2 mi remaining",
            "1.2.3 km remaining",
            "6,553.6 km remaining",
            "${"0".repeat(64)}250 m · Turn left",
            "Route250 m",
            "250milepost ahead",
            "250 m² ahead",
        )
        invalidFields.forEach { assertTrue(inspect(it).isEmpty(), it) }
        assertEquals(listOf(DistanceTokenHint(75, EMBEDDED)), inspect("1,,250 m · 75 m"))
    }

    @Test
    fun readsSpelledOutUnitsAndDirectionalFormattingUsedInDisplayText() {
        assertEquals(listOf(DistanceTokenHint(244, EMBEDDED)), inspect("In \u2066800 feet\u2069, turn left"))
        assertEquals(listOf(DistanceTokenHint(250, LEADING)), inspect("\u200E250 metres · Turn right"))
        assertEquals(listOf(DistanceTokenHint(1609, WHOLE_FIELD)), inspect("1 MILE"))
        assertEquals(listOf(DistanceTokenHint(2000, WHOLE_FIELD)), inspect("2 kilometers"))
    }

    @Test
    fun limitsBothFieldSizeAndReportedCandidates() {
        assertTrue(inspect("250 m ${"x".repeat(DistanceTokenProbe.MAX_FIELD_LENGTH)}").isEmpty())
        assertEquals(listOf(1, 2, 3, 4), inspect("1 m · 2 m · 3 m · 4 m · 5 m").map { it.meters })
    }

    private fun inspect(field: String) = DistanceTokenProbe.inspect(field, Locale.US)
}
