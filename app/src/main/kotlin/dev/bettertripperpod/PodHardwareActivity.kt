package dev.bettertripperpod

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.ble.PodAssociationResult
import dev.bettertripperpod.ble.PodBenchSession
import dev.bettertripperpod.ble.PodBenchTransport
import dev.bettertripperpod.ble.PodCompanionPresence
import dev.bettertripperpod.ble.PodHardwareEvidence
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme

class PodHardwareActivity : PodComponentActivity() {
    private var nearby by mutableStateOf(false)
    private var verified by mutableStateOf(false)
    private var notifications by mutableStateOf(false)
    private var mapsAccess by mutableStateOf(false)
    private var foreground by mutableStateOf(false)
    private var presence by mutableStateOf(false)
    private var result by mutableStateOf<Int?>(null)
    private var completePicker: ((Boolean) -> Unit)? = null
    private var ownsAssociationRequest = false

    private val nearbyPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    private val statusPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    private val picker = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { outcome ->
        val complete = completePicker
        completePicker = null
        complete?.invoke(outcome.resultCode == Activity.RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val hardware by PodHardwareService.state.collectAsStateWithLifecycle()
            val bench by PodBenchSession.state.collectAsStateWithLifecycle()
            val maps by MapsAttachment.state.collectAsStateWithLifecycle()
            val embeddedAvailable by MapsAttachment.embeddedSourceAvailable.collectAsStateWithLifecycle()
            AppTheme {
                AppScreen(title = stringResource(R.string.pod_hardware_title), onBack = ::finish) {
                    val tripGeneration = maps.generation
                    val link = hardware.link
                    val ready = hardware.active && link?.phase == PodBenchTransport.Phase.READY
                    val phase = if (hardware.active) link?.phase else bench?.phase
                    val signal = phase?.connectionSignal() ?: if (hardware.active) ConnectionSignal.BUSY else ConnectionSignal.IDLE
                    val benchActive = !hardware.active && bench != null &&
                        phase != PodBenchTransport.Phase.IDLE && phase != PodBenchTransport.Phase.ERROR
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionTitle(stringResource(R.string.pod_hardware_connection_heading))
                            ConnectionReadout(connectionLabel(hardware, bench), signal)
                        }
                    }
                    if (!hardware.active && link?.phase == PodBenchTransport.Phase.ERROR) Text(link.message)
                    hardware.status?.takeUnless { it == R.string.pod_hardware_turn_needed }?.let { Text(stringResource(it)) }
                    if (!nearby) {
                        HardwareButton(R.string.pod_bench_grant_nearby) {
                            nearbyPermission.launch(PodBenchTransport.BLE_PERMISSIONS)
                        }
                    }
                    if (!verified) {
                        Text(stringResource(R.string.pod_hardware_setup_needed))
                        Button(
                            onClick = { startActivity(Intent(this@PodHardwareActivity, PodBenchActivity::class.java)) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.pod_hardware_setup)) }
                    } else if (!hardware.active) {
                        if (benchActive && !hardware.benchAvailable) {
                            Text(stringResource(R.string.pod_hardware_bench_in_use))
                            HardwareButton(R.string.pod_probe_title) {
                                startActivity(Intent(this@PodHardwareActivity, PodBenchActivity::class.java))
                            }
                        } else {
                            Button(
                                onClick = { PodHardwareService.start(this@PodHardwareActivity) },
                                enabled = nearby,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(
                                    if (hardware.benchAvailable) R.string.pod_hardware_use_connected else R.string.pod_hardware_connect,
                                ))
                            }
                        }
                    } else {
                        HardwareButton(R.string.pod_hardware_sync_clock, nearby) {
                            PodHardwareService.syncClock(this@PodHardwareActivity)
                        }
                        Text(stringResource(
                            if (link?.clockSyncPending == true) R.string.pod_hardware_sync_clock_pending
                            else R.string.pod_hardware_sync_clock_help,
                        ), style = MaterialTheme.typography.bodyMedium)
                        if (link?.phase == PodBenchTransport.Phase.RETRY_WAIT) {
                            Button(
                                onClick = { PodHardwareService.retryRememberedNow() },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.pod_hardware_retry_now)) }
                        }
                        HardwareButton(R.string.pod_hardware_stop) {
                            PodHardwareService.stop(this@PodHardwareActivity)
                            refresh()
                        }
                    }
                    TextButton(onClick = {
                        startActivity(Intent(this@PodHardwareActivity, PodConnectionLogActivity::class.java))
                    }) { Text(stringResource(R.string.pod_connection_log_title)) }

                    HorizontalDivider()
                    MapsTripControls(this@PodHardwareActivity, showAction = !hardware.mirrorArmed)
                    LivePodGuidanceControls(
                        this@PodHardwareActivity, hardware, bench, maps,
                        canArm = verified && nearby && (if (MapsAttachment.isEmbedded) embeddedAvailable else mapsAccess),
                    )

                    HorizontalDivider()
                    PodDisplayControls(this@PodHardwareActivity, ready = ready, mapsAttached = tripGeneration != null || hardware.mirrorArmed)

                    if (verified) {
                        HorizontalDivider()
                        SectionTitle(stringResource(R.string.pod_hardware_auto_heading))
                        result?.let { Text(stringResource(it)) }
                        Text(stringResource(if (foreground) R.string.pod_hardware_foreground_enabled
                            else R.string.pod_hardware_foreground_disabled))
                        Text(stringResource(if (presence) R.string.pod_hardware_presence_enabled
                            else R.string.pod_hardware_presence_disabled))
                        Text(stringResource(R.string.pod_hardware_auto_help), style = MaterialTheme.typography.bodyMedium)
                        HardwareButton(
                            if (foreground) R.string.pod_hardware_foreground_off else R.string.pod_hardware_foreground_on,
                            nearby,
                        ) { changeForeground() }
                        HardwareButton(
                            if (presence) R.string.pod_hardware_presence_off else R.string.pod_hardware_presence_on,
                            nearby,
                        ) {
                            if (presence) disablePresence() else requestPresence()
                        }
                        if (Build.VERSION.SDK_INT >= 33 && !notifications) {
                            HardwareButton(R.string.pod_hardware_show_status) {
                                statusPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        if (ownsAssociationRequest) PodCompanionPresence.cancelAssociationRequest()
        completePicker = null
        super.onDestroy()
    }

    private fun refresh() {
        nearby = PodHardwareService.nearbyGranted(this)
        notifications = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        mapsAccess = MapsProbe.hasGuidanceAccess(this)
        verified = PodHardwareEvidence.verifiedPeer(this) != null
        foreground = PodHardwareEvidence.foregroundEnabled(this)
        presence = PodHardwareEvidence.presence(this) != null
    }

    private fun changeForeground() {
        val enable = !foreground
        if (!PodHardwareEvidence.setForeground(this, enable)) {
            result = R.string.pod_hardware_preference_failed
        } else {
            result = null
            if (enable) PodHardwareService.foregroundPreferenceEnabled(this) else PodHardwareService.stopForegroundConnection(this)
        }
        refresh()
    }

    private fun disablePresence() {
        val selection = PodHardwareEvidence.disarmPresence(this)
        if (selection != null) PodCompanionPresence.stop(this, selection)
        PodHardwareService.stopPresenceConnection(this)
        refresh()
    }

    private fun requestPresence() {
        val address = PodHardwareEvidence.verifiedPeer(this) ?: return
        if (ownsAssociationRequest) return
        ownsAssociationRequest = true
        PodCompanionPresence.requestAssociation(this, address, beforeRequest = {
            PodHardwareService.prepareAssociation(this)
        }, onFinished = {
            PodHardwareService.finishAssociation(this)
        }, onConsent = { sender, complete ->
            completePicker = complete
            try {
                picker.launch(IntentSenderRequest.Builder(sender).build())
            } catch (_: android.content.IntentSender.SendIntentException) {
                completePicker = null
                complete(false)
            } catch (_: android.content.ActivityNotFoundException) {
                completePicker = null
                complete(false)
            }
        }, onResult = { outcome ->
            ownsAssociationRequest = false
            val association = (outcome as? PodAssociationResult.Associated)?.association
            result = if (association != null && PodHardwareEvidence.armPresence(this, association)) {
                if (PodCompanionPresence.start(this, association)) {
                    null
                } else {
                    PodHardwareEvidence.disarmPresence(this)
                    R.string.pod_hardware_association_failed
                }
            } else {
                R.string.pod_hardware_association_failed
            }
            refresh()
        })
    }
}

@Composable
private fun HardwareButton(label: Int, enabled: Boolean = true, action: () -> Unit) {
    OutlinedButton(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label))
    }
}
