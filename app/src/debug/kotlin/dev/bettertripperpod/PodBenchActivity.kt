package dev.bettertripperpod

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.bettertripperpod.ble.PodBenchTransport
import dev.bettertripperpod.ble.PodBenchTransport.Phase
import dev.bettertripperpod.ble.PodBenchReferenceScreens
import dev.bettertripperpod.ble.PodBenchSession
import dev.bettertripperpod.ble.PodBenchSymbol
import dev.bettertripperpod.ble.PodBenchSymbols
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme
import kotlinx.coroutines.launch

class PodBenchActivity : ComponentActivity() {
    private lateinit var transport: PodBenchTransport
    private var benchState by mutableStateOf<PodBenchTransport.State?>(null)
    private var hasNearbyAccess by mutableStateOf(false)
    private var pin by mutableStateOf("")
    private var showConfirmation by mutableStateOf(false)
    private var showSymbolLibrary by mutableStateOf(false)
    private var displayedLibrarySymbol by mutableStateOf<PodBenchSymbol?>(null)

    private val requestNearbyAccess = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { transport.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        transport = PodBenchSession.transport(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                PodBenchSession.state.collect { it?.let(::showTransportState) }
            }
        }
        transport.refresh()
        setContent {
            AppTheme {
                AppScreen(title = stringResource(R.string.pod_probe_title), onBack = ::finish) {
                    benchState?.let { BenchControls(it) }
                }
            }
        }
        findViewById<View>(android.R.id.content).apply {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }
    }

    override fun onResume() {
        super.onResume()
        transport.onResume()
    }

    override fun onPause() {
        pin = ""
        showConfirmation = false
        showSymbolLibrary = false
        transport.onPause()
        super.onPause()
    }

    private fun showTransportState(state: PodBenchTransport.State) {
        hasNearbyAccess = PodBenchTransport.BLE_PERMISSIONS.all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        if (state.phase != Phase.AWAITING_PIN) pin = ""
        if (state.phase != Phase.PROVISIONAL) showConfirmation = false
        if (state.phase != Phase.READY) showSymbolLibrary = false
        if (!state.sampleActive) displayedLibrarySymbol = null
        benchState = state
    }

    private fun openBluetoothSettings() {
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.pod_bluetooth_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun submitPin() {
        if (pin.length != PIN_LENGTH) return
        val entered = pin
        pin = ""
        transport.submitPin(entered)
    }

    @Composable
    private fun BenchControls(state: PodBenchTransport.State) {
        val stopped = state.phase == Phase.IDLE || state.phase == Phase.ERROR
        Text(stringResource(R.string.pod_bench_instructions), style = MaterialTheme.typography.bodyMedium)
        if (state.phase == Phase.READY) Text(stringResource(R.string.pod_bench_sample_behavior))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = MaterialTheme.shapes.medium,
        ) {
            Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(state.message, style = MaterialTheme.typography.titleMedium)
                if (state.receiverWrites > 0) {
                    Text(pluralStringResource(
                        R.plurals.pod_bench_receiver_writes,
                        state.receiverWrites,
                        state.receiverWrites,
                    ))
                }
                if (state.sampleActive) {
                    val symbol = displayedLibrarySymbol
                    Text(when {
                        symbol != null -> stringResource(R.string.pod_bench_library_displaying, symbol.label)
                        state.referenceSampleActive -> stringResource(R.string.pod_hardware_reference_active)
                        else -> stringResource(R.string.pod_bench_sample_active)
                    })
                }
            }
        }
        if (!hasNearbyAccess) {
            Button(
                onClick = { requestNearbyAccess.launch(PodBenchTransport.BLE_PERMISSIONS) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_bench_grant_nearby)) }
        } else if (stopped && state.hasRememberedPod) {
            Button(onClick = { PodBenchSession.begin(this, reconnect = true) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_reconnect_remembered))
            }
            OutlinedButton(onClick = { PodBenchSession.begin(this, reconnect = false) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_scan))
            }
        } else if (stopped || state.phase == Phase.SELECT) {
            Button(onClick = {
                if (state.phase == Phase.SELECT) transport.scan() else PodBenchSession.begin(this, reconnect = false)
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_scan))
            }
        }
        if (stopped) {
            TextButton(onClick = { startActivity(Intent(this, PodConnectionLogActivity::class.java)) }) {
                Text(stringResource(R.string.pod_connection_log_title))
            }
        }
        state.candidates.forEach { candidate ->
            OutlinedButton(onClick = { transport.connect(candidate.index) }, modifier = Modifier.fillMaxWidth()) {
                Text(candidate.label)
            }
        }
        if (state.phase == Phase.AWAITING_PIN) PinControls()
        if (state.phase == Phase.PROVISIONAL) {
            Button(onClick = { showConfirmation = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_confirm))
            }
        }
        if (state.phase == Phase.READY) {
            Button(onClick = { showSymbolLibrary = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_library_open))
            }
            if (state.sampleActive) {
                OutlinedButton(onClick = transport::stopSample, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.pod_bench_clear_sample))
                }
            }
            SectionTitle(stringResource(R.string.pod_bench_basic_symbols))
            for (maneuver in Maneuver.entries) {
                OutlinedButton(
                    onClick = {
                        displayedLibrarySymbol = null
                        transport.runSample(maneuver)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.pod_hardware_sample_run, maneuverLabel(maneuver)))
                }
            }
            state.sampleConfirmable?.let { maneuver ->
                Button(onClick = {
                    if (!transport.confirmSampleRendering()) {
                        Toast.makeText(this, R.string.pod_hardware_preference_failed, Toast.LENGTH_SHORT).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.pod_hardware_sample_confirm, maneuverLabel(maneuver)))
                }
            }
            SectionTitle(stringResource(R.string.pod_hardware_reference_heading))
            OutlinedButton(
                onClick = { transport.requestReferenceClockSync() },
                enabled = state.referenceClockAvailable, modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_hardware_reference_clock)) }
            OutlinedButton(
                onClick = {
                    if (transport.runReferenceScreen(PodBenchReferenceScreens.LEFT_167_NIGHT)) displayedLibrarySymbol = null
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_hardware_reference_night)) }
            OutlinedButton(
                onClick = {
                    if (transport.runReferenceScreen(PodBenchReferenceScreens.SOUTHEAST_NIGHT)) displayedLibrarySymbol = null
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_hardware_reference_compass)) }
        }
        if (hasNearbyAccess && stopped) {
            OutlinedButton(onClick = ::openBluetoothSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_bluetooth_settings))
            }
        }
        if (!stopped) {
            OutlinedButton(onClick = { PodBenchSession.stop(this) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_stop))
            }
        }
        if (state.hasRememberedPod) {
            TextButton(onClick = {
                PodHardwareService.forgetEvidence(this)
                transport.forget()
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_forget))
            }
        }
        if (showConfirmation) PhysicalCueDialog()
        if (showSymbolLibrary) SymbolLibraryDialog()
    }

    @Composable
    private fun SymbolLibraryDialog() {
        val groups = remember { PodBenchSymbols.entries.groupBy(PodBenchSymbol::category) }
        AlertDialog(
            onDismissRequest = { showSymbolLibrary = false },
            title = { Text(stringResource(R.string.pod_bench_library_open)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pod_bench_library_instructions))
                    displayedLibrarySymbol?.let { symbol ->
                        Text(
                            stringResource(R.string.pod_bench_library_displaying, symbol.label),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        for ((category, symbols) in groups) {
                            item { SectionTitle(category) }
                            items(symbols, key = { it.label }) { symbol ->
                                TextButton(
                                    onClick = {
                                        if (transport.runLibrarySymbol(symbol)) {
                                            displayedLibrarySymbol = symbol
                                        } else {
                                            Toast.makeText(this@PodBenchActivity, R.string.pod_bench_library_unavailable, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().semantics { selected = displayedLibrarySymbol == symbol },
                                ) { Text(symbol.label) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSymbolLibrary = false }) {
                    Text(stringResource(R.string.pod_bench_library_done))
                }
            },
        )
    }

    @Composable
    private fun PinControls() {
        OutlinedTextField(
            value = pin,
            onValueChange = { edited ->
                if (benchState?.phase == Phase.AWAITING_PIN &&
                    edited.length <= PIN_LENGTH &&
                    edited.all { it in '0'..'9' }
                ) {
                    pin = edited
                }
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.pod_bench_pin)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submitPin() }),
        )
        Button(onClick = ::submitPin, enabled = pin.length == PIN_LENGTH, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pod_bench_submit))
        }
    }

    @Composable
    private fun PhysicalCueDialog() {
        AlertDialog(
            onDismissRequest = { showConfirmation = false },
            title = { Text(stringResource(R.string.pod_bench_cue_title)) },
            text = { Text(stringResource(R.string.pod_bench_cue_description)) },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmation = false
                    transport.confirmPhysicalCue()
                }) { Text(stringResource(R.string.pod_bench_cue_observed)) }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmation = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    private companion object {
        const val PIN_LENGTH = 6
    }
}
