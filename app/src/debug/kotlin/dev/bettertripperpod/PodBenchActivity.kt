package dev.bettertripperpod

import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.bettertripperpod.ble.PodBenchTransport
import dev.bettertripperpod.ble.PodBenchTransport.Phase
import dev.bettertripperpod.ble.PodBenchReferenceScreens
import dev.bettertripperpod.ble.PodHardwareEvidence
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme

class PodBenchActivity : ComponentActivity() {
    private lateinit var transport: PodBenchTransport
    private var benchState by mutableStateOf<PodBenchTransport.State?>(null)
    private var hasNearbyAccess by mutableStateOf(false)
    private var pin by mutableStateOf("")
    private var showConfirmation by mutableStateOf(false)

    private val requestNearbyAccess = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { transport.refresh() }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) transport.refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        transport = PodBenchTransport(
            this, ::showTransportState,
            recordSample = { peer, maneuver -> PodHardwareEvidence.recordSample(this, peer, maneuver) },
            onPodRemembered = { peer ->
                val previous = PodHardwareEvidence.verifiedPeer(this)
                if (previous != null && previous != peer) PodHardwareService.forgetEvidence(this)
            },
        )
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(bluetoothReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(bluetoothReceiver, filter)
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
        transport.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        unregisterReceiver(bluetoothReceiver)
        transport.stop()
        super.onDestroy()
    }

    private fun showTransportState(state: PodBenchTransport.State) {
        hasNearbyAccess = PodBenchTransport.BLE_PERMISSIONS.all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        if (state.phase != Phase.AWAITING_PIN) pin = ""
        if (state.phase != Phase.PROVISIONAL) showConfirmation = false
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
        Text(stringResource(R.string.pod_bench_limits, PodBenchTransport.SAMPLE_MS / 1_000, PodBenchTransport.LINK_LIMIT_MS / 1_000))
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
                if (state.sampleActive) Text(stringResource(
                    if (state.referenceSampleActive) R.string.pod_hardware_reference_active else R.string.pod_bench_sample_active,
                ))
            }
        }
        if (stopped) {
            TextButton(onClick = { startActivity(Intent(this, PodConnectionLogActivity::class.java)) }) {
                Text(stringResource(R.string.pod_connection_log_title))
            }
        }

        if (!hasNearbyAccess) {
            Button(
                onClick = { requestNearbyAccess.launch(PodBenchTransport.BLE_PERMISSIONS) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_bench_grant_nearby)) }
        }
        if (hasNearbyAccess && (stopped || state.phase == Phase.SELECT)) {
            Button(onClick = transport::scan, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_scan))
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
            for (maneuver in Maneuver.entries) {
                OutlinedButton(
                    onClick = { transport.runSample(maneuver) },
                    enabled = !state.sampleActive,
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
                onClick = { transport.runReferenceScreen(PodBenchReferenceScreens.LEFT_167_NIGHT) },
                enabled = !state.sampleActive, modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_hardware_reference_night)) }
            OutlinedButton(
                onClick = { transport.runReferenceScreen(PodBenchReferenceScreens.SOUTHEAST_NIGHT) },
                enabled = !state.sampleActive, modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_hardware_reference_compass)) }
        }
        if (hasNearbyAccess && stopped) {
            OutlinedButton(onClick = ::openBluetoothSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_bluetooth_settings))
            }
        }
        if (!stopped) {
            OutlinedButton(onClick = { transport.stop() }, modifier = Modifier.fillMaxWidth()) {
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
