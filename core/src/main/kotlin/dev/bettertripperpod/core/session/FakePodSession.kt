package dev.bettertripperpod.core.session

import dev.bettertripperpod.core.protocol.PodCodec
import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodWriteGuard
import dev.bettertripperpod.core.protocol.PodProfile
import java.time.LocalTime

data class FakePodSessionState(
    val connection: PodLinkState,
    val nextElapsedAtMillis: Long?,
    val currentDisplay: PodCommand.Display?,
    val lastCommand: PodCommand?,
    val submittedWrites: Int,
    val submittedDisplayWrites: Int,
    val scanAttempts: Int,
    val connectionAttempts: Int,
)

/** Simulates one remembered Pod using only elapsed-time callbacks and codec-checked writes in memory. */
class FakePodSession(localTime: () -> LocalTime = { LocalTime.now() }) {
    private val link = FakeLink()
    private val controller = PodSessionController(link, localTime)

    val state: FakePodSessionState
        get() {
            val connection = controller.state
            return FakePodSessionState(
                connection = connection,
                nextElapsedAtMillis = listOfNotNull(connection.nextElapsedAtMillis, link.next?.at).minOrNull(),
                currentDisplay = controller.currentDisplay,
                lastCommand = link.lastCommand,
                submittedWrites = link.submittedWrites,
                submittedDisplayWrites = link.submittedDisplayWrites,
                scanAttempts = link.scanAttempts,
                connectionAttempts = link.connectionAttempts,
            )
        }

    fun selectRememberedPod() = controller.remember(PEER, ASSOCIATION)

    fun start(nowMillis: Long) = at(nowMillis) { controller.start(nowMillis) }

    fun openApp(nowMillis: Long) = at(nowMillis) { controller.openApp(nowMillis) }

    fun onPresence(nowMillis: Long) = at(nowMillis) {
        controller.presenceChanged(ASSOCIATION, PEER, present = true, nowMillis = nowMillis)
    }

    fun onPresenceLost(nowMillis: Long) = at(nowMillis) {
        controller.presenceChanged(ASSOCIATION, PEER, present = false, nowMillis = nowMillis)
    }

    fun dropLink(nowMillis: Long) = at(nowMillis) {
        link.generation?.let { controller.disconnected(it, nowMillis) }
    }

    fun requestClockSync(nowMillis: Long) = at(nowMillis) { controller.requestClockSync(nowMillis) }

    fun phoneClockChanged(nowMillis: Long) = at(nowMillis) { controller.phoneClockChanged(nowMillis) }

    fun setAvailable(available: Boolean, nowMillis: Long) = at(nowMillis) {
        controller.setAvailable(available, nowMillis)
    }

    fun setForegroundAutoConnect(enabled: Boolean, nowMillis: Long) = at(nowMillis) {
        controller.setForegroundAutoConnect(enabled, nowMillis)
    }

    fun setPresenceAutoConnect(enabled: Boolean, nowMillis: Long) = at(nowMillis) {
        controller.setPresenceAutoConnect(enabled, nowMillis)
    }

    fun display(command: PodCommand.Display?, validUntilMillis: Long?, nowMillis: Long) = at(nowMillis) {
        controller.display(command, validUntilMillis, nowMillis)
    }

    fun stop() = controller.stop()

    fun forget() = controller.forget()

    fun advance(nowMillis: Long) = at(nowMillis) {
        val callback = link.next
        if (callback != null && callback.at <= nowMillis) {
            link.next = null
            callback.deliver(controller, nowMillis)
        }
        controller.tick(nowMillis)
    }

    private inline fun at(nowMillis: Long, action: () -> Unit) {
        require(nowMillis >= link.now) { "Use a monotonic elapsed clock" }
        link.now = nowMillis
        action()
    }

    private class FakeLink : PodSessionTransport {
        var now = 0L
        var next: Callback? = null
        var generation: Long? = null
        var lastCommand: PodCommand? = null
        var submittedWrites = 0
        var submittedDisplayWrites = 0
        var scanAttempts = 0
        var connectionAttempts = 0

        override fun scan(generation: Long, expectedPeer: String) {
            this.generation = generation
            scanAttempts++
            schedule(SCAN_MILLIS) { controller, elapsed ->
                controller.advertised(generation, expectedPeer, elapsed)
            }
        }

        override fun connect(generation: Long, peer: String) {
            this.generation = generation
            connectionAttempts++
            schedule(CONNECT_MILLIS) { controller, elapsed ->
                controller.discovered(generation, peer, matchesProfile = true, nowMillis = elapsed)
            }
        }

        override fun close(generation: Long) {
            if (this.generation != generation) return
            this.generation = null
            next = null
            lastCommand = null
        }

        override fun write(generation: Long, writeId: Long, command: PodCommand): Boolean {
            if (generation != this.generation || next != null) return false
            if (command is PodCommand.Display) {
                val frame = PodCodec.encodeDisplayPreview(command)
                check(PodCodec.hasValidChecksum(frame))
                submittedDisplayWrites++
            } else {
                val frame = PodCodec.encode(command, PodProfile.PARKED_DISPLAY)
                check(PodWriteGuard.allows(command, frame, PodProfile.PARKED_DISPLAY))
            }
            lastCommand = command
            submittedWrites++
            schedule(CALLBACK_MILLIS) { controller, elapsed ->
                controller.completed(generation, writeId, succeeded = true, nowMillis = elapsed)
            }
            return true
        }

        private fun schedule(delayMillis: Long, deliver: (PodSessionController, Long) -> Unit) {
            check(next == null)
            next = Callback(now.coerceAtMost(Long.MAX_VALUE - delayMillis) + delayMillis, deliver)
        }
    }

    private data class Callback(val at: Long, val deliver: (PodSessionController, Long) -> Unit)

    private companion object {
        const val PEER = "simulated-pod"
        const val ASSOCIATION = 1
        const val SCAN_MILLIS = 250L
        const val CONNECT_MILLIS = 350L
        const val CALLBACK_MILLIS = 30L
    }
}
