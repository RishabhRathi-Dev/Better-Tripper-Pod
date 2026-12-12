package dev.bettertripperpod.ble

import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.route.MountConfirmation

/** The phone mount belongs to this ride session, not to an individual radio connection. */
internal fun retainMountedCompassForLink(phase: PodBenchTransport.Phase, mode: PodBenchTransport.Mode) {
    if (mode != PodBenchTransport.Mode.MIRROR ||
        phase == PodBenchTransport.Phase.IDLE || phase == PodBenchTransport.Phase.ERROR
    ) {
        MountConfirmation.revoke()
    }
}

/** Evaluate the live service state at the tap, never the readiness captured while rendering the UI. */
internal fun confirmMountedCompassForConnection(
    controlsResumed: Boolean,
    connectionReady: Boolean,
    mode: CompassMode?,
    idleCompassEnabled: Boolean,
    confirm: () -> Boolean,
    revoke: () -> Unit,
    start: () -> Unit,
): Boolean {
    if (!controlsResumed || !connectionReady || mode != CompassMode.FIXED_MOUNT || !idleCompassEnabled || !confirm()) {
        revoke()
        return false
    }
    start()
    return true
}
