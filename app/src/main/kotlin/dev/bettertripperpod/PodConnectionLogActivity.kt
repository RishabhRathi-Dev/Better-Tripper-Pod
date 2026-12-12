package dev.bettertripperpod

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.net.Uri
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.diagnostics.RideDiagnosticReport
import dev.bettertripperpod.diagnostics.RideDiagnostics
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class PodConnectionLogActivity : PodComponentActivity() {
    private val saveReport = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) exportLog(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RideDiagnostics.start(this)
        setContent {
            val entries by RideDiagnostics.lines.collectAsStateWithLifecycle()
            val recording by RideDiagnostics.recordingEnabled.collectAsStateWithLifecycle()
            var confirmingClear by remember { mutableStateOf(false) }
            AppTheme {
                AppScreen(title = stringResource(R.string.pod_connection_log_title), onBack = ::finish,
                    actions = {
                        TextButton(onClick = { confirmingClear = true }, enabled = entries.isNotEmpty()) {
                            Text(stringResource(R.string.pod_connection_log_clear))
                        }
                    },
                ) {
                    Text(stringResource(R.string.pod_connection_log_description))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                            value = recording, role = Role.Switch,
                            onValueChange = { RideDiagnostics.setRecording(this@PodConnectionLogActivity, it) },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.pod_connection_log_recording), modifier = Modifier.weight(1f))
                        Switch(checked = recording, onCheckedChange = null)
                    }
                    Text(stringResource(if (recording) R.string.pod_connection_log_recording_on
                        else R.string.pod_connection_log_recording_off))
                    Text(stringResource(R.string.pod_connection_log_count, entries.size, RideDiagnosticReport.MAX_ROWS))
                    OutlinedButton(onClick = { RideDiagnostics.mark(this@PodConnectionLogActivity) },
                        enabled = recording, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pod_connection_log_mark))
                    }
                    if (entries.isEmpty()) {
                        Text(stringResource(R.string.pod_connection_log_empty))
                    } else {
                        val preview = RideDiagnosticReport.preview(entries)
                        val content = preview.asReversed().joinToString("\n")
                        OutlinedButton(onClick = {
                            val stamp = DateTimeFormatter.ofPattern("uuuu-MM-dd-HHmmss").format(LocalDateTime.now())
                            saveReport.launch("ride-diagnostics-$stamp.txt")
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pod_connection_log_save))
                        }
                        OutlinedButton(onClick = { copyLog(preview.joinToString("\n")) }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (preview.size == entries.size) stringResource(R.string.pod_connection_log_copy)
                                else stringResource(R.string.pod_connection_log_copy_recent, RideDiagnosticReport.PREVIEW_ROWS))
                        }
                        if (preview.size < entries.size) {
                            Text(stringResource(R.string.pod_connection_log_preview, preview.size, entries.size))
                        }
                        SelectionContainer {
                            Text(content, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                if (confirmingClear) {
                    AlertDialog(
                        onDismissRequest = { confirmingClear = false },
                        title = { Text(stringResource(R.string.pod_connection_log_clear_title)) },
                        text = { Text(stringResource(R.string.pod_connection_log_clear_message)) },
                        confirmButton = {
                            TextButton(onClick = {
                                RideDiagnostics.clear(this@PodConnectionLogActivity)
                                confirmingClear = false
                            }) { Text(stringResource(R.string.pod_connection_log_clear)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmingClear = false }) { Text(stringResource(android.R.string.cancel)) }
                        },
                    )
                }
            }
        }
    }

    private fun exportLog(uri: Uri) {
        val app = applicationContext
        // A chosen document must finish saving even if the Activity is recreated.
        // Capture only application context; the immutable snapshot is bounded.
        reportExports.launch {
            val entries = RideDiagnostics.snapshot(app)
            val saved = withContext(Dispatchers.IO) {
                try {
                    val output = app.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false
                    output.bufferedWriter(Charsets.UTF_8).use { writer ->
                        entries.forEach { writer.appendLine(it) }
                    }
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            Toast.makeText(app,
                if (saved) R.string.pod_connection_log_saved else R.string.pod_connection_log_save_failed,
                Toast.LENGTH_LONG).show()
        }
    }

    private fun copyLog(content: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.pod_connection_log_title), content))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.pod_connection_log_copied, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        val reportExports = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
