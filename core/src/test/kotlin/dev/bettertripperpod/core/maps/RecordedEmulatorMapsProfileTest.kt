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

class RecordedEmulatorMapsProfileTest {
    private val profile = RecordedEmulatorMapsProfile
    private val device = RecordedEmulatorMapsProfile.Device(true, 35, 420, Locale.US, "11.129.0103")
    private val fixtures = assertNotNull(javaClass.getResourceAsStream("/maps/observed-turn-notifications.tsv"))
        .bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith('#') }.map { line ->
                val (capture, title, edge, fingerprint, maneuver) = line.split('\t')
                val meters = line.substringAfterLast('\t').toInt()
                val bitmap = RecordedEmulatorMapsProfile.Bitmap(edge.toInt(), edge.toInt(), fingerprint)
                TurnFixture(capture, title, bitmap, Guidance(Maneuver.valueOf(maneuver), meters))
            }.toList()
        }

    @Test
    fun readsOnlyTheCapturedTurns() {
        val emulator = fixtures.filter { it.bitmap.width == 126 }
        assertEquals(setOf(Maneuver.RIGHT, Maneuver.LEFT), emulator.map { it.expected.maneuver }.toSet())
        for (fixture in emulator) {
            assertEquals(
                GuidanceReading.Available(fixture.expected),
                profile.read(device, isNavigation = true, fixture.title, fixture.bitmap),
                fixture.capture,
            )
        }
    }

    @Test
    fun theCapturedPhoneTurnIsAvailableForParkedComparisonOnly() {
        val fixture = fixtures.single { it.capture == "parked-phone-left" }
        val unsupported = GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        assertEquals(
            GuidanceReading.Available(fixture.expected),
            profile.readCandidate(isNavigation = true, fixture.title, Locale.US, fixture.bitmap),
        )
        assertEquals(unsupported, profile.read(device, isNavigation = true, fixture.title, fixture.bitmap))
        assertEquals(unsupported, profile.readCandidate(isNavigation = true, fixture.title, Locale.UK, fixture.bitmap))
        val wrongSize = RecordedEmulatorMapsProfile.Bitmap(126, 126, fixture.bitmap.fingerprint)
        assertEquals(
            GuidanceReading.Unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER),
            profile.readCandidate(isNavigation = true, fixture.title, Locale.US, wrongSize),
        )
        val differentArrow = fixture.bitmap.copy(fingerprint = "0".repeat(64))
        assertEquals(
            GuidanceReading.Unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER),
            profile.readCandidate(isNavigation = true, fixture.title, Locale.US, differentArrow),
        )
        assertEquals(
            GuidanceReading.Unavailable(GuidanceUnavailableReason.MISSING_DISTANCE),
            profile.readCandidate(isNavigation = true, "0 m", Locale.US, fixture.bitmap),
        )
    }

    @Test
    fun thePreviouslyVerifiedPhoneCueRequiresTheCapturedPhoneConfigurationAndExactArrow() {
        val phone = RecordedEmulatorMapsProfile.Device(false, 34, 480, Locale.US, "26.48.00.1027729593", "CPH2401")
        val fixture = fixtures.single { it.capture == "parked-phone-left" }
        val emulatorLeft = fixtures.single { it.bitmap.width == 126 && it.expected.maneuver == Maneuver.LEFT }
        assertEquals(
            GuidanceReading.Available(fixture.expected),
            profile.readVerifiedPhoneCue(phone, true, fixture.title, fixture.bitmap),
        )
        for (other in listOf(
            phone.copy(isEmulator = true),
            phone.copy(model = "CPH2402"),
            phone.copy(androidSdk = 35),
            phone.copy(densityDpi = 420),
            phone.copy(locale = Locale.UK),
            phone.copy(mapsVersion = "26.48.00.1027729594"),
        )) {
            assertNull(profile.readVerifiedPhoneCue(other, true, fixture.title, fixture.bitmap))
        }
        assertNull(profile.readVerifiedPhoneCue(phone, true, emulatorLeft.title, emulatorLeft.bitmap))
        assertNull(profile.readVerifiedPhoneCue(phone, true, fixture.title, fixture.bitmap.copy(height = 89)))
        assertNull(profile.readVerifiedPhoneCue(phone, true, fixture.title, fixture.bitmap.copy(fingerprint = "0".repeat(64))))
        assertNull(profile.readVerifiedPhoneCue(phone, false, fixture.title, fixture.bitmap))
        assertNull(profile.readVerifiedPhoneCue(phone, true, "0 m", fixture.bitmap))
        assertNull(profile.readVerifiedPhoneCue(phone, true, "3.1 km · some street", fixture.bitmap))
    }

    @Test
    fun theSameDataIsUnavailableWithoutTheVerifiedLayoutAndDevice() {
        val fixture = fixtures.first()
        val unsupported = GuidanceReading.Unavailable(GuidanceUnavailableReason.UNSUPPORTED_LAYOUT)
        for (other in listOf(
            device.copy(isEmulator = false),
            device.copy(androidSdk = 36),
            device.copy(densityDpi = 440),
            device.copy(locale = Locale.UK),
            device.copy(mapsVersion = "unknown"),
        )) {
            assertEquals(unsupported, profile.read(other, isNavigation = true, fixture.title, fixture.bitmap))
        }
        assertEquals(unsupported, profile.read(device, isNavigation = false, fixture.title, fixture.bitmap))
        val differentShape = fixture.bitmap.copy(width = 124)
        assertEquals(unsupported, profile.read(device, isNavigation = true, fixture.title, differentShape))
        assertEquals(
            GuidanceReading.Unavailable(GuidanceUnavailableReason.UNKNOWN_MANEUVER),
            profile.read(device, isNavigation = true, fixture.title, fixture.bitmap.copy(fingerprint = "0".repeat(64))),
        )
    }

    @Test
    fun missingZeroAndCombinedTitlesCannotProduceATurn() {
        val fixture = fixtures.first()
        for (title in listOf(null, "", "0 m")) {
            assertEquals(
                GuidanceReading.Unavailable(GuidanceUnavailableReason.MISSING_DISTANCE),
                profile.read(device, isNavigation = true, title, fixture.bitmap),
            )
        }
        for (title in listOf("100 ft · some street", "1".repeat(DistanceParser.MAX_TOKEN_LENGTH + 1))) {
            assertEquals(
                GuidanceReading.Unavailable(GuidanceUnavailableReason.INVALID_DISTANCE),
                profile.read(device, isNavigation = true, title, fixture.bitmap),
            )
        }
    }

    private data class TurnFixture(
        val capture: String,
        val title: String,
        val bitmap: RecordedEmulatorMapsProfile.Bitmap,
        val expected: Guidance,
    )
}
