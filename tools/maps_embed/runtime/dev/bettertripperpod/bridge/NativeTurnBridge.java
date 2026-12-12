package dev.bettertripperpod.bridge;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import dev.bettertripperpod.host.PodHost;

/** Compiled, version-pinned Maps source. No location request or polling. */
public final class NativeTurnBridge {
    private static final String PROFILE = "11.129.0103";
    private static final Object LOCK = new Object();
    private static final String SESSION = UUID.randomUUID().toString();
    private static final ArrayDeque<String> PENDING = new ArrayDeque<>();
    private static final NativeIdleBootstrap IDLE = new NativeIdleBootstrap(LOCK, NativeTurnBridge::publishIdle);
    private static final NativePublisherDispatch DISPATCH = new NativePublisherDispatch(LOCK, SystemClock::elapsedRealtimeNanos,
        new NativePublisherDispatch.Observer() {
            @Override public void capture(Object state, long observed) { NativeTurnBridge.captureAt(state, observed); }
            @Override public void rejected(Throwable failure) { NativeTurnBridge.enqueueRejected(failure); }
        });
    private static Context context;
    private static Profile profile;
    private static Handler handler;
    private static HandlerThread worker;
    private static long sequence, callbacks, errors, dropped, coalesced, lastSentNanos;
    private static String lastKey;
    private static int lastMode = 1;
    private static boolean disabled, draining;

    private NativeTurnBridge() {}

    /** Replaces only e()'s execute invocation; the original executor and runnable are retained. */
    public static void dispatch(Executor executor, Runnable original, Object state) {
        DISPATCH.execute(executor, original, state);
    }

    private static void enqueueRejected(Throwable failure) {
        IDLE.beginNative(); // The failed attempt invalidates every pending idle request.
        errors++;
        lastKey = null;
        lastSentNanos = 0;
        lastMode = 0;
        if (context == null || disabled) return;
        callbacks++;
        try {
            JSONObject unavailable = new JSONObject().put("kind", "navigation").put("mode", 0).put("valid", false)
                .put("reason", "enqueue-rejected").put("current", JSONObject.NULL).put("following", JSONObject.NULL);
            send(unavailable, SystemClock.elapsedRealtimeNanos());
        } catch (Exception | LinkageError unavailable) {
            Log.e("RootlessTurnBridge", "Enqueue withdrawal failed: " + unavailable.getClass().getSimpleName());
        }
    }

    private static void addDropped(int count) {
        dropped = dropped > Long.MAX_VALUE - count ? Long.MAX_VALUE : dropped + count;
    }

    /** A real cached OFF state may seed availability; cached navigation is never republished. */
    public static void requestIdle() {
        Context app;
        synchronized (LOCK) {
            if (context == null || disabled) return;
            app = context;
        }
        IDLE.request(app, app.getClassLoader());
    }

    private static void publishIdle(Object state) throws Exception {
        if (context == null || disabled) throw new IllegalStateException("Native source unavailable");
        if (profile == null) profile = new Profile(context.getClassLoader());
        JSONObject event = profile.read(state);
        if (event.getInt("mode") != 1) throw new IllegalStateException("Idle state changed");
        event.put("observation", "authoritative-idle-read");
        lastMode = 1;
        send(event, SystemClock.elapsedRealtimeNanos());
        if (event.getInt("mode") != 1) throw new IllegalStateException("Idle delivery overflowed");
    }

    /** Injected into Maps Application.onCreate, after Android has attached Context. */
    public static void init(Context value) {
        synchronized (LOCK) {
            try {
                Context app = value.getApplicationContext();
                context = app == null ? value : app;
                if (!context.getPackageName().equals(android.app.Application.getProcessName())) {
                    disabled = true;
                    return;
                }
                android.content.pm.PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
                if (!PROFILE.equals(info.versionName) || info.getLongVersionCode() != 1067529190L) {
                    disabled = true;
                    Log.e("RootlessTurnBridge", "Unsupported Maps version; turn bridge disabled");
                }
                if (!disabled) PodHost.install(context);
            } catch (Exception | LinkageError error) {
                disabled = true;
                Log.e("RootlessTurnBridge", "Application initialization unavailable");
            }
        }
    }

    /** Called under the same lock as original executor submission; observation age stays original. */
    public static void capture(Object state) {
        captureAt(state, SystemClock.elapsedRealtimeNanos());
    }

    private static void captureAt(Object state, long observed) {
        synchronized (LOCK) {
            boolean previouslyIdle = IDLE.beginNative();
            if (context == null || disabled || !PodHost.isInterested()) return;
            callbacks++;
            try {
                if (profile == null) profile = new Profile(context.getClassLoader());
                JSONObject event = profile.read(state);
                int mode = event.getInt("mode");
                // Eligibility and both steps are copied before dispatching off-thread.
                // Exclude jitter-only location diagnostics from duplicate comparison.
                JSONObject comparable = new JSONObject(event.toString());
                comparable.remove("location");
                String key = comparable.toString();
                if (key.equals(lastKey) && observed - lastSentNanos < 1_000_000_000L) {
                    coalesced++;
                    IDLE.finishNative(mode == 1 && previouslyIdle);
                    return;
                }
                lastKey = key;
                lastSentNanos = observed;
                lastMode = mode;
                send(event, observed);
                // send can replace an overflowing queue with mode0; do not undo that loss.
                IDLE.finishNative(event.getInt("mode") == 1);
            } catch (Exception | LinkageError error) {
                errors++;
                // A withdrawal separates two observations even if the next
                // usable cue matches the one before this extraction failure.
                lastKey = null;
                lastSentNanos = 0;
                lastMode = 0;
                if (errors == 1) Log.e("RootlessTurnBridge", "Snapshot capture failed: " + error.getClass().getSimpleName());
                // Withdraw immediately rather than leaving the last turn in use.
                try {
                    JSONObject unavailable = new JSONObject();
                    unavailable.put("kind", "navigation").put("mode", 0).put("valid", false)
                        .put("reason", "capture-error").put("current", JSONObject.NULL).put("following", JSONObject.NULL);
                    send(unavailable, observed);
                } catch (Exception ignored) { /* Receiver freshness expiry is the fallback. */ }
            }
        }
    }

    private static void send(JSONObject event, long observed) throws Exception {
        event.put("schema", 1).put("profile", PROFILE).put("sourceSession", SESSION)
            .put("sequence", ++sequence).put("sourceElapsedRealtimeNanos", observed)
            .put("capturedElapsedRealtimeNanos", SystemClock.elapsedRealtimeNanos())
            .put("callbacks", callbacks).put("errors", errors).put("dropped", dropped).put("coalesced", coalesced);
        if (PENDING.size() >= 64) {
            // A delivery backlog is unusable; replace the whole queue with a withdrawal.
            addDropped(PENDING.size());
            PENDING.clear();
            event.put("valid", false).put("mode", 0).put("reason", "delivery-overflow")
                .put("current", JSONObject.NULL).put("following", JSONObject.NULL).put("dropped", dropped);
            lastKey = null;
            lastSentNanos = 0;
            lastMode = 0;
        }
        PENDING.addLast(event.toString());
        if (handler == null) {
            worker = new HandlerThread("PodTurnDelivery", Process.THREAD_PRIORITY_BACKGROUND);
            worker.start();
            handler = new Handler(worker.getLooper());
        }
        if (!draining) {
            draining = true;
            handler.post(NativeTurnBridge::drain);
        }
    }

    private static void drain() {
        while (true) {
            final String snapshot;
            synchronized (LOCK) {
                snapshot = PENDING.pollFirst();
                if (snapshot == null) {
                    draining = false;
                    if (lastMode == 1 && worker != null) {
                        worker.quitSafely();
                        worker = null;
                        handler = null;
                    }
                    return;
                }
            }
            try {
                PodHost.publish(snapshot, SystemClock.elapsedRealtimeNanos());
            } catch (Exception | LinkageError error) {
                synchronized (LOCK) { errors++; }
                // No retry timer or wake lock. The consumer expires original data.
            }
        }
    }

    private static final class Profile {
        final Map<String, Field> fields = new HashMap<>();
        final Map<String, Method> methods = new HashMap<>();
        final Class<?> stateType;
        final Method mapStep;
        final Method guidanceSuppressed;
        private Object route;
        private long routeGeneration;

        Profile(ClassLoader loader) throws Exception {
            stateType = Class.forName("bcpd", false, loader);
            mapStep = Class.forName("rmn", false, loader).getDeclaredMethod("g", Class.forName("rpw", false, loader));
            mapStep.setAccessible(true);
            guidanceSuppressed = Class.forName("bdmr", false, loader).getDeclaredMethod("b", Class.forName("bdei", false, loader));
            guidanceSuppressed.setAccessible(true);
        }

        Object field(Object object, String name) throws Exception {
            String key = object.getClass().getName() + "#" + name;
            Field value = fields.get(key);
            if (value == null) {
                Class<?> owner = object.getClass();
                while (owner != null) {
                    try { value = owner.getDeclaredField(name); break; }
                    catch (NoSuchFieldException missing) { owner = owner.getSuperclass(); }
                }
                if (value == null) throw new NoSuchFieldException(key);
                value.setAccessible(true);
                fields.put(key, value);
            }
            return value.get(object);
        }

        Object call(Object object, String name) throws Exception {
            String key = object.getClass().getName() + "#" + name;
            Method value = methods.get(key);
            if (value == null) {
                Class<?> owner = object.getClass();
                while (owner != null) {
                    try { value = owner.getDeclaredMethod(name); break; }
                    catch (NoSuchMethodException missing) { owner = owner.getSuperclass(); }
                }
                if (value == null) throw new NoSuchMethodException(key);
                value.setAccessible(true);
                methods.put(key, value);
            }
            return value.invoke(object);
        }

        boolean flag(Object object, String name) throws Exception { return (Boolean) field(object, name); }

        JSONObject step(Object value) throws Exception {
            if (value == null) return null;
            Object mapped = mapStep.invoke(null, value);
            Object drivingSide = field(value, "I");
            return new JSONObject().put("index", field(value, "i"))
                .put("drawable", context.getResources().getResourceEntryName((Integer) field(mapped, "d")))
                .put("mirrored", field(mapped, "c")).put("type", String.valueOf(field(value, "d")))
                .put("side", String.valueOf(field(value, "e"))).put("subtype", String.valueOf(field(value, "f")))
                .put("roundaboutExit", field(value, "h")).put("roundaboutTurnAngle", field(value, "g"))
                .put("drivingSide", drivingSide == null ? JSONObject.NULL : String.valueOf(drivingSide))
                .put("metersFromPrevious", field(value, "l"));
        }

        /** Copy only bounded motion from the native location; never request GPS or retain coordinates. */
        JSONObject motion(Object value) throws Exception {
            if (value == null || !value.getClass().getName().equals("wjo")) return null;
            Object raw = field(value, "j");
            // Maps' wjn.w explicitly prohibits nested raw locations. Prefer the
            // original fix over a snapped/normalized location with a newer clock.
            if (raw != null) value = raw;
            if (!value.getClass().getName().equals("wjo") || field(value, "j") != null) return null;
            String provider = String.valueOf(field(value, "a"));
            if (!provider.equals("gps") && !provider.equals("fused")) return null;
            if (!(Boolean) call(value, "z") || !(Boolean) call(value, "A") || !(Boolean) call(value, "t")) return null;
            double speed = ((Number) field(value, "f")).doubleValue();
            double speedAccuracy = ((Number) call(value, "k")).doubleValue();
            double horizontalAccuracy = ((Number) field(value, "d")).doubleValue();
            long observed = ((Number) field(value, "g")).longValue();
            if (!Double.isFinite(speed) || speed < 0 || speed > 55 ||
                !Double.isFinite(speedAccuracy) || speedAccuracy < 0 || speedAccuracy > 2 ||
                !Double.isFinite(horizontalAccuracy) || horizontalAccuracy <= 0 || horizontalAccuracy > 25 || observed <= 0) return null;
            return new JSONObject().put("speedMetersPerSecond", speed)
                .put("speedAccuracyMetersPerSecond", speedAccuracy).put("observedElapsedRealtimeNanos", observed);
        }

        JSONObject read(Object state) throws Exception {
            if (!stateType.isInstance(state)) throw new IllegalArgumentException("Unexpected state class");
            int mode = (Integer) field(state, "c");
            JSONObject event = new JSONObject().put("kind", "navigation").put("mode", mode).put("valid", false)
                .put("current", JSONObject.NULL).put("following", JSONObject.NULL);
            if (mode != 2) {
                if (mode == 1) route = null;
                return event;
            }
            Object guided = field(state, "a");
            if (guided == null) return event.put("reason", "missing-guided-state");
            Object nav = call(guided, "d"), current = field(nav, "c"), currentRoute = field(nav, "b");
            if (currentRoute != route) { route = currentRoute; routeGeneration++; }
            NativeStepPair<JSONObject> pair = NativeStepPair.read(current, new NativeStepPair.Reader<JSONObject>() {
                @Override public JSONObject copy(Object value) throws Exception { return step(value); }
                @Override public Object following(Object value) throws Exception { return field(value, "R"); }
            });
            JSONObject first = pair.current, next = pair.following;
            boolean rerouting = flag(guided, "e"), requested = flag(guided, "f"), destination = flag(guided, "g");
            boolean gpsReady = flag(guided, "d"), onRoute = flag(nav, "l"), completed = flag(nav, "m");
            // Read the same predicate used by Maps' active turn card (bdli,
            // bdlp) and notification summary (bdfm). Raw rerouting can remain
            // true during a background route refresh with usable guidance.
            boolean visible = !(Boolean) guidanceSuppressed.invoke(null, guided);
            boolean pending = (!gpsReady && flag(currentRoute, "j")) || (!destination && current == null && !rerouting);
            double meters = ((Number) field(nav, "f")).doubleValue();
            event.put("rerouting", rerouting).put("newRouteRequested", requested).put("destinationReached", destination)
                .put("gpsReady", gpsReady).put("onRoute", onRoute).put("completed", completed)
                .put("nativeGuidanceVisible", visible)
                .put("routeId", System.identityHashCode(currentRoute)).put("routeGeneration", routeGeneration)
                .put("locationPending", pending).put("metersToCurrent", meters)
                .put("current", first == null ? JSONObject.NULL : first)
                // Preserve unreadable versus absent for the consumer's independent
                // following parser. This marker is deliberately not a usable step.
                .put("following", pair.followingUnreadable ? new JSONObject().put("unreadable", true)
                    : next == null ? JSONObject.NULL : next);
            // Optional location diagnostics must not invalidate a complete turn pair.
            try {
            Object location = field(guided, "a");
            if (location != null) {
                boolean hasAccuracy = (Boolean) call(location, "t");
                double accuracy = ((Number) field(location, "d")).doubleValue();
                event.put("location", new JSONObject().put("source", String.valueOf(field(location, "a")))
                    .put("accuracy", hasAccuracy && Double.isFinite(accuracy) ? accuracy : JSONObject.NULL).put("hasAccuracy", hasAccuracy)
                    .put("snappedOnRoad", call(location, "D"))
                    .put("ageMs", SystemClock.elapsedRealtime() - ((Number) call(location, "a")).longValue()));
            }
            } catch (Exception unavailable) { event.put("location", JSONObject.NULL); }
            // Motion is optional. Unlike jitter-only location diagnostics it is
            // part of duplicate identity, so a stop withdraws prediction promptly.
            try { event.put("motion", motion(field(guided, "a"))); }
            catch (Exception unavailable) { event.put("motion", JSONObject.NULL); }
            boolean valid = visible && !destination && !completed
                && Double.isFinite(meters) && meters >= 0 && first != null
                && !first.getString("drawable").equals("da_turn_unknown");
            return event.put("valid", valid);
        }
    }
}
