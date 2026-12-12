package dev.bettertripperpod.maps

import dev.bettertripperpod.core.maps.MapsTripPhase
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import org.junit.Assert.*
import org.junit.Test

class EmbeddedMapsSnapshotParserTest {
    @Test fun optionalMotionKeepsOriginalFixAgeAndZeroSpeed() {
        fun withMotion(speed: String = "15.0", accuracy: String = "0.5", at: String = "100000000") =
            fixture().dropLast(1) + ",\"motion\":{\"speedMetersPerSecond\":$speed,\"speedAccuracyMetersPerSecond\":$accuracy,\"observedElapsedRealtimeNanos\":$at}}"
        val moving = EmbeddedMapsSnapshotParser.parse(withMotion())!!
        assertEquals(15.0, moving.motion!!.speedMetersPerSecond, 0.0)
        assertEquals(100L, moving.motion.observedAtMillis)
        assertEquals(0.0, EmbeddedMapsSnapshotParser.parse(withMotion(speed = "0"))!!.motion!!.speedMetersPerSecond, 0.0)
        for (text in listOf(withMotion(speed = "-1"), withMotion(speed = "56"), withMotion(accuracy = "3"),
            withMotion(at = "100900001"), withMotion(at = "0"), withMotion(at = "\"bad\""),
            fixture().dropLast(1) + ",\"motion\":false}")) {
            val input = EmbeddedMapsSnapshotParser.parse(text)!!
            assertNotNull(input.current)
            assertNull(input.motion)
        }
    }

    @Test fun speedCannotOutliveItsNativeFixOrSurviveAnExtractionFailure() {
        val base = fixture().replace("100900000", "2000000000")
        val valid = base.dropLast(1) + ",\"motion\":{\"speedMetersPerSecond\":15,\"speedAccuracyMetersPerSecond\":1,\"observedElapsedRealtimeNanos\":1000000000}}"
        assertNotNull(EmbeddedMapsSnapshotParser.parse(valid)!!.motion)
        assertNull(EmbeddedMapsSnapshotParser.parse(valid.replace("1000000000", "999999999"))!!.motion)
        assertNull(EmbeddedMapsSnapshotParser.parse(valid.dropLast(1) + ",\"reason\":\"capture-error\"}")!!.motion)
    }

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

    @Test fun nativeUnreadableFollowingMarkerPreservesCurrentGuidance() {
        val text = fixture().substringBefore(",\"following\"") + ",\"following\":{\"unreadable\":true}}"
        val value = EmbeddedMapsSnapshotParser.parse(text)!!
        assertNotNull(value.current); assertNull(value.following); assertTrue(value.followingUnreadable)
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        source.accept(value, 101, 101)
        source.attach(101)
        assertEquals(MapsTripPhase.GUIDING, source.state.phase)
        assertNotNull(source.state.guidance); assertNull(source.following)
    }

    @Test fun nativeExtractionErrorPreservesReasonAndWithdrawsEvenIfCueFieldsAreAttached() {
        val minimal = """{"schema":1,"profile":"11.129.0103","kind":"navigation","sourceSession":"a","sequence":2,"sourceElapsedRealtimeNanos":200000000,"mode":2,"valid":false,"reason":"missing-guided-state","current":null,"following":null}"""
        val withCue = fixture().replace("\"sequence\":1", "\"sequence\":2")
            .replace("100900000", "200000000").dropLast(1) + ",\"reason\":\"missing-guided-state\"}"
        for (text in listOf(minimal, withCue)) {
            val value = EmbeddedMapsSnapshotParser.parse(text)!!
            assertEquals(2, value.mode)
            assertEquals("missing-guided-state", value.error)
            assertEquals(200_000_000L, value.observedAtNanos)
            assertNull(value.routeId); assertNull(value.routeGeneration); assertNull(value.metersToCurrent)
            assertNull(value.current); assertNull(value.following)
            assertFalse(value.onRoute); assertFalse(value.completed); assertFalse(value.destinationReached)

            val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
            source.accept(EmbeddedMapsSnapshotParser.parse(fixture())!!, 101, 101)
            source.attach(101)
            assertEquals(MapsTripPhase.GUIDING, source.state.phase)
            source.accept(value, 200, 200)
            assertNull(source.state.guidance); assertNull(source.following)
            assertEquals(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT, source.state.unavailableReason)
            assertFalse(source.idleCompassAllowed)

            val unattached = EmbeddedMapsSource(approved = { it.suggestedManeuver })
            unattached.accept(value, 200, 200)
            unattached.attach(200)
            assertNull(unattached.state.guidance); assertNull(unattached.following)
        }
    }

    @Test fun strictEnvelopeRejectsCoercionDuplicatesTrailingAndUnboundedInput() {
        for (text in listOf(
            fixture().replace("\"sequence\":1", "\"sequence\":\"1\""),
            fixture().replace("\"sequence\":1", "\"sequence\":1.0"),
            fixture().replace("\"onRoute\":true", "\"onRoute\":\"true\""),
            fixture().replace("\"onRoute\":true,", ""),
            fixture().replace("\"routeId\":7,", ""),
            fixture().dropLast(1) + ",\"reason\":5}",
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

    @Test fun nativeBannerAllowsBackgroundRefreshAndRawOffRouteWithoutLosingDiagnostics() {
        for ((rerouting, onRoute) in listOf(true to true, false to false)) {
            val text = fixture().replace("\"rerouting\":false", "\"rerouting\":$rerouting")
                .replace("\"onRoute\":true", "\"onRoute\":$onRoute").dropLast(1) + ",\"nativeGuidanceVisible\":true}"
            val input = EmbeddedMapsSnapshotParser.parse(text)!!
            assertEquals(rerouting, input.rerouting); assertEquals(onRoute, input.onRoute)
            assertEquals(true, input.nativeGuidanceVisible)
            val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
            source.accept(input, 101, 101); source.attach(101)
            assertEquals(MapsTripPhase.GUIDING, source.state.phase)
            assertNotNull(source.state.guidance); assertNotNull(source.following)

            val legacy = EmbeddedMapsSnapshotParser.parse(text.replace(",\"nativeGuidanceVisible\":true", ""))!!
            val legacySource = EmbeddedMapsSource(approved = { it.suggestedManeuver })
            legacySource.accept(legacy, 101, 101); legacySource.attach(101)
            assertNull(legacySource.state.guidance); assertNull(legacySource.following)
        }
    }

    @Test fun nativeBannerCannotOverrideWithdrawalDistanceOrTerminalGates() {
        val visible = fixture().dropLast(1) + ",\"nativeGuidanceVisible\":true}"
        for (text in listOf(
            visible.replace("\"nativeGuidanceVisible\":true", "\"nativeGuidanceVisible\":false"),
            visible.replace("\"newRouteRequested\":false", "\"newRouteRequested\":true"),
            visible.replace("\"locationPending\":false", "\"locationPending\":true"),
            visible.replace("\"destinationReached\":false", "\"destinationReached\":true"),
            visible.replace("\"completed\":false", "\"completed\":true"),
            visible.replace("120.5", "-1"),
            visible.dropLast(1) + ",\"reason\":\"capture-error\"}",
        )) {
            val input = EmbeddedMapsSnapshotParser.parse(text)!!
            val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
            source.accept(input, 101, 101); source.attach(101)
            assertNull(text, source.state.guidance); assertNull(text, source.following)
        }
    }

    @Test fun nativeBannerVisibilityIsStrictOptionalBoolean() {
        assertNull(EmbeddedMapsSnapshotParser.parse(fixture())!!.nativeGuidanceVisible)
        assertNull(EmbeddedMapsSnapshotParser.parse(fixture().dropLast(1) + ",\"nativeGuidanceVisible\":null}")!!.nativeGuidanceVisible)
        for (raw in listOf("\"true\"", "1", "{}"))
            assertNull(EmbeddedMapsSnapshotParser.parse(fixture().dropLast(1) + ",\"nativeGuidanceVisible\":$raw}"))
    }

    @Test fun nullDrivingMetadataKeepsOrdinaryCurrentAndDestinationFollowing() {
        val text = fixture().replace("\"subtype\":\"2\"", "\"subtype\":\"2\",\"drivingSide\":null")
            .replace("\"subtype\":\"0\"", "\"subtype\":\"0\",\"drivingSide\":null")
        val input = EmbeddedMapsSnapshotParser.parse(text)!!
        assertNotNull(input.current); assertNotNull(input.following)
        assertNull(input.current!!.drivingSide); assertNull(input.following!!.drivingSide)
        val source = EmbeddedMapsSource(approved = { it.suggestedManeuver })
        source.accept(input, 101, 101); source.attach(101)
        assertEquals(MapsTripPhase.GUIDING, source.state.phase)
        assertNotNull(source.state.guidance); assertNotNull(source.following)
        // Literal "null" from the former producer remains malformed, never
        // interpreted as trustworthy driving-side evidence for a roundabout.
        val broken = EmbeddedMapsSnapshotParser.parse(text.replace("\"drivingSide\":null", "\"drivingSide\":\"null\""))!!
        assertNull(broken.current); assertNull(broken.following)
    }

    @Test fun offAndUnknownModeNeedNoPair() {
        for (mode in listOf(0, 1, 3, 99)) {
            val value = EmbeddedMapsSnapshotParser.parse("""{"schema":1,"profile":"11.129.0103","kind":"navigation","sourceSession":"a","sequence":2,"sourceElapsedRealtimeNanos":200000000,"mode":$mode}""")!!
            assertEquals(mode, value.mode); assertNull(value.current)
        }
    }
}
