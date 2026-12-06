package dev.bettertripperpod.bridge;

import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/** Pinned Maps uses a nonblocking single-worker FIFO executor; preserve its runnable verbatim. */
final class NativePublisherDispatch {
    interface Observer {
        void capture(Object state, long observedNanos);
        void rejected(Throwable failure);
    }
    private final Object lock;
    private final LongSupplier clock;
    private final Observer observer;

    NativePublisherDispatch(Object lock, LongSupplier clock, Observer observer) {
        this.lock = lock; this.clock = clock; this.observer = observer;
    }

    void execute(Executor executor, Runnable original, Object state) {
        synchronized (lock) {
            long observedNanos = clock.getAsLong();
            try {
                executor.execute(original);
            } catch (RuntimeException | Error failure) {
                // Withdrawal occurs before the delivery worker can acquire this lock.
                try { observer.rejected(failure); }
                catch (RuntimeException | Error withdrawalFailure) {
                    if (withdrawalFailure != failure) failure.addSuppressed(withdrawalFailure);
                }
                throw failure;
            }
            // Submission is accepted, but no caller or delivery worker can pass
            // this lock yet. Retain the pre-submission age rather than rejuvenating it.
            observer.capture(state, observedNanos);
        }
    }
}
