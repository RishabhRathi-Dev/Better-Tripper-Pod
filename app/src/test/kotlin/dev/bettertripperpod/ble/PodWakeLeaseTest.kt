package dev.bettertripperpod.ble

import org.junit.Assert.*
import org.junit.Test

class PodWakeLeaseTest {
    private var now = 0L
    private var heldUntil = 0L
    private val acquisitions = mutableListOf<Long>()
    private var releases = 0
    private val lease = PodWakeLease(
        acquire = { acquisitions += it; heldUntil = now + it },
        release = { releases++; heldUntil = now },
        isHeld = { now < heldUntil },
    )

    @Test fun idleDoesNotAcquireAndAnActiveDeadlineHasABoundedPlatformTimeout() {
        assertTrue(lease.update(now, null))
        assertTrue(acquisitions.isEmpty())
        assertTrue(lease.update(now, 30_000))
        assertEquals(listOf(15_000L), acquisitions)
        now = 1_000
        assertTrue(lease.update(now, 31_000))
        assertEquals(1, acquisitions.size)
        now = 12_000
        assertTrue(lease.update(now, 42_000))
        assertEquals(listOf(15_000L, 15_000L), acquisitions)
        now = 27_000
        assertFalse(now < heldUntil) // Even a stalled owner cannot hold this lock indefinitely.
    }

    @Test fun withdrawalAndConnectionClosureReleaseImmediately() {
        lease.update(now, 30_000)
        now = 100
        lease.update(now, null)
        assertEquals(1, releases)
        assertFalse(now < heldUntil)
        lease.update(now, 30_100)
        lease.close()
        lease.close()
        assertEquals(2, releases)
        assertFalse(now < heldUntil)
    }

    @Test fun shortSetupAndPendingWriteDeadlinesUseOnlyAOneSecondGrace() {
        lease.update(now, 2_500)
        assertEquals(listOf(3_500L), acquisitions)
        now = 2_500
        lease.update(now, 2_500)
        assertEquals(1, releases)
        assertFalse(now < heldUntil)
    }

    @Test fun failedAcquisitionCanRetryWithoutPretendingTheCpuIsHeld() {
        var permitted = false
        val retry = PodWakeLease(
            acquire = { timeout -> if (permitted) heldUntil = now + timeout else throw SecurityException() },
            release = { heldUntil = now }, isHeld = { now < heldUntil },
        )
        assertFalse(retry.update(now, 5_000))
        permitted = true
        assertTrue(retry.update(now, 5_000))
        assertEquals(6_000L, heldUntil)
    }
}
