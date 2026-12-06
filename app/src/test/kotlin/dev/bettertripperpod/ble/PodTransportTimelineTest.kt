package dev.bettertripperpod.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PodTransportTimelineTest {
    @Test
    fun retainsOnlyTheNewestEntriesInObservedOrderAndCanBeCleared() {
        val buffer = PodTransportTimelineBuffer(capacity = 2)
        val connected = benchEvent(11_000, PodTransportEvent.CONNECTED)
        val sampleEnded = benchEvent(20_000, PodTransportEvent.SAMPLE_ENDED)
        val disconnected = benchEvent(35_000, PodTransportEvent.DISCONNECTED)

        buffer.append(connected)
        buffer.append(sampleEnded)
        buffer.append(disconnected)

        assertEquals(listOf(sampleEnded, disconnected), buffer.entries.value)
        buffer.clear()
        assertTrue(buffer.entries.value.isEmpty())
    }

    @Test
    fun rendersObservedStatusAndTrafficWithoutRequiringFreeText() {
        val disconnect = benchEvent(22_041, PodTransportEvent.DISCONNECTED)
            .copy(
                code = 19,
                lastSubmittedWrite = PodWriteCategory.KEEPALIVE,
                confirmedWrites = PodWriteAges(
                    PodWriteAge(PodWriteCategory.KEEPALIVE, 1_165),
                    PodWriteAge(PodWriteCategory.TEST_DISPLAY, 5_305),
                ),
            )
        val plannedEnd = benchEvent(93_000, PodTransportEvent.BENCH_LIMIT).copy(durationMillis = 90_000)

        assertEquals(
            "+22.041 s · Setup and tests · ready · Android reported the link disconnected · Android status 19" +
                " · Last submitted write: keepalive · Last Android-confirmed write: keepalive (1.165 s ago)" +
                " · Last Android-confirmed display: test display (5.305 s ago)",
            disconnect.displayLine(),
        )
        assertTrue(plannedEnd.displayLine().contains("Bench closed after its planned time limit · 90 s"))
    }

    @Test
    fun idleCallbacksKeepTheLatestConfirmedDisplayAgeAndEachLinkStartsFresh() {
        val writes = PodWriteHistory()
        assertEquals(PodWriteAges(null, null), writes.agesAt(5_000L))

        writes.confirmed(PodWriteCategory.TEST_DISPLAY, 6_000L)
        writes.confirmed(PodWriteCategory.KEEPALIVE, 9_700L)
        writes.confirmed(PodWriteCategory.TEST_CLOCK, 10_200L)

        assertEquals(
            PodWriteAges(PodWriteAge(PodWriteCategory.TEST_CLOCK, 1_000L), PodWriteAge(PodWriteCategory.TEST_DISPLAY, 5_200L)),
            writes.agesAt(11_200L),
        )
        assertEquals(PodWriteAges(null, null), PodWriteHistory().agesAt(11_200L))

        writes.confirmed(PodWriteCategory.MAPS_DISPLAY, 13_000L)
        val confirmedMaps = PodWriteAge(PodWriteCategory.MAPS_DISPLAY, 100L)
        assertEquals(PodWriteAges(confirmedMaps, confirmedMaps), writes.agesAt(13_100L))
    }

    private fun benchEvent(elapsed: Long, event: PodTransportEvent) = PodTransportTimelineEntry(
        elapsed, PodBenchTransport.Mode.BENCH, PodBenchTransport.Phase.READY, event,
    )
}
