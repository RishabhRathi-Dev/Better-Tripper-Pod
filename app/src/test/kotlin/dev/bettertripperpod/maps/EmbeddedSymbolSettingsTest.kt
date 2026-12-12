package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.*
import org.junit.Test
import java.io.StringReader
import java.io.StringWriter
import java.util.Properties

class EmbeddedSymbolSettingsTest {
    private val profile = EmbeddedSymbolProfile("app.bettertripper.android.apps.maps", 1067529190L,
        EmbeddedMapsSource.PROFILE, "device/build")
    private val right = EmbeddedMapsStep(1, "ic_turn_right", false, "3", "2", "2")
    private val left = right.copy(mirrored = true, side = "1")

    @Test fun updatingThePayloadRetainsBothCorrectionsAndExplicitDisabledDefaults() {
        val overrides = listOf(EmbeddedSymbolMapping(right.symbolKey, Maneuver.KEEP_RIGHT),
            EmbeddedSymbolMapping(left.symbolKey, Maneuver.LEFT, enabled = false))
        val properties = EmbeddedSymbolSettings.write(profile, overrides)
        val legacyProfile = "${profile.packageName}|${profile.versionCode}|1000|device/build"
        for (key in listOf(profile.storageKey, legacyProfile)) {
            properties.setProperty("profile", key)
            val disk = StringWriter().also { properties.store(it, null) }.toString()
            val loaded = EmbeddedSymbolSettings.read(profile.copy(), Properties().apply { load(StringReader(disk)) })
                .associateBy { it.symbolKey }
            assertEquals(overrides.toSet(), loaded.values.toSet())
            assertEquals(Maneuver.KEEP_RIGHT, EmbeddedMapsSymbolRecognizer.resolve(right, loaded[right.symbolKey]))
            assertNull(EmbeddedMapsSymbolRecognizer.resolve(left, loaded[left.symbolKey]))
        }
        assertTrue(EmbeddedSymbolSettings.read(profile.copy(versionCode = 1067529191), properties).isEmpty())
    }

    @Test fun cleanStorageAndResetKeepEveryBuiltInAvailableWithoutCreatingFakeCorrections() {
        for (storage in listOf(Properties(), EmbeddedSymbolSettings.write(profile, emptyList()))) {
            assertTrue(EmbeddedSymbolSettings.read(profile, storage).isEmpty())
            assertEquals(Maneuver.entries.toSet(), EmbeddedMapsSymbolRecognizer.defaults.map { it.maneuver }.toSet())
            for (symbol in EmbeddedMapsSymbolRecognizer.defaults) {
                assertEquals(symbol.maneuver, EmbeddedMapsSymbolRecognizer.resolve(symbol.step, null))
            }
        }
    }

    @Test fun corruptOrUnboundedSettingsCannotSupplyMappings() {
        val storage = EmbeddedSymbolSettings.write(profile, emptyList()).apply {
            setProperty("symbol.", "LEFT:true")
            setProperty("symbol.invalid", "RAW_COMMAND:true")
            setProperty("symbol.flag", "LEFT:yes")
            setProperty("symbol.extra", "LEFT:true:extra")
            setProperty("symbol." + "x".repeat(513), "LEFT:true")
        }
        assertTrue(EmbeddedSymbolSettings.read(profile, storage).isEmpty())
        val many = EmbeddedSymbolSettings.write(profile, emptyList()).apply {
            repeat(100) { setProperty("symbol.key$it", "LEFT:true") }
        }
        assertEquals(EmbeddedSymbolSettings.MAX_CORRECTIONS, EmbeddedSymbolSettings.read(profile, many).size)
    }
}
