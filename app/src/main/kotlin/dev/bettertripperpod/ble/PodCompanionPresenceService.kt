package dev.bettertripperpod.ble

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi

internal data class PodCompanionPresenceEvent(
    val association: PodCompanionAssociation,
    val present: Boolean,
    val elapsedRealtimeMillis: Long,
    val observationEpoch: Long,
)

/** The debug service supplies its controller's existing opt-in, including on a cold process start. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal abstract class PodCompanionPresenceService : CompanionDeviceService() {
    override fun attachBaseContext(newBase: android.content.Context) =
        super.attachBaseContext(dev.bettertripperpod.integration.PodEnvironment.wrap(newBase))

    private var lastEvent: PodCompanionPresenceEvent? = null
    private var observationEpoch = -1L

    protected abstract fun currentOptIn(): PodCompanionAssociation?

    protected abstract fun onPodPresence(event: PodCompanionPresenceEvent)

    final override fun onDeviceAppeared(address: String) = fromLegacyAddress(address, present = true)

    final override fun onDeviceDisappeared(address: String) = fromLegacyAddress(address, present = false)

    @RequiresApi(33)
    final override fun onDeviceAppeared(associationInfo: AssociationInfo) = fromLegacyAssociation(associationInfo, present = true)

    @RequiresApi(33)
    final override fun onDeviceDisappeared(associationInfo: AssociationInfo) = fromLegacyAssociation(associationInfo, present = false)

    @RequiresApi(36)
    final override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        val present = when (event.event) {
            DevicePresenceEvent.EVENT_BLE_APPEARED -> true
            DevicePresenceEvent.EVENT_BLE_DISAPPEARED -> false
            else -> return
        }
        val id = event.associationId
        if (id <= 0) return
        report(present) { it.id == id }
    }

    private fun fromLegacyAddress(address: String, present: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) return
        val observed = PodCompanionAssociation.from(address, null) ?: return
        report(present) { it == observed }
    }

    @RequiresApi(33)
    private fun fromLegacyAssociation(info: AssociationInfo, present: Boolean) {
        if (Build.VERSION.SDK_INT >= 36) return
        val observed = info.podIdentity() ?: return
        report(present) { it == observed }
    }

    private inline fun report(present: Boolean, matchesEvent: (PodCompanionAssociation) -> Boolean) {
        if (observationEpoch != PodCompanionPresence.observationEpoch) {
            observationEpoch = PodCompanionPresence.observationEpoch
            lastEvent = null
        }
        val selection = currentOptIn()
        if (selection == null || !PodCompanionPresence.canObserve(this)) {
            lastEvent = null
            return
        }
        if (!matchesEvent(selection)) return
        if (PodCompanionPresence.currentAssociation(this, selection.address) != selection) {
            lastEvent = null
            return
        }
        if (lastEvent?.let { it.association == selection && it.present == present } == true) return
        val event = PodCompanionPresenceEvent(selection, present, SystemClock.elapsedRealtime(), observationEpoch)
        lastEvent = event
        onPodPresence(event)
    }
}
