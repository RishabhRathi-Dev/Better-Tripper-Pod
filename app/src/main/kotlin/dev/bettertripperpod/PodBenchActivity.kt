package dev.bettertripperpod

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.Toast
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.bettertripperpod.ble.PodBenchTransport
import dev.bettertripperpod.ble.PodBenchTransport.Mode
import dev.bettertripperpod.ble.PodBenchTransport.Phase
import dev.bettertripperpod.ble.PodBenchReferenceScreens
import dev.bettertripperpod.ble.PodBenchSession
import dev.bettertripperpod.ble.PodBenchSymbol
import dev.bettertripperpod.ble.PodBenchSymbols
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme
import kotlinx.coroutines.launch

class PodBenchActivity : PodComponentActivity() {
    private lateinit var transport: PodBenchTransport
    private var benchState by mutableStateOf<PodBenchTransport.State?>(null)
    private var hasNearbyAccess by mutableStateOf(false)
    private var pin by mutableStateOf("")
    private var showConfirmation by mutableStateOf(false)
    private var showSymbolLibrary by mutableStateOf(false)
    private var showFollowingSymbols by mutableStateOf(false)
    private var selectedLibrarySymbol by mutableStateOf<PodBenchSymbol?>(null)
    private var selectedBasicSample by mutableStateOf<Maneuver?>(null)
    private var selectedFollowingSample by mutableStateOf<Maneuver?>(null)
    private var appearanceCheck by mutableStateOf<PodAppearance?>(null)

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
            val hardware by PodHardwareService.state.collectAsStateWithLifecycle()
            AppTheme {
                AppScreen(title = stringResource(R.string.pod_probe_title), onBack = ::finish) {
                    benchState?.let { BenchControls(it, hardware.benchAvailable) }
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
        showFollowingSymbols = false
        findViewById<View>(android.R.id.content).keepScreenOn = false
        transport.onPause()
        super.onPause()
    }

    private fun showTransportState(state: PodBenchTransport.State) {
        hasNearbyAccess = PodBenchTransport.BLE_PERMISSIONS.all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }
        if (state.phase != Phase.AWAITING_PIN) pin = ""
        if (state.phase != Phase.PROVISIONAL) showConfirmation = false
        if (state.phase != Phase.READY) {
            showSymbolLibrary = false
            showFollowingSymbols = false
        }
        if (!state.sampleActive) clearSelection()
        findViewById<View>(android.R.id.content).keepScreenOn = state.symbolSweep?.active == true &&
            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        benchState = state
    }

    private fun startSymbolSweep() {
        if (transport.startSymbolSweep()) {
            clearSelection()
            showConfirmation = false
            showSymbolLibrary = false
            showFollowingSymbols = false
        } else {
            Toast.makeText(this, R.string.pod_sweep_start_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copySymbolSweepReport(report: String) {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.pod_sweep_title), report))
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.pod_sweep_copied, Toast.LENGTH_SHORT).show()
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

    private fun clearSelection() {
        selectedLibrarySymbol = null
        selectedBasicSample = null
        selectedFollowingSample = null
        appearanceCheck = null
    }

    private fun switchToPodControls() {
        if (!PodHardwareService.useConnectedBench(this)) {
            Toast.makeText(this, R.string.pod_bench_switch_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(Intent(this, PodHardwareActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        ))
        finish()
    }

    @Composable
    private fun BenchControls(state: PodBenchTransport.State, navigationAvailable: Boolean) {
        val stopped = state.phase == Phase.IDLE || state.phase == Phase.ERROR
        val mapsOwnsLink = !stopped && state.mode == Mode.MIRROR
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.pod_hardware_connection_heading))
                val status = if (mapsOwnsLink && state.phase == Phase.READY) {
                    stringResource(R.string.pod_bench_maps_connected)
                } else state.message
                ConnectionReadout(status, state.phase.connectionSignal())
                if (state.receiverWrites > 0) {
                    Text(pluralStringResource(
                        R.plurals.pod_bench_receiver_writes,
                        state.receiverWrites,
                        state.receiverWrites,
                    ))
                }
                if (state.sampleActive && state.symbolSweep?.active != true) {
                    val sample = selectedLibrarySymbol?.label ?: selectedBasicSample?.let { maneuverLabel(it) }
                    Text(
                        when {
                            selectedFollowingSample != null -> stringResource(R.string.pod_bench_following_displaying,
                                maneuverLabel(checkNotNull(selectedFollowingSample)))
                            appearanceCheck == PodAppearance.DAY -> stringResource(R.string.pod_live_display_parked_showing_day)
                            appearanceCheck == PodAppearance.NIGHT -> stringResource(R.string.pod_live_display_parked_showing_night)
                            sample != null -> stringResource(R.string.pod_bench_library_displaying, sample)
                            state.referenceSampleActive -> stringResource(R.string.pod_hardware_reference_active)
                            else -> stringResource(R.string.pod_bench_sample_active)
                        },
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
        if (!mapsOwnsLink && state.symbolSweep?.active != true) NativeClockTestControls(state)
        if (state.symbolSweep?.active == true || !mapsOwnsLink || state.symbolSweepReport != null) {
            PodSymbolSweepControls(
                sweep = state.symbolSweep,
                report = state.symbolSweepReport,
                canStart = state.phase == Phase.READY && state.mode == Mode.BENCH &&
                    state.canUseActiveConnection && state.hasRememberedPod && hasNearbyAccess,
                onStart = ::startSymbolSweep,
                onStop = { transport.stopSymbolSweep() },
                onMarkFailed = { transport.markSymbolSweepFailed(it) },
                onCopyReport = ::copySymbolSweepReport,
            )
        }
        if (state.symbolSweep?.active == true) return
        if (mapsOwnsLink) {
            if (state.canUseActiveConnection && hasNearbyAccess) {
                Button(
                    onClick = { PodBenchSession.begin(this, reconnect = true) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.pod_bench_use_connected)) }
            }
            if (state.canUseActiveConnection) Text(stringResource(R.string.pod_bench_switch_note))
            OutlinedButton(onClick = { PodBenchSession.stop(this) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_hardware_stop))
            }
            return
        }
        Text(stringResource(R.string.pod_bench_instructions), style = MaterialTheme.typography.bodyMedium)
        if (state.phase == Phase.READY) Text(stringResource(R.string.pod_bench_sample_behavior), style = MaterialTheme.typography.bodyMedium)
        if (navigationAvailable && hasNearbyAccess) {
            Button(onClick = ::switchToPodControls, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_hardware_use_connected))
            }
            Text(stringResource(R.string.pod_bench_keep_link), style = MaterialTheme.typography.bodyMedium)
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
            if (state.canUseActiveConnection && hasNearbyAccess) {
                SectionTitle(stringResource(R.string.pod_live_display_parked_check_heading))
                Text(stringResource(R.string.pod_live_display_parked_check_help))
                for (appearance in PodAppearance.entries) {
                    OutlinedButton(
                        onClick = {
                            if (transport.runAppearanceCheck(appearance)) {
                                clearSelection()
                                appearanceCheck = appearance
                            } else {
                                Toast.makeText(this, R.string.pod_bench_library_unavailable, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(
                            if (appearance == PodAppearance.DAY) R.string.pod_live_display_parked_day
                            else R.string.pod_live_display_parked_night,
                        ))
                    }
                }
            }
            Button(onClick = { showSymbolLibrary = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_library_open))
            }
            if (state.sampleActive) {
                OutlinedButton(onClick = transport::stopSample, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.pod_bench_clear_sample))
                }
            }
            SectionTitle(stringResource(R.string.pod_bench_basic_symbols))
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                for (maneuver in Maneuver.entries) {
                    SymbolChoice(
                        label = stringResource(R.string.pod_hardware_sample_run, maneuverLabel(maneuver)),
                        selected = selectedBasicSample == maneuver,
                        leading = {
                            TurnGlyph(maneuver, MaterialTheme.colorScheme.primary, Modifier.size(22.dp))
                        },
                    ) {
                        if (transport.runSample(maneuver)) {
                            clearSelection()
                            selectedBasicSample = maneuver
                        }
                    }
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
            SectionTitle(stringResource(R.string.pod_bench_following_heading))
            Text(stringResource(R.string.pod_bench_following_instructions), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { showFollowingSymbols = true }, enabled = state.canUseActiveConnection, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pod_bench_following_choose))
            }
            if (!state.canUseActiveConnection) Text(stringResource(R.string.pod_bench_following_reconnect))
            state.followingSampleConfirmable?.let { review ->
                Button(onClick = {
                    if (!transport.confirmFollowingSampleRendering(review)) {
                        Toast.makeText(this, R.string.pod_bench_following_confirmation_failed, Toast.LENGTH_LONG).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.pod_bench_following_confirm, maneuverLabel(review.maneuver)))
                }
            }
            SectionTitle(stringResource(R.string.pod_hardware_reference_heading))
            OutlinedButton(
                onClick = { transport.requestReferenceClockSync() },
                enabled = state.referenceClockAvailable, modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_hardware_reference_clock)) }
            OutlinedButton(
                onClick = {
                    if (transport.runReferenceScreen(PodBenchReferenceScreens.LEFT_167_NIGHT)) clearSelection()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pod_hardware_reference_night)) }
            OutlinedButton(
                onClick = {
                    if (transport.runReferenceScreen(PodBenchReferenceScreens.SOUTHEAST_NIGHT)) clearSelection()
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
        if (showFollowingSymbols) FollowingSymbolDialog()
    }

    @Composable
    private fun NativeClockTestControls(state: PodBenchTransport.State) {
        val test = state.clockAppearanceTest
        val available = test.available && test.pending == null && state.phase == Phase.READY &&
            state.mode == Mode.BENCH && state.hasRememberedPod && state.canUseActiveConnection && hasNearbyAccess
        SectionTitle(stringResource(R.string.pod_clock_test_heading))
        Text(stringResource(R.string.pod_clock_test_help), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(
            onClick = { transport.requestClockAppearanceTest(PodAppearance.NIGHT) },
            enabled = available,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.pod_clock_test_night)) }
        OutlinedButton(
            onClick = { transport.requestClockAppearanceTest(PodAppearance.DAY) },
            enabled = available,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.pod_clock_test_standard)) }
        val status = when {
            test.pending == PodAppearance.NIGHT -> R.string.pod_clock_test_pending_night
            test.pending == PodAppearance.DAY -> R.string.pod_clock_test_pending_standard
            test.completed == PodAppearance.NIGHT -> R.string.pod_clock_test_sent_night
            test.completed == PodAppearance.DAY -> R.string.pod_clock_test_sent_standard
            else -> null
        }
        status?.let {
            Text(stringResource(it), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (!available && test.pending == null) {
            Text(stringResource(R.string.pod_clock_test_unavailable), style = MaterialTheme.typography.bodyMedium)
        }
    }

    @Composable
    private fun FollowingSymbolDialog() {
        AlertDialog(
            onDismissRequest = { showFollowingSymbols = false },
            title = { Text(stringResource(R.string.pod_bench_following_choose)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.pod_bench_following_layout))
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).selectableGroup()) {
                        items(dev.bettertripperpod.ble.PodSymbolSweep.followingManeuvers, key = { it.name }) { maneuver ->
                            SymbolChoice(
                                label = maneuverLabel(maneuver),
                                selected = selectedFollowingSample == maneuver,
                                onClick = {
                                    if (transport.runFollowingSample(maneuver)) {
                                        clearSelection()
                                        selectedFollowingSample = maneuver
                                        showFollowingSymbols = false
                                    } else {
                                        Toast.makeText(this@PodBenchActivity, R.string.pod_bench_library_unavailable, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFollowingSymbols = false }) {
                    Text(stringResource(R.string.pod_bench_library_done))
                }
            },
        )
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
                    selectedLibrarySymbol?.let { symbol ->
                        Text(
                            stringResource(R.string.pod_bench_library_displaying, symbol.label),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).selectableGroup()) {
                        for ((category, symbols) in groups) {
                            item { SectionTitle(category) }
                            items(symbols, key = { it.label }) { symbol ->
                                SymbolChoice(
                                    label = symbol.label,
                                    selected = selectedLibrarySymbol == symbol,
                                    onClick = {
                                        if (transport.runLibrarySymbol(symbol)) {
                                            clearSelection()
                                            selectedLibrarySymbol = symbol
                                        } else {
                                            Toast.makeText(this@PodBenchActivity, R.string.pod_bench_library_unavailable, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                )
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

@Composable
private fun SymbolChoice(
    label: String,
    selected: Boolean,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        if (selected) colors.primaryContainer else colors.surface,
        animationSpec = tween(130),
        label = "Bench selection",
    )
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
            .background(background).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Text(label, modifier = Modifier.weight(1f), color = colors.onSurface)
        Canvas(Modifier.size(18.dp)) {
            if (selected) glyphGrid {
                val check = Path().apply {
                    moveTo(4f, 12f)
                    lineTo(9f, 17f)
                    lineTo(20f, 6f)
                }
                drawPath(check, colors.primary, style = Stroke(2.3f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
