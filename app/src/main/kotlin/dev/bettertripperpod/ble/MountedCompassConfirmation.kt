package dev.bettertripperpod.ble

import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.route.MountConfirmation

/** A recovered radio link needs its own mount assertion, even when the service keeps running. */
internal fun retainMountedCompassForLink(phase: PodBenchTransport.Phase, mode: PodBenchTransport.Mode) {
    if (phase != PodBenchTransport.Phase.READY || mode != PodBenchTransport.Mode.MIRROR) {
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
