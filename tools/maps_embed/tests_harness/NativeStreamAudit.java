package dev.bettertripperpod.embeddedtest;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/** Real Maps route observation. Never manufactures or publishes a guidance event. */
public final class NativeStreamAudit {
    private static final String PREFIX = "dev.bettertripperpod.";
    static final String DESTINATION = "37.750119,-122.506297";

    public static JSONObject run(Instrumentation test, Context target, Bundle args) throws Exception {
        int seconds = Integer.parseInt(args.getString("seconds", "120"));
        if (seconds < 10 || seconds > 600) throw new IllegalArgumentException("seconds must be 10..600");
        boolean nextTrip = "next".equals(args.getString("attach"));
        boolean attach = nextTrip || "true".equals(args.getString("attach"));
        Class<?> host = Class.forName(PREFIX + "host.PodHost", false, target.getClassLoader());
        Object lock = field(host, "SOURCE_LOCK");
        JSONArray samples = new JSONArray();
        Set<String> currentSteps = new HashSet<>(), followingSteps = new HashSet<>();
        final Object[] attachment = {null};
        if (attach) onMain(test, () -> {
            ClassLoader loader = (ClassLoader) invoke(host, "loader");
            attachment[0] = field(loader.loadClass(PREFIX + "maps.MapsAttachment"), "INSTANCE");
            return null;
        });
        if (!nextTrip) onMain(test, () -> {
            target.startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("google.navigation:q=" + DESTINATION + "&mode=d"))
                .setPackage(target.getPackageName()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return null;
        });
        boolean attached = false, fixturesRun = false;
        int guidedSamples = 0;
        long start = SystemClock.elapsedRealtime(), lastSequence = -1;
        Bundle started = new Bundle(); started.putString("native_stream", "READY: public Sunset route, real native publications only");
        test.sendStatus(0, started);
        try {
            while (SystemClock.elapsedRealtime() - start < seconds * 1000L) {
                String raw;
                long received;
                synchronized (lock) { raw = (String) field(host, "latest"); received = (Long) field(host, "latestReceived"); }
                if (raw != null) {
                    JSONObject wire = new JSONObject(raw);
                    long seq = wire.optLong("sequence", -1);
                    if (seq != lastSequence) {
                        lastSequence = seq;
                        if (wire.optInt("mode") == 2) guidedSamples++;
                        if (attach && !nextTrip && !attached && wire.optInt("mode") == 2) {
                            onMain(test, () -> invoke(attachment[0], "attachEmbeddedTrip"));
                        }
                        if (!fixturesRun && "true".equals(args.getString("nativeFixtures", "false")) && wire.optInt("mode") == 2) {
                            Object manager = onMain(test, () -> cachedManager(target));
                            if (manager != null) {
                                Method fixture = test.getClass().getDeclaredMethod("exerciseNativeGuidedFixtures", Object.class);
                                fixture.setAccessible(true); fixture.invoke(test, manager); fixturesRun = true;
                            }
                        }
                        JSONObject sample = new JSONObject().put("sampleElapsedMillis", SystemClock.elapsedRealtime())
                            .put("receivedNanos", received).put("wire", wire);
                        if (attach) {
                            JSONObject state = (JSONObject) onMain(test, () -> consumer(attachment[0]));
                            attached |= !state.isNull("generation");
                            sample.put("consumer", state);
                        }
                        samples.put(sample);
                        remember(currentSteps, wire.optJSONObject("current"));
                        remember(followingSteps, wire.optJSONObject("following"));
                        Bundle status = new Bundle(); status.putString("native_stream_sample", sample.toString()); test.sendStatus(0, status);
                    }
                }
                SystemClock.sleep(200);
            }
        } finally {
            if (attachment[0] != null) onMain(test, () -> invoke(attachment[0], "stop"));
        }
        if (guidedSamples < 2) throw new IllegalStateException("No sustained live navigation observed");
        if (attach && !attached) throw new IllegalStateException("No trip attached to the native stream");
        if ("true".equals(args.getString("nativeFixtures", "false")) && !fixturesRun)
            throw new IllegalStateException("Requested native graph fixtures did not run");
        return new JSONObject().put("kind", "real-native-publications-with-public-emulator-GPS")
            .put("synthetic_publications", 0).put("hardware_commands", 0).put("attached", attached)
            .put("durationMillis", SystemClock.elapsedRealtime() - start).put("uniqueCurrentSteps", currentSteps.size())
            .put("uniqueFollowingSteps", followingSteps.size()).put("nativeFixturesRun", fixturesRun)
            .put("sampleCount", samples.length()).put("guidedSamples", guidedSamples)
            .put("sampleStorage", "native_stream_sample instrumentation status lines in the transcript");
    }

    private static void remember(Set<String> values, JSONObject step) {
        if (step != null && step.has("index")) values.add(step.optInt("index") + ":" + step.optString("drawable") + ":" + step.optString("side"));
    }

    private static JSONObject consumer(Object attachment) throws Exception {
        Object runtime = field(attachment.getClass().getClassLoader().loadClass(PREFIX + "maps.EmbeddedMapsRuntime"), "INSTANCE");
        Object latest = invoke(invoke(runtime, "getSource"), "getLatest");
        Object state = invoke(invoke(attachment, "getState"), "getValue");
        Object guidance = invoke(state, "getGuidance");
        Object following = invoke(invoke(attachment, "getFollowing"), "getValue");
        return new JSONObject().put("phase", String.valueOf(invoke(state, "getPhase")))
            .put("sourceSequence", latest == null ? JSONObject.NULL : invoke(latest, "getSequence"))
            .put("reason", String.valueOf(invoke(state, "getUnavailableReason")))
            .put("generation", nullable(invoke(state, "getGeneration")))
            .put("deadlineMillis", nullable(invoke(state, "getDeadlineMillis")))
            .put("current", guidance == null ? JSONObject.NULL : String.valueOf(invoke(guidance, "getManeuver")))
            .put("meters", guidance == null ? JSONObject.NULL : invoke(guidance, "getDistanceMeters"))
            .put("following", following == null ? JSONObject.NULL : String.valueOf(invoke(following, "getManeuver")));
    }

    private static Object cachedManager(Context context) throws Exception {
        Object value = context.getApplicationContext();
        for (String name : new String[]{"d", "a", "aG", "c"}) {
            if (value == null) return null;
            value = field(value, name);
        }
        return value;
    }

    private static Object nullable(Object value) { return value == null ? JSONObject.NULL : value; }

    private interface Work { Object run() throws Exception; }
    private static Object onMain(Instrumentation test, Work work) throws Exception {
        Object[] value = new Object[1]; Exception[] error = new Exception[1];
        test.runOnMainSync(() -> { try { value[0] = work.run(); } catch (Exception failure) { error[0] = failure; } });
        if (error[0] != null) throw error[0];
        return value[0];
    }
    private static Object field(Object value, String name) throws Exception {
        Class<?> owner = value instanceof Class ? (Class<?>) value : value.getClass();
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            try { Field result = type.getDeclaredField(name); result.setAccessible(true); return result.get(value instanceof Class ? null : value); }
            catch (NoSuchFieldException missing) { }
        }
        throw new NoSuchFieldException(owner.getName() + "." + name);
    }
    private static Object invoke(Object value, String name, Object... args) throws Exception {
        Class<?> owner = value instanceof Class ? (Class<?>) value : value.getClass();
        for (Method method : owner.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterTypes().length == args.length) {
                method.setAccessible(true); return method.invoke(value instanceof Class ? null : value, args);
            }
        }
        throw new NoSuchMethodException(owner.getName() + "." + name);
    }
}
