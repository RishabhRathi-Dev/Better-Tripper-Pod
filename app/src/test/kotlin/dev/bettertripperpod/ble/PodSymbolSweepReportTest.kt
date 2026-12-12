package dev.bettertripperpod.ble

import dev.bettertripperpod.core.protocol.PodAppearance
import org.junit.Assert.*
import org.junit.Test

class PodSymbolSweepReportTest {
    @Test fun interruptedCheckpointKeepsCompletedCasesAndFlagsWithoutClaimingPhysicalPasses() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.NIGHT, 100)
        val first = checkNotNull(sweep.state?.current).token
        sweep.onWriteSubmitted(first, 200)
        sweep.onWriteCompleted(first, 400)
        sweep.markFailed(first)
        sweep.tick(3_400)
        sweep.onWriteSubmitted(checkNotNull(sweep.state?.current).token, 3_500)
        val state = checkNotNull(sweep.state)
        val restored = checkNotNull(PodSymbolSweepReport.restore(
            PodSymbolSweepReport.checkpoint(state, PodSymbolSweepReport.text(state)),
        ))

        assertTrue(restored.contains("Status: Interrupted"))
        assertFalse(restored.contains("Status: In progress"))
        assertTrue(restored.contains("Android write: callback completed · Visual: rider marked missing or wrong"))
        assertTrue(restored.contains("Android write: interrupted before a callback was recorded · Visual: not reviewed"))
        assertEquals(52, restored.lineSequence().count { it.contains("Android write: not attempted") })
        assertTrue(restored.contains("Unflagged cases are not physical passes."))
        assertTrue(restored.contains("Appearance: night"))
    }

    @Test fun completedReportRoundTripsAllSlotsAndRefreshFailureStaysDistinctFromVisualFailure() {
        val sweep = PodSymbolSweep()
        sweep.start(PodAppearance.DAY, 100)
        var time = 100L
        while (sweep.state?.active == true) {
            val token = checkNotNull(sweep.state?.current).token
            sweep.onWriteSubmitted(token, time + 200)
            sweep.onWriteCompleted(token, time + 400)
            time += 3_400
            sweep.tick(time)
        }
        val complete = checkNotNull(sweep.state)
        val text = PodSymbolSweepReport.text(complete)
        assertEquals(text, PodSymbolSweepReport.restore(PodSymbolSweepReport.checkpoint(complete, text)))
        assertTrue(text.contains("Status: Sequence completed"))
        assertEquals(32, text.lineSequence().count { it.contains(" · current · ") })
        assertEquals(14, text.lineSequence().count { it.contains(" · following · ") })
        assertEquals(8, text.lineSequence().count { it.contains(" · compass · ") })
        assertEquals(54, text.lineSequence().count { it.contains("Visual: not reviewed") })
        assertTrue(text.contains("54 cases: 32 main arrows, 14 following arrows, 8 compass sectors."))
        assertTrue(text.contains("54/54 · compass · "))
        assertTrue(text.contains("main=09, following=FF"))
        assertTrue(text.contains("sector=10"))

        sweep.start(PodAppearance.DAY, time)
        val token = checkNotNull(sweep.state?.current).token
        sweep.onWriteSubmitted(token, time + 200)
        sweep.onWriteCompleted(token, time + 400)
        sweep.fail(token, time + 600)
        val failed = PodSymbolSweepReport.text(checkNotNull(sweep.state))
        assertTrue(failed.contains("refresh failed after an earlier completed callback · Visual: not reviewed"))
        assertFalse(failed.contains("Visual: rider marked"))
    }

    @Test fun malformedOrOversizedCheckpointsAreNotShownAsReports() {
        val state = PodSymbolSweep().start(PodAppearance.DAY, 100)
        val good = PodSymbolSweepReport.checkpoint(state, PodSymbolSweepReport.text(state))
        for (bad in listOf("", good.replace("REPORT_V1", "REPORT_V2"),
            good.replaceFirst("RUNNING", "UNKNOWN"), good + '\u0000',
            good + "x".repeat(PodSymbolSweepReport.MAX_BYTES),
            good.replaceFirst("Status: In progress", "Status: Sequence completed"))) {
            assertNull(PodSymbolSweepReport.restore(bad))
        }
    }

    @Test fun previousSeventyTwoCaseReportsRemainReadableAfterTheInventoryChange() {
        val previous = buildString {
            appendLine("BTP_SYMBOL_SWEEP_REPORT_V1")
            appendLine("COMPLETED")
            appendLine("Better Tripper Pod — parked symbol sweep")
            appendLine("Status: Sequence completed")
            appendLine("72 cases: 32 main arrows, 32 following arrows, 8 compass sectors.")
            repeat(72) { index ->
                appendLine("${index + 1}/72 · following · clockwise roundabout 1 · main=09, following=0B")
                appendLine("  Android write: callback completed · Visual: not reviewed")
            }
        }
        val restored = checkNotNull(PodSymbolSweepReport.restore(previous))
        assertTrue(restored.contains("72/72"))
        assertEquals(72, restored.lineSequence().count { it.contains("Visual: not reviewed") })
    }
}
