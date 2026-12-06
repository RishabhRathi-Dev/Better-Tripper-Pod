package dev.bettertripperpod

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.diagnostics.RideDiagnostics
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme

class PodConnectionLogActivity : PodComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RideDiagnostics.start(this)
        setContent {
            val entries by RideDiagnostics.lines.collectAsStateWithLifecycle()
            var confirmingClear by remember { mutableStateOf(false) }
            AppTheme {
                AppScreen(title = stringResource(R.string.pod_connection_log_title), onBack = ::finish) {
                    Text(stringResource(R.string.pod_connection_log_description))
                    OutlinedButton(onClick = { RideDiagnostics.mark(this@PodConnectionLogActivity) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pod_connection_log_mark))
                    }
                    if (entries.isEmpty()) {
                        Text(stringResource(R.string.pod_connection_log_empty))
                    } else {
                        val content = entries.asReversed().joinToString("\n")
                        OutlinedButton(onClick = { copyLog(entries.joinToString("\n")) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pod_connection_log_copy))
                        }
                        TextButton(onClick = { confirmingClear = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pod_connection_log_clear))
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

    private fun copyLog(content: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.pod_connection_log_title), content))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.pod_connection_log_copied, Toast.LENGTH_SHORT).show()
    }
}
