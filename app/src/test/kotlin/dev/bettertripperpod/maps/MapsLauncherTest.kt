package dev.bettertripperpod.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapsLauncherTest {
    @Test
    fun acceptsAndTrimsAddressesAndCoordinates() {
        assertEquals("Rue de Rivoli, Paris", MapsLauncher.validateDestination("  Rue de Rivoli, Paris  "))
        assertEquals("महात्मा गांधी मार्ग", MapsLauncher.validateDestination("महात्मा गांधी मार्ग"))
        assertEquals("28.6129,77.2295", MapsLauncher.validateDestination(" 28.6129 , 77.2295 "))
        assertEquals("-90,180", MapsLauncher.validateDestination("-90, 180"))
    }

    @Test
    fun rejectsInvalidCoordinatesAndMalformedAddresses() {
        val invalid = listOf(
            "", " ", "42", "28.6,", "28,61,77,22", "NaN,77", "28,Infinity",
            "1e1,20", "91,77", "28,-181", "90.0000000000000001,0", "Address\nOther address",
        )
        invalid.forEach { assertNull(it, MapsLauncher.validateDestination(it)) }
    }

    @Test
    fun enforcesTheInputSizeBeforeNormalizingWhitespace() {
        val maximum = "A".repeat(MapsLauncher.MAX_DESTINATION_LENGTH)
        assertEquals(maximum, MapsLauncher.validateDestination(maximum))
        assertNull(MapsLauncher.validateDestination("$maximum "))
    }

    @Test
    fun createsAPlaceSearchWithOneEncodedQueryValue() {
        assertEquals("geo:0,0?q=coffee%20shops", MapsLauncher.searchUri("  coffee shops  "))
        assertEquals(
            "geo:0,0?q=Caf%C3%A9%20%2B%20Bar%20%26mode%3Dl%23%25",
            MapsLauncher.searchUri("Café + Bar &mode=l#%"),
        )
        assertEquals("geo:0,0?q=42", MapsLauncher.searchUri("42"))
    }

    @Test
    fun rejectsUnusableSearchQueriesWithoutTruncatingThem() {
        listOf("", "  ", "\u00a0", "hello\nthere", "hello\u0000there").forEach {
            assertNull(MapsLauncher.searchUri(it))
        }
        val maximum = "A".repeat(MapsLauncher.MAX_QUERY_LENGTH)
        assertEquals("geo:0,0?q=$maximum", MapsLauncher.searchUri(maximum))
        assertNull(MapsLauncher.searchUri("$maximum "))
    }
}
