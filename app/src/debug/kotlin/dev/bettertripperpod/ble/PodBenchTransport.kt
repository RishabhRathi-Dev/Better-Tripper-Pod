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

/** Main-thread owner of a debug Pod link. The bench and mirror share one Bluetooth write boundary. */
@SuppressLint("MissingPermission") // All Bluetooth work is gated here; cleanup also catches revocation races.
internal class PodBenchTransport(
    context: Context,
    private val render: (State) -> Unit,
    private val mode: Mode = Mode.BENCH,
    private val mayMirror: (peer: String, maneuver: Maneuver) -> Boolean = { _, _ -> false },
    private val recordSample: (peer: String, maneuver: Maneuver) -> Boolean = { _, _ -> false },
    private val onPodRemembered: (peer: String) -> Unit = {},
) {
    enum class Mode { BENCH, MIRROR }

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
        RETRY_WAIT("Waiting to retry the remembered Pod"),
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
        val sampleConfirmable: Maneuver? = null,
        val referenceSampleActive: Boolean = false,
        val referenceClockAvailable: Boolean = false,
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
        var sampleCommand: PodCommand.Display? = null
        var sampleConfirmable: Maneuver? = null
        var sampleRecorded = false
        val referenceClock = PodBenchReferenceClock()
        var mirrorNextAt = 0L
        var receiverWrites = 0
        var readyConfirmed = false
    }

    private enum class Write {
        SHOW_PIN, PIN, RESUME, CLOCK, FIRST_PING, SECOND_PING, IDLE_PING, SAMPLE, REFERENCE_SCREEN, REFERENCE_CLOCK, MIRROR,
    }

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
    private var mirror: PodMirrorWriteState? = null
    private var latestMirrorGeneration = 0L
    private var retry: Runnable? = null
    private var visible = false
    private var phase = Phase.IDLE
    private var status = phase.message

    fun refresh() {
        val failure = availabilityError()
        if (failure != null && (scan != null || link != null || devices.isNotEmpty() || mirror != null)) {
            stop(failure, Phase.ERROR)
        } else {
            if (mode == Mode.BENCH && link == null && scan == null) rememberedAddress = readRememberedAddress()
            publish()
        }
    }

    fun onResume() {
        visible = true
        refresh()
    }

    fun onPause() {
        visible = false
        if (mode != Mode.BENCH) return
        val active = link
        active?.sampleConfirmable = null
        active?.referenceClock?.cancelRequest()
        if (scan != null || devices.isNotEmpty() || (active != null && active.phase != Phase.READY)) {
            stop("Bench setup paused. Scan again to start a new attempt.")
        } else if (active != null && active.sampleCommand != null) {
            active.sampleCommand = null
            active.sampleUntil = 0L
            publish()
            drive(active)
        }
    }

    fun scan() {
        if (mode != Mode.BENCH || !visible || link != null || scan != null) return
        if (!acquireLease()) return fail("Another Pod session is active")
        startScan()
    }

    fun startRemembered(sessionGeneration: Long, presentPeer: String? = null, expectedPeer: String? = null): Boolean {
        if (mode != Mode.MIRROR || sessionGeneration <= latestMirrorGeneration || mirror != null || scan != null || link != null) return false
        val remembered = readRememberedAddress()
        rememberedAddress = remembered
        if (remembered == null || (expectedPeer != null && expectedPeer != remembered) ||
            (presentPeer != null && presentPeer != remembered)
        ) {
            fail("The selected Pod has no confirmed remembered setup")
            return false
        }
        if (!acquireLease()) {
            fail("Another Pod session is active")
            return false
        }
        val session = PodMirrorWriteState(sessionGeneration, remembered, allowScanRetry = presentPeer == null, mayMirror = mayMirror)
        mirror = session
        latestMirrorGeneration = sessionGeneration
        val failure = availabilityError()
        when {
            failure != null -> fail(failure)
            presentPeer == null -> startScan(session)
            else -> {
                val device = try {
                    manager?.adapter?.getRemoteDevice(remembered)
                } catch (_: SecurityException) {
                    null
                }
                if (device == null) fail("Android could not resolve the remembered Pod") else connectDevice(device)
            }
        }
        return mirror === session
    }

    fun setMirrorGuidance(sessionGeneration: Long, guidance: Guidance?, validUntilMillis: Long?) {
        val session = mirror?.takeIf { it.generation == sessionGeneration } ?: return
        val changed = session.replace(sessionGeneration, guidance, validUntilMillis, now())
        link?.let { active ->
            if (changed) active.mirrorNextAt = 0L
            drive(active)
        }
    }

    private fun startScan(expected: PodMirrorWriteState? = null) {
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
                    if (expected != null) {
                        if (mirror === expected && device.address == expected.peer) connectDevice(device)
                        return@post
                    }
                    if (devices.size >= MAX_CANDIDATES || devices.any { it == device }) return@post
                    devices += device
                    publish()
                }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post {
                    if (scan === this) fail("Bluetooth scan failed ($errorCode)")
                }
            }
        }
        scanner = activeScanner
        scan = callback
        try {
            val filter = ScanFilter.Builder().setDeviceName(POD_NAME)
            expected?.let { filter.setDeviceAddress(it.peer) }
            activeScanner.startScan(
                listOf(filter.build()),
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
            if (expected != null) {
                recover("The remembered Pod was not seen")
            } else if (devices.isEmpty()) {
                fail("No RE_DISP found. Scan again before switching ignition on while parked.")
            } else {
                setPhase(Phase.SELECT)
            }
        }.also { main.postDelayed(it, SCAN_MS) }
    }

    fun connect(index: Int) {
        if (mode != Mode.BENCH || !visible || (phase != Phase.SCANNING && phase != Phase.SELECT)) return
        val selected = devices.getOrNull(index) ?: return
        connectDevice(selected)
    }

    private fun connectDevice(selected: BluetoothDevice) {
        availabilityError()?.let { return stop(it, Phase.ERROR) }
        if (leaseOwner !== this || (mode == Mode.MIRROR && mirror?.peer != selected.address)) {
            return fail("The selected Pod does not match the active session")
        }
        endScan()
        devices.clear()
        val stopAt = if (mode == Mode.BENCH) now() + LINK_LIMIT_MS else Long.MAX_VALUE
        val active = Link(selected, selected.address == rememberedAddress, stopAt, profile)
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
        if (mode != Mode.BENCH || !visible || active.phase != Phase.AWAITING_PIN) return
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
        if (mode != Mode.BENCH || !visible || active.phase != Phase.PROVISIONAL) return
        withLink(active) {
            if (now() >= active.phaseDeadline) return@withLink drive(active)
            if (!remember(active.device.address)) return@withLink fail("Could not save the confirmed selection")
            onPodRemembered(active.device.address)
            active.readyConfirmed = true
            transition(active, Phase.READY)
            drive(active)
        }
    }

    fun runSample() = runSample(Maneuver.LEFT)

    fun runSample(maneuver: Maneuver) {
        startBenchSample(PodCommand.Navigation(Guidance(maneuver, 167)))
    }

    fun runReferenceScreen(command: PodCommand.Display): Boolean {
        return PodBenchReferenceScreens.supports(command) && startBenchSample(command)
    }

    fun requestReferenceClockSync(): Boolean {
        val active = link ?: return false
        if (!referenceClockEligible(active, now()) || availabilityError() != null || !active.referenceClock.request()) return false
        publish()
        drive(active)
        return link === active
    }

    private fun startBenchSample(command: PodCommand.Display): Boolean {
        val active = link ?: return false
        val startedAt = now()
        val pending = active.writes.pending?.operation
        if (mode != Mode.BENCH || leaseOwner !== this || !visible || active.phase != Phase.READY || !active.readyConfirmed ||
            active.sampleUntil > startedAt || startedAt >= active.stopAt || active.referenceClock.requested ||
            pending == Write.SAMPLE || pending == Write.REFERENCE_SCREEN || pending == Write.REFERENCE_CLOCK ||
            availabilityError() != null || (PodBenchReferenceScreens.supports(command) && active.device.address != rememberedAddress)
        ) return false
        active.sampleCommand = command
        active.sampleConfirmable = null
        active.sampleRecorded = false
        active.sampleNextAt = startedAt
        active.sampleUntil = startedAt + SAMPLE_MS
        publish()
        drive(active)
        return link === active && active.sampleCommand == command
    }

    fun confirmSampleRendering(): Boolean {
        val active = link ?: return false
        val maneuver = active.sampleConfirmable ?: return false
        if (mode != Mode.BENCH || !visible || active.phase != Phase.READY || !active.readyConfirmed ||
            now() >= active.stopAt || availabilityError() != null || active.device.address != rememberedAddress
        ) return false
        if (!runCatching { recordSample(active.device.address, maneuver) }.getOrDefault(false)) return false
        active.sampleConfirmable = null
        active.sampleRecorded = true
        publish()
        return true
    }

    fun forget() {
        rememberedFile.delete()
        rememberedAddress = null
        leaseOwner?.takeIf { it !== this }?.let { owner ->
            owner.rememberedAddress = null
            owner.stop("Forgot the remembered Pod")
        }
        stop("Forgot the remembered Pod")
    }

    fun stop(message: String = Phase.IDLE.message, next: Phase = Phase.IDLE) {
        retry?.let(main::removeCallbacks)
        retry = null
        mirror = null
        closeAttempt()
        if (leaseOwner === this) leaseOwner = null
        setPhase(next, message)
    }

    private fun closeAttempt() {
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
    }

    private fun acquireLease(): Boolean {
        if (leaseOwner != null && leaseOwner !== this) return false
        leaseOwner = this
        return true
    }

    private fun recover(message: String) {
        val session = mirror ?: return fail(message)
        availabilityError()?.let { return fail(it) }
        if (!session.allowScanRetry) return stop(message)
        val delay = session.nextRetryDelay() ?: return fail("$message. Start the Pod session again to retry.")
        closeAttempt()
        val action = Runnable {
            if (mirror !== session || leaseOwner !== this) return@Runnable
            retry = null
            startScan(session)
        }
        retry = action
        setPhase(Phase.RETRY_WAIT, "$message. Retrying the remembered Pod.")
        if (retry === action) main.postDelayed(action, delay)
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
                        return@withClient if (mode == Mode.MIRROR && newState == BluetoothProfile.STATE_DISCONNECTED) {
                            recover("Pod disconnected ($status)")
                        } else {
                            fail("Pod disconnected ($status). Scan again to reconnect.")
                        }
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
                        Completion.Failure.TIMED_OUT -> return@withClient recover("GATT write timed out")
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
            Write.SAMPLE -> if (visible && mode == Mode.BENCH && !active.sampleRecorded && active.sampleUntil > now()) {
                active.sampleConfirmable = (active.sampleCommand as? PodCommand.Navigation)?.guidance?.maneuver
                publish()
            }
            Write.IDLE_PING, Write.REFERENCE_SCREEN, Write.REFERENCE_CLOCK, Write.MIRROR -> Unit
        }
    }

    private fun drive(active: Link) = withLink(active) {
        active.wakeup?.let(main::removeCallbacks)
        active.wakeup = null
        val currentTime = now()
        if (currentTime >= active.stopAt) return@withLink fail("Bench session reached its time limit")
        if (currentTime >= active.phaseDeadline) {
            if (active.phase != Phase.SETTLING) return@withLink stageTimedOut(active)
            active.readyConfirmed = active.remembered && active.device.address == rememberedAddress
            if (!active.readyConfirmed) return@withLink fail("Remembered Pod identity changed")
            transition(active, Phase.READY)
        }
        if (active.sampleUntil != 0L && currentTime >= active.sampleUntil) {
            active.sampleUntil = 0L
            active.sampleCommand = null
            publish()
        }
        mirror?.navigationAt(currentTime)
        if (active.writes.expireIfDue(currentTime)) return@withLink recover("GATT write timed out")
        active.writes.pending?.let { return@withLink wakeAt(active, it.expiresAt) }

        val (write, due) = nextWrite(active, currentTime) ?: return@withLink wakeAt(active, active.phaseDeadline)
        val permittedAt = active.writes.permittedAt(due)
        if (currentTime < permittedAt) return@withLink wakeAt(active, permittedAt)
        send(active, write)
    }

    private fun nextWrite(active: Link, time: Long): Pair<Write, Long>? {
        val idlePing = Write.IDLE_PING to (active.writes.lastCompletedAt + KEEPALIVE_MS)
        val sample = active.sampleCommand
        return when (active.phase) {
            Phase.REQUESTING_PIN -> Write.SHOW_PIN to 0L
            Phase.SUBMITTING_PIN -> Write.PIN to 0L
            Phase.RESUMING -> Write.RESUME to 0L
            Phase.SYNCING_CLOCK -> Write.CLOCK to 0L
            Phase.FIRST_PING -> Write.FIRST_PING to 0L
            Phase.SECOND_PING -> Write.SECOND_PING to 0L
            Phase.AWAITING_PIN, Phase.PROVISIONAL -> idlePing
            Phase.READY -> when {
                mode == Mode.BENCH && sample != null && active.sampleUntil > time -> {
                    if (PodBenchReferenceScreens.supports(sample)) {
                        if (referenceEligible(active, sample, time)) Write.REFERENCE_SCREEN to active.sampleNextAt else idlePing
                    } else if (visible) Write.SAMPLE to active.sampleNextAt else idlePing
                }
                active.referenceClock.requested && referenceClockEligible(active, time) -> Write.REFERENCE_CLOCK to 0L
                mode == Mode.MIRROR && mirror?.navigationAt(time) != null -> Write.MIRROR to active.mirrorNextAt
                else -> idlePing
            }
            else -> null
        }
    }

    private fun referenceEligible(active: Link, command: PodCommand.Display, time: Long): Boolean =
        mode == Mode.BENCH && visible && link === active && leaseOwner === this && active.phase == Phase.READY &&
            active.readyConfirmed && active.device.address == rememberedAddress && active.sampleCommand == command &&
            time < minOf(active.sampleUntil, active.stopAt)

    private fun referenceClockEligible(active: Link, time: Long): Boolean =
        mode == Mode.BENCH && visible && link === active && leaseOwner === this && active.phase == Phase.READY &&
            active.remembered && active.readyConfirmed && active.device.address == rememberedAddress &&
            active.sampleCommand == null && time < active.stopAt

    private fun send(active: Link, operation: Write) {
        val client = active.client ?: return fail("GATT client unavailable before write")
        val target = active.target ?: return fail("GATT target unavailable before write")
        val time = now()
        val (eligibleOperation, dueAt) = nextWrite(active, time) ?: return fail("GATT phase has no eligible write")
        if (eligibleOperation != operation &&
            (operation == Write.MIRROR || operation == Write.SAMPLE || operation == Write.REFERENCE_SCREEN ||
                operation == Write.REFERENCE_CLOCK)
        ) return drive(active)
        if (link !== active || leaseOwner !== this || (mode == Mode.BENCH && !visible && active.phase != Phase.READY) ||
            availabilityError() != null ||
            active.server == null || client.device != active.device ||
            client.getService(profile.serviceUuid)?.getCharacteristic(profile.characteristicUuid) !== target ||
            !isProfileTarget(target) || preferredWriteType(target) != active.writeType || eligibleOperation != operation ||
            time >= minOf(active.stopAt, active.phaseDeadline)
        ) return fail("GATT write blocked by the active connection guard")
        val requiresRemembered = when (operation) {
            Write.RESUME, Write.CLOCK, Write.FIRST_PING, Write.SECOND_PING, Write.REFERENCE_CLOCK -> true
            else -> false
        }
        if ((requiresRemembered && (!active.remembered || active.device.address != rememberedAddress)) ||
            (operation == Write.SHOW_PIN && active.remembered) ||
            (operation == Write.SAMPLE && (!active.readyConfirmed || time >= active.sampleUntil))
        ) return fail("GATT write blocked by the bench phase guard")
        if (mode == Mode.MIRROR && (!active.remembered || active.device.address != mirror?.peer ||
            operation == Write.SHOW_PIN || operation == Write.PIN || operation == Write.SAMPLE ||
            operation == Write.REFERENCE_SCREEN || operation == Write.REFERENCE_CLOCK ||
            (operation == Write.MIRROR && !active.readyConfirmed))
        ) return fail("GATT write blocked by the mirror phase guard")

        val reference = if (operation == Write.REFERENCE_SCREEN) active.sampleCommand ?: return drive(active) else null
        val command = when (operation) {
            Write.SHOW_PIN -> PodCommand.ShowPin
            Write.PIN -> PodCommand.SubmitPin(active.pendingPin ?: return fail("Missing explicit PIN submission"))
            Write.RESUME -> PodCommand.Resume
            Write.CLOCK, Write.REFERENCE_CLOCK -> LocalTime.now().let { PodCommand.Clock(it.hour, it.minute) }
            Write.FIRST_PING, Write.SECOND_PING, Write.IDLE_PING -> PodCommand.KeepAlive
            Write.SAMPLE -> active.sampleCommand ?: return drive(active)
            Write.REFERENCE_SCREEN -> checkNotNull(reference)
            Write.MIRROR -> PodCommand.Navigation(mirror?.navigationAt(time) ?: return drive(active))
        }
        active.pendingPin = null
        val frame = try {
            if (reference == null) PodCodec.encode(command, profile) else PodCodec.encodeDisplayPreview(reference)
        } catch (_: IllegalArgumentException) {
            return fail("GATT write blocked by the codec")
        }
        var retainLegacyPin = false
        val result = try {
            val dispatch: (ByteArray) -> Boolean = {
                if (operation == Write.SAMPLE || operation == Write.REFERENCE_SCREEN) {
                    active.sampleNextAt = time + DISPLAY_REFRESH_MS
                    active.referenceClock.consume()
                }
                if (operation == Write.REFERENCE_CLOCK) active.referenceClock.consume()
                if (operation == Write.MIRROR) active.mirrorNextAt = time + DISPLAY_REFRESH_MS
                submit(client, target, it, active.writeType)
            }
            val submission = if (reference == null) {
                active.writes.submit(operation, command, frame, time, dueAt, stillEligible = {
                    when (operation) {
                        Write.MIRROR -> command is PodCommand.Navigation && mirror?.navigationAt(now()) == command.guidance
                        Write.REFERENCE_CLOCK -> active.referenceClock.requested && referenceClockEligible(active, now()) && availabilityError() == null
                        else -> true
                    }
                }, dispatch = dispatch)
            } else {
                active.writes.submitReferenceScreen(operation, reference, frame, time, dueAt, stillEligible = {
                    referenceEligible(active, reference, now()) && availabilityError() == null
                }, dispatch = dispatch)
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
            Submission.DISPLAY_WITHDRAWN -> drive(active)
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
        val at = minOf(
            active.stopAt, active.phaseDeadline, active.sampleUntil.takeIf { it > 0 } ?: Long.MAX_VALUE,
            mirror?.displayDeadline ?: Long.MAX_VALUE, eventAt,
        )
        active.wakeup?.let(main::removeCallbacks)
        active.wakeup = Runnable { if (link === active) drive(active) }.also {
            main.postDelayed(it, (at - now()).coerceAtLeast(0L))
        }
    }

    private inline fun withClient(active: Link, gatt: BluetoothGatt, block: () -> Unit) {
        if (active.client !== gatt) return
        withLink(active) {
            if (active.phase != Phase.SETTLING && now() >= active.phaseDeadline) {
                return@withLink stageTimedOut(active)
            }
            block()
        }
    }

    private inline fun withLink(active: Link, block: () -> Unit) {
        if (link !== active || leaseOwner !== this) return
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

    private fun stageTimedOut(active: Link) {
        val message = "${active.phase.message}: timed out"
        if (active.phase == Phase.CONNECTING || active.phase == Phase.DISCOVERING) recover(message) else fail(message)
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
        status = if (mode == Mode.MIRROR && next == Phase.READY) "Remembered Pod ready" else message
        publish()
    }

    private fun publish() {
        val active = link
        val candidates = devices.mapIndexed { index, device ->
            val remembered = if (device.address == rememberedAddress) " (remembered)" else ""
            Candidate(index, "$POD_NAME ${device.address.takeLast(5)}$remembered")
        }
        render(State(
            phase, status, candidates, rememberedAddress != null, active != null && active.sampleUntil != 0L,
            active?.receiverWrites ?: 0, active?.sampleConfirmable,
            active?.sampleCommand?.let(PodBenchReferenceScreens::supports) == true,
            active?.let { it.referenceClock.available && referenceClockEligible(it, now()) } == true,
        ))
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    companion object {
        private var leaseOwner: PodBenchTransport? = null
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
