package dev.bettertripperpod.testing

import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import dev.bettertripperpod.R
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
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
                "stopMirroring" -> inspectScreen(result) { it.changeMirror(R.string.stop_mirroring) }
                "mirror" -> reply(result, mirror())
                "watchCompassIdle" -> {
                    MapsAttachment.watchIdleCompass(targetContext, true)
                    reply(result, success())
                }
                "compassIdle" -> reply(result, success().put("idle", MapsAttachment.idleCompassAllowed.value))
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

        fun success(): JSONObject = JSONObject().put("ok", true)
        fun failure(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

        fun reply(result: BroadcastReceiver.PendingResult, response: JSONObject) {
            result.resultCode = if (response.getBoolean("ok")) Activity.RESULT_OK else Activity.RESULT_CANCELED
            result.resultData = Base64.encodeToString(response.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            result.finish()
        }
    }
}
