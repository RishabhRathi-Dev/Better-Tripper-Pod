package dev.bettertripperpod.maps

import org.junit.Assert.*
import org.junit.Test

class EmbeddedMapsSnapshotParserTest {
    private fun fixture(): String = """{"schema":1,"profile":"11.129.0103","kind":"navigation","sourceSession":"a","sequence":1,"sourceElapsedRealtimeNanos":100900000,"mode":2,"valid":true,"routeGeneration":1,"routeId":7,"metersToCurrent":120.5,"rerouting":false,"newRouteRequested":false,"destinationReached":false,"completed":false,"onRoute":true,"locationPending":false,"current":{"index":1,"drawable":"ic_turn_right","mirrored":false,"type":"3","side":"2","subtype":"2"},"following":{"index":2,"drawable":"ic_place","mirrored":false,"type":"30","side":"3","subtype":"0"}}"""

    @Test fun parsesRealShapeAndPreservesOriginalNanos() {
        val value = EmbeddedMapsSnapshotParser.parse(fixture())!!
        assertEquals(100L, value.observedAtMillis)
        assertEquals(100_900_000L, value.observedAtNanos)
        assertEquals("ic_turn_right", value.current?.drawable)
        assertEquals("ic_place", value.following?.drawable)
    }

    @Test fun malformedOrAbsentFollowingDoesNotInvalidateCurrent() {
        val text = fixture().replace("\"index\":2", "\"index\":\"bad\"")
        val value = EmbeddedMapsSnapshotParser.parse(text)!!
        assertNotNull(value.current); assertNull(value.following)
        assertTrue(value.followingUnreadable)
        val missing = EmbeddedMapsSnapshotParser.parse(fixture().substringBefore(",\"following\"") + "}")!!
        assertNotNull(missing.current); assertNull(missing.following); assertFalse(missing.followingUnreadable)
        assertNotNull(EmbeddedMapsSnapshotParser.parse(fixture().replace("\"valid\":true", "\"valid\":false"))?.current)
    }

    @Test fun strictEnvelopeRejectsCoercionDuplicatesTrailingAndUnboundedInput() {
        for (text in listOf(
            fixture().replace("\"sequence\":1", "\"sequence\":\"1\""),
            fixture().replace("\"sequence\":1", "\"sequence\":1.0"),
            fixture().replace("\"onRoute\":true", "\"onRoute\":\"true\""),
            fixture().replace("\"schema\":1", "\"schema\":1,\"schema\":1"),
            fixture() + "{}", " ".repeat(16_385),
            fixture().replace("120.5", "NaN"), fixture().replace("120.5", "1e9999"),
            fixture().replace("120.5", "01"), fixture().replace("120.5", "+1"),
        )) assertNull(text.take(60), EmbeddedMapsSnapshotParser.parse(text))
    }

    @Test fun optionalDiagnosticsAreIgnoredWithoutAffectingSemantics() {
        val value = EmbeddedMapsSnapshotParser.parse(fixture().dropLast(1) + ",\"location\":{\"accuracy\":null,\"hasAccuracy\":false}}")!!
        assertNotNull(value.current)
    }

    @Test fun offAndUnknownModeNeedNoPair() {
        for (mode in listOf(0, 1, 3, 99)) {
            val value = EmbeddedMapsSnapshotParser.parse("""{"schema":1,"profile":"11.129.0103","kind":"navigation","sourceSession":"a","sequence":2,"sourceElapsedRealtimeNanos":200000000,"mode":$mode}""")!!
            assertEquals(mode, value.mode); assertNull(value.current)
        }
    }
}
