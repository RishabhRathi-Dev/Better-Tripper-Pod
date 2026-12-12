package dev.bettertripperpod.ble

/** Stop affects this session; saved auto-connect preferences remain the rider's choice. */
internal class PodAutomaticConnectionPolicy {
    private var foregroundStopped = false
    private var presenceStopped = false

    fun stopCurrentSession() { foregroundStopped = true; presenceStopped = true }
    fun newForegroundSession() { foregroundStopped = false }
    fun explicitConnect() { foregroundStopped = false; presenceStopped = false }
    fun foregroundPreferenceEnabled() { foregroundStopped = false }
    fun mayStartForeground(): Boolean = !foregroundStopped

    /** The same still-present signal must not undo Stop; a new ignition cycle may reconnect. */
    fun acceptPresence(present: Boolean): Boolean {
        if (!present) { presenceStopped = false; return false }
        return !presenceStopped
    }
}

/** Internal activity transitions and recreation do not create another app-open session. */
internal class PodAppOpenSession {
    private val started = mutableSetOf<Any>()
    private var visible = false

    fun started(owner: Any) { started.add(owner) }
    fun resumed(owner: Any): Boolean {
        started.add(owner)
        if (visible) return false
        visible = true
        return true
    }
    fun stopped(owner: Any, changingConfiguration: Boolean) {
        if (started.remove(owner) && started.isEmpty() && !changingConfiguration) visible = false
    }
    fun destroyed(owner: Any) { started.remove(owner) }
}
