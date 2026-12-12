package dev.bettertripperpod.ble

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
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
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.AtomicFile
import dev.bettertripperpod.ble.PodBenchWriteScope.Completion
import dev.bettertripperpod.ble.PodBenchWriteScope.Submission
import dev.bettertripperpod.core.display.DisplayRoute
import dev.bettertripperpod.core.display.AutomaticPodAppearance
import dev.bettertripperpod.core.display.CompassBearing
import dev.bettertripperpod.core.display.PodDisplayPolicy
import dev.bettertripperpod.core.display.PodDisplayState
import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import dev.bettertripperpod.diagnostics.RideDiagnosticEvent
import dev.bettertripperpod.diagnostics.RideDiagnostics
import dev.bettertripperpod.diagnostics.PodArrowDiagnostic
import java.io.File
import java.io.IOException
import java.time.LocalTime

/** Main-thread owner of a Pod link. The bench and mirror share one Bluetooth write boundary. */
@SuppressLint("MissingPermission") // All Bluetooth work is gated here; cleanup also catches revocation races.
internal class PodBenchTransport(
    private val app: Application,
    private val render: (State) -> Unit,
    private val recordSample: (peer: String, maneuver: Maneuver) -> Boolean = { _, _ -> false },
    private val onPodRemembered: (peer: String) -> Unit = {},
    private val recordFollowingSample: (peer: String, maneuver: Maneuver) -> Boolean = { _, _ -> false },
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
        val mode: Mode = Mode.BENCH,
        val canUseActiveConnection: Boolean = false,
        val clockSyncPending: Boolean = false,
        val followingSampleConfirmable: PodBenchFollowingConfirmation? = null,
        val symbolSweep: PodSymbolSweep.State? = null,
        val symbolSweepReport: String? = null,
        val clockAppearanceTest: PodClockAppearanceTestState = PodClockAppearanceTestState(),
    )

    private class Link(val device: BluetoothDevice, val remembered: Boolean, var stopAt: Long, profile: PodProfile) {
        var phase = Phase.REGISTERING
        var phaseDeadline = Long.MAX_VALUE
        var server: BluetoothGattServer? = null
        var client: BluetoothGatt? = null
        var target: BluetoothGattCharacteristic? = null
        var writeType: Int = 0
        val writes = PodBenchWriteScope<Write>(profile)
        var wakeup: Runnable? = null
        var pendingPin: String? = null
        val benchDisplay = PodBenchDisplay()
        val sweepRefresh = PodDisplayRefresh()
        var pendingSweepToken: PodSymbolSweep.Token? = null
        val referenceClock = PodBenchReferenceClock()
        var queuedClockAppearance: PodAppearance? = null
        var pendingClockAppearance: PodAppearance? = null
        var completedClockAppearance: PodAppearance? = null
        val mirrorRefresh = PodDisplayRefresh()
        val navigationTiming = PodNavigationTiming()
        var lastTimedNavigationRevision: Long? = null
        val compassRefresh = PodCompassRefresh(mirrorRefresh)
        var compassPolicy = PodDisplayPolicy()
        var compassBearing: CompassBearing? = null
        var compassAllowed: (() -> Boolean)? = null
        var receiverWrites = 0
        var readyConfirmed = false
        var readyAt: Long? = null
        var lastSubmittedWrite: PodWriteCategory? = null
        var lastSubmittedAppearance: PodAppearance? = null
        var lastSubmittedArrows: RideDiagnosticEvent.DisplaySubmitted? = null
        var pendingDisplayResult: RideDiagnosticEvent.DisplayCompleted? = null
        var lastReportedDisplay: RideDiagnosticEvent.DisplayCompleted? = null
        val writeHistory = PodWriteHistory()
    }

    private enum class Write {
        SHOW_PIN, PIN, RESUME, CLOCK, FIRST_PING, SECOND_PING, IDLE_PING, SAMPLE, SWEEP, REFERENCE_SCREEN, REFERENCE_CLOCK, LIVE_CLOCK, MIRROR, COMPASS, CLOCK_TEST_DAY, CLOCK_TEST_NIGHT;

        val clockTestAppearance: PodAppearance?
            get() = when (this) {
                CLOCK_TEST_DAY -> PodAppearance.DAY
                CLOCK_TEST_NIGHT -> PodAppearance.NIGHT
                else -> null
            }

        val category: PodWriteCategory
            get() = when (this) {
                IDLE_PING -> PodWriteCategory.KEEPALIVE
                SAMPLE, SWEEP, REFERENCE_SCREEN -> PodWriteCategory.TEST_DISPLAY
                REFERENCE_CLOCK -> PodWriteCategory.TEST_CLOCK
                CLOCK_TEST_DAY -> PodWriteCategory.CLOCK_TEST_DAY
                CLOCK_TEST_NIGHT -> PodWriteCategory.CLOCK_TEST_NIGHT
                LIVE_CLOCK -> PodWriteCategory.CLOCK
                MIRROR -> PodWriteCategory.MAPS_DISPLAY
                COMPASS -> PodWriteCategory.COMPASS_DISPLAY
                else -> PodWriteCategory.SETUP
            }
    }

    private val main = Handler(Looper.getMainLooper())
    private val wakeLock = app.getSystemService(PowerManager::class.java)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BetterTripperPod:activeLink")
        ?.apply { setReferenceCounted(false) }
    private val wakeLease = PodWakeLease(
        acquire = { timeout -> checkNotNull(wakeLock).acquire(timeout) },
        release = { wakeLock?.release() },
        isHeld = { wakeLock?.isHeld == true },
    )
    private var wakeUnavailableReported = false
    private val manager = app.getSystemService(BluetoothManager::class.java)
    private val profile = PodProfile.PARKED_DISPLAY
    private val displayPreferences = PodDisplayPreferences(app)
    private val symbolSweep = PodSymbolSweep()
    private val sweepReports = PodSymbolSweepReports(app)
    private var savedSweepReport: String? = sweepReports.load()
    private val rememberedFile = AtomicFile(File(app.noBackupFilesDir, dev.bettertripperpod.integration.PodEnvironment.storageName("bench-pod")))
    private var rememberedAddress: String? = readRememberedAddress()
    private var mode = Mode.BENCH
    private var scan: ScanCallback? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanDeadline: Runnable? = null
    private val devices = mutableListOf<BluetoothDevice>()
    private var link: Link? = null
    private var mirror: PodMirrorWriteState? = null
    private var latestMirrorGeneration = 0L
    private var retry: Runnable? = null
    private var heldPeer: String? = null
    private val reconnectBackoff = PodReconnectBackoff()
    private val clockSync = PodClockSync()
    private var associationSuspendsDiscovery = false
    private val failures = PodConnectionFailures(
        mayRecover = { !associationSuspendsDiscovery && (heldPeer != null || mirror != null) },
        recover = { recover(it) },
        stop = { stop(it, Phase.ERROR) },
    )
    private var visible = false
    private var phase = Phase.IDLE
    private var status = phase.message
    private var timelineStartedAt: Long? = null

    fun refresh() {
        val failure = availabilityError()
        if (failure != null && (scan != null || link != null || devices.isNotEmpty() || mirror != null || retry != null)) {
            bluetoothUnavailable(failure)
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
        val sweepWasActive = symbolSweep.state?.active == true
        endSymbolSweep(PodSymbolSweep.StopReason.LEFT_BENCH)
        if (sweepWasActive) {
            publish()
            link?.let(::drive)
        }
        val active = link
        active?.referenceClock?.cancelRequest()
        if (active != null && active.queuedClockAppearance != null) {
            active.queuedClockAppearance = null
            publish()
            drive(active)
        }
        if (heldPeer == null && (scan != null || devices.isNotEmpty() || (active != null && active.phase != Phase.READY))) {
            trace(PodTransportEvent.BENCH_PAUSED)
            stop("Bench setup paused. Scan again to start a new attempt.")
        } else if (active != null && active.benchDisplay.command != null) {
            trace(PodTransportEvent.SAMPLE_PAUSED)
            clearSample(active)
        }
    }

    fun scan() {
        if (mode != Mode.BENCH || !visible || link != null || scan != null) return
        startTimeline()
        if (!acquireLease()) return fail("Another Pod session is active")
        startScan()
    }

    fun reconnectRemembered() {
        if (mode != Mode.BENCH || !visible || link != null || scan != null ||
            (phase != Phase.IDLE && phase != Phase.ERROR)
        ) return
        startTimeline()
        val peer = readRememberedAddress()
        rememberedAddress = peer
        if (peer == null) return fail("No remembered Pod. Scan to set up your Pod.")
        if (!acquireLease()) return fail("Another Pod session is active")
        trace(PodTransportEvent.BENCH_RECONNECT_REQUESTED)
        startScan(benchPeer = peer)
    }

    fun startBench(reconnect: Boolean) {
        mode = Mode.BENCH
        if (reconnect) reconnectRemembered() else scan()
    }

    fun startRemembered(
        sessionGeneration: Long,
        presentPeer: String?,
        expectedPeer: String,
        mayMirror: (String, Maneuver) -> Boolean,
        mayMirrorFollowing: (String, Maneuver) -> Boolean = { _, _ -> false },
    ) {
        if (sessionGeneration <= latestMirrorGeneration || mirror != null || scan != null || link != null) return
        mode = Mode.MIRROR
        startTimeline()
        val remembered = readRememberedAddress()
        rememberedAddress = remembered
        if (remembered == null || expectedPeer != remembered ||
            (presentPeer != null && presentPeer != remembered)
        ) {
            fail("The selected Pod has no confirmed remembered setup")
            return
        }
        if (!acquireLease()) {
            fail("Another Pod session is active")
            return
        }
        val session = PodMirrorWriteState(sessionGeneration, remembered, allowScanRetry = presentPeer == null,
            mayMirrorFollowing = mayMirrorFollowing, mayMirror = mayMirror)
        mirror = session
        latestMirrorGeneration = sessionGeneration
        val failure = availabilityError()
        when {
            failure != null -> bluetoothUnavailable(failure)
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
    }

    fun handoffToMirror(
        sessionGeneration: Long,
        expectedPeer: String,
        mayMirror: (String, Maneuver) -> Boolean,
        mayMirrorFollowing: (String, Maneuver) -> Boolean = { _, _ -> false },
    ): Boolean {
        if (mode != Mode.BENCH || sessionGeneration <= latestMirrorGeneration) return false
        val active = readyRememberedLink(expectedPeer) ?: return false
        endSymbolSweep(PodSymbolSweep.StopReason.CONNECTION_CHANGED)
        active.benchDisplay.select(null)
        active.referenceClock.cancelRequest()
        active.mirrorRefresh.reset()
        mirror = PodMirrorWriteState(sessionGeneration, expectedPeer, mayMirrorFollowing = mayMirrorFollowing, mayMirror = mayMirror)
        latestMirrorGeneration = sessionGeneration
        handoff(active, Mode.MIRROR)
        return true
    }

    fun handoffToBench(): Boolean {
        if (mode != Mode.MIRROR || !visible) return false
        val active = readyRememberedLink(mirror?.peer ?: return false) ?: return false
        if (mirror?.displayDeadline != null) trace(PodTransportEvent.MAPS_DISPLAY_WITHDRAWN, active = active)
        mirror = null
        handoff(active, Mode.BENCH)
        return true
    }

    private fun readyRememberedLink(expectedPeer: String): Link? {
        val active = link ?: return null
        if (!canHandoff(active, expectedPeer) || readRememberedAddress() != expectedPeer) return null
        availabilityError()?.let {
            bluetoothUnavailable(it)
            return null
        }
        return active
    }

    private fun canHandoff(active: Link, expectedPeer: String?): Boolean =
        leaseOwner === this && active.phase == Phase.READY && active.readyConfirmed && active.remembered &&
            active.target != null && active.client != null && active.server != null &&
            expectedPeer != null && expectedPeer == rememberedAddress && expectedPeer == heldPeer &&
            expectedPeer == active.device.address

    private fun handoff(active: Link, nextMode: Mode) {
        // Keep the GATT generation and any already-submitted operation in the same write scope.
        // No operation from the former display owner can be selected after this point.
        active.compassBearing = null
        active.queuedClockAppearance = null
        active.compassAllowed = null
        active.compassPolicy = PodDisplayPolicy()
        active.compassRefresh.select(null)
        active.lastReportedDisplay = null
        active.lastSubmittedArrows = null
        finishNavigationTiming(active)
        mode = nextMode
        trace(PodTransportEvent.MODE_HANDOFF, active = active)
        setPhase(Phase.READY)
        drive(active)
    }

    fun setMirrorGuidance(
        sessionGeneration: Long,
        guidance: Guidance?,
        validUntilMillis: Long?,
        following: Maneuver? = null,
        followingValidUntilMillis: Long? = null,
        stillCurrent: () -> Boolean = { true },
    ) = setMirrorGuidance(sessionGeneration, guidance, validUntilMillis, following, followingValidUntilMillis, stillCurrent, null)

    /** The legacy signature remains available to existing callers and instrumentation. */
    fun setMirrorGuidance(
        sessionGeneration: Long,
        guidance: Guidance?,
        validUntilMillis: Long?,
        following: Maneuver?,
        followingValidUntilMillis: Long?,
        stillCurrent: () -> Boolean,
        motion: PodDistanceMotion?,
    ) {
        val session = mirror?.takeIf { it.generation == sessionGeneration } ?: return
        val hadDisplay = session.displayDeadline != null
        val changed = session.replace(sessionGeneration, guidance, validUntilMillis, now(), currentAppearance(),
            following, followingValidUntilMillis, stillCurrent, motion)
        link?.let { active ->
            traceMirrorWithdrawal(active, hadDisplay, session)
            if (session.displayDeadline != null) active.compassRefresh.select(null, navigationActive = true)
            if (changed) active.mirrorRefresh.reset()
            drive(active)
        }
    }

    fun setForegroundCompass(sessionGeneration: Long, bearing: CompassBearing?, stillAllowed: () -> Boolean) {
        if (mirror?.generation != sessionGeneration) return
        val active = link?.takeIf { it.phase == Phase.READY } ?: return
        if (bearing != null && bearing.observedAtMillis < (active.readyAt ?: return)) return
        active.compassBearing = bearing
        active.compassAllowed = stillAllowed.takeIf { bearing != null }
        if (bearing == null) {
            active.compassPolicy = PodDisplayPolicy()
            active.compassRefresh.select(null)
        }
        drive(active)
    }

    fun retryRememberedNow() {
        if (mode != Mode.MIRROR || phase != Phase.RETRY_WAIT) return
        val action = retry ?: return
        main.removeCallbacks(action)
        trace(PodTransportEvent.MANUAL_RETRY)
        action.run()
    }

    fun requestClockSync(phoneTimeChanged: Boolean = false): Boolean {
        if (leaseOwner !== this || (mirror == null && heldPeer == null)) return false
        clockSync.request(now(), phoneTimeChanged)
        publish()
        link?.let(::drive)
        return true
    }

    /** The system picker owns discovery until its result. Cancel queued starts and stale callbacks. */
    fun beginAssociationSetup() {
        associationSuspendsDiscovery = true
        if (scan != null || retry != null || (link != null && link?.phase != Phase.READY)) {
            stop("Connection paused for ignition setup")
        }
    }

    fun endAssociationSetup() {
        associationSuspendsDiscovery = false
    }

    private fun startScan(expected: PodMirrorWriteState? = null, benchPeer: String? = null) {
        if (associationSuspendsDiscovery) return stop("Finish ignition setup before connecting")
        val targetPeer = expected?.peer ?: benchPeer
        val adapter = manager?.adapter
        val failure = availabilityError()
        if (failure != null) return bluetoothUnavailable(failure)
        val activeScanner = try {
            adapter?.bluetoothLeScanner
        } catch (_: SecurityException) {
            null
        } ?: return stop("Android could not start Bluetooth scanning", Phase.ERROR)

        devices.clear()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                main.post {
                    if (scan !== this) return@post
                    val device = result.device
                    if (!isPodAdvertisement(targetPeer, device.address, result.scanRecord?.deviceName)) return@post
                    if (targetPeer != null) {
                        val stillSelected = if (expected != null) mirror === expected else
                            (visible || heldPeer == benchPeer) && rememberedAddress == benchPeer
                        if (stillSelected) connectDevice(device)
                        return@post
                    }
                    if (devices.size >= MAX_CANDIDATES || devices.any { it == device }) return@post
                    devices += device
                    publish()
                }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post {
                    if (scan !== this) return@post
                    trace(PodTransportEvent.SCAN_FAILED, code = errorCode)
                    platformFailure("Bluetooth scan failed ($errorCode)")
                }
            }
        }
        scanner = activeScanner
        scan = callback
        try {
            val filter = ScanFilter.Builder().apply {
                if (targetPeer == null) setDeviceName(POD_NAME) else setDeviceAddress(targetPeer)
            }
            activeScanner.startScan(
                listOf(filter.build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
        } catch (_: SecurityException) {
            return bluetoothUnavailable("Nearby devices permission changed")
        } catch (_: IllegalStateException) {
            return bluetoothUnavailable("Bluetooth became unavailable")
        }
        setPhase(Phase.SCANNING, if (benchPeer != null) "Looking for the remembered Pod" else Phase.SCANNING.message)
        scanDeadline = Runnable {
            if (scan !== callback) return@Runnable
            endScan()
            if (devices.isEmpty()) trace(PodTransportEvent.SCAN_TIMEOUT, durationMillis = SCAN_MS)
            if (expected != null) {
                recover("The remembered Pod was not seen")
            } else if (benchPeer != null && heldPeer == benchPeer) {
                recover("The remembered Pod was not seen")
            } else if (benchPeer != null) {
                fail("The remembered Pod did not advertise. Start reconnecting before cycling ignition while parked.")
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
        if (associationSuspendsDiscovery) return stop("Finish ignition setup before connecting")
        availabilityError()?.let { return bluetoothUnavailable(it) }
        if (leaseOwner !== this || (mode == Mode.MIRROR && mirror?.peer != selected.address) ||
            (heldPeer != null && heldPeer != selected.address)
        ) {
            return fail("The selected Pod does not match the active session")
        }
        endScan()
        devices.clear()
        val stopAt = if (mode == Mode.BENCH) now() + LINK_LIMIT_MS else Long.MAX_VALUE
        val active = Link(selected, selected.address == rememberedAddress, stopAt, profile)
        link = active
        clockSync.newLink()
        transition(active, Phase.REGISTERING, STAGE_TIMEOUT_MS)
        if (mode == Mode.BENCH) trace(PodTransportEvent.BENCH_LINK, durationMillis = LINK_LIMIT_MS)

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
            if (server == null || !server.addService(service)) {
                trace(PodTransportEvent.GATT_SERVICE_FAILED)
                return@withLink platformFailure("Phone GATT receiver setup failed")
            }
            drive(active)
        }
    }

    fun submitPin(pin: String) {
        val active = link ?: return
        if (mode != Mode.BENCH || !visible || active.phase != Phase.AWAITING_PIN) return
        if (now() >= active.phaseDeadline) {
            trace(PodTransportEvent.PHASE_TIMEOUT, active = active)
            return fail("PIN input timed out")
        }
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

    /** Explicit parked run; symbols are generated from the typed allowlist, never raw selectors. */
    fun startSymbolSweep(): Boolean {
        if (symbolSweep.state?.active == true || mode != Mode.BENCH || !visible) return false
        val active = readyRememberedLink(rememberedAddress ?: return false) ?: return false
        if (clockAppearanceBusy(active)) return false
        if (active.referenceClock.requested || active.writes.pending?.operation == Write.REFERENCE_CLOCK) return false
        active.benchDisplay.select(null)
        active.sweepRefresh.reset()
        active.lastReportedDisplay = null
        active.lastSubmittedArrows = null
        symbolSweep.start(currentAppearance(), now())
        saveSymbolSweep()
        publish()
        drive(active)
        return symbolSweep.state?.active == true
    }

    fun stopSymbolSweep() {
        endSymbolSweep(PodSymbolSweep.StopReason.USER_STOPPED)
        publish()
        link?.let(::drive)
    }

    fun markSymbolSweepFailed(token: PodSymbolSweep.Token) {
        if (symbolSweep.markFailed(token)) {
            saveSymbolSweep()
            publish()
        }
    }

    private fun saveSymbolSweep() {
        symbolSweep.state?.let {
            savedSweepReport = sweepReports.format(it)
            sweepReports.save(it)
        }
    }

    private fun endSymbolSweep(reason: PodSymbolSweep.StopReason) {
        if (symbolSweep.stop(reason, now())) saveSymbolSweep()
    }

    private fun failSymbolSweep(active: Link) {
        val token = active.pendingSweepToken ?: symbolSweep.state?.current?.token ?: return
        if (symbolSweep.fail(token, now())) saveSymbolSweep()
    }

    private fun sweepCommand(active: Link): PodCommand.Display? = symbolSweep.state?.takeIf {
        it.active && mode == Mode.BENCH && visible && canHandoff(active, rememberedAddress)
    }?.current?.sample?.command

    fun runSample(maneuver: Maneuver): Boolean = startBenchSample(
        PodCommand.Navigation(Guidance(maneuver, 167), currentAppearance()), automaticAppearance = true, referenceScreen = false,
    )

    fun runFollowingSample(maneuver: Maneuver): Boolean {
        val active = link ?: return false
        if (!canHandoff(active, rememberedAddress)) return false
        return startBenchSample(PodBenchFollowingSamples.command(maneuver, currentAppearance()), automaticAppearance = true)
    }

    fun runAppearanceCheck(appearance: PodAppearance): Boolean {
        val command = if (appearance == PodAppearance.NIGHT) PodBenchReferenceScreens.LEFT_167_NIGHT
            else PodCommand.Navigation(Guidance(Maneuver.LEFT, 167), PodAppearance.DAY)
        return startBenchSample(command, expiresAt = now() + APPEARANCE_CHECK_MS)
    }

    fun runLibrarySymbol(symbol: PodBenchSymbol): Boolean = PodBenchReferenceScreens.supports(symbol.command) &&
        startBenchSample(AutomaticPodAppearance.withAppearance(symbol.command, currentAppearance()),
            automaticAppearance = true, referenceScreen = true)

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

    /** Explicit one-shot parked comparison on a clean link; never stored or automatically retried. */
    fun requestClockAppearanceTest(appearance: PodAppearance): Boolean {
        val active = link ?: return false
        if (clockAppearanceBusy(active) || !clockAppearanceEligible(active, now()) || availabilityError() != null) return false
        active.queuedClockAppearance = appearance
        active.completedClockAppearance = null
        publish()
        drive(active)
        return link === active
    }

    private fun clockAppearanceBusy(active: Link): Boolean =
        active.queuedClockAppearance != null || active.pendingClockAppearance != null

    private fun clockAppearanceEligible(active: Link, time: Long): Boolean =
        mode == Mode.BENCH && visible && link === active && leaseOwner === this &&
            canHandoff(active, rememberedAddress) && !clockSync.displaySubmittedOnLink &&
            active.benchDisplay.command == null && symbolSweep.state?.active != true &&
            !active.referenceClock.requested && active.writes.pending?.operation != Write.REFERENCE_CLOCK && time < active.stopAt

    private fun startBenchSample(
        command: PodCommand.Display,
        expiresAt: Long? = null,
        automaticAppearance: Boolean = false,
        referenceScreen: Boolean = PodBenchReferenceScreens.supports(command),
    ): Boolean {
        val active = link ?: return false
        val pending = active.writes.pending?.operation
        if (symbolSweep.state?.active == true || mode != Mode.BENCH || leaseOwner !== this || !visible || active.phase != Phase.READY || !active.readyConfirmed ||
            clockAppearanceBusy(active) ||
            !samplePhaseAllowed(command, active.remembered) ||
            active.referenceClock.requested || pending == Write.REFERENCE_CLOCK ||
            availabilityError() != null || (referenceScreen &&
                !rememberedReferenceAllowed(active.readyConfirmed, active.remembered, active.device.address == rememberedAddress)) ||
            (expiresAt != null && !canHandoff(active, rememberedAddress))
        ) return false
        active.benchDisplay.select(command, expiresAt, automaticAppearance, referenceScreen)
        active.lastReportedDisplay = null
        active.lastSubmittedArrows = null
        trace(PodTransportEvent.SAMPLE_STARTED)
        publish()
        drive(active)
        return link === active && active.benchDisplay.command == command
    }

    fun stopSample() {
        val active = link ?: return
        if (mode != Mode.BENCH || !visible || active.benchDisplay.command == null) return
        trace(PodTransportEvent.SAMPLE_ENDED)
        clearSample(active)
    }

    private fun clearSample(active: Link) {
        active.benchDisplay.select(null)
        publish()
        drive(active)
    }

    fun confirmSampleRendering(): Boolean {
        val active = link ?: return false
        val maneuver = active.benchDisplay.confirmable ?: return false
        if (mode != Mode.BENCH || !visible || active.phase != Phase.READY || !active.readyConfirmed ||
            now() >= active.stopAt || availabilityError() != null || active.device.address != rememberedAddress
        ) return false
        if (!runCatching { recordSample(active.device.address, maneuver) }.getOrDefault(false)) return false
        active.benchDisplay.recordConfirmedSample()
        publish()
        return true
    }

    fun confirmFollowingSampleRendering(review: PodBenchFollowingConfirmation): Boolean {
        val active = link ?: return false
        val time = now()
        if (active.benchDisplay.followingConfirmable !== review || mode != Mode.BENCH || leaseOwner !== this ||
            !visible || active.phase != Phase.READY || !active.readyConfirmed || time >= active.stopAt ||
            expiredPodDeadline(time, active.writes.pending?.expiresAt, active.phaseDeadline) != PodDeadline.NONE ||
            availabilityError() != null || !canHandoff(active, rememberedAddress)
        ) return false
        if (!runCatching { recordFollowingSample(active.device.address, review.maneuver) }.getOrDefault(false)) return false
        if (!active.benchDisplay.recordConfirmedFollowingSample(review)) return false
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
        endSymbolSweep(PodSymbolSweep.StopReason.CONNECTION_CHANGED)
        trace(if (next == Phase.ERROR) PodTransportEvent.TERMINATED else PodTransportEvent.STOPPED, active = link)
        timelineStartedAt = null
        retry?.let(main::removeCallbacks)
        retry = null
        mirror = null
        heldPeer = null
        reconnectBackoff.reset()
        clockSync.stop()
        closeAttempt()
        if (leaseOwner === this) leaseOwner = null
        setPhase(next, message)
    }

    private fun closeAttempt(alreadyDisconnected: Boolean = false) {
        endSymbolSweep(PodSymbolSweep.StopReason.LINK_LOST)
        wakeLease.close()
        endScan()
        devices.clear()
        val active = link
        link = null
        if (active != null) {
            active.queuedClockAppearance = null
            finishNavigationTiming(active)
            active.wakeup?.let(main::removeCallbacks)
            active.pendingPin = null
            clearLegacyPin(active)
            active.writes.stop()
            active.client?.let { client ->
                if (!alreadyDisconnected) runCatching { client.disconnect() }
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

    private fun recover(message: String, alreadyDisconnected: Boolean = false) {
        if (associationSuspendsDiscovery) return stop(message)
        val session = mirror
        val held = heldPeer
        if (held == null && session == null) return fail(message)
        availabilityError()?.let { return bluetoothUnavailable(it) }
        if (held == null && session?.allowScanRetry == false) return stop(message)
        val delay = if (held != null) reconnectBackoff.next(now(), link?.readyAt) else session?.nextRetryDelay()
        if (delay == null) {
            trace(PodTransportEvent.RETRIES_EXHAUSTED)
            return fail("$message. Start the Pod session again to retry.")
        }
        trace(PodTransportEvent.RETRY, durationMillis = delay)
        closeAttempt(alreadyDisconnected)
        val action = Runnable {
            if (mirror !== session || heldPeer != held || leaseOwner !== this) return@Runnable
            retry = null
            startScan(session, benchPeer = held.takeIf { mode == Mode.BENCH })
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
                    if (now() >= active.phaseDeadline) {
                        trace(PodTransportEvent.PHASE_TIMEOUT, active = active)
                        return@withLink platformFailure("Phone GATT receiver registration timed out")
                    }
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        trace(PodTransportEvent.GATT_SERVICE_FAILED, code = status)
                        return@withLink platformFailure("Phone GATT receiver registration failed ($status)")
                    }
                    if (service.uuid != profile.serviceUuid || service.getCharacteristic(profile.characteristicUuid) == null) {
                        return@withLink fail("Phone GATT receiver profile changed")
                    }
                    transition(active, Phase.CONNECTING, CONNECT_TIMEOUT_MS)
                    active.client = active.device.connectGatt(app, false, clientCallback(active), BluetoothDevice.TRANSPORT_LE)
                    if (active.client == null) return@withLink platformFailure("Android did not open a GATT client")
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
                        val event = if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            PodTransportEvent.DISCONNECTED
                        } else {
                            PodTransportEvent.LINK_ERROR
                        }
                        trace(event, code = status, active = active)
                        return@withClient if ((mode == Mode.MIRROR || heldPeer != null) && newState == BluetoothProfile.STATE_DISCONNECTED) {
                            recover("Pod disconnected ($status)", alreadyDisconnected = true)
                        } else {
                            platformFailure("Pod disconnected (Bluetooth status $status).")
                        }
                    }
                    if (newState != BluetoothProfile.STATE_CONNECTED || active.phase != Phase.CONNECTING) return@withClient
                    trace(PodTransportEvent.CONNECTED, code = status)
                    transition(active, Phase.DISCOVERING, STAGE_TIMEOUT_MS)
                    if (!gatt.discoverServices()) {
                        trace(PodTransportEvent.GATT_SERVICE_FAILED)
                        return@withClient platformFailure("Android rejected service discovery")
                    }
                    drive(active)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            main.post {
                withClient(active, gatt) {
                    if (active.phase != Phase.DISCOVERING) return@withClient
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        trace(PodTransportEvent.GATT_SERVICE_FAILED, code = status)
                        return@withClient platformFailure("Service discovery failed ($status)")
                    }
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
                        Completion.Failure.WRONG_TARGET -> return@withClient unexpectedWrite(active, status, "Unexpected GATT write completion")
                        Completion.Failure.NO_PENDING -> return@withClient unexpectedWrite(active, status, "Unexpected second GATT write completion")
                        Completion.Failure.TIMED_OUT -> return@withClient writeTimedOut(active)
                        Completion.Failure.FAILED -> {
                            if (active.pendingSweepToken != null) failSymbolSweep(active)
                            trace(PodTransportEvent.WRITE_FAILED, code = status, active = active)
                            return@withClient platformFailure("GATT write failed ($status)")
                        }
                    }
                    drive(active)
                }
            }
        }
    }

    private fun complete(active: Link, operation: Write) {
        active.writeHistory.confirmed(operation.category, active.writes.lastCompletedAt)
        if (operation == Write.MIRROR) recordNavigationTiming(active.navigationTiming.completed(active.writes.lastCompletedAt))
        active.pendingDisplayResult?.let { result ->
            if (operation.clockTestAppearance != null || result != active.lastReportedDisplay) {
                RideDiagnostics.record(app, result)
                active.lastReportedDisplay = result
            }
        }
        active.pendingDisplayResult = null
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
            Write.SAMPLE -> {
                if (visible && mode == Mode.BENCH) {
                    active.benchDisplay.completed()
                    publish()
                }
            }
            Write.SWEEP -> {
                active.pendingSweepToken?.let { token ->
                    if (symbolSweep.onWriteCompleted(token, now())) {
                        saveSymbolSweep()
                        publish()
                    }
                }
                active.pendingSweepToken = null
            }
            Write.LIVE_CLOCK -> publish()
            Write.CLOCK_TEST_DAY, Write.CLOCK_TEST_NIGHT -> {
                active.completedClockAppearance = active.pendingClockAppearance
                active.pendingClockAppearance = null
                publish()
            }
            Write.IDLE_PING, Write.REFERENCE_SCREEN, Write.REFERENCE_CLOCK, Write.MIRROR, Write.COMPASS -> Unit
        }
    }

    private fun drive(active: Link) = withLink(active) {
        active.wakeup?.let(main::removeCallbacks)
        active.wakeup = null
        val currentTime = now()
        if (currentTime >= active.stopAt) return@withLink benchTimedOut(active)
        symbolSweep.state?.takeIf { it.active }?.let { sweep ->
            when {
                sweepCommand(active) == null -> endSymbolSweep(PodSymbolSweep.StopReason.CONNECTION_CHANGED)
                currentTime - sweep.startedAtMillis >= SWEEP_LIMIT_MS -> endSymbolSweep(PodSymbolSweep.StopReason.DEADLINE_EXCEEDED)
                active.writes.pending == null && symbolSweep.tick(currentTime) -> {
                    active.sweepRefresh.reset()
                    active.lastSubmittedArrows = null
                    active.lastReportedDisplay = null
                    saveSymbolSweep()
                }
            }
            if (symbolSweep.state != sweep) publish()
        }
        if (active.benchDisplay.expireIfDue(currentTime)) {
            trace(PodTransportEvent.SAMPLE_ENDED, active = active)
            publish()
        }
        when (expiredPodDeadline(currentTime, active.writes.pending?.expiresAt, active.phaseDeadline)) {
            PodDeadline.WRITE -> {
                active.writes.expireIfDue(currentTime)
                return@withLink writeTimedOut(active)
            }
            PodDeadline.PHASE -> {
                if (active.phase != Phase.SETTLING) return@withLink stageTimedOut(active)
                active.readyConfirmed = active.remembered && active.device.address == rememberedAddress
                if (!active.readyConfirmed) return@withLink fail("Remembered Pod identity changed")
                transition(active, Phase.READY)
            }
            PodDeadline.NONE -> Unit
        }
        mirrorNavigationAt(active, currentTime)
        updateWakeLease(active, currentTime)
        active.writes.pending?.let { return@withLink wakeAt(active, it.expiresAt) }

        val (write, due) = nextWrite(active, currentTime) ?: return@withLink wakeAt(active, active.phaseDeadline)
        val permittedAt = active.writes.permittedAt(due)
        if (currentTime < permittedAt) return@withLink wakeAt(active, permittedAt)
        send(active, write)
    }

    private fun nextWrite(active: Link, time: Long): Pair<Write, Long>? {
        val idlePing = Write.IDLE_PING to active.writes.keepaliveAt
        val sample = active.benchDisplay.commandAt(currentAppearance())
        return when (active.phase) {
            Phase.REQUESTING_PIN -> Write.SHOW_PIN to 0L
            Phase.SUBMITTING_PIN -> Write.PIN to 0L
            Phase.RESUMING -> Write.RESUME to 0L
            Phase.SYNCING_CLOCK -> Write.CLOCK to 0L
            Phase.FIRST_PING -> Write.FIRST_PING to 0L
            Phase.SECOND_PING -> Write.SECOND_PING to 0L
            Phase.AWAITING_PIN, Phase.PROVISIONAL -> idlePing
            Phase.READY -> when {
                active.queuedClockAppearance != null && clockAppearanceEligible(active, time) ->
                    (if (active.queuedClockAppearance == PodAppearance.NIGHT) Write.CLOCK_TEST_NIGHT else Write.CLOCK_TEST_DAY) to 0L
                sweepCommand(active) != null -> Write.SWEEP to active.sweepRefresh.dueAt
                mode == Mode.BENCH && sample != null -> {
                    if (active.benchDisplay.referenceScreen) {
                        if (referenceEligible(active, sample, time)) Write.REFERENCE_SCREEN to active.benchDisplay.refresh.dueAt else idlePing
                    } else if (visible) Write.SAMPLE to active.benchDisplay.refresh.dueAt else idlePing
                }
                active.referenceClock.requested && referenceClockEligible(active, time) -> Write.REFERENCE_CLOCK to 0L
                mode == Mode.MIRROR && mirrorNavigationAt(active, time) != null -> Write.MIRROR to active.mirrorRefresh.dueAt
                idleCompassAt(active, time) != null -> Write.COMPASS to active.mirrorRefresh.dueAt
                liveClockEligible(active, time) -> Write.LIVE_CLOCK to checkNotNull(clockSync.dueAt)
                else -> idlePing
            }
            else -> null
        }
    }

    private fun mirrorNavigationAt(active: Link, time: Long): PodCommand.Navigation? = mirror?.let { session ->
        val hadDisplay = session.displayDeadline != null
        val hadFollowing = session.followingDeadline != null
        session.commandAt(time, currentAppearance()).also {
            traceMirrorWithdrawal(active, hadDisplay, session)
            if (hadFollowing && it != null && it.following == null) active.mirrorRefresh.reset()
        }
    }

    private fun idleCompassAt(active: Link, time: Long): PodCommand.Compass? {
        val navigationActive = mirrorNavigationAt(active, time) != null
        if (mode != Mode.MIRROR || active.compassAllowed?.invoke() != true ||
            active.device.address != mirror?.peer || !active.remembered || !active.readyConfirmed || navigationActive
        ) return active.compassRefresh.select(null, navigationActive)
        val state = active.compassPolicy.select(
            ready = true, route = DisplayRoute.Idle, compassEnabled = true, locationAuthorized = true,
            bearing = active.compassBearing, appearance = currentAppearance(), nowMillis = time,
        ) as? PodDisplayState.Active
        return active.compassRefresh.select(state?.command as? PodCommand.Compass)
    }

    private fun currentAppearance() = displayPreferences.appearance.resolve(appDark = false)

    private fun traceMirrorWithdrawal(active: Link, hadDisplay: Boolean, session: PodMirrorWriteState) {
        if (hadDisplay && session.displayDeadline == null && active.phase == Phase.READY) {
            active.lastSubmittedArrows = null
            active.lastReportedDisplay = null
            finishNavigationTiming(active)
            trace(PodTransportEvent.MAPS_DISPLAY_WITHDRAWN, active = active)
        }
    }

    private fun finishNavigationTiming(active: Link) {
        recordNavigationTiming(active.navigationTiming.finish(now()))
        active.lastTimedNavigationRevision = null
    }

    private fun recordNavigationTiming(report: PodNavigationTiming.Report?) {
        if (report == null) return
        RideDiagnostics.record(app, RideDiagnosticEvent.NavigationTiming(
            report.samples, report.maxSourceAgeMillis, report.maxQueueWaitMillis, report.maxCallbackMillis,
        ))
    }

    private fun referenceEligible(active: Link, command: PodCommand.Display, time: Long): Boolean =
        mode == Mode.BENCH && visible && link === active && leaseOwner === this && active.phase == Phase.READY &&
            rememberedReferenceAllowed(active.readyConfirmed, active.remembered, active.device.address == rememberedAddress) &&
            active.benchDisplay.referenceScreen && active.benchDisplay.isCurrent(command, time, currentAppearance()) &&
            time < active.stopAt

    private fun liveClockEligible(active: Link, time: Long): Boolean = mode == Mode.MIRROR &&
        clockSync.eligible(
            rememberedReady = active.phase == Phase.READY && active.remembered && active.readyConfirmed &&
                active.device.address == rememberedAddress && active.device.address == mirror?.peer,
            displayDesired = mirrorNavigationAt(active, time) != null || idleCompassAt(active, time) != null,
        )

    private fun referenceClockEligible(active: Link, time: Long): Boolean =
        !clockAppearanceBusy(active) && symbolSweep.state?.active != true && mode == Mode.BENCH && visible && link === active && leaseOwner === this && active.phase == Phase.READY &&
            active.remembered && active.readyConfirmed && active.device.address == rememberedAddress &&
            active.benchDisplay.command == null && time < active.stopAt

    private fun send(active: Link, operation: Write) {
        val client = active.client ?: return fail("GATT client unavailable before write")
        val target = active.target ?: return fail("GATT target unavailable before write")
        val time = now()
        val (eligibleOperation, dueAt) = nextWrite(active, time) ?: return fail("GATT phase has no eligible write")
        if (eligibleOperation != operation &&
            (operation == Write.MIRROR || operation == Write.SAMPLE || operation == Write.SWEEP || operation == Write.REFERENCE_SCREEN ||
                operation == Write.REFERENCE_CLOCK || operation == Write.LIVE_CLOCK || operation == Write.COMPASS || operation.clockTestAppearance != null)
        ) return drive(active)
        if (link !== active || leaseOwner !== this || (mode == Mode.BENCH && !visible && active.phase != Phase.READY && heldPeer == null) ||
            availabilityError() != null ||
            active.server == null || client.device != active.device ||
            client.getService(profile.serviceUuid)?.getCharacteristic(profile.characteristicUuid) !== target ||
            !isProfileTarget(target) || preferredWriteType(target) != active.writeType || eligibleOperation != operation ||
            time >= minOf(active.stopAt, active.phaseDeadline)
        ) return fail("GATT write blocked by the active connection guard")
        val requiresRemembered = when (operation) {
            Write.RESUME, Write.CLOCK, Write.FIRST_PING, Write.SECOND_PING, Write.REFERENCE_CLOCK, Write.LIVE_CLOCK, Write.SWEEP,
            Write.CLOCK_TEST_DAY, Write.CLOCK_TEST_NIGHT -> true
            else -> false
        }
        if ((requiresRemembered && (!active.remembered || active.device.address != rememberedAddress)) ||
            (operation == Write.SHOW_PIN && active.remembered) ||
            (operation == Write.SAMPLE && (!active.readyConfirmed || !visible ||
                active.benchDisplay.commandAt(currentAppearance())?.let { samplePhaseAllowed(it, active.remembered) } != true))
        ) return fail("GATT write blocked by the bench phase guard")
        if (mode == Mode.MIRROR && (!active.remembered || active.device.address != mirror?.peer ||
            operation == Write.SHOW_PIN || operation == Write.PIN || operation == Write.SAMPLE || operation == Write.SWEEP ||
            operation == Write.REFERENCE_SCREEN || operation == Write.REFERENCE_CLOCK ||
            operation.clockTestAppearance != null ||
            ((operation == Write.MIRROR || operation == Write.COMPASS) && !active.readyConfirmed))
        ) return fail("GATT write blocked by the mirror phase guard")

        val reference = if (operation == Write.REFERENCE_SCREEN) active.benchDisplay.commandAt(currentAppearance()) ?: return drive(active) else null
        val sweepToken = if (operation == Write.SWEEP) symbolSweep.state?.current?.token ?: return drive(active) else null
        val clockAppearance = operation.clockTestAppearance
        val command = when (operation) {
            Write.SHOW_PIN -> PodCommand.ShowPin
            Write.PIN -> PodCommand.SubmitPin(active.pendingPin ?: return fail("Missing explicit PIN submission"))
            Write.RESUME -> PodCommand.Resume
            Write.CLOCK, Write.REFERENCE_CLOCK, Write.LIVE_CLOCK, Write.CLOCK_TEST_DAY, Write.CLOCK_TEST_NIGHT ->
                LocalTime.now().let { PodCommand.Clock(it.hour, it.minute) }
            Write.FIRST_PING, Write.SECOND_PING, Write.IDLE_PING -> PodCommand.KeepAlive
            Write.SAMPLE -> active.benchDisplay.commandAt(currentAppearance()) ?: return drive(active)
            Write.SWEEP -> sweepCommand(active) ?: return drive(active)
            Write.REFERENCE_SCREEN -> checkNotNull(reference)
            Write.MIRROR -> mirrorNavigationAt(active, time) ?: return drive(active)
            Write.COMPASS -> idleCompassAt(active, time) ?: return drive(active)
        }
        active.pendingPin = null
        val frame = try {
            if (clockAppearance != null) PodBenchClockAppearance.encode(command as PodCommand.Clock, clockAppearance)
            else if (reference == null) PodCodec.encode(command, profile) else PodCodec.encodeDisplayPreview(reference)
        } catch (_: IllegalArgumentException) {
            return fail("GATT write blocked by the codec")
        }
        var retainLegacyPin = false
        val result = try {
            val dispatch: (ByteArray) -> Boolean = {
                if (operation == Write.SAMPLE || operation == Write.REFERENCE_SCREEN) {
                    active.benchDisplay.refresh.submitted(time)
                    active.referenceClock.consume()
                }
                if (operation == Write.REFERENCE_CLOCK) active.referenceClock.consume()
                if (operation == Write.SWEEP) active.sweepRefresh.submitted(time)
                if (operation == Write.MIRROR || operation == Write.COMPASS) {
                    active.mirrorRefresh.submitted(time,
                        if (operation == Write.MIRROR) mirror?.refreshIntervalAt(time) ?: 2_000L else 2_000L)
                    active.referenceClock.consume()
                }
                submit(client, target, it, active.writeType, operation.category)
            }
            val submission = if (clockAppearance != null) {
                active.writes.submitClockAppearanceTest(operation, command as PodCommand.Clock, clockAppearance, frame, time, dueAt,
                    stillEligible = {
                        active.queuedClockAppearance == clockAppearance && clockAppearanceEligible(active, now()) && availabilityError() == null
                    }, dispatch = dispatch)
            } else if (reference == null) {
                active.writes.submit(operation, command, frame, time, dueAt, stillEligible = {
                    when (operation) {
                        Write.MIRROR -> {
                            val dispatchedAt = now()
                            command is PodCommand.Navigation && mirrorNavigationAt(active, dispatchedAt) != null &&
                                mirror?.permitsPrepared(command, time, dispatchedAt, currentAppearance()) == true
                        }
                        Write.COMPASS -> idleCompassAt(active, now()) == command
                        Write.SAMPLE -> visible && command is PodCommand.Display && active.benchDisplay.isCurrent(command, now(), currentAppearance())
                        Write.SWEEP -> symbolSweep.state?.current?.token === sweepToken && sweepCommand(active) == command
                        Write.REFERENCE_CLOCK -> active.referenceClock.requested && referenceClockEligible(active, now()) && availabilityError() == null
                        Write.LIVE_CLOCK -> liveClockEligible(active, now()) && availabilityError() == null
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
            Submission.ACCEPTED -> {
                // Time newly received native frames, not watchdog or interpolated refreshes.
                if (operation == Write.MIRROR && active.lastTimedNavigationRevision != mirror?.timingRevision) {
                    mirror?.let { session ->
                        session.timingAt(time)?.let { active.navigationTiming.submitted(time, it) }
                        active.lastTimedNavigationRevision = session.timingRevision
                    }
                }
                if (clockAppearance != null) {
                    active.queuedClockAppearance = null
                    active.pendingClockAppearance = clockAppearance
                }
                if (command is PodCommand.Display) clockSync.displaySubmitted()
                if (operation == Write.CLOCK || operation == Write.REFERENCE_CLOCK || operation == Write.LIVE_CLOCK || clockAppearance != null) {
                    clockSync.clockSubmitted()
                    publish()
                }
                if (operation == Write.SAMPLE) active.benchDisplay.submitted(command as PodCommand.Display)
                if (operation == Write.SWEEP) {
                    active.pendingSweepToken = sweepToken
                    if (symbolSweep.onWriteSubmitted(checkNotNull(sweepToken), time)) {
                        saveSymbolSweep()
                        publish()
                    }
                }
                val category = operation.category
                val appearance = clockAppearance ?: (command as? PodCommand.Display)?.appearance
                if (clockAppearance != null || active.lastSubmittedWrite != category || active.lastSubmittedAppearance != appearance) {
                    trace(PodTransportEvent.WRITE_SUBMITTED, writeAttempt = category, displayAppearance = appearance)
                }
                active.lastSubmittedWrite = category
                active.lastSubmittedAppearance = appearance
                val arrows = (command as? PodCommand.Navigation)?.let {
                    PodArrowDiagnostic(it.guidance.maneuver, it.following, frame[2], frame[7])
                }
                val submitted = if (arrows != null && appearance != null) RideDiagnosticEvent.DisplaySubmitted(category, appearance, arrows) else null
                if (submitted != active.lastSubmittedArrows) {
                    if (submitted != null) RideDiagnostics.record(app, submitted)
                    active.lastSubmittedArrows = submitted
                }
                active.pendingDisplayResult = appearance?.let {
                    RideDiagnosticEvent.DisplayCompleted(category, it, arrows)
                }
                wakeAt(active, checkNotNull(active.writes.pending).expiresAt)
            }
            Submission.BLOCKED -> {
                if (operation == Write.SWEEP) failSymbolSweep(active)
                fail("GATT write blocked by the active connection guard")
            }
            Submission.INVALID_FRAME -> {
                if (operation == Write.SWEEP) failSymbolSweep(active)
                fail("GATT write blocked by the frame guard")
            }
            Submission.DISPLAY_WITHDRAWN -> drive(active)
            Submission.PLATFORM_REJECTED -> {
                if (operation == Write.SWEEP) failSymbolSweep(active)
                platformFailure("Android rejected the GATT write")
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun submit(
        client: BluetoothGatt,
        target: BluetoothGattCharacteristic,
        frame: ByteArray,
        writeType: Int,
        category: PodWriteCategory,
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val status = client.writeCharacteristic(target, frame, writeType)
        (status == BluetoothStatusCodes.SUCCESS).also { accepted ->
            if (!accepted) trace(PodTransportEvent.WRITE_REJECTED, code = status, writeAttempt = category)
        }
    } else {
        target.writeType = writeType
        (target.setValue(frame) && client.writeCharacteristic(target)).also { accepted ->
            if (!accepted) trace(PodTransportEvent.WRITE_REJECTED, writeAttempt = category)
        }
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
        updateWakeLease(active, now())
        val at = minOf(
            active.stopAt, active.phaseDeadline,
            mirror?.displayDeadline ?: Long.MAX_VALUE, mirror?.followingDeadline ?: Long.MAX_VALUE,
            active.benchDisplay.expiresAt ?: Long.MAX_VALUE, eventAt,
            symbolSweep.state?.takeIf { it.active }?.let { sweep ->
                // Once its dwell has elapsed, wait for an in-flight refresh to
                // finish rather than repeatedly scheduling the past deadline.
                minOf(sweep.startedAtMillis + SWEEP_LIMIT_MS,
                    sweep.nextAdvanceAtMillis?.takeIf { it > now() } ?: Long.MAX_VALUE)
            } ?: Long.MAX_VALUE,
        )
        active.wakeup?.let(main::removeCallbacks)
        active.wakeup = Runnable { if (link === active) drive(active) }.also {
            main.postDelayed(it, (at - now()).coerceAtLeast(0L))
        }
    }

    private inline fun withClient(active: Link, gatt: BluetoothGatt, block: () -> Unit) {
        if (active.client !== gatt) return
        withLink(active) {
            val currentTime = now()
            val phaseDeadline = active.phaseDeadline.takeUnless { active.phase == Phase.SETTLING } ?: Long.MAX_VALUE
            when (expiredPodDeadline(currentTime, active.writes.pending?.expiresAt, phaseDeadline)) {
                PodDeadline.WRITE -> {
                    active.writes.expireIfDue(currentTime)
                    return@withLink writeTimedOut(active)
                }
                PodDeadline.PHASE -> return@withLink stageTimedOut(active)
                PodDeadline.NONE -> Unit
            }
            block()
        }
    }

    private inline fun withLink(active: Link, block: () -> Unit) {
        if (link !== active || leaseOwner !== this) return
        if (now() >= active.stopAt) return benchTimedOut(active)
        availabilityError()?.let { return bluetoothUnavailable(it) }
        try {
            block()
        } catch (_: SecurityException) {
            bluetoothUnavailable("Nearby devices permission changed")
        } catch (_: IllegalStateException) {
            bluetoothUnavailable("Bluetooth became unavailable")
        }
    }

    private fun benchTimedOut(active: Link) {
        trace(PodTransportEvent.BENCH_LIMIT, durationMillis = LINK_LIMIT_MS, active = active)
        fail("Bench session reached its time limit")
    }

    private fun writeTimedOut(active: Link) {
        if (active.pendingSweepToken != null) failSymbolSweep(active)
        trace(PodTransportEvent.WRITE_TIMEOUT, active = active)
        failures.handle(PodConnectionFailures.Cause.TIMEOUT, "GATT write timed out")
    }

    private fun unexpectedWrite(active: Link, status: Int, message: String) {
        if (active.pendingSweepToken != null) failSymbolSweep(active)
        trace(PodTransportEvent.UNEXPECTED_WRITE_CALLBACK, code = status, active = active)
        fail(message)
    }

    private fun stageTimedOut(active: Link) {
        trace(PodTransportEvent.PHASE_TIMEOUT, active = active)
        val message = "${active.phase.message}: timed out"
        if (active.phase == Phase.CONNECTING || active.phase == Phase.DISCOVERING || active.phase == Phase.REGISTERING) {
            failures.handle(PodConnectionFailures.Cause.TIMEOUT, message)
        } else fail(message)
    }

    private fun transition(active: Link, next: Phase, timeout: Long? = null) {
        if (next == Phase.READY) {
            heldPeer = active.device.address
            active.readyAt = now()
            active.stopAt = Long.MAX_VALUE
        }
        active.phase = next
        active.phaseDeadline = timeout?.let { now() + it } ?: Long.MAX_VALUE
        updateWakeLease(active, now())
        setPhase(next)
    }

    private fun updateWakeLease(active: Link, time: Long) {
        if (link !== active || leaseOwner !== this) return
        val setupDeadline = active.phaseDeadline.takeIf {
            when (active.phase) {
                Phase.REGISTERING, Phase.CONNECTING, Phase.DISCOVERING, Phase.REQUESTING_PIN, Phase.SUBMITTING_PIN,
                Phase.RESUMING, Phase.SYNCING_CLOCK, Phase.FIRST_PING, Phase.SECOND_PING, Phase.SETTLING -> true
                else -> false
            }
        }
        val displayDeadline = if (mode == Mode.MIRROR && active.phase == Phase.READY) {
            when {
                mirrorNavigationAt(active, time) != null -> mirror?.displayDeadline
                idleCompassAt(active, time) != null -> time + 2_000L
                else -> null
            }
        } else null
        val requiredUntil = maxOf(setupDeadline ?: 0L, active.writes.pending?.expiresAt ?: 0L, displayDeadline ?: 0L)
            .takeIf { it > time }
        val available = wakeLease.update(time, requiredUntil)
        if (!available && !wakeUnavailableReported) trace(PodTransportEvent.WAKE_UNAVAILABLE)
        wakeUnavailableReported = !available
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

    private fun platformFailure(message: String) = failures.handle(PodConnectionFailures.Cause.PLATFORM, message)

    private fun fail(message: String) = failures.handle(PodConnectionFailures.Cause.POLICY, message)

    private fun bluetoothUnavailable(message: String) {
        trace(PodTransportEvent.BLUETOOTH_UNAVAILABLE, active = link)
        failures.handle(PodConnectionFailures.Cause.PERMISSION, message)
    }

    private fun setPhase(next: Phase, message: String = next.message) {
        val previous = phase
        phase = next
        if (next != previous) trace(PodTransportEvent.PHASE)
        status = if (mode == Mode.MIRROR && next == Phase.READY) "Remembered Pod ready" else message
        publish()
    }

    private fun startTimeline() {
        timelineStartedAt = now()
        trace(PodTransportEvent.STARTED)
    }

    private fun trace(
        event: PodTransportEvent,
        code: Int? = null,
        durationMillis: Long? = null,
        writeAttempt: PodWriteCategory? = null,
        active: Link? = null,
        displayAppearance: PodAppearance? = null,
    ) {
        val startedAt = timelineStartedAt ?: return
        val time = now()
        val entry = PodTransportTimelineEntry(
            elapsedMillis = (time - startedAt).coerceAtLeast(0L),
            mode = mode,
            phase = phase,
            event = event,
            code = code,
            durationMillis = durationMillis,
            lastSubmittedWrite = active?.lastSubmittedWrite,
            writeAttempt = writeAttempt,
            confirmedWrites = active?.writeHistory?.agesAt(time),
            displayAppearance = displayAppearance,
        )
        PodTransportTimeline.record(entry)
        RideDiagnostics.record(app, RideDiagnosticEvent.Transport(entry))
    }

    private fun publish() {
        val active = link
        val candidates = devices.mapIndexed { index, device ->
            val remembered = if (device.address == rememberedAddress) " (remembered)" else ""
            Candidate(index, "$POD_NAME ${device.address.takeLast(5)}$remembered")
        }
        render(State(
            phase, status, candidates, rememberedAddress != null, active?.benchDisplay?.command != null,
            active?.receiverWrites ?: 0, active?.benchDisplay?.confirmable,
            active?.benchDisplay?.let { it.command != null && it.referenceScreen } == true,
            active?.let { it.referenceClock.available && referenceClockEligible(it, now()) } == true,
            mode,
            active?.let { canHandoff(it, rememberedAddress) } == true,
            clockSync.dueAt != null,
            active?.benchDisplay?.followingConfirmable,
            symbolSweep.state,
            savedSweepReport,
            PodClockAppearanceTestState(
                available = active?.let { !clockAppearanceBusy(it) && clockAppearanceEligible(it, now()) } == true,
                pending = active?.let { it.queuedClockAppearance ?: it.pendingClockAppearance },
                completed = active?.completedClockAppearance,
            ),
        ))
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    companion object {
        private var leaseOwner: PodBenchTransport? = null
        val BLE_PERMISSIONS = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        private const val POD_NAME = "RE_DISP"
        internal fun isPodAdvertisement(rememberedPeer: String?, address: String, advertisedName: String?): Boolean =
            if (rememberedPeer == null) advertisedName == POD_NAME else address == rememberedPeer
        private const val MAX_CANDIDATES = 8
        private const val MAX_COUNTED_REPLIES = 99
        private const val SCAN_MS = 15_000L
        internal const val LINK_LIMIT_MS = 90_000L
        private const val APPEARANCE_CHECK_MS = 6_000L
        private const val SWEEP_LIMIT_MS = 6 * 60_000L
        private const val STAGE_TIMEOUT_MS = 5_000L
        private const val CONNECT_TIMEOUT_MS = 10_000L
        private const val PIN_TIMEOUT_MS = 25_000L
        private const val SETTLE_MS = 300L
    }
}
