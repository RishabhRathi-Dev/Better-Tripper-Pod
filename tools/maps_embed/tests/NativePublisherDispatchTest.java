package dev.bettertripperpod.bridge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Deterministic two-caller race and enqueue-failure tests against the production dispatch boundary. */
public final class NativePublisherDispatchTest {
    static int assertions;
    static void check(boolean value, String message) { assertions++; if (!value) throw new AssertionError(message); }
    static void await(CountDownLatch latch) {
        try { if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("latch timeout"); }
        catch (InterruptedException failure) { throw new AssertionError(failure); }
    }
    static Thread caller(Runnable action, AtomicReference<Throwable> failure) {
        return new Thread(() -> { try { action.run(); } catch (Throwable problem) { failure.compareAndSet(null, problem); } });
    }

    public static void main(String[] args) throws Exception {
        Object lock = new Object(), stateA = new Object(), stateB = new Object();
        AtomicLong clock = new AtomicLong(10);
        AtomicInteger runs = new AtomicInteger();
        Runnable originalA = runs::incrementAndGet, originalB = runs::incrementAndGet;
        CountDownLatch insideFirstExecute = new CountDownLatch(1), releaseFirst = new CountDownLatch(1), secondTrying = new CountDownLatch(1);
        List<Runnable> queued = new ArrayList<>();
        List<Object> published = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        AtomicReference<Throwable> threadFailure = new AtomicReference<>();
        Executor actualExecutor = task -> {
            check(Thread.holdsLock(lock), "original enqueue is inside source lock");
            if (task == originalA) { insideFirstExecute.countDown(); await(releaseFirst); clock.set(20); }
            else clock.set(30);
            queued.add(task);
        };
        NativePublisherDispatch dispatch = new NativePublisherDispatch(lock, clock::get, new NativePublisherDispatch.Observer() {
            public void capture(Object state, long observed) {
                check(Thread.holdsLock(lock), "accepted publication is inside source lock");
                check(queued.size() == published.size() + 1, "publication follows accepted enqueue exactly once");
                published.add(state); times.add(observed);
            }
            public void rejected(Throwable failure) { throw new AssertionError("unexpected rejection", failure); }
        });
        Thread first = caller(() -> dispatch.execute(actualExecutor, originalA, stateA), threadFailure);
        Thread second = caller(() -> { secondTrying.countDown(); dispatch.execute(actualExecutor, originalB, stateB); }, threadFailure);
        first.start(); await(insideFirstExecute); second.start(); await(secondTrying);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (second.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.yield();
        try {
            check(second.getState() == Thread.State.BLOCKED, "second caller cannot overtake first enqueue");
            check(published.isEmpty(), "not-yet-accepted input is never published");
        } finally { releaseFirst.countDown(); }
        first.join(5000); second.join(5000);
        check(!first.isAlive() && !second.isAlive() && threadFailure.get() == null, "both callers complete without failure");
        check(queued.equals(Arrays.asList(originalA, originalB)), "exact original runnable identities and enqueue order");
        check(published.equals(Arrays.asList(stateA, stateB)), "publication order equals accepted enqueue order");
        check(times.equals(Arrays.asList(10L, 20L)), "pre-enqueue timestamps survive executor delay unchanged");
        check(runs.get() == 0, "dispatcher does not run or wrap native runnable");
        for (Runnable task : queued) task.run();
        check(runs.get() == 2, "original executor-owned tasks run once each");

        List<String> pending = new ArrayList<>(); pending.add("older-OFF");
        RejectedExecutionException rejection = new RejectedExecutionException("original failure");
        AtomicInteger rejectedCalls = new AtomicInteger(), captureCalls = new AtomicInteger();
        NativePublisherDispatch rejecting = new NativePublisherDispatch(lock, () -> 44L, new NativePublisherDispatch.Observer() {
            public void capture(Object state, long observed) { captureCalls.incrementAndGet(); }
            public void rejected(Throwable failure) {
                check(Thread.holdsLock(lock), "withdrawal precedes releasing delivery lock");
                check(failure == rejection, "original enqueue exception reaches withdrawal");
                pending.add("unavailable"); rejectedCalls.incrementAndGet();
            }
        });
        Throwable caught = null;
        try { rejecting.execute(task -> { check(task == originalA, "rejected executor receives original runnable"); throw rejection; }, originalA, stateA); }
        catch (Throwable failure) { caught = failure; }
        check(caught == rejection && rejectedCalls.get() == 1, "original rejection rethrown exactly once");
        check(captureCalls.get() == 0, "rejected state never enters publication path");
        check(pending.equals(Arrays.asList("older-OFF", "unavailable")), "earlier terminal history survives rejection");

        IllegalStateException withdrawalFailure = new IllegalStateException("withdrawal failure");
        NativePublisherDispatch brokenWithdrawal = new NativePublisherDispatch(lock, () -> 55L, new NativePublisherDispatch.Observer() {
            public void capture(Object state, long observed) { throw new AssertionError("rejected capture"); }
            public void rejected(Throwable failure) { throw withdrawalFailure; }
        });
        caught = null;
        try { brokenWithdrawal.execute(task -> { throw rejection; }, originalA, stateA); }
        catch (Throwable failure) { caught = failure; }
        check(caught == rejection && Arrays.asList(rejection.getSuppressed()).contains(withdrawalFailure), "withdrawal failure cannot replace native exception");
        AssertionError originalError = new AssertionError("executor error");
        caught = null;
        try { brokenWithdrawal.execute(task -> { throw originalError; }, originalA, stateA); }
        catch (Throwable failure) { caught = failure; }
        check(caught == originalError, "original executor Error identity is preserved");
        System.out.println("NativePublisherDispatch: " + assertions + " assertions passed");
    }
}
