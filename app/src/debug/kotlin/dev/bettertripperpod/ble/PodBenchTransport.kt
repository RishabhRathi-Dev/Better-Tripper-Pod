package dev.bettertripperpod.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import dev.bettertripperpod.ble.PodBenchWriteScope.Completion
import dev.bettertripperpod.ble.PodBenchWriteScope.Submission
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import java.io.File
import java.io.IOException
import java.time.LocalTime

/** Debug-only, visible-app probe. The reference candidate grants no release compatibility. */
@SuppressLint("MissingPermission") // All Bluetooth work is gated here; cleanup also catches revocation races.
internal class PodBenchTransport(
    context: Context,
    private val render: (State) -> Unit,
) {
    enum class Phase(val message: String) {
        IDLE("Ready to scan"),
        SCANNING("Looking for RE_DISP advertisements"),
        SELECT("Select your physical Pod"),
        REGISTERING("Registering the phone’s GATT receiver"),
        CONNECTING("Connecting to the selected Pod"),
        DISCOVERING("Checking the candidate service and characteristic"),
        REQUESTING_PIN("Requesting the PIN display"),
        AWAITING_PIN("Read the six-digit PIN from your Pod"),
        SUBMITTING_PIN("Submitting the PIN"),
        PROVISIONAL("Waiting for physical pairing confirmation"),
        RESUMING("Resuming the remembered Pod"),
        SYNCING_CLOCK("Sending the phone’s local time"),
        FIRST_PING("Finishing remembered setup"),
        SECOND_PING("Finishing remembered setup"),
        SETTLING("Waiting for the setup to settle"),
        READY("Bench setup complete"),
        ERROR("Bench stopped"),
    }

    data class Candidate(val index: Int, val label: String)

    data class State(
        val phase: Phase,
        val message: String,
        val candidates: List<Candidate>,
        val hasRememberedPod: Boolean,
        val sampleActive: Boolean,
        val receiverWrites: Int,
    )

    private class Link(val device: BluetoothDevice, val remembered: Boolean, val stopAt: Long, profile: PodProfile) {
        var phase = Phase.REGISTERING
        var phaseDeadline = Long.MAX_VALUE
        var server: BluetoothGattServer? = null
        var client: BluetoothGatt? = null
        var target: BluetoothGattCharacteristic? = null
        var writeType: Int = 0
        val writes = PodBenchWriteScope<Write>(profile)
        var wakeup: Runnable? = null
        var pendingPin: String? = null
        var sampleUntil = 0L
        var sampleNextAt = 0L
        var receiverWrites = 0
        var readyConfirmed = false
    }

    private enum class Write { SHOW_PIN, PIN, RESUME, CLOCK, FIRST_PING, SECOND_PING, IDLE_PING, SAMPLE }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val manager = app.getSystemService(BluetoothManager::class.java)
    private val profile = PodProfile.INITIAL
    private val rememberedFile = AtomicFile(File(app.noBackupFilesDir, "bench-pod"))
    private var rememberedAddress: String? = readRememberedAddress()
    private var scan: ScanCallback? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanDeadline: Runnable? = null
    private val devices = mutableListOf<BluetoothDevice>()
    private var link: Link? = null
    private var visible = false
    private var phase = Phase.IDLE
    private var status = phase.message

    fun refresh() {
        val failure = availabilityError()
        if (failure != null && (scan != null || link != null || devices.isNotEmpty())) {
            stop(failure, Phase.ERROR)
        } else {
            publish()
        }
    }

    fun onResume() {
        visible = true
        refresh()
    }

    fun onPause() {
        visible = false
        val active = link
        if (scan != null || devices.isNotEmpty() || (active != null && active.phase != Phase.READY)) {
            stop("Bench setup paused. Scan again to start a new attempt.")
        }
    }

    fun scan() {
        if (!visible || link != null || scan != null) return
        val adapter = manager?.adapter
        val failure = availabilityError()
        if (failure != null) return stop(failure, Phase.ERROR)
        val activeScanner = try {
            adapter?.bluetoothLeScanner
        } catch (_: SecurityException) {
            null
        } ?: return stop("Android could not start Bluetooth scanning", Phase.ERROR)

        devices.clear()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                main.post {
                    if (scan !== this || result.scanRecord?.deviceName != POD_NAME) return@post
                    val device = result.device
                    if (devices.size >= MAX_CANDIDATES || devices.any { it == device }) return@post
                    devices += device
                    publish()
                }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post {
                    if (scan === this) stop("Bluetooth scan failed ($errorCode)", Phase.ERROR)
                }
            }
        }
        scanner = activeScanner
        scan = callback
        try {
            activeScanner.startScan(
                listOf(ScanFilter.Builder().setDeviceName(POD_NAME).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
        } catch (_: SecurityException) {
            return stop("Nearby devices permission changed", Phase.ERROR)
        } catch (_: IllegalStateException) {
            return stop("Bluetooth became unavailable", Phase.ERROR)
        }
        setPhase(Phase.SCANNING)
        scanDeadline = Runnable {
            if (scan !== callback) return@Runnable
            endScan()
            if (devices.isEmpty()) {
                setPhase(Phase.ERROR, "No RE_DISP found. Scan again before switching ignition on while parked.")
            } else {
                setPhase(Phase.SELECT)
            }
        }.also { main.postDelayed(it, SCAN_MS) }
    }

    fun connect(index: Int) {
        if (!visible || (phase != Phase.SCANNING && phase != Phase.SELECT)) return
        val selected = devices.getOrNull(index) ?: return
        availabilityError()?.let { return stop(it, Phase.ERROR) }
        endScan()
        devices.clear()
        val active = Link(selected, selected.address == rememberedAddress, now() + LINK_LIMIT_MS, profile)
        link = active
        transition(active, Phase.REGISTERING, STAGE_TIMEOUT_MS)

        val characteristic = BluetoothGattCharacteristic(
            profile.characteristicUuid,
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        val service = BluetoothGattService(profile.serviceUuid, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        service.addCharacteristic(characteristic)
        withLink(active) {
            val server = manager?.openGattServer(app, serverCallback(active))
            active.server = server
            if (server == null || !server.addService(service)) return@withLink fail("Phone GATT receiver setup failed")
            drive(active)
        }
    }

    fun submitPin(pin: String) {
        val active = link ?: return
        if (!visible || active.phase != Phase.AWAITING_PIN) return
        if (now() >= active.phaseDeadline) return fail("PIN input timed out")
        if (pin.length != profile.pinLength || pin.any { it !in '0'..'9' }) {
            setPhase(Phase.AWAITING_PIN, "Enter the six digits shown on the Pod")
            return
        }
        active.pendingPin = pin
        transition(active, Phase.SUBMITTING_PIN, STAGE_TIMEOUT_MS)
        drive(active)
    }

    fun confirmPhysicalCue() {
        val active = link ?: return
        if (!visible || active.phase != Phase.PROVISIONAL) return
        withLink(active) {
            if (now() >= active.phaseDeadline) return@withLink drive(active)
            if (!remember(active.device.address)) return@withLink fail("Could not save the confirmed selection")
            active.readyConfirmed = true
            transition(active, Phase.READY)
            drive(active)
        }
    }

    fun runSample() {
        val active = link ?: return
        val startedAt = now()
        if (!visible || active.phase != Phase.READY || !active.readyConfirmed || active.sampleUntil > startedAt) return
        active.sampleNextAt = startedAt
        active.sampleUntil = startedAt + SAMPLE_MS
        publish()
        drive(active)
    }

    fun forget() {
        rememberedFile.delete()
        rememberedAddress = null
        stop("Forgot the remembered Pod")
    }

    fun stop(message: String = Phase.IDLE.message, next: Phase = Phase.IDLE) {
        endScan()
        devices.clear()
        val active = link
        link = null
        if (active != null) {
            active.wakeup?.let(main::removeCallbacks)
            active.pendingPin = null
            clearLegacyPin(active)
            active.writes.stop()
            active.client?.let { client ->
                runCatching { client.disconnect() }
                runCatching { client.close() }
            }
            runCatching { active.server?.close() }
        }
        setPhase(next, message)
    }

    private fun endScan() {
        scanDeadline?.let(main::removeCallbacks)
        scanDeadline = null
        val callback = scan
        scan = null
        if (callback != null) runCatching { scanner?.stopScan(callback) }
        scanner = null
    }

    private fun serverCallback(active: Link) = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            main.post {
                withLink(active) {
                    if (active.phase != Phase.REGISTERING) return@withLink
                    if (now() >= active.phaseDeadline) return@withLink fail("Phone GATT receiver registration timed out")
                    if (status != BluetoothGatt.GATT_SUCCESS || service.uuid != profile.serviceUuid ||
                        service.getCharacteristic(profile.characteristicUuid) == null
                    ) return@withLink fail("Phone GATT receiver registration failed ($status)")
                    transition(active, Phase.CONNECTING, CONNECT_TIMEOUT_MS)
                    active.client = active.device.connectGatt(app, false, clientCallback(active), BluetoothDevice.TRANSPORT_LE)
                    if (active.client == null) return@withLink fail("Android did not open a GATT client")
                    drive(active)
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) {
            val supportedLength = value.size in 1..20
            main.post {
                withLink(active) {
                    val accepted = device == active.device && active.target != null &&
                        isProfileTarget(characteristic) && !preparedWrite && offset == 0 && supportedLength
                    if (responseNeeded) {
                        val status = if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE
                        active.server?.sendResponse(device, requestId, status, offset, null)
                    }
                    // Reverse payloads remain opaque and cannot advance the handshake.
                    if (accepted && active.receiverWrites < MAX_COUNTED_REPLIES) {
                        active.receiverWrites++
                        publish()
                    }
                }
            }
        }

        override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
            main.post {
                withLink(active) {
                    active.server?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
                }
            }
        }
    }

    private fun clientCallback(active: Link) = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                withClient(active, gatt) {
                    if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                        return@withClient fail("Pod disconnected ($status). Scan again to reconnect.")
                    }
                    if (newState != BluetoothProfile.STATE_CONNECTED || active.phase != Phase.CONNECTING) return@withClient
                    transition(active, Phase.DISCOVERING, STAGE_TIMEOUT_MS)
                    if (!gatt.discoverServices()) return@withClient fail("Android rejected service discovery")
                    drive(active)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            main.post {
                withClient(active, gatt) {
                    if (active.phase != Phase.DISCOVERING) return@withClient
                    if (status != BluetoothGatt.GATT_SUCCESS) return@withClient fail("Service discovery failed ($status)")
                    val target = gatt.getService(profile.serviceUuid)?.getCharacteristic(profile.characteristicUuid)
                        ?: return@withClient fail("The candidate GATT characteristic was missing")
                    val writeType = preferredWriteType(target) ?: return@withClient fail("The candidate GATT characteristic was read-only")
                    active.target = target
                    active.writeType = writeType
                    active.writes.discovered(now())
                    transition(active, if (active.remembered) Phase.RESUMING else Phase.REQUESTING_PIN, STAGE_TIMEOUT_MS)
                    drive(active)
                }
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            main.post {
                withClient(active, gatt) {
                    val result = active.writes.complete(
                        now(),
                        matchesTarget = characteristic === active.target && isProfileTarget(characteristic),
                        succeeded = status == BluetoothGatt.GATT_SUCCESS,
                    )
                    when (result) {
                        is Completion.Succeeded -> complete(active, result.operation)
                        Completion.Failure.STOPPED -> return@withClient
                        Completion.Failure.WRONG_TARGET -> return@withClient fail("Unexpected GATT write completion")
                        Completion.Failure.NO_PENDING -> return@withClient fail("Unexpected second GATT write completion")
                        Completion.Failure.TIMED_OUT -> return@withClient fail("GATT write timed out")
                        Completion.Failure.FAILED -> return@withClient fail("GATT write failed ($status)")
                    }
                    drive(active)
                }
            }
        }
    }

    private fun complete(active: Link, operation: Write) {
        when (operation) {
            Write.SHOW_PIN -> transition(active, Phase.AWAITING_PIN, PIN_TIMEOUT_MS)
            Write.PIN -> {
                clearLegacyPin(active)
                transition(active, Phase.PROVISIONAL, PIN_TIMEOUT_MS)
            }
            Write.RESUME -> transition(active, Phase.SYNCING_CLOCK, STAGE_TIMEOUT_MS)
            Write.CLOCK -> transition(active, Phase.FIRST_PING, STAGE_TIMEOUT_MS)
            Write.FIRST_PING -> transition(active, Phase.SECOND_PING, STAGE_TIMEOUT_MS)
            Write.SECOND_PING -> transition(active, Phase.SETTLING, SETTLE_MS)
            Write.IDLE_PING, Write.SAMPLE -> Unit
        }
    }

    private fun drive(active: Link) = withLink(active) {
        active.wakeup?.let(main::removeCallbacks)
        active.wakeup = null
        val currentTime = now()
        if (currentTime >= active.stopAt) return@withLink fail("Bench session reached its time limit")
        if (currentTime >= active.phaseDeadline) {
            if (active.phase != Phase.SETTLING) return@withLink fail("${active.phase.message}: timed out")
            active.readyConfirmed = active.remembered && active.device.address == rememberedAddress
            if (!active.readyConfirmed) return@withLink fail("Remembered Pod identity changed")
            transition(active, Phase.READY)
        }
        if (active.sampleUntil != 0L && currentTime >= active.sampleUntil) {
            active.sampleUntil = 0L
            publish()
        }
        if (active.writes.expireIfDue(currentTime)) return@withLink fail("GATT write timed out")
        active.writes.pending?.let { return@withLink wakeAt(active, it.expiresAt) }

        val (write, due) = nextWrite(active) ?: return@withLink wakeAt(active, active.phaseDeadline)
        val permittedAt = active.writes.permittedAt(due)
        if (currentTime < permittedAt) return@withLink wakeAt(active, permittedAt)
        send(active, write)
    }

    private fun nextWrite(active: Link): Pair<Write, Long>? {
        val idlePing = Write.IDLE_PING to (active.writes.lastCompletedAt + KEEPALIVE_MS)
        return when (active.phase) {
            Phase.REQUESTING_PIN -> Write.SHOW_PIN to 0L
            Phase.SUBMITTING_PIN -> Write.PIN to 0L
            Phase.RESUMING -> Write.RESUME to 0L
            Phase.SYNCING_CLOCK -> Write.CLOCK to 0L
            Phase.FIRST_PING -> Write.FIRST_PING to 0L
            Phase.SECOND_PING -> Write.SECOND_PING to 0L
            Phase.AWAITING_PIN, Phase.PROVISIONAL -> idlePing
            Phase.READY -> if (active.sampleUntil != 0L) Write.SAMPLE to active.sampleNextAt else idlePing
            else -> null
        }
    }

    private fun send(active: Link, operation: Write) {
        val client = active.client ?: return fail("GATT client unavailable before write")
        val target = active.target ?: return fail("GATT target unavailable before write")
        val time = now()
        val (eligibleOperation, dueAt) = nextWrite(active) ?: return fail("GATT phase has no eligible write")
        if (link !== active || (!visible && active.phase != Phase.READY) || availabilityError() != null ||
            active.server == null || client.device != active.device ||
            client.getService(profile.serviceUuid)?.getCharacteristic(profile.characteristicUuid) !== target ||
            !isProfileTarget(target) || preferredWriteType(target) != active.writeType || eligibleOperation != operation ||
            time >= minOf(active.stopAt, active.phaseDeadline)
        ) return fail("GATT write blocked by the active connection guard")
        val requiresRemembered = when (operation) {
            Write.RESUME, Write.CLOCK, Write.FIRST_PING, Write.SECOND_PING -> true
            else -> false
        }
        if ((requiresRemembered && (!active.remembered || active.device.address != rememberedAddress)) ||
            (operation == Write.SHOW_PIN && active.remembered) ||
            (operation == Write.SAMPLE && (!active.readyConfirmed || time >= active.sampleUntil))
        ) return fail("GATT write blocked by the bench phase guard")

        val command = when (operation) {
            Write.SHOW_PIN -> PodCommand.ShowPin
            Write.PIN -> PodCommand.SubmitPin(active.pendingPin ?: return fail("Missing explicit PIN submission"))
            Write.RESUME -> PodCommand.Resume
            Write.CLOCK -> LocalTime.now().let { PodCommand.Clock(it.hour, it.minute) }
            Write.FIRST_PING, Write.SECOND_PING, Write.IDLE_PING -> PodCommand.KeepAlive
            Write.SAMPLE -> PodCommand.Navigation(Guidance(Maneuver.LEFT, 167))
        }
        active.pendingPin = null
        val frame = try {
            PodCodec.encode(command, profile)
        } catch (_: IllegalArgumentException) {
            return fail("GATT write blocked by the codec")
        }
        var retainLegacyPin = false
        val result = try {
            val submission = active.writes.submit(operation, command, frame, time, dueAt) {
                if (operation == Write.SAMPLE) active.sampleNextAt = time + DISPLAY_REFRESH_MS
                submit(client, target, it, active.writeType)
            }
            retainLegacyPin = submission == Submission.ACCEPTED && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
            submission
        } finally {
            if (operation == Write.PIN && !retainLegacyPin) frame.fill(0)
        }
        when (result) {
            Submission.ACCEPTED -> wakeAt(active, checkNotNull(active.writes.pending).expiresAt)
            Submission.BLOCKED -> fail("GATT write blocked by the active connection guard")
            Submission.INVALID_FRAME -> fail("GATT write blocked by the frame guard")
            Submission.PLATFORM_REJECTED -> fail("Android rejected the GATT write")
        }
    }

    @Suppress("DEPRECATION")
    private fun submit(
        client: BluetoothGatt,
        target: BluetoothGattCharacteristic,
        frame: ByteArray,
        writeType: Int,
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        client.writeCharacteristic(target, frame, writeType) == BluetoothStatusCodes.SUCCESS
    } else {
        target.writeType = writeType
        target.setValue(frame) && client.writeCharacteristic(target)
    }

    @Suppress("DEPRECATION")
    private fun clearLegacyPin(active: Link) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            (active.writes.pending?.operation == Write.PIN || active.phase == Phase.SUBMITTING_PIN)
        ) {
            active.target?.value?.fill(0)
            active.target?.setValue(byteArrayOf())
        }
    }

    private fun wakeAt(active: Link, eventAt: Long) {
        val at = minOf(active.stopAt, active.phaseDeadline, active.sampleUntil.takeIf { it > 0 } ?: Long.MAX_VALUE, eventAt)
        active.wakeup?.let(main::removeCallbacks)
        active.wakeup = Runnable { if (link === active) drive(active) }.also {
            main.postDelayed(it, (at - now()).coerceAtLeast(0L))
        }
    }

    private inline fun withClient(active: Link, gatt: BluetoothGatt, block: () -> Unit) {
        if (active.client !== gatt) return
        withLink(active) {
            if (active.phase != Phase.SETTLING && now() >= active.phaseDeadline) {
                return@withLink fail("${active.phase.message}: timed out")
            }
            block()
        }
    }

    private inline fun withLink(active: Link, block: () -> Unit) {
        if (link !== active) return
        if (now() >= active.stopAt) return fail("Bench session reached its time limit")
        availabilityError()?.let { return fail(it) }
        try {
            block()
        } catch (_: SecurityException) {
            fail("Nearby devices permission changed")
        } catch (_: IllegalStateException) {
            fail("Bluetooth became unavailable")
        }
    }

    private fun transition(active: Link, next: Phase, timeout: Long? = null) {
        active.phase = next
        active.phaseDeadline = timeout?.let { now() + it } ?: Long.MAX_VALUE
        setPhase(next)
    }

    private fun isProfileTarget(characteristic: BluetoothGattCharacteristic): Boolean =
        characteristic.uuid == profile.characteristicUuid && characteristic.service?.uuid == profile.serviceUuid

    private fun preferredWriteType(characteristic: BluetoothGattCharacteristic): Int? = when {
        characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0 ->
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 ->
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else -> null
    }

    private fun readRememberedAddress(): String? = try {
        rememberedFile.openRead().use { input ->
            val stored = ByteArray(17)
            var offset = 0
            while (offset < stored.size) {
                val count = input.read(stored, offset, stored.size - offset)
                if (count <= 0) return null
                offset += count
            }
            if (input.read() != -1) return null
            stored.decodeToString().takeIf(BluetoothAdapter::checkBluetoothAddress)
        }
    } catch (_: IOException) {
        null
    }

    private fun remember(address: String): Boolean {
        val output = try {
            rememberedFile.startWrite()
        } catch (_: IOException) {
            return false
        }
        return try {
            output.write(address.encodeToByteArray())
            rememberedFile.finishWrite(output)
            rememberedAddress = address
            true
        } catch (_: IOException) {
            rememberedFile.failWrite(output)
            false
        }
    }

    private fun availabilityError(): String? {
        if (manager?.adapter == null) return "Bluetooth LE is unavailable on this phone"
        if (BLE_PERMISSIONS.any { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            return "Grant Nearby devices access to use the Pod probe"
        }
        return try {
            if (manager.adapter.isEnabled) null else "Turn on Bluetooth in Android Settings"
        } catch (_: SecurityException) {
            "Nearby devices permission changed"
        }
    }

    private fun fail(message: String) = stop(message, Phase.ERROR)

    private fun setPhase(next: Phase, message: String = next.message) {
        phase = next
        status = message
        publish()
    }

    private fun publish() {
        val active = link
        val candidates = devices.mapIndexed { index, device ->
            val remembered = if (device.address == rememberedAddress) " (remembered)" else ""
            Candidate(index, "$POD_NAME ${device.address.takeLast(5)}$remembered")
        }
        render(State(phase, status, candidates, rememberedAddress != null, active != null && active.sampleUntil != 0L, active?.receiverWrites ?: 0))
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    companion object {
        val BLE_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        private const val POD_NAME = "RE_DISP"
        private const val MAX_CANDIDATES = 8
        private const val MAX_COUNTED_REPLIES = 99
        private const val SCAN_MS = 15_000L
        private const val LINK_LIMIT_MS = 90_000L
        private const val STAGE_TIMEOUT_MS = 5_000L
        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val PIN_TIMEOUT_MS = 25_000L
        private const val KEEPALIVE_MS = 2_000L
        private const val SETTLE_MS = 300L
        private const val DISPLAY_REFRESH_MS = 2_000L
        private const val SAMPLE_MS = 8_000L
    }
}
