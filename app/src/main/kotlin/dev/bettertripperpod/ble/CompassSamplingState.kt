package dev.bettertripperpod.ble

import dev.bettertripperpod.route.CompassFailure

/** A terminated sensor subscription needs a visible retry, rather than another passive refresh. */
internal class CompassSamplingState {
    private var listening = false
    private var retryRequired = false
    val requiresRetry: Boolean get() = retryRequired

    fun begin(): Boolean {
        if (listening || retryRequired) return false
        listening = true
        return true
    }

    fun stop(): Boolean {
        val wasListening = listening
        listening = false
        return wasListening
    }

    fun terminatedBy(failure: CompassFailure?): Boolean {
        if (failure != CompassFailure.ORIENTATION_UNAVAILABLE) return false
        retryRequired = true
        return true
    }

    fun allowRetry() { retryRequired = false }
}

/** Native feed loss suspends display until a confirmed idle state. It never grants sensor access. */
internal fun idleCompassEligible(
    tripAttached: Boolean,
    mapsAvailable: Boolean,
    mapsIdle: Boolean,
    headingAuthorized: Boolean,
): Boolean = !tripAttached && mapsAvailable && mapsIdle && headingAuthorized
