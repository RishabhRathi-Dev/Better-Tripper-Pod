package dev.bettertripperpod.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodReconnectBackoffTest {
    @Test
    fun recoveryMatchesTheRememberedAddressEvenWithoutAnAdvertisedName() {
        val remembered = "00:11:22:33:44:55"
        val other = "00:11:22:33:44:66"
        assertTrue(PodBenchTransport.isPodAdvertisement(remembered, remembered, null))
        assertFalse(PodBenchTransport.isPodAdvertisement(remembered, other, "RE_DISP"))
        assertTrue(PodBenchTransport.isPodAdvertisement(null, other, "RE_DISP"))
        assertFalse(PodBenchTransport.isPodAdvertisement(null, remembered, null))
    }

    @Test
    fun anEstablishedSessionKeepsRetryingWithACappedDelay() {
        val backoff = PodReconnectBackoff()
        assertEquals(listOf(1_000L, 3_000L, 8_000L, 30_000L, 60_000L, 60_000L),
            List(6) { backoff.next(now = 10_000, readyAt = null) })
    }

    @Test
    fun onlyStableConnectionsOrExplicitResetRestartTheDelay() {
        val backoff = PodReconnectBackoff()
        assertEquals(1_000L, backoff.next(now = 10_000, readyAt = 9_000))
        assertEquals(3_000L, backoff.next(now = 12_000, readyAt = 11_000))
        assertEquals(1_000L, backoff.next(now = 42_000, readyAt = 12_000))
        assertEquals(3_000L, backoff.next(now = 42_000, readyAt = null))
        backoff.reset()
        assertEquals(1_000L, backoff.next(now = 42_000, readyAt = null))
    }
}
