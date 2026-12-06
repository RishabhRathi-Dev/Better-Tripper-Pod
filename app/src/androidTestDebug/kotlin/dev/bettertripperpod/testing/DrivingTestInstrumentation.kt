package dev.bettertripperpod.testing

import android.annotation.SuppressLint
import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import dev.bettertripperpod.PodHardwareActivity
import dev.bettertripperpod.R
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.route.ForegroundCourse
import dev.bettertripperpod.route.CompassFailure
import dev.bettertripperpod.route.MountConfirmation
import dev.bettertripperpod.route.MountedCompassSource
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** Receives local ADB commands while the debug instrumentation APK is running. */
class DrivingTestInstrumentation : Instrumentation() {
    private val handler = Handler(Looper.getMainLooper())
    private val uiWorker = Executors.newSingleThreadExecutor()
    private val stopRunner = Runnable { close() }
    private var screenPending = false
    private var registered = false
    private var resumedActivity: Activity? = null

    @Volatile
    private var simulation = SimulationStatus("idle", 0)

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        if (Build.HARDWARE != "ranchu" && Build.HARDWARE != "goldfish") {
            finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", "Driving test instrumentation requires the Android Emulator.\n")
            })
            return
        }
        runOnMainSync {
            targetContext.registerReceiver(
                commands,
                IntentFilter(COMMAND_ACTION),
                "android.permission.DUMP",
                handler,
                Context.RECEIVER_EXPORTED,
            )
            registered = true
            handler.postDelayed(stopRunner, RUNNER_LIFETIME_MILLIS)
        }
    }

    override fun callActivityOnResume(activity: Activity) {
        super.callActivityOnResume(activity)
        resumedActivity = activity
    }

    override fun callActivityOnPause(activity: Activity) {
        if (resumedActivity === activity) resumedActivity = null
        super.callActivityOnPause(activity)
    }

    private val commands = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!isOrderedBroadcast || intent.action != COMMAND_ACTION) return
            val result = goAsync()
            when (intent.getStringExtra("command")) {
                "status" -> reply(result, status())
                "start" -> if (MapsProbe.start(context)) {
                    reply(result, status())
                } else {
                    reply(result, failure("The Maps listener has not connected with notification access."))
                }
                "snapshot" -> if (MapsProbe.inspectActiveNotifications(context)) {
                    awaitSnapshot(result, SystemClock.uptimeMillis() + COMMAND_TIMEOUT_MILLIS)
                } else {
                    reply(result, failure("The Maps probe cannot take an active snapshot."))
                }
                "timeline" -> reply(result, timeline())
                "screen" -> inspectScreen(result, DrivingTestScreen::readMaps)
                "finishArrival" -> inspectScreen(result, DrivingTestScreen::finishArrival)
                "attachTrip" -> inspectScreen(result) { it.changeMirror(R.string.mirror_maps_trip) }
                "verifyDisconnectedPodReadout" -> inspectScreen(result, DrivingTestScreen::verifyDisconnectedPodReadout)
                "openPodControls" -> {
                    // Keep the current task stack, allowing A -> log -> B -> Back -> A checks.
                    val owner = resumedActivity
                    val screen = Intent(targetContext, PodHardwareActivity::class.java)
                    if (owner == null) screen.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    (owner ?: targetContext).startActivity(screen)
                    reply(result, success())
                }
                "stopMirroring" -> inspectScreen(result) { it.changeMirror(R.string.stop_mirroring) }
                "mirror" -> reply(result, mirror())
                "watchCompassIdle" -> {
                    MapsAttachment.watchIdleCompass(targetContext, true)
                    reply(result, success())
                }
                "compassIdle" -> reply(result, success().put("idle", MapsAttachment.idleCompassAllowed.value))
                "compassPolicy" -> reply(result, compassPolicy())
                "simulation" -> {
                    startSimulation()
                    reply(result, status())
                }
                "finish" -> {
                    reply(result, success())
                    handler.post(stopRunner)
                }
                else -> reply(result, failure("Unknown driving test command."))
            }
        }
    }

    private fun status(): JSONObject {
        MapsProbe.checkExpiration()
        val status = MapsProbe.state.value
        return success()
            .put("running", status.running)
            .put("listenerConnected", status.listenerConnected)
            .put("diagnosticText", status.diagnosticText)
            .put("simulation", simulation.toJson())
    }

    private fun mirror(): JSONObject {
        MapsAttachment.refresh()
        val attachment = MapsAttachment.state.value
        val display = MapsAttachment.fakeDisplay.snapshot
        val guidance = display.guidance
        return success()
            .put("phase", attachment.phase.name)
            .put("generation", attachment.generation ?: JSONObject.NULL)
            .put("revision", display.revision)
            .put("maneuver", guidance?.maneuver?.name ?: JSONObject.NULL)
            .put("distanceMeters", guidance?.distanceMeters ?: JSONObject.NULL)
            .put("candidateFrame", display.copyFrame()?.toHexString() ?: JSONObject.NULL)
    }

    /** Runs on the command receiver's main thread; never registers sensors or starts a Pod session. */
    private fun compassPolicy(): JSONObject {
        val raw = targetContext.getSharedPreferences("pod-display", Context.MODE_PRIVATE)
        val original = raw.all.toMap()
        val containedMode = raw.contains(COMPASS_MODE_KEY)
        val originalMode = original[COMPASS_MODE_KEY]
        val containedCalibration = raw.contains(MOUNT_CALIBRATION_KEY)
        val originalCalibration = original[MOUNT_CALIBRATION_KEY]
        val unrelated = original.filterKeys { it != COMPASS_MODE_KEY && it != MOUNT_CALIBRATION_KEY }
        var modeCommitted: Boolean
        var calibrationCommitted: Boolean
        val response = try {
            val sensors = targetContext.getSystemService(SensorManager::class.java)
            fun has(type: Int) = sensors?.getDefaultSensor(type) != null
            val rotation = has(Sensor.TYPE_ROTATION_VECTOR)
            val geomagnetic = has(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
            val magneticField = has(Sensor.TYPE_MAGNETIC_FIELD)
            val accelerometer = has(Sensor.TYPE_ACCELEROMETER)
            val magneticAvailable = MountedCompassSource.available(targetContext)
            check(magneticAvailable == (rotation || geomagnetic || magneticField && accelerometer))
            check(writeCompassPreference(raw, COMPASS_MODE_KEY, present = false, value = null))
            val preferences = PodDisplayPreferences(targetContext)
            val course = ForegroundCourse(targetContext)
            val preview = ForegroundCourse(targetContext, followCompassPreference = false)
            val expectedDefault = CompassMode.MOVING_GPS
            check(preferences.hasMagneticCompass == magneticAvailable)
            check(preferences.compassMode == expectedDefault)
            check(course.requiresLocation())
            check(preview.requiresLocation())
            val cases = JSONArray().put(JSONObject()
                .put("storedMode", JSONObject.NULL)
                .put("resolvedMode", preferences.compassMode.name)
                .put("requiresLocation", course.requiresLocation())
                .put("previewRequiresLocation", preview.requiresLocation()))
            for (mode in listOf(CompassMode.FIXED_MOUNT, CompassMode.MOVING_GPS)) {
                preferences.compassMode = mode
                check(raw.getString(COMPASS_MODE_KEY, null) == mode.name)
                check(preferences.compassMode == mode)
                check(course.requiresLocation() == (mode == CompassMode.MOVING_GPS))
                check(preview.requiresLocation())
                cases.put(JSONObject()
                    .put("storedMode", mode.name)
                    .put("resolvedMode", preferences.compassMode.name)
                    .put("requiresLocation", course.requiresLocation())
                    .put("previewRequiresLocation", preview.requiresLocation()))
            }
            val gpsGranted = targetContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val gpsFailure = if (gpsGranted) null else CompassFailure.LOCATION_PERMISSION
            val baseCalibration = MountCalibration(0.0, 0.0, 0.0)
            val unconfirmed = if (MountConfirmation.allows(baseCalibration)) baseCalibration.copy(offsetDegrees = 180.0) else baseCalibration
            check(!MountConfirmation.allows(unconfirmed))
            val carryCases = JSONArray()
            for (calibration in listOf(null, unconfirmed)) {
                preferences.mountCalibration = calibration
                preferences.compassMode = CompassMode.MOVING_GPS
                check(course.requiresLocation() && preview.requiresLocation())
                check(course.authorizationFailure() == gpsFailure && preview.authorizationFailure() == gpsFailure)
                check(course.authorized() == gpsGranted && preview.authorized() == gpsGranted)
                preferences.compassMode = CompassMode.FIXED_MOUNT
                val mountFailure = if (calibration == null) CompassFailure.CALIBRATION_REQUIRED else CompassFailure.MOUNT_CONFIRMATION_REQUIRED
                check(!course.requiresLocation() && course.authorizationFailure() == mountFailure)
                check(preview.requiresLocation() && preview.authorizationFailure() == gpsFailure)
                preferences.compassMode = CompassMode.MOVING_GPS
                check(course.requiresLocation() && course.authorizationFailure() == gpsFailure)
                carryCases.put(JSONObject()
                    .put("mountCalibrationPresent", calibration != null)
                    .put("mountConfirmed", false)
                    .put("gpsAuthorization", gpsFailure?.name ?: "AUTHORIZED")
                    .put("magneticAuthorization", mountFailure.name)
                    .put("gpsAfterModeSwitch", course.authorizationFailure()?.name ?: "AUTHORIZED"))
            }
            check(!MountConfirmation.allows(unconfirmed))
            success()
                .put("magneticAvailable", magneticAvailable)
                .put("sensors", JSONObject()
                    .put("rotationVector", rotation)
                    .put("geomagneticRotationVector", geomagnetic)
                    .put("magneticField", magneticField)
                    .put("accelerometer", accelerometer))
                .put("defaultMode", expectedDefault.name)
                .put("cases", cases)
                .put("fineLocationGranted", gpsGranted)
                .put("carryCases", carryCases)
        } catch (_: RuntimeException) {
            failure("Compass source or location-policy check failed.")
        } finally {
            modeCommitted = runCatching { writeCompassPreference(raw, COMPASS_MODE_KEY, containedMode, originalMode) }.getOrDefault(false)
            calibrationCommitted = runCatching { writeCompassPreference(raw, MOUNT_CALIBRATION_KEY, containedCalibration, originalCalibration) }.getOrDefault(false)
        }
        val modeRestored = modeCommitted && raw.contains(COMPASS_MODE_KEY) == containedMode &&
            raw.all[COMPASS_MODE_KEY] == originalMode
        val calibrationRestored = calibrationCommitted && raw.contains(MOUNT_CALIBRATION_KEY) == containedCalibration &&
            raw.all[MOUNT_CALIBRATION_KEY] == originalCalibration
        val otherPreferencesPreserved = raw.all.filterKeys { it != COMPASS_MODE_KEY && it != MOUNT_CALIBRATION_KEY } == unrelated
        if (!modeRestored || !calibrationRestored || !otherPreferencesPreserved) {
            return failure("Compass policy check could not confirm exact preference restoration.")
                .put("modeRestored", modeRestored)
                .put("calibrationRestored", calibrationRestored)
                .put("otherPreferencesPreserved", otherPreferencesPreserved)
        }
        return response.put("modeRestored", true).put("calibrationRestored", true).put("otherPreferencesPreserved", true)
    }

    // Checked synchronous commits restore the test fixture; KTX edit(commit = true) hides failure.
    @SuppressLint("UseKtx")
    private fun writeCompassPreference(preferences: SharedPreferences, key: String, present: Boolean, value: Any?): Boolean {
        val editor = preferences.edit()
        if (!present) editor.remove(key) else when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, value.map { checkNotNull(it as? String) }.toSet())
            else -> return false
        }
        return editor.commit()
    }

    private fun timeline(): JSONObject {
        val timeline = MapsProbe.readTimeline() ?: return failure("The Maps probe is not running.")
        val events = timeline.events.map { event ->
            JSONObject()
                .put("sequence", event.sequence)
                .put("elapsedMillis", event.elapsedMillis)
                .put("kind", if (event.removalReason == null) "post" else "removal")
                .put("source", event.source ?: JSONObject.NULL)
                .put("screen", event.screen)
                .put("category", event.category)
                .put("flags", event.flags)
                .put("sameWhenAsPreviousPost", event.sameWhenAsPreviousPost ?: JSONObject.NULL)
                .put("removalReason", event.removalReason ?: JSONObject.NULL)
                .put("locus", event.locus ?: JSONObject.NULL)
        }
        return success()
            .put("elapsedMillis", timeline.elapsedMillis)
            .put("droppedCallbacks", timeline.droppedCallbacks)
            .put("events", JSONArray(events))
    }

    private fun awaitSnapshot(result: BroadcastReceiver.PendingResult, deadline: Long) {
        val state = MapsProbe.state.value
        if (state.inspectingActiveNotifications && SystemClock.uptimeMillis() < deadline) {
            handler.postDelayed({ awaitSnapshot(result, deadline) }, 50)
            return
        }
        val snapshot = state.activeSnapshot
        if (snapshot == null || state.inspectingActiveNotifications) {
            reply(result, failure("The Maps snapshot did not finish."))
            return
        }
        val observations = snapshot.observations.map { sample ->
            JSONObject()
                .put("timeline", sample.timeline)
                .put("details", JSONArray(sample.details))
                .put("bitmapFingerprint", sample.bitmap?.fingerprint ?: JSONObject.NULL)
        }
        MapsProbe.dismissActiveSnapshot()
        reply(result, status().put("heading", snapshot.heading).put("observations", JSONArray(observations)))
    }

    private fun inspectScreen(
        result: BroadcastReceiver.PendingResult,
        action: (DrivingTestScreen) -> JSONObject,
    ) {
        if (screenPending || simulation.phase == "running") {
            reply(result, failure("The driving test is already inspecting the screen."))
            return
        }
        screenPending = true
        uiWorker.execute {
            val response = try {
                action(testScreen())
            } catch (error: DrivingScreenFailure) {
                failure(error.message ?: "Could not read the emulator screen.")
            } catch (_: RuntimeException) {
                failure("Could not inspect the emulator's active accessibility window.")
            }
            handler.post {
                screenPending = false
                reply(result, response)
            }
        }
    }

    private fun startSimulation() {
        if (simulation.phase == "running" || screenPending) return
        simulation = SimulationStatus("running", 0)
        uiWorker.execute {
            try {
                testScreen().verifySimulation { count ->
                    simulation = SimulationStatus("running", count)
                }
                simulation = simulation.copy(phase = "passed")
            } catch (failure: DrivingScreenFailure) {
                simulation = simulation.copy(phase = "failed", error = failure.message)
            } catch (_: RuntimeException) {
                simulation = simulation.copy(phase = "failed", error = "Could not read the simulation UI.")
            }
        }
    }

    private fun close() {
        if (!registered) return
        registered = false
        handler.removeCallbacks(stopRunner)
        targetContext.unregisterReceiver(commands)
        MapsAttachment.watchIdleCompass(targetContext, false)
        MapsAttachment.stop()
        MapsProbe.stop()
        uiWorker.shutdownNow()
        finish(Activity.RESULT_OK, Bundle.EMPTY)
    }

    private fun testScreen(): DrivingTestScreen =
        DrivingTestScreen(targetContext, getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES))

    private data class SimulationStatus(val phase: String, val checkpoints: Int, val error: String? = null) {
        fun toJson(): JSONObject = JSONObject().put("phase", phase).put("checkpoints", checkpoints).put("error", error)
    }

    private companion object {
        const val COMMAND_ACTION = "dev.bettertripperpod.debug.test.DRIVING"
        const val COMMAND_TIMEOUT_MILLIS = 5_000L
        const val RUNNER_LIFETIME_MILLIS = 20 * 60_000L
        const val COMPASS_MODE_KEY = "compass-mode"
        const val MOUNT_CALIBRATION_KEY = "mount-calibration"

        fun success(): JSONObject = JSONObject().put("ok", true)
        fun failure(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

        fun reply(result: BroadcastReceiver.PendingResult, response: JSONObject) {
            result.resultCode = if (response.getBoolean("ok")) Activity.RESULT_OK else Activity.RESULT_CANCELED
            result.resultData = Base64.encodeToString(response.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            result.finish()
        }
    }
}
