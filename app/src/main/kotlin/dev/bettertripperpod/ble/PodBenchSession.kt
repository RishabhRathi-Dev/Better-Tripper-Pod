package dev.bettertripperpod.ble

import android.app.Application
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Main-thread bridge between the visible bench and the foreground service that holds its link. */
internal object PodBenchSession {
    private val updates = MutableStateFlow<PodBenchTransport.State?>(null)
    val state = updates.asStateFlow()
    private var owner: PodBenchTransport? = null
    var observeLink: ((PodBenchTransport.State) -> Unit)? = null

    fun transport(context: Context): PodBenchTransport {
        owner?.let { return it }
        val app = context.applicationContext as Application
        return PodBenchTransport(
            app,
            render = {
                updates.value = it
                observeLink?.invoke(it)
            },
            recordSample = { peer, maneuver -> PodHardwareEvidence.recordSample(app, peer, maneuver) },
            recordFollowingSample = { peer, maneuver -> PodHardwareEvidence.recordFollowingSample(app, peer, maneuver) },
            onPodRemembered = { peer ->
                val previous = PodHardwareEvidence.verifiedPeer(app)
                if (previous != null && previous != peer) PodHardwareService.forgetEvidence(app, stopSession = false)
            },
        ).also { owner = it }
    }

    fun begin(context: Context, reconnect: Boolean = false) = PodHardwareService.startBench(context, reconnect)

    fun stop(context: Context) = PodHardwareService.stop(context)
}
