package dev.bettertripperpod.testing

import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dev.bettertripperpod.MainActivity
import dev.bettertripperpod.R
import dev.bettertripperpod.core.maps.DistanceTokenProbe
import dev.bettertripperpod.maps.MAPS_PACKAGE
import dev.bettertripperpod.route.DebugRoutePlayback
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal class DrivingScreenFailure(message: String) : IllegalStateException(message)

internal class DrivingTestScreen(private val context: Context, private val automation: UiAutomation) {
    fun readMaps(): JSONObject {
        val root = automation.rootInActiveWindow?.takeIf { it.packageName?.toString() == MAPS_PACKAGE }
        val streets = linkedSetOf<String>()
        val distances = linkedSetOf<Int>()
        var arrived = false
        if (root != null) {
            val window = Rect().also(root::getBoundsInScreen)
            val bannerBottom = window.top + window.height() / 5
            val nodeBounds = Rect()
            nodes(root).filter { it.isVisibleToUser && it.packageName?.toString() == MAPS_PACKAGE }.forEach { node ->
                node.getBoundsInScreen(nodeBounds)
                node.labels().forEach { label ->
                    arrived = arrived || ARRIVAL.containsMatchIn(label)
                    if (!nodeBounds.isEmpty && nodeBounds.bottom <= bannerBottom) {
                        BANNER_STREETS.forEach { (street, pattern) ->
                            if (pattern.containsMatchIn(label)) streets.add(street)
                        }
                        DistanceTokenProbe.inspect(label, Locale.US).mapTo(distances) { it.meters }
                    }
                }
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("foregroundMaps", root != null)
            .put("bannerStreets", JSONArray(streets))
            .put("bannerDistancesMeters", JSONArray(distances))
            .put("arrived", arrived)
    }

    fun finishArrival(): JSONObject {
        val root = automation.rootInActiveWindow?.takeIf { it.packageName?.toString() == MAPS_PACKAGE }
        val visible = root?.let {
            nodes(it).filter { node -> node.isVisibleToUser && node.packageName?.toString() == MAPS_PACKAGE }.toList()
        }.orEmpty()
        val arrived = visible.any { node -> node.labels().any(ARRIVAL::containsMatchIn) }
        val done = visible.firstOrNull { "Done" in it.labels() }
            ?.let { clickTarget(it, MAPS_PACKAGE) }
        return if (arrived && done?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            JSONObject().put("ok", true)
        } else {
            JSONObject().put("ok", false).put("error", "Could not close the Maps arrival screen.")
        }
    }

    fun changeMirror(button: Int): JSONObject {
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
        )
        val deadline = SystemClock.uptimeMillis() + 2 * UI_WAIT_MILLIS
        val controlsTab = context.getString(R.string.pod_controls_tab)
        val controlsLabel = awaitNode(deadline, controlsTab) { controlsTab in it.labels() }
        val controlsSelected = generateSequence(controlsLabel) { it.parent }
            .takeWhile { it.packageName?.toString() == context.packageName }
            .any { it.isSelected }
        if (!controlsSelected) click(controlsTab, deadline)
        click(
            context.getString(button),
            deadline,
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
        )
        return JSONObject().put("ok", true)
    }

    fun verifySimulation(onCheckpoint: (Int) -> Unit) {
        val deadline = SystemClock.uptimeMillis() + SIMULATION_TIMEOUT_MILLIS
        context.startActivity(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        click(context.getString(R.string.pod_diagnostics_tab), deadline)
        click(context.getString(R.string.route_test_title), deadline, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        val steps = DebugRoutePlayback.steps
        for ((index, step) in steps.withIndex()) {
            val checkpoint = context.getString(R.string.route_sim_checkpoint, index + 1, steps.size, step.title)
            waitForLabel(checkpoint, deadline)
            onCheckpoint(index + 1)
            click(context.getString(R.string.route_test_next), deadline)
        }
        waitForLabel(context.getString(R.string.route_sim_finished), deadline)
    }

    fun verifyDisconnectedPodReadout(): JSONObject {
        val label = context.getString(R.string.pod_hardware_attached_needs_connection)
        awaitNode(SystemClock.uptimeMillis() + UI_WAIT_MILLIS, label, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
            label in it.labels()
        }
        return JSONObject().put("ok", true)
    }

    private fun waitForLabel(label: String, deadline: Long) {
        awaitNode(deadline, label) { label in it.labels() }
    }

    private fun click(label: String, deadline: Long, scrollAction: Int? = null) {
        val labelled = awaitNode(deadline, label, scrollAction) { label in it.labels() }
        val button = clickTarget(labelled, context.packageName)
        if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            throw DrivingScreenFailure("Could not press $label.")
        }
    }

    private fun clickTarget(labelled: AccessibilityNodeInfo, packageName: String): AccessibilityNodeInfo? =
        generateSequence(labelled) { it.parent }
            .takeWhile { it.packageName?.toString() == packageName }
            .firstOrNull { it.isClickable && it.isEnabled }

    private fun awaitNode(
        deadline: Long,
        label: String,
        scrollAction: Int? = null,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo {
        val localDeadline = minOf(deadline, SystemClock.uptimeMillis() + UI_WAIT_MILLIS)
        while (SystemClock.uptimeMillis() < localDeadline) {
            val root = automation.rootInActiveWindow
            if (root != null && root.packageName?.toString() == context.packageName) {
                val target = nodes(root).firstOrNull { it.isVisibleToUser && matches(it) }
                if (target != null) return target
                if (scrollAction != null) scroll(root, scrollAction)
            }
            SystemClock.sleep(120)
        }
        throw DrivingScreenFailure("Did not find $label.")
    }

    private fun scroll(root: AccessibilityNodeInfo, action: Int) {
        val scrollable = nodes(root).firstOrNull { node ->
            node.isVisibleToUser && node.actionList.any { it.id == action }
        }
        scrollable?.performAction(action)
    }

    private fun nodes(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        repeat(MAX_NODES) {
            val next = queue.removeFirstOrNull() ?: return@sequence
            yield(next)
            for (childIndex in 0 until minOf(next.childCount, MAX_NODES - queue.size)) {
                next.getChild(childIndex)?.let(queue::add)
            }
        }
    }

    private fun AccessibilityNodeInfo.labels(): Sequence<String> =
        sequenceOf(text, contentDescription).filterNotNull().filter { it.length <= 160 }.map { it.toString().trim() }

    private companion object {
        const val MAX_NODES = 600
        const val UI_WAIT_MILLIS = 5_000L
        const val SIMULATION_TIMEOUT_MILLIS = 40_000L
        val BANNER_STREETS = listOf("lawton", "47th", "44th", "ortega", "noriega", "moraga", "45th", "46th")
            .associateWith { Regex("\\b$it\\b", RegexOption.IGNORE_CASE) }
        val ARRIVAL = Regex("\\b(?:arriving at|you(?:'|’)ve arrived|you have arrived)\\b", RegexOption.IGNORE_CASE)
    }
}
