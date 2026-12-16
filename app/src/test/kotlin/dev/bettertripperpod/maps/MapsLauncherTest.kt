package dev.bettertripperpod.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapsLauncherTest {
    @Test
    fun opaqueShortLinksTargetThePinnedMapsActivityAndKeepTheirToken() {
        val target = checkNotNull(MapsLauncher.sharedPlaceTarget("HTTPS://MAPS.APP.GOO.GL/AbC9?x=Y%2Bz#Frag"))
        assertEquals("https://maps.app.goo.gl/AbC9?x=Y%2Bz#Frag", target.url)
        assertEquals("com.google.android.maps.MapsActivity", target.activityClass)
        val normal = checkNotNull(MapsLauncher.sharedPlaceTarget("HTTPS://WWW.GOOGLE.COM/maps/place/Caf%C3%A9"))
        assertEquals("https://www.google.com/maps/place/Caf%C3%A9", normal.url)
        assertNull(normal.activityClass)
    }

    @Test
    fun shortLinkRoutingDoesNotBroadenShareAcceptance() {
        for (url in listOf("https://maps.app.goo.gl.example.com/AbC", "https://maps.app.goo.gl@evil.example/AbC",
            "https://maps.app.goo.gl:444/AbC", "intent://maps.app.goo.gl/AbC", "https://maps.app.goo.gl/" + "a".repeat(4096))) {
            assertNull(url, MapsLauncher.sharedPlaceTarget(url))
        }
    }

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

    @Test
    fun directionsParametersKeepStopsInOrderAndUseCurrentLocation() {
        val request = MapsRouteRequest(
            intermediateStops = listOf(" 28.6129 , 77.2295 ", "Café + Bar &mode=l#", "A%7CB"),
            destination = " Rue de Rivoli, Paris ",
            mode = MapsTravelMode.TwoWheeler,
        )

        assertEquals(
            mapOf(
                "api" to "1",
                "destination" to "Rue de Rivoli, Paris",
                "waypoints" to "28.6129,77.2295|Café + Bar &mode=l#|A%7CB",
                "travelmode" to "two-wheeler",
                "dir_action" to "navigate",
            ),
            MapsLauncher.directionsParameters(request),
        )
        assertEquals(
            "driving",
            MapsLauncher.directionsParameters(request.copy(mode = MapsTravelMode.Driving))?.get("travelmode"),
        )
    }

    @Test
    fun rejectsMissingOrExcessStopsAndInvalidPlacesBeforeEncoding() {
        val stops = List(MapsLauncher.MAX_INTERMEDIATE_STOPS) { "Stop ${it + 1}" }
        val request = MapsRouteRequest(stops, "Destination", MapsTravelMode.Driving)
        assertEquals(stops.joinToString("|"), MapsLauncher.directionsParameters(request)?.get("waypoints"))
        assertNull(MapsLauncher.directionsParameters(request.copy(intermediateStops = emptyList())))
        assertNull(MapsLauncher.directionsParameters(request.copy(intermediateStops = stops + "Extra stop")))

        val invalidPlaces = listOf("", "Stop\nTwo", "Stop | Two", "91,0", "A".repeat(201))
        for (place in invalidPlaces) {
            assertNull(MapsLauncher.directionsParameters(request.copy(intermediateStops = listOf("First", place))))
            assertNull(MapsLauncher.directionsParameters(request.copy(destination = place)))
        }
    }
}
