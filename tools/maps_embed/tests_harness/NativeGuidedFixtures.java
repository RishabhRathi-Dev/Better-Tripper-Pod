package dev.bettertripperpod.embeddedtest;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Detached actual Maps objects, exercising Profile.read; never publishes or mutates live state. */
final class NativeGuidedFixtures {
    private final ClassLoader maps, payload;
    private final Object guided, nav, profile, parser;
    private final JSONArray results = new JSONArray();
    private long sequence;

    private NativeGuidedFixtures(Context context, Object manager, ClassLoader payload) throws Exception {
        maps = context.getClassLoader(); this.payload = payload;
        Object state = get(manager, "a");
        require(((Number) get(state, "c")).intValue() == 2, "actual cached guided state required");
        guided = get(state, "a"); nav = call(guided, "d");
        profile = construct(maps.loadClass("dev.bettertripperpod.bridge.NativeTurnBridge$Profile"), maps);
        parser = get(payload.loadClass("dev.bettertripperpod.maps.EmbeddedMapsSnapshotParser"), "INSTANCE");
    }

    static JSONArray run(Context context, Object manager, ClassLoader payload) throws Exception {
        NativeGuidedFixtures test = new NativeGuidedFixtures(context, manager, payload);
        test.run(); return test.results;
    }

    /** Detached real Maps location objects; no route, GPS registration or native publication. */
    static JSONArray runMotion(Context context) throws Exception {
        ClassLoader maps = context.getClassLoader();
        Object profile = construct(maps.loadClass("dev.bettertripperpod.bridge.NativeTurnBridge$Profile"), maps);
        Class<?> adapter = maps.loadClass("xmd"), locationType = maps.loadClass("wjo");
        android.location.Location location = new android.location.Location("gps");
        location.setLatitude(0); location.setLongitude(0); location.setAccuracy(5f);
        location.setSpeed(15f); location.setSpeedAccuracyMetersPerSecond(0.5f);
        location.setElapsedRealtimeNanos(100_000_000L); location.setTime(1_000L);
        Object nativeLocation = call(adapter, "X", location);
        JSONObject motion = (JSONObject) call(profile, "motion", nativeLocation);
        require(motion != null && motion.getDouble("speedMetersPerSecond") == 15 &&
            motion.getDouble("speedAccuracyMetersPerSecond") == 0.5 &&
            motion.getLong("observedElapsedRealtimeNanos") == 100_000_000L, "native speed units and timestamp preserved");
        require(motion.length() == 3 && !motion.has("latitude") && !motion.has("longitude"), "motion contains no coordinates");

        Object normalized = call(locationType, "o", nativeLocation);
        set(normalized, "k", 900_000_000L); call(normalized, "w", nativeLocation);
        JSONObject raw = (JSONObject) call(profile, "motion", call(normalized, "b"));
        require(raw.getLong("observedElapsedRealtimeNanos") == 100_000_000L, "raw fix age survives normalized timestamp");
        android.location.Location stopped = new android.location.Location(location); stopped.setSpeed(0f);
        require(((JSONObject) call(profile, "motion", call(adapter, "X", stopped))).getDouble("speedMetersPerSecond") == 0,
            "native zero speed is retained to cancel prediction");
        android.location.Location[] invalid = new android.location.Location[7];
        for (int i = 0; i < invalid.length; i++) invalid[i] = new android.location.Location(location);
        invalid[0].removeSpeed(); invalid[1].removeSpeedAccuracy(); invalid[2].removeAccuracy();
        invalid[3].setSpeedAccuracyMetersPerSecond(3f); invalid[4].setAccuracy(26f);
        invalid[5].setSpeed(56f); invalid[6].setProvider("network");
        for (android.location.Location input : invalid)
            require(call(profile, "motion", call(adapter, "X", input)) == null, "unreliable native speed omitted");
        require(call(profile, "motion", (Object) null) == null, "missing location has no motion");
        JSONArray result = new JSONArray();
        for (String name : new String[]{"native speed and accuracy units", "original fix timestamp", "no coordinates",
            "raw fix preferred over normalized age", "zero speed cancels prediction", "missing speed rejected",
            "missing speed accuracy rejected", "missing position accuracy rejected", "inaccurate speed rejected",
            "inaccurate fix rejected", "excessive speed rejected", "network-only location rejected", "missing location rejected"})
            result.put(new JSONObject().put("name", name).put("success", true));
        return result;
    }

    private void run() throws Exception {
        Object originalNav = call(guided, "d"), originalCurrent = get(originalNav, "c");
        // These are actual native step builders. Native rmn.g supplies artwork,
        // mirror and enums; the test never authors a step JSON object.
        Object destination = step("30", "3", "0", 11, null);
        Object current = step("3", "2", "2", 10, destination);
        Object departure = step("1", "3", "0", 10, destination);
        verify("native departure gets forward Pod glyph", departure, false, false, false, false, false, true, 120, true, true);
        verify("departure still rejects missing native distance", departure, true, false, false, false, false, true, -1, true, false);
        verify("ordinary turn with nullable drive metadata", current, true, false, false, false, false, true, 120, true, true);
        verify("on-route background rerouting keeps native banner", current, true, true, false, false, false, true, 120, true, true);
        verify("off-route flag alone keeps native banner", current, false, false, false, false, false, true, 120, true, true);
        verify("off-route reroute suppresses native banner", current, false, true, false, false, false, true, 120, false, false);
        verify("new route requested suppresses native banner", current, true, false, true, false, false, true, 120, false, false);
        verify("missing current waits for location", null, true, false, false, false, false, true, 120, false, false);
        verify("negative native meters never become fabricated zero", current, true, false, false, false, false, true, -1, true, false);
        verify("completion withdraws despite native banner predicate", current, true, false, false, false, true, true, 120, true, false);
        verify("destination reached withdraws despite native banner predicate", current, true, false, false, true, false, true, 120, true, false);
        verify("destination step accepts null drive metadata", destination, true, false, false, false, false, true, 0, true, true);
        boolean routeNeedsGps = (Boolean) get(get(nav, "b"), "j");
        verify("GPS gate follows selected native route flag", current, true, false, false, false, false, false, 120, !routeNeedsGps, !routeNeedsGps);
        require(call(guided, "d") == originalNav && get(originalNav, "c") == originalCurrent,
            "live guided graph was not changed");
        results.put(new JSONObject().put("name", "live guided graph unchanged").put("success", true));
    }

    private Object step(String type, String side, String subtype, int index, Object following) throws Exception {
        Object builder = call(maps.loadClass("rpw"), "b");
        set(builder, "a", nativeEnum("bnjf", type)); set(builder, "b", nativeEnum("bsyo", side));
        set(builder, "c", nativeEnum("bsyp", subtype)); set(builder, "g", index);
        set(builder, "v", null); set(builder, "K", following);
        return call(builder, "a");
    }

    private Object nativeEnum(String name, String serialized) throws Exception {
        for (Object value : maps.loadClass(name).getEnumConstants()) if (serialized.equals(value.toString())) return value;
        throw new IllegalStateException(name + " lacks serialized value " + serialized);
    }

    private void verify(String name, Object current, boolean onRoute, boolean rerouting, boolean requested,
        boolean destination, boolean completed, boolean gps, int meters, boolean visible, boolean usable) throws Exception {
        Object navBuilder = construct(maps.loadClass("bctb"), nav);
        set(navBuilder, "b", current); set(navBuilder, "k", onRoute); set(navBuilder, "l", completed); set(navBuilder, "e", meters);
        Object replacementNav = call(navBuilder, "a");
        Object originalInternal = get(guided, "j");
        Object routeSet = get(originalInternal, "a"), states = get(originalInternal, "b");
        Object copiedStates = Array.newInstance(maps.loadClass("bctc"), Array.getLength(states));
        System.arraycopy(states, 0, copiedStates, 0, Array.getLength(states));
        Array.set(copiedStates, ((Number) get(routeSet, "b")).intValue(), replacementNav);
        Object internalBuilder = construct(maps.loadClass("bdel"));
        set(internalBuilder, "a", routeSet); set(internalBuilder, "b", copiedStates);
        set(internalBuilder, "c", get(originalInternal, "e")); set(internalBuilder, "d", get(originalInternal, "d"));
        set(internalBuilder, "e", get(originalInternal, "c"));
        Object internal = construct(maps.loadClass("bdem"), internalBuilder);
        Object guidedBuilder = construct(maps.loadClass("bdeh"));
        for (String key : new String[]{"a", "b", "c"}) set(guidedBuilder, key, get(guided, key));
        set(guidedBuilder, "d", gps); set(guidedBuilder, "e", get(guided, "i"));
        set(guidedBuilder, "f", rerouting); set(guidedBuilder, "g", requested);
        set(guidedBuilder, "h", destination); set(guidedBuilder, "i", get(guided, "h")); set(guidedBuilder, "j", internal);
        Object nativeGuided = call(guidedBuilder, "b");
        Object aggregate = call(maps.loadClass("bcpd"), "a", 2, nativeGuided, null);
        boolean nativeVisible = !(Boolean) call(maps.loadClass("bdmr"), "b", nativeGuided);
        boolean nativePending = (Boolean) call(maps.loadClass("bdmr"), "c", nativeGuided);
        JSONObject extracted = (JSONObject) call(profile, "read", aggregate);
        require(nativeVisible == visible && extracted.getBoolean("nativeGuidanceVisible") == nativeVisible, name + ": actual bdmr banner parity");
        require(extracted.getBoolean("locationPending") == nativePending, name + ": actual bdmr location parity");
        require(extracted.getBoolean("rerouting") == rerouting && extracted.getBoolean("onRoute") == onRoute
            && extracted.getInt("metersToCurrent") == meters, name + ": raw diagnostics retained");
        require(extracted.getBoolean("valid") == usable, name + ": producer availability");
        if (current != null) {
            require(extracted.getJSONObject("current").has("drivingSide") && extracted.getJSONObject("current").isNull("drivingSide"), name + ": JSON null drive metadata");
            Object mapped = call(maps.loadClass("rmn"), "g", current);
            require(extracted.getJSONObject("current").getBoolean("mirrored") == (Boolean) get(mapped, "c"), name + ": native artwork mirror");
        }
        JSONObject wire = new JSONObject(extracted.toString()).put("schema", 1).put("profile", "11.129.0103")
            .put("sourceSession", "native-object-fixture").put("sequence", ++sequence).put("sourceElapsedRealtimeNanos", 100_000_000L);
        Object publication = call(parser, "parse", wire.toString());
        require(publication != null, name + ": actual extraction parses");
        Object source = newSource();
        call(source, "accept", publication, 100L, 100L, 100_000_000L); call(source, "attach", 100L);
        Object state = call(source, "getState"), guidance = call(state, "getGuidance"), following = call(source, "getFollowing");
        require((guidance != null) == usable, name + ": production consumer availability");
        boolean expectedIdle = (completed || destination) && !rerouting && !requested;
        require((Boolean) call(source, "getIdleCompassAllowed") == expectedIdle,
            name + ": accepted native terminal enables idle Compass without OFF");
        if (usable) {
            String type = String.valueOf(get(current, "d"));
            String expected = "30".equals(type) ? "DESTINATION" : "1".equals(type) ? "STRAIGHT" : "RIGHT";
            require(expected.equals(String.valueOf(call(guidance, "getManeuver"))), name + ": consumer direction");
            require((following != null) == (get(current, "R") != null), name + ": following independent and present when supplied");
            if (following != null) require("DESTINATION".equals(String.valueOf(call(following, "getManeuver"))), name + ": following nullable drive metadata accepted");
        } else require(following == null, name + ": no orphan following");
        results.put(new JSONObject().put("name", name).put("success", true).put("nativeBannerVisible", nativeVisible)
            .put("consumerHasGuidance", guidance != null).put("extracted", extracted));
        call(source, "stop");
    }

    private Object newSource() throws Exception {
        Class<?> function = payload.loadClass("kotlin.jvm.functions.Function1");
        Object approved = Proxy.newProxyInstance(payload, new Class<?>[]{function}, (proxy, method, args) -> {
            if (method.getName().equals("invoke")) return call(args[0], "getSuggestedManeuver");
            if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
            if (method.getName().equals("equals")) return proxy == args[0];
            return "detached native-object recognizer";
        });
        return construct(payload.loadClass("dev.bettertripperpod.maps.EmbeddedMapsSource"), approved, 30_000L);
    }

    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
    private static Field field(Object target, String name) throws Exception {
        Class<?> owner = target instanceof Class ? (Class<?>) target : target.getClass();
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            try { Field value = type.getDeclaredField(name); value.setAccessible(true); return value; }
            catch (NoSuchFieldException missing) { }
        }
        throw new NoSuchFieldException(owner.getName() + "." + name);
    }
    private static Object get(Object target, String name) throws Exception { return field(target, name).get(target instanceof Class ? null : target); }
    private static void set(Object target, String name, Object value) throws Exception { field(target, name).set(target, value); }
    private static boolean matches(Class<?>[] types, Object[] args) {
        if (types.length != args.length) return false;
        for (int i = 0; i < types.length; i++) {
            Class<?> type = types[i] == long.class ? Long.class : types[i] == int.class ? Integer.class : types[i] == boolean.class ? Boolean.class : types[i];
            if (args[i] != null && !type.isInstance(args[i])) return false;
        }
        return true;
    }
    private static Object construct(Class<?> type, Object... args) throws Exception {
        for (Constructor<?> constructor : type.getDeclaredConstructors()) if (matches(constructor.getParameterTypes(), args)) {
            constructor.setAccessible(true); return constructor.newInstance(args);
        }
        throw new NoSuchMethodException(type.getName() + " constructor");
    }
    private static Object call(Object target, String name, Object... args) throws Exception {
        Class<?> owner = target instanceof Class ? (Class<?>) target : target.getClass();
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) for (Method method : type.getDeclaredMethods()) {
            if ((method.getName().equals(name) || method.getName().startsWith(name + "$")) && matches(method.getParameterTypes(), args)) {
                method.setAccessible(true); return method.invoke(target instanceof Class ? null : target, args);
            }
        }
        throw new NoSuchMethodException(owner.getName() + "." + name);
    }
}
