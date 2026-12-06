package dev.bettertripperpod

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role

@Composable
internal fun OfflinePreparation() {
    var open by rememberSaveable { mutableStateOf(false) }
    var area by rememberSaveable { mutableStateOf(false) }
    var voice by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(stringResource(R.string.offline_prepare)) }
    if (open) Column {
        Text(stringResource(R.string.offline_help))
        OfflineCheck(area, { area = it }, R.string.offline_area)
        OfflineCheck(voice, { voice = it }, R.string.offline_voice)
        if (area && voice) Text(stringResource(R.string.offline_ready))
    }
}

@Composable
private fun OfflineCheck(checked: Boolean, change: (Boolean) -> Unit, label: Int) {
    Row(Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = change), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null)
        Text(stringResource(label))
    }
}
