package dev.bettertripperpod.ble

import android.Manifest
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.DeviceNotAssociatedException
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import java.util.Locale

@ConsistentCopyVisibility
internal data class PodCompanionAssociation private constructor(val address: String, val id: Int?) {
    override fun toString(): String = "PodCompanionAssociation"

    companion object {
        fun from(address: String, id: Int?): PodCompanionAssociation? {
            if (id != null && id <= 0) return null
            return normalizeAddress(address)?.let { PodCompanionAssociation(it, id) }
        }

        private val macAddress = Regex("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")

        private fun normalizeAddress(address: String): String? {
            if (address.length != 17) return null
            val canonical = address.uppercase(Locale.ROOT)
            return canonical.takeIf {
                macAddress.matches(it) && it != "00:00:00:00:00:00" && it != "FF:FF:FF:FF:FF:FF" &&
                    it != "02:00:00:00:00:00"
            }
        }
    }
}

internal sealed interface PodAssociationResult {
    data class Associated(val association: PodCompanionAssociation) : PodAssociationResult
    data object InvalidAddress : PodAssociationResult
    data object Unavailable : PodAssociationResult
    data object Ambiguous : PodAssociationResult
    data object Busy : PodAssociationResult
    data object Cancelled : PodAssociationResult
    data object Failed : PodAssociationResult
}

/** Main-thread Android adapter for a previously confirmed Pod. No Bluetooth link is opened here. */
@Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
internal object PodCompanionPresence {
    private class Pending(
        val token: Long,
        val address: String,
        val onConsent: (IntentSender, (Boolean) -> Unit) -> Unit,
        val onResult: (PodAssociationResult) -> Unit,
        val onFinished: () -> Unit,
    ) {
        var consentRequested = false
    }

    private var pending: Pending? = null
    private val requests = PodAssociationRequestScope()
    internal var observationEpoch = 0L
        private set

    fun requestAssociation(
        context: Context,
        confirmedAddress: String,
        onConsent: (IntentSender, (Boolean) -> Unit) -> Unit,
        onResult: (PodAssociationResult) -> Unit,
        beforeRequest: () -> Unit = {},
        onFinished: () -> Unit = {},
    ) {
        if (pending != null) return onResult(PodAssociationResult.Busy)
        val candidate = PodCompanionAssociation.from(confirmedAddress, null)
            ?: return onResult(PodAssociationResult.InvalidAddress)
        val app = context.applicationContext
        val manager = manager(app) ?: return onResult(PodAssociationResult.Unavailable)
        val existing = systemCall { matches(manager, candidate.address) }
            ?: return onResult(PodAssociationResult.Unavailable)
        if (existing.size > 1) return onResult(PodAssociationResult.Ambiguous)
        existing.singleOrNull()?.let { return onResult(PodAssociationResult.Associated(it)) }

        requests.begin(beforeRequest) { token ->
            val scanFilter = ScanFilter.Builder().setDeviceAddress(candidate.address).build()
            val filter = BluetoothLeDeviceFilter.Builder().setScanFilter(scanFilter).build()
            val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
            val active = Pending(token, candidate.address, onConsent, onResult, onFinished)
            pending = active

            val callback = object : CompanionDeviceManager.Callback() {
                override fun onDeviceFound(chooserLauncher: IntentSender) = deliverConsent(app, active, chooserLauncher)

                override fun onAssociationPending(intentSender: IntentSender) = deliverConsent(app, active, intentSender)

                @RequiresApi(33)
                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    val selected = associationInfo.podIdentity()
                    if (selected?.address != active.address) {
                        complete(active, PodAssociationResult.Failed)
                        return
                    }
                    finishAssociation(app, active, selected)
                }

                override fun onFailure(error: CharSequence?) = complete(active, PodAssociationResult.Failed)
            }
            if (systemCall {
                    if (Build.VERSION.SDK_INT >= 33) {
                        manager.associate(request, app.mainExecutor, callback)
                    } else {
                        manager.associate(request, callback, Handler(Looper.getMainLooper()))
                    }
                } == null
            ) complete(active, PodAssociationResult.Failed)
        }
    }

    /** Release the UI callbacks when the request owner leaves. Results for that request no longer apply. */
    fun cancelAssociationRequest(notifyResult: Boolean = false) {
        requests.cancel()
        val active = pending
        pending = null
        active?.onFinished?.invoke()
        if (notifyResult) active?.onResult?.invoke(PodAssociationResult.Cancelled)
    }

    fun currentAssociation(context: Context, confirmedAddress: String): PodCompanionAssociation? {
        val candidate = PodCompanionAssociation.from(confirmedAddress, null) ?: return null
        val manager = manager(context) ?: return null
        return systemCall { matches(manager, candidate.address).singleOrNull() }
    }

    /** Call only after the rider opts in. A successful picker does not start observation. */
    fun start(context: Context, association: PodCompanionAssociation): Boolean {
        if (!canObserve(context) || currentAssociation(context, association.address) != association) return false
        val manager = manager(context) ?: return false
        val started = systemCall {
            if (Build.VERSION.SDK_INT >= 36) {
                manager.startObservingDevicePresence(observationRequest(association))
            } else {
                manager.startObservingDevicePresence(association.address)
            }
        } != null
        if (started) observationEpoch++
        return started
    }

    /** The owner must disarm its event handling before attempting to unregister from Android. */
    fun stop(context: Context, association: PodCompanionAssociation): Boolean {
        observationEpoch++
        val manager = manager(context) ?: return false
        if (!hasObserverPermission(context) || currentAssociation(context, association.address) != association) return false
        return systemCall {
            if (Build.VERSION.SDK_INT >= 36) {
                manager.stopObservingDevicePresence(observationRequest(association))
            } else {
                manager.stopObservingDevicePresence(association.address)
            }
        } != null
    }

    fun forget(context: Context, association: PodCompanionAssociation): Boolean {
        val manager = manager(context) ?: return false
        if (currentAssociation(context, association.address) != association) return false
        return systemCall {
            if (Build.VERSION.SDK_INT >= 33) {
                manager.disassociate(requireNotNull(association.id))
            } else {
                manager.disassociate(association.address)
            }
        } != null
    }

    internal fun canObserve(context: Context): Boolean {
        if (!hasObserverPermission(context) || !context.hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) return false
        return systemCall { context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true } == true
    }

    private fun deliverConsent(context: Context, active: Pending, chooser: IntentSender) {
        if (pending !== active || !requests.isCurrent(active.token) || active.consentRequested) return
        active.consentRequested = true
        // API 31 and 32 report the result through the activity, without an association-created callback.
        active.onConsent(chooser) { approved ->
            if (approved) finishAssociation(context, active) else complete(active, PodAssociationResult.Cancelled)
        }
    }

    private fun finishAssociation(context: Context, active: Pending, expected: PodCompanionAssociation? = null) {
        if (pending !== active) return
        val manager = manager(context)
        val associations = manager?.let { systemCall { matches(it, active.address) } }
        val matched = associations?.singleOrNull()
        val result = when {
            associations != null && associations.size > 1 -> PodAssociationResult.Ambiguous
            matched != null && (expected == null || expected == matched) -> PodAssociationResult.Associated(matched)
            else -> PodAssociationResult.Failed
        }
        complete(active, result)
    }

    private fun complete(active: Pending, result: PodAssociationResult) {
        if (pending !== active) return
        requests.complete(active.token) {
            pending = null
            active.onFinished()
            active.onResult(result)
        }
    }

    private fun matches(manager: CompanionDeviceManager, address: String): List<PodCompanionAssociation> {
        val identities = if (Build.VERSION.SDK_INT >= 33) {
            manager.myAssociations.asSequence().mapNotNull { it.podIdentity() }
        } else {
            manager.associations.asSequence().mapNotNull { PodCompanionAssociation.from(it, null) }
        }
        return identities.filter { it.address == address }.take(2).toList()
    }

    private fun manager(context: Context): CompanionDeviceManager? =
        context.getSystemService(CompanionDeviceManager::class.java)
            ?.takeIf { context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP) }

    @RequiresApi(36)
    private fun observationRequest(association: PodCompanionAssociation): ObservingDevicePresenceRequest =
        ObservingDevicePresenceRequest.Builder().setAssociationId(requireNotNull(association.id)).build()

    private fun hasObserverPermission(context: Context): Boolean =
        context.hasPermission(Manifest.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE)

    private fun Context.hasPermission(permission: String): Boolean =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private inline fun <T> systemCall(action: () -> T): T? = try {
        action()
    } catch (_: DeviceNotAssociatedException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

@RequiresApi(33)
internal fun AssociationInfo.podIdentity(): PodCompanionAssociation? {
    if (Build.VERSION.SDK_INT >= 35 && isSelfManaged) return null
    return deviceMacAddress?.toString()?.let { PodCompanionAssociation.from(it, id) }
}
