package dev.bettertripperpod.diagnostics

/** Serialized recording state. Pausing or clearing never discards the saved preference. */
internal class RideDiagnosticBuffer(initialRows: List<String>, enabled: Boolean) {
    var rows: List<String> = RideDiagnosticReport.retain(initialRows)
        private set
    var recordingEnabled: Boolean = enabled
        private set

    fun record(row: String): Boolean {
        if (!recordingEnabled) return false
        rows = (rows + row.take(RideDiagnosticReport.MAX_LINE_LENGTH)).takeLast(RideDiagnosticReport.MAX_ROWS)
        return true
    }

    fun setRecording(enabled: Boolean) { recordingEnabled = enabled }

    fun clear() { rows = emptyList() }
}
