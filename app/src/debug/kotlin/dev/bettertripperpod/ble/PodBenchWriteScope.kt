package dev.bettertripperpod.ble

import dev.bettertripperpod.core.protocol.PodCommand
import dev.bettertripperpod.core.protocol.PodProfile
import dev.bettertripperpod.core.protocol.PodWriteGuard

/** One serialized write scope for a single bench connection. */
internal class PodBenchWriteScope<Operation : Any>(private val profile: PodProfile) {
    data class Pending<Operation>(val operation: Operation, val expiresAt: Long)

    enum class Submission { ACCEPTED, BLOCKED, INVALID_FRAME, PLATFORM_REJECTED }

    sealed interface Completion<out Operation> {
        data class Succeeded<Operation>(val operation: Operation) : Completion<Operation>

        enum class Failure : Completion<Nothing> { STOPPED, WRONG_TARGET, NO_PENDING, TIMED_OUT, FAILED }
    }

    var pending: Pending<Operation>? = null
        private set

    var lastCompletedAt = 0L
        private set

    private var nextWriteAt = 0L
    private var stopped = false

    fun discovered(now: Long) {
        nextWriteAt = now + WRITE_GAP_MS
    }

    fun permittedAt(dueAt: Long): Long = maxOf(dueAt, nextWriteAt)

    fun submit(
        operation: Operation,
        command: PodCommand,
        frame: ByteArray,
        now: Long,
        dueAt: Long,
        dispatch: (ByteArray) -> Boolean,
    ): Submission {
        if (stopped || pending != null || now < permittedAt(dueAt)) {
            stop()
            return Submission.BLOCKED
        }
        if (!PodWriteGuard.allows(command, frame, profile)) {
            stop()
            return Submission.INVALID_FRAME
        }
        pending = Pending(operation, now + WRITE_TIMEOUT_MS)
        nextWriteAt = now + WRITE_GAP_MS
        var accepted = false
        try {
            accepted = dispatch(frame)
        } finally {
            if (!accepted) stop()
        }
        return if (accepted) Submission.ACCEPTED else Submission.PLATFORM_REJECTED
    }

    fun expireIfDue(now: Long): Boolean {
        val current = pending ?: return false
        if (now < current.expiresAt) return false
        stop()
        return true
    }

    fun complete(now: Long, matchesTarget: Boolean, succeeded: Boolean): Completion<Operation> {
        if (stopped) return Completion.Failure.STOPPED
        if (!matchesTarget) return failCompletion(Completion.Failure.WRONG_TARGET)
        val current = pending ?: return failCompletion(Completion.Failure.NO_PENDING)
        if (now >= current.expiresAt) return failCompletion(Completion.Failure.TIMED_OUT)
        if (!succeeded) return failCompletion(Completion.Failure.FAILED)

        pending = null
        lastCompletedAt = now
        nextWriteAt = now + WRITE_GAP_MS
        return Completion.Succeeded(current.operation)
    }

    fun stop() {
        stopped = true
        pending = null
    }

    private fun failCompletion(failure: Completion.Failure): Completion.Failure = failure.also { stop() }

    private companion object {
        const val WRITE_GAP_MS = 200L
        const val WRITE_TIMEOUT_MS = 2_500L
    }
}
