package dev.bettertripperpod.bridge;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/** Runs the production reflection/order boundary against deterministic existing-manager fixtures. */
public final class NativeIdleBootstrapTest {
    public interface Fixture {
        Object app(); Object state();
        void mode(int managerMode, int stateMode, boolean guided, boolean free);
        void sentinel(); void replaceManager(Executor executor); void replaceProvider(); void componentAbsent();
    }
    static final class Queue implements Executor {
        final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
        boolean reject;
        public void execute(Runnable task) {
            if (reject) throw new RejectedExecutionException();
            tasks.addLast(task);
        }
        void drain() { while (!tasks.isEmpty()) tasks.removeFirst().run(); }
    }
    static final class Case {
        final Object lock = new Object();
        final Queue queue = new Queue();
        final Fixture fixture;
        final List<Object> emitted = new ArrayList<>();
        final NativeIdleBootstrap gate;
        boolean failDelivery;
        Case() throws Exception {
            fixture = (Fixture) Class.forName("NativeIdleFixtures").getConstructor(Executor.class).newInstance(queue);
            gate = new NativeIdleBootstrap(lock, state -> {
                if (failDelivery) throw new IllegalStateException("delivery failed/overflowed");
                check(Thread.holdsLock(lock), "publication must hold native lock");
                emitted.add(state);
            });
        }
        void request() { gate.request(fixture.app(), getClass().getClassLoader()); }
        void callback(boolean off) { synchronized (lock) { gate.beginNative(); gate.finishNative(off); } }
        void failedCallback() { synchronized (lock) { gate.beginNative(); } }
    }
    static int assertions;
    static void check(boolean value, String message) { assertions++; if (!value) throw new AssertionError(message); }
    static void noEmission(Case value, String message) { value.queue.drain(); check(value.emitted.isEmpty(), message); }

    public static void main(String[] args) throws Exception {
        Case cold = new Case();
        cold.request(); cold.request();
        check(cold.queue.tasks.size() == 1 && cold.emitted.isEmpty(), "one queued task; no eager publication");
        Object actual = cold.fixture.state(); cold.queue.drain();
        check(cold.emitted.size() == 1 && cold.emitted.get(0) == actual, "publish exact existing OFF object");
        cold.request(); check(cold.queue.tasks.isEmpty(), "one successful bootstrap per process");

        Case absent = new Case(); absent.fixture.componentAbsent(); absent.request();
        noEmission(absent, "absent component must not initialize");
        Case sentinel = new Case(); sentinel.fixture.sentinel(); sentinel.request();
        noEmission(sentinel, "uninitialized provider must not initialize");
        sentinel.fixture.replaceManager(sentinel.queue); sentinel.request(); sentinel.queue.drain();
        check(sentinel.emitted.size() == 1, "ordinary later entry can retry an existing manager");

        for (int[] state : new int[][] {{2,2,1,0}, {3,3,0,1}, {1,2,0,0}, {2,1,0,0}, {1,1,1,0}, {1,1,0,1}}) {
            Case invalid = new Case(); invalid.fixture.mode(state[0], state[1], state[2] == 1, state[3] == 1);
            invalid.request();
            check(invalid.queue.tasks.isEmpty(), "invalid state must not queue work");
            noEmission(invalid, "active/free/inconsistent state rejected");
        }

        Case activeRace = new Case(); activeRace.request(); activeRace.callback(false);
        noEmission(activeRace, "active capture before its native cache commit wins over old OFF");
        Case errorRace = new Case(); errorRace.request(); errorRace.failedCallback();
        noEmission(errorRace, "failed capture attempt invalidates queued OFF");
        errorRace.request(); noEmission(errorRace, "capture error blocks future bootstrap attempts");
        Case activeBefore = new Case(); activeBefore.callback(false); activeBefore.request();
        noEmission(activeBefore, "previous active capture blocks old native OFF");
        Case overflow = new Case(); overflow.callback(false); overflow.request();
        noEmission(overflow, "final delivery mode0 blocks bootstrap");
        Case offRace = new Case(); offRace.request(); offRace.callback(true);
        noEmission(offRace, "every actual callback changes the request epoch, including OFF");
        offRace.request(); offRace.queue.drain();
        check(offRace.emitted.size() == 1, "fresh explicit read after prior OFF remains possible");

        Case changedState = new Case(); changedState.request(); changedState.fixture.mode(2,2,true,false);
        noEmission(changedState, "cache becomes active without a callback: never refresh its guidance");
        Case changedManager = new Case(); changedManager.request(); changedManager.fixture.replaceManager(changedManager.queue);
        noEmission(changedManager, "manager replacement rejects old request");
        changedManager.request(); changedManager.queue.drain();
        check(changedManager.emitted.size() == 1, "replacement can be observed only by a new request");
        Case changedProvider = new Case(); changedProvider.request(); changedProvider.fixture.replaceProvider();
        noEmission(changedProvider, "provider identity replacement rejects old request");

        Case rejected = new Case(); rejected.queue.reject = true; rejected.request();
        noEmission(rejected, "rejected executor leaves source unchanged");
        rejected.queue.reject = false; rejected.request(); rejected.queue.drain();
        check(rejected.emitted.size() == 1, "rejected submission does not strand pending latch");
        Case failedDelivery = new Case(); failedDelivery.failDelivery = true; failedDelivery.request();
        noEmission(failedDelivery, "failed sink is not a successful seed");
        failedDelivery.failDelivery = false; failedDelivery.request();
        noEmission(failedDelivery, "failed/overflowed sink blocks repeated cached repair");
        failedDelivery.callback(true); failedDelivery.request(); failedDelivery.queue.drain();
        check(failedDelivery.emitted.size() == 1, "new real OFF can restore eligibility after failure");

        boolean locked = false;
        try { cold.gate.beginNative(); } catch (IllegalStateException expected) { locked = true; }
        check(locked, "capture guard cannot be mutated without source lock");
        System.out.println("NativeIdleBootstrap: " + assertions + " assertions passed");
    }
}
