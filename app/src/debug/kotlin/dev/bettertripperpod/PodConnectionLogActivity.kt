package dev.bettertripperpod

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.ble.PodTransportTimeline
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme

class PodConnectionLogActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val entries by PodTransportTimeline.entries.collectAsStateWithLifecycle()
            AppTheme {
                AppScreen(title = stringResource(R.string.pod_connection_log_title), onBack = ::finish) {
                    Text(stringResource(R.string.pod_connection_log_description))
                    if (entries.isEmpty()) {
                        Text(stringResource(R.string.pod_connection_log_empty))
                    } else {
                        val content = entries.asReversed().joinToString("\n") { it.displayLine() }
                        OutlinedButton(onClick = { copyLog(content) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pod_connection_log_copy))
                        }
                        TextButton(onClick = PodTransportTimeline::clear, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pod_connection_log_clear))
                        }
                        SelectionContainer {
                            Text(content, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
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
