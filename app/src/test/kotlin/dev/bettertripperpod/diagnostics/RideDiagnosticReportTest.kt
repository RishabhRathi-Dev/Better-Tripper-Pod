package dev.bettertripperpod.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RideDiagnosticReportTest {
    @Test fun longerRideRetainsRecentRowsInOriginalOrder() {
        val rows = (0 until 2_500).map { "2026-12-12 19:00:00 · event $it" }
        val retained = RideDiagnosticReport.retain(rows)
        assertEquals(2_000, retained.size)
        assertEquals(rows.subList(500, 2_500), retained)
        assertEquals(rows.takeLast(400), RideDiagnosticReport.preview(retained))
    }

    @Test fun oldReportsLoadWithoutLosingRowsAndEmptyReportStaysEmpty() {
        val old = (0 until 400).map { "event $it" }
        assertEquals(old, RideDiagnosticReport.retain(old))
        assertEquals(old, RideDiagnosticReport.preview(old))
        assertTrue(RideDiagnosticReport.retain(emptyList()).isEmpty())
    }

    @Test fun invalidRowsDoNotDisplaceValidHistory() {
        val valid = List(2_000) { "event $it" }
        assertEquals(valid, RideDiagnosticReport.retain(valid + listOf("", " ", "x".repeat(321))))
    }
}
