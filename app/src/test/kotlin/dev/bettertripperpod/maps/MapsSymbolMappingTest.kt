package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsSymbolMappingTest {
    private val key = MapsSymbolKey(90, 90, "a".repeat(64))

    @Test
    fun allTypedSymbolsRoundTripWithEnabledAndDisabledCorrections() {
        for (maneuver in Maneuver.entries) {
            for (enabled in listOf(true, false)) {
                val mapping = MapsSymbolMapping(key, maneuver, enabled)
                assertEquals(mapping, MapsSymbolMapping.decode(key.encode(), mapping.encode()))
            }
        }
    }

    @Test
    fun oldInstallationsOrChangedProfilesCannotReuseSavedCorrections() {
        val saved = MapsSymbolMapping(key, Maneuver.RIGHT)
        val entries = mapOf("profile" to "maps-v1|build-a|density|locale", key.encode() to saved.encode())
        val profile = entries.getValue("profile")
        assertEquals(listOf(saved), MapsSymbolMapping.forProfile(profile, profile, entries))
        for (changed in listOf(null, "maps-v2|build-a|density|locale", "maps-v1|build-b|density|locale", "other-locale")) {
            assertTrue(MapsSymbolMapping.forProfile(changed, profile, entries).isEmpty())
        }
    }

    @Test
    fun malformedStorageCannotSupplyAnUnknownOrRawCommand() {
        for (bad in listOf("LEFT", "LEFT:yes", "UNKNOWN:true", "10 11 14:true", "LEFT:true:more")) {
            assertNull(MapsSymbolMapping.decode(key.encode(), bad))
        }
        for (badKey in listOf("0:90:${key.digest}", "513:90:${key.digest}", "512:512:${key.digest}", "90:90:bad", "../../frame")) {
            assertNull(MapsSymbolMapping.decode(badKey, "LEFT:true"))
        }
        assertTrue(MapsSymbolMapping.forProfile("same", "same", mapOf(key.encode() to 123)).isEmpty())
    }

    @Test
    fun storageParsingHasAFixedMappingBudget() {
        val entries = (0..99).associate { index ->
            val item = MapsSymbolKey(90, 90, index.toString(16).padStart(64, '0'))
            item.encode() to MapsSymbolMapping(item, Maneuver.STRAIGHT).encode()
        }
        assertEquals(64, MapsSymbolMapping.forProfile("same", "same", entries).size)
    }

    @Test
    fun staleRenderedTogglePreservesTheNewerReviewedManeuver() {
        val rendered = MapsSymbolMapping(key, Maneuver.LEFT)
        val reviewed = MapsSymbolMapping(key, Maneuver.RIGHT)
        val current = MapsSymbolMapping.forProfile("current", "current", mapOf(key.encode() to reviewed.encode()))
        val disabled = MapsSymbolMapping.enabledUpdate(current, rendered.key, false)
        assertEquals(reviewed.copy(enabled = false), disabled)
        assertEquals(reviewed, MapsSymbolMapping.enabledUpdate(listOf(disabled!!), rendered.key, true))
    }

    @Test
    fun staleToggleCannotRecreateARemovedOrProfileInvalidatedMapping() {
        val rendered = MapsSymbolMapping(key, Maneuver.LEFT)
        val other = MapsSymbolMapping(MapsSymbolKey(90, 90, "b".repeat(64)), Maneuver.RIGHT)
        assertNull(MapsSymbolMapping.enabledUpdate(listOf(other), rendered.key, true))
        val invalidated = MapsSymbolMapping.forProfile("new", "old", mapOf(key.encode() to rendered.encode()))
        assertNull(MapsSymbolMapping.enabledUpdate(invalidated, rendered.key, true))
    }
}
