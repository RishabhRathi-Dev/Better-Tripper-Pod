package dev.bettertripperpod.bridge;

import java.lang.reflect.Field;
import java.util.concurrent.Executor;

/** One OFF-only read of an already initialized pinned Maps manager. No provider calls. */
final class NativeIdleBootstrap {
    interface Sink { void idle(Object state) throws Exception; }
    private final Object lock;
    private final Sink sink;
    private long attempts;
    private boolean idleEligible = true, pending, seeded;

    NativeIdleBootstrap(Object lock, Sink sink) { this.lock = lock; this.sink = sink; }

    /** Called under the same lock as capture and publication; failures leave eligibility false. */
    boolean beginNative() {
        requireLock();
        boolean previous = idleEligible;
        attempts++;
        idleEligible = false;
        return previous;
    }

    void finishNative(boolean finalEventIsOff) { requireLock(); idleEligible = finalEventIsOff; }

    private void requireLock() {
        if (!Thread.holdsLock(lock)) throw new IllegalStateException("Native source lock required");
    }

    /** Missing providers remain uninitialized. Retry only on an ordinary component entry/resume. */
    void request(Object application, ClassLoader loader) {
        final Cached requested;
        final long token;
        synchronized (lock) {
            if (seeded || pending || !idleEligible) return;
            try {
                requested = cached(application, loader);
                if (requested == null || requested.off() == null) return;
            } catch (Exception | LinkageError unavailable) { return; }
            token = attempts;
            pending = true;
        }
        try {
            requested.executor.execute(() -> {
                synchronized (lock) {
                    pending = false;
                    if (seeded || !idleEligible || attempts != token) return;
                    try {
                        Cached current = cached(application, loader);
                        if (current == null || !requested.sameOwner(current)) return;
                        Object state = current.off();
                        if (state == null) return;
                        // No native attempt can pass between this check and publication.
                        try {
                            sink.idle(state);
                            seeded = true;
                        } catch (Exception | LinkageError failure) {
                            // A failed/overflowed delivery cannot be repaired by another cached read.
                            idleEligible = false;
                        }
                    } catch (Exception | LinkageError unavailable) { /* Keep the source unchanged. */ }
                }
            });
        } catch (RuntimeException | LinkageError rejected) {
            synchronized (lock) { pending = false; }
        }
    }

    private static Object field(ClassLoader loader, String owner, String name, Object value) throws Exception {
        Class<?> type = Class.forName(owner, false, loader);
        if (!type.isInstance(value)) throw new IllegalArgumentException("Unknown native owner: " + owner);
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(value);
    }

    private static boolean exact(Object value, String name) {
        return value != null && value.getClass().getName().equals(name);
    }

    private static Cached cached(Object application, ClassLoader loader) throws Exception {
        Object container = field(loader, "jsr", "d", application);
        if (!exact(container, "byii")) return null;
        Object component = field(loader, "byii", "a", container);
        if (!exact(component, "jqj")) return null;
        Object provider = field(loader, "jqj", "aG", component);
        if (!exact(provider, "byja")) return null;
        Object manager = field(loader, "byja", "c", provider);
        if (!exact(manager, "bcpt")) return null; // Includes Dagger's uninitialized sentinel.
        Object executor = field(loader, "bcpt", "d", manager);
        if (!(executor instanceof Executor)) return null;
        return new Cached(loader, container, component, provider, manager, (Executor) executor);
    }

    private static final class Cached {
        final ClassLoader loader;
        final Object container, component, provider, manager;
        final Executor executor;

        Cached(ClassLoader loader, Object container, Object component, Object provider, Object manager, Executor executor) {
            this.loader = loader; this.container = container; this.component = component;
            this.provider = provider; this.manager = manager; this.executor = executor;
        }

        boolean sameOwner(Cached other) {
            return container == other.container && component == other.component && provider == other.provider
                    && manager == other.manager && executor == other.executor;
        }

        Object off() throws Exception {
            int before = (Integer) field(loader, "bcpt", "c", manager);
            Object state = field(loader, "bcpt", "a", manager);
            if (before != 1 || !exact(state, "bcpd") || (Integer) field(loader, "bcpd", "c", state) != 1
                    || field(loader, "bcpd", "a", state) != null || field(loader, "bcpd", "b", state) != null) return null;
            if (field(loader, "bcpt", "a", manager) != state || (Integer) field(loader, "bcpt", "c", manager) != before)
                return null;
            return state;
        }
    }
}
