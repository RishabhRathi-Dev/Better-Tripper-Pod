package dev.bettertripperpod.maps

import org.junit.Assert.*
import org.junit.Test

class SharedPlaceImportTest {
    @Test fun importsExplicitPlacesAndShareLabelsForConfirmation() {
        assertEquals("28.6129,77.2295", SharedPlaceImport.parse("https://www.google.com/maps/search/?api=1&query=28.6129%2C77.2295")?.place)
        assertEquals("Coffee shop, Main Street", SharedPlaceImport.parse("Coffee shop\nMain Street\nhttps://maps.app.goo.gl/abc")?.place)
        assertEquals("Coffee shop", SharedPlaceImport.parse("Coffee shop")?.place)
    }

    @Test fun keepsOpaqueLinksUnresolvedAndNeverUsesViewportAsDestination() {
        assertNull(SharedPlaceImport.parse("https://maps.app.goo.gl/abc")?.place)
        assertNotNull(SharedPlaceImport.parse("https://maps.app.goo.gl/abc")?.mapsUrl)
        assertNull(SharedPlaceImport.parse("https://www.google.com/maps/@28.6,77.2,15z")?.place)
    }

    @Test fun rejectsAmbiguousOrHostileShares() {
        for (text in listOf("https://maps.google.com.attacker.test/maps?q=Park", "https://attacker@maps.google.com/?q=Park",
            "https://www.google.com/search?q=Park", "https://maps.google.com/?q=One&q=Two", "A".repeat(4097),
            "Park\u0000", "https://maps.app.goo.gl/a https://maps.app.goo.gl/b")) {
            assertNull(text, SharedPlaceImport.parse(text))
        }
    }

    @Test fun invalidExplicitPlacesDoNotFallBackToTheAccompanyingMessage() {
        for (query in listOf("q=91%2C0", "q=", "q", "destination=NaN%2C77", "query=Park%00", "q=content%3A%2F%2Fcontacts%2F1")) {
            assertNull(query, SharedPlaceImport.parse("A different cafe\nhttps://maps.google.com/?$query"))
        }
    }

    @Test fun unsupportedLinksNeverBecomeLiteralAddressDrafts() {
        for (text in listOf("content://contacts/1", "file:///private/place.txt", "intent://maps/#Intent;end",
            "javascript:location.href='x'", "mailto:rider@example.com", "geo:0,0?q=Park", "http://",
            "content://contacts/1 https://maps.app.goo.gl/abc")) {
            assertNull(text, SharedPlaceImport.parse(text))
        }
        assertEquals("Park", SharedPlaceImport.parse("HTTPS://MAPS.GOOGLE.COM/?q=Park")?.place)
    }

    @Test fun onlyBoundedTextOnlySharePayloadsAreAccepted() {
        assertTrue(SharedPlaceImport.acceptsTextPayload(false, 0, false))
        assertTrue(SharedPlaceImport.acceptsTextPayload(false, 1, false))
        assertFalse(SharedPlaceImport.acceptsTextPayload(true, 1, false))
        assertFalse(SharedPlaceImport.acceptsTextPayload(false, 1, true))
        assertFalse(SharedPlaceImport.acceptsTextPayload(false, 5, false))
    }
}
