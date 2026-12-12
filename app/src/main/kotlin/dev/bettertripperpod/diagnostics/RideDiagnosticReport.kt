package dev.bettertripperpod.diagnostics

/** Bounds storage, screen layout and clipboard transactions independently. */
internal object RideDiagnosticReport {
    const val MAX_ROWS = 2_000
    const val PREVIEW_ROWS = 400
    const val MAX_LINE_LENGTH = 320
    const val MAX_FILE_BYTES = MAX_ROWS * MAX_LINE_LENGTH * 4L

    fun retain(rows: List<String>): List<String> = rows
        .filter { it.isNotBlank() && it.length <= MAX_LINE_LENGTH }
        .takeLast(MAX_ROWS)

    fun preview(rows: List<String>): List<String> = rows.takeLast(PREVIEW_ROWS)
}
