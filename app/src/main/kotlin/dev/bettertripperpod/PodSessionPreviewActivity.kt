package dev.bettertripperpod

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.bettertripperpod.core.display.AutomaticPodAppearance
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.session.FakePodSession
import dev.bettertripperpod.core.session.PodLinkPhase
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PodSessionPreviewActivity : PodComponentActivity() {
    private val model: PodSessionPreviewModel by viewModels()
    private val clockEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_TIME_CHANGED || intent.action == Intent.ACTION_TIMEZONE_CHANGED) {
                model.clockChanged()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ContextCompat.registerReceiver(this, clockEvents, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        setContent {
            val session by model.state.collectAsStateWithLifecycle()
            val available by model.available.collectAsStateWithLifecycle()
            val link = session.connection
            AppTheme {
                AppScreen(title = stringResource(R.string.session_preview_title), onBack = ::finish) {
                    Text(stringResource(R.string.session_preview_explanation))
                    Text(stringResource(R.string.session_preview_status, label(link.phase.name)))
                    link.fault?.let { Text(stringResource(R.string.session_preview_fault, label(it.name))) }
                    if (link.clockSyncPending) Text(stringResource(R.string.session_preview_pending_clock))
                    val screen = if (session.currentDisplay == null) {
                        stringResource(R.string.session_preview_clock)
                    } else {
                        stringResource(R.string.session_preview_turn)
                    }
                    if (link.phase == PodLinkPhase.READY) Text(screen)
                    Text(stringResource(
                        R.string.session_preview_counts, session.scanAttempts, session.connectionAttempts,
                        session.submittedWrites, session.submittedDisplayWrites,
                    ))
                    if (!link.rememberedPod) {
                        Button(onClick = model::remember, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.session_preview_remember))
                        }
                    }
                    PreviewToggle(R.string.session_preview_available, available, true, model::setAvailable)
                    PreviewToggle(R.string.session_preview_foreground, link.foregroundAutoConnect,
                        link.rememberedPod, model::setForeground)
                    PreviewToggle(R.string.session_preview_presence, link.presenceAutoConnect,
                        link.rememberedPod, model::setPresence)
                    val idle = link.phase in setOf(PodLinkPhase.IDLE, PodLinkPhase.STOPPED, PodLinkPhase.FAILED)
                    PreviewButton(R.string.session_preview_connect, idle && link.rememberedPod && available, model::start)
                    PreviewButton(R.string.session_preview_open, idle && link.foregroundAutoConnect, model::openApp)
                    PreviewButton(R.string.session_preview_ignition, link.presenceAutoConnect && available, model::ignite)
                    PreviewButton(R.string.session_preview_sync, link.phase == PodLinkPhase.READY, model::syncClock)
                    PreviewButton(R.string.session_preview_drop, link.phase == PodLinkPhase.READY, model::dropLink)
                    PreviewButton(R.string.session_preview_stop, !idle && available, model::stop)
                    PreviewButton(R.string.session_preview_forget, link.rememberedPod, model::forget)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        model.openApp()
    }

    override fun onDestroy() {
        unregisterReceiver(clockEvents)
        super.onDestroy()
    }

    private fun label(name: String): String = name.lowercase(Locale.ROOT).replace('_', ' ')
}

internal class PodSessionPreviewModel : ViewModel() {
    private val fake = FakePodSession()
    private val handler = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(fake.state)
    val state = mutableState.asStateFlow()
    private val mutableAvailable = MutableStateFlow(true)
    val available = mutableAvailable.asStateFlow()
    private val wake = Runnable { change { now -> setDisplay(now); fake.advance(now) } }

    init {
        viewModelScope.launch { MapsAttachment.state.collect { updateDisplay() } }
    }

    fun remember() = change { fake.selectRememberedPod() }
    fun start() = change { now ->
        fake.start(now)
        setDisplay(now)
    }

    fun openApp() = change { now ->
        fake.openApp(now)
        setDisplay(now)
    }

    fun ignite() = change { now ->
        fake.onPresenceLost(now)
        fake.onPresence(now)
    }
    fun stop() = change { fake.stop() }
    fun forget() = change { fake.forget() }
    fun dropLink() = change(fake::dropLink)
    fun syncClock() = change(fake::requestClockSync)
    fun clockChanged() = change { now -> setDisplay(now); fake.phoneClockChanged(now) }
    fun setForeground(enabled: Boolean) = change { fake.setForegroundAutoConnect(enabled, it) }
    fun setPresence(enabled: Boolean) = change { fake.setPresenceAutoConnect(enabled, it) }

    fun setAvailable(enabled: Boolean) = change {
        fake.setAvailable(enabled, it)
        mutableAvailable.value = enabled
    }

    private fun updateDisplay() = change(::setDisplay)

    private fun setDisplay(now: Long) {
        val maps = MapsAttachment.state.value
        fake.display(maps.guidance?.let { PodCommand.Navigation(it, AutomaticPodAppearance.resolve()) }, maps.deadlineMillis, now)
    }

    private fun change(action: (Long) -> Unit) {
        val now = SystemClock.elapsedRealtime()
        action(now)
        val current = fake.state
        mutableState.value = current
        handler.removeCallbacks(wake)
        current.nextElapsedAtMillis?.let { handler.postDelayed(wake, (it - now).coerceAtLeast(0)) }
    }

    override fun onCleared() {
        handler.removeCallbacks(wake)
        fake.stop()
    }
}

@Composable
private fun PreviewToggle(label: Int, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun PreviewButton(label: Int, enabled: Boolean, action: () -> Unit) {
    OutlinedButton(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label))
    }
}
