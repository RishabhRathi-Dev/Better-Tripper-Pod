package dev.bettertripperpod.embeddedtest;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.PowerManager;
import android.os.ParcelFileDescriptor;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.IdentityHashMap;
import java.util.ArrayDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Separate lab instrumentation: no production test receiver, no network or hardware commands. */
public final class EmbeddedAcceptance extends Instrumentation {
    private static final String TARGET = "app.bettertripper.android.apps.maps";
    private static final String PREFIX = "dev.bettertripperpod.";
    private static final String[] ACTIVITIES = {"MainActivity", "AppearanceActivity", "MapsSettingsActivity",
        "RouteTestActivity", "PodSessionPreviewActivity", "MapsProbeActivity", "PodDisplayPreviewActivity",
        "PodHardwareActivity", "PodConnectionLogActivity", "PodBenchActivity"};
    private final JSONArray assertions = new JSONArray();
    private final List<Activity> opened = new ArrayList<>();
    private final IdentityHashMap<Activity, Boolean> restoredActivities = new IdentityHashMap<>();
    private Context target;
    private ClassLoader payload;
    private Class<?> host;
    private Object runtime;
    private Object attachment;
    private Object source;
    private final String session = "instrumentation-" + UUID.randomUUID();
    private long sequence;
    private volatile String expectedActivity;
    private volatile Activity resumed;
    private volatile String lastResumedClass;
    private volatile CountDownLatch activityReady;
    private File mappingsFile;
    private File mappingsBackup;
    private byte[] originalMappings;
    private byte[] originalBackup;
    private boolean restoreMappings;
    private boolean uiOnly;
    private boolean calibrationOnly;
    private boolean nativeInspect;
    private boolean nativeOff;
    private boolean nativeDispatch;
    private boolean nativeStream;
    private boolean connectionStartup;
    private Bundle arguments;
    private JSONObject streamObservation;
    private JSONArray guidedFixtureObservations;
    private JSONArray motionFixtureObservations;
    private final JSONArray nativeSnapshots = new JSONArray();
    private final JSONArray idleObservations = new JSONArray();
    private final JSONArray settingsScrollAttempts = new JSONArray();
    private JSONObject dispatchObservation;
    private Object firstInspectedManager;
    private boolean screenChanged;
    private Context wrapped;
    private int passed;
    private JSONObject lastAccessibilityDiagnostic;
    private Object diagnostics;
    private java.util.concurrent.ExecutorService diagnosticsWorker;
    private android.content.SharedPreferences diagnosticsPreferences;
    private boolean restoreDiagnostics, originalRecordingKeyPresent, originalRecordingEnabled;
    private File diagnosticsFile, diagnosticsBackup, diagnosticsNew;
    private byte[] originalDiagnosticsFile, originalDiagnosticsBackup, originalDiagnosticsNew;
    private List<String> originalDiagnosticRows;
    private android.content.SharedPreferences startupPreferences;
    private java.util.Map<String, ?> originalStartupPreferences;
    private boolean restoreStartupPreferences;
    private android.content.SharedPreferences podAppearancePreferences, phoneAppearancePreferences;
    private java.util.Map<String, ?> originalPodAppearancePreferences, originalPhoneAppearancePreferences;
    private Object phoneAppearanceOwner, originalPhoneAppearanceCache, originalPhoneAppearanceState;
    private Field phoneAppearanceCache;
    private boolean restoreAppearancePreferences;


    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        String mode = args == null ? "full" : args.getString("mode", "full");
        if (!mode.equals("full") && !mode.equals("ui-only") && !mode.equals("calibration-ui-only") && !mode.equals("native-state-inspect") && !mode.equals("native-off-acceptance") && !mode.equals("native-dispatch-acceptance") && !mode.equals("native-stream-audit") && !mode.equals("connection-startup-acceptance")) throw new IllegalArgumentException("Unknown harness mode");
        arguments = args == null ? new Bundle() : new Bundle(args);
        nativeStream = mode.equals("native-stream-audit");
        connectionStartup = mode.equals("connection-startup-acceptance");
        calibrationOnly = mode.equals("calibration-ui-only");
        uiOnly = mode.equals("ui-only") || calibrationOnly;
        nativeOff = mode.equals("native-off-acceptance");
        nativeDispatch = mode.equals("native-dispatch-acceptance");
        nativeInspect = mode.equals("native-state-inspect") || nativeOff || nativeDispatch;
        start();
    }

    @Override public void onStart() {
        Throwable failure = null;
        try {
            target = getTargetContext();
            guard();
            if (connectionStartup) {
                exerciseConnectionStartup();
            } else if (nativeStream) {
                noHardware("before native stream");
                if ("next".equals(arguments.getString("attach"))) startNextTripPreview();
                streamObservation = NativeStreamAudit.run(this, target, arguments);
                noHardware("after native stream");
            } else if (nativeInspect) {
                exerciseNativeInspection();
            } else {
            if (!uiOnly) {
                mappingsFile = new File(target.getNoBackupFilesDir(), "embedded-pod-symbols.properties");
                mappingsBackup = new File(mappingsFile.getPath() + ".bak");
                originalMappings = read(mappingsFile); originalBackup = read(mappingsBackup);
            }
            host = Class.forName("dev.bettertripperpod.host.PodHost", true, target.getClassLoader());
            payload = (ClassLoader) main(() -> invoke(host, "loader"));
            wrapped = (Context) main(() -> invoke(host, "wrap", target));
            check("payload uses its own class loader", payload != target.getClassLoader());
            Class<?> facade = payload.loadClass(PREFIX + "integration.EmbeddedRuntime");
            check("production facade installed", bool(main(() -> invoke(facade, "isInterested"))));
            if (!uiOnly) {
                runtime = singleton("maps.EmbeddedMapsRuntime");
                attachment = singleton("maps.MapsAttachment");
                source = main(() -> invoke(runtime, "getSource"));
                check("production runtime installed", bool(main(() -> invoke(runtime, "getInstalled"))));
            }
            noHardware("initial");
            if (!uiOnly) {
                exerciseAutomaticAppearanceMigration();
                preserveRideDiagnostics();
                motionFixtureObservations = (JSONArray) main(() -> NativeGuidedFixtures.runMotion(target));
                for (int i = 0; i < motionFixtureObservations.length(); i++) {
                    JSONObject fixture = motionFixtureObservations.getJSONObject(i);
                    check("actual native motion: " + fixture.getString("name"), fixture.getBoolean("success"));
                }
                restoreMappings = true;
                check("test mappings reset reversibly", bool(main(() -> invoke(runtime, "reset"))));
                exerciseSource();
                main(() -> invoke(attachment, "stop"));
                // The readiness test leaves Main on top. Finish it so the later
                // component sweep observes a real launch/resume, not singleTop reuse.
                Activity initialMain = resumed;
                main(() -> { initialMain.finish(); return null; });
            }
            exerciseAssetsAndNativeLibrary();
            exerciseActivities();
            if (!calibrationOnly) exerciseIncomingShare();
            noHardware("after all activities");
            }
        } catch (Throwable error) {
            failure = unwrap(error);
            report("FAILED", failure.getClass().getName() + ": " + failure.getMessage(), false);
        } finally {
            try { cleanup(); }
            catch (Throwable error) {
                if (failure == null) failure = unwrap(error);
                report("cleanup", unwrap(error).toString(), false);
            }
        }
        Bundle result = new Bundle();
        JSONObject report = new JSONObject();
        try {
            report.put("schema", 1).put("mode", connectionStartup ? "connection-startup-acceptance" : nativeStream ? "native-stream-audit" : nativeDispatch ? "native-dispatch-acceptance" : nativeOff ? "native-off-acceptance" : nativeInspect ? "native-state-inspect" : uiOnly ? "ui-only" : "full")
                .put("evidence", connectionStartup ? "reversible boolean loader hint and real Maps activity lifecycle; no verified-Pod preference or Bluetooth reconnection proof" : nativeStream ? "public route intent and read-only native publications; optional detached actual-native-object fixtures labeled separately" : nativeDispatch ? "two synthetic no-op native OFF inputs through bcpt.b and compiled dispatch; not read-only or real navigation" : nativeInspect ? "read-only cached native manager fields; no synthetic publications or provider calls" : uiOnly ? "component recreation, resources, assets and native loading; not guidance validation" : "synthetic callbacks and component launches; not real Maps navigation")
                .put("package", TARGET).put("passed", passed).put("success", failure == null)
                .put("hardware_commands", 0).put("assertions", assertions);
            if (nativeSnapshots.length() > 0) report.put("native_cached_state", nativeSnapshots);
            if (nativeOff) report.put("authoritative_idle_observations", idleObservations);
            if (dispatchObservation != null) report.put("synthetic_native_dispatch", dispatchObservation);
            if (streamObservation != null) report.put("native_stream", streamObservation);
            if (guidedFixtureObservations != null) report.put("detached_native_guided_fixtures", guidedFixtureObservations);
            if (motionFixtureObservations != null) report.put("detached_native_motion_fixtures", motionFixtureObservations);
            if (settingsScrollAttempts.length() > 0) report.put("settings_scroll_attempts", settingsScrollAttempts);
            if (failure != null && lastAccessibilityDiagnostic != null) report.put("accessibility_failure_context", lastAccessibilityDiagnostic);
        } catch (Exception impossible) { throw new AssertionError(impossible); }
        result.putString("report", report.toString());
        result.putString("stream", "\nEMBEDDED_ACCEPTANCE " + (failure == null ? "PASS" : "FAIL") + " assertions=" + passed + "\n" + report + "\n");
        finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }

    private void guard() throws Exception {
        check("Google user emulator only", ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)) && "user".equals(Build.TYPE));
        check("pinned host package", TARGET.equals(target.getPackageName()));
        PackageInfo info = target.getPackageManager().getPackageInfo(TARGET, 0);
        check("pinned Maps version", info.getLongVersionCode() == 1067529190L && "11.129.0103".equals(info.versionName));
        check("Bluetooth connect permission denied", target.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED);
        check("Bluetooth scan permission denied", target.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED);
        check("starts with interactive screen", target.getSystemService(PowerManager.class).isInteractive());
    }

    /** Only the nonauthorizing loader hint is changed; no verified Pod record is manufactured. */
    private void exerciseConnectionStartup() throws Exception {
        noHardware("before cold connection startup");
        host = Class.forName("dev.bettertripperpod.host.PodHost", false, target.getClassLoader());
        check("connection startup begins before payload loading", main(() -> fieldValue(host, "payloadLoader")) == null);
        startupPreferences = target.getSharedPreferences("better-tripper-pod.connection-startup", Context.MODE_PRIVATE);
        originalStartupPreferences = new java.util.HashMap<>(startupPreferences.getAll());
        restoreStartupPreferences = true;

        check("cold-start hint disabled reversibly", startupPreferences.edit().putBoolean("foreground_enabled", false).commit());
        Activity optedOutMaps = launchMapsForStartup("opted-out Maps launch");
        check("opted-out Maps does not eagerly load Pod", main(() -> fieldValue(host, "payloadLoader")) == null);
        main(() -> { optedOutMaps.finish(); return null; });
        check("opted-out Maps activity finishes before enabled launch", waitOnMain(() -> optedOutMaps.isDestroyed()));
        check("opted-out session still leaves payload unloaded", main(() -> fieldValue(host, "payloadLoader")) == null);

        check("cold-start hint enabled reversibly", startupPreferences.edit().putBoolean("foreground_enabled", true).commit());
        Activity maps = launchMapsForStartup("opted-in Maps launch");
        payload = (ClassLoader) main(() -> fieldValue(host, "payloadLoader"));
        check("Maps resume loads Pod through saved boolean hint", payload != null && payload != target.getClassLoader());
        Class<?> facade = payload.loadClass(PREFIX + "integration.EmbeddedRuntime");
        check("Maps resume installs production facade without opening Pod", bool(main(() -> invoke(facade, "isInterested"))) &&
            "com.google.android.maps.MapsActivity".equals(lastResumedClass));
        Object visibility = singleton("ble.PodAppVisibility");
        Object appSession = main(() -> fieldValue(visibility, "session"));
        check("host resume reaches the exact Maps activity in payload visibility", bool(main(() -> fieldValue(appSession, "visible"))) &&
            bool(main(() -> ((java.util.Set<?>) fieldValue(appSession, "started")).contains(maps))));
        Class<?> service = payload.loadClass(PREFIX + "ble.PodHardwareService");
        Object automatic = main(() -> fieldValue(service, "automaticConnections"));
        Object companion = service.getField("Companion").get(null);
        check("new Maps opening is eligible for foreground preference", bool(main(() -> invoke(automatic, "mayStartForeground"))));
        noHardware("after enabled hint and native Maps resume");

        main(() -> invoke(companion, "stop", target));
        check("Stop suppresses this visible Maps session", !bool(main(() -> invoke(automatic, "mayStartForeground"))));
        check("Stop preserves the saved startup hint", startupPreferences.getBoolean("foreground_enabled", false));
        expectedActivity = "com.google.android.maps.MapsActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> { maps.recreate(); return null; });
        check("Maps recreation resumes through real lifecycle", activityReady.await(12, TimeUnit.SECONDS));
        Activity recreatedMaps = resumed;
        check("Maps recreation supplies a new activity", recreatedMaps != null && recreatedMaps != maps);
        check("same-session Maps recreation retains Stop suppression", !bool(main(() -> invoke(automatic, "mayStartForeground"))));
        check("recreated Maps is tracked by payload visibility", bool(main(() ->
            ((java.util.Set<?>) fieldValue(appSession, "started")).contains(recreatedMaps))));

        check("Maps task moves to background", bool(main(() -> recreatedMaps.moveTaskToBack(true))));
        check("real Maps stop ends the visible session", waitOnMain(() -> !bool(fieldValue(appSession, "visible"))));
        check("background alone does not clear Stop suppression", !bool(main(() -> invoke(automatic, "mayStartForeground"))));
        Activity reopenedMaps = launchMapsForStartup("next Maps opening");
        check("next real Maps opening restores foreground eligibility", bool(main(() -> invoke(automatic, "mayStartForeground"))));
        check("reopened Maps reaches payload visibility", bool(main(() -> fieldValue(appSession, "visible"))) &&
            bool(main(() -> ((java.util.Set<?>) fieldValue(appSession, "started")).contains(reopenedMaps))));
        check("startup hint persists across Stop and a new Maps session", startupPreferences.getBoolean("foreground_enabled", false));
        check("connection test keeps Bluetooth permissions denied",
            target.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED &&
            target.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED);
        noHardware("after complete startup-hint lifecycle");
    }

    private Activity launchMapsForStartup(String stage) throws Exception {
        expectedActivity = "com.google.android.maps.MapsActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> {
            target.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(TARGET, expectedActivity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return null;
        });
        check(stage + " resumes without a route or Pod launch", activityReady.await(12, TimeUnit.SECONDS));
        return resumed;
    }

    private boolean waitOnMain(Work condition) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 8_000;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (bool(main(condition))) return true;
            SystemClock.sleep(50);
        }
        return bool(main(condition));
    }

    private static Object fieldValue(Object owner, String name) throws Exception {
        Class<?> type = owner instanceof Class<?> ? (Class<?>) owner : owner.getClass();
        Field field = type.getDeclaredField(name); field.setAccessible(true);
        return field.get(owner instanceof Class<?> ? null : owner);
    }

    private void restoreStartupPreferences() throws Exception {
        android.content.SharedPreferences.Editor edit = startupPreferences.edit().clear();
        for (java.util.Map.Entry<String, ?> entry : originalStartupPreferences.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Integer) edit.putInt(key, (Integer) value);
            else if (value instanceof Long) edit.putLong(key, (Long) value);
            else if (value instanceof Float) edit.putFloat(key, (Float) value);
            else if (value instanceof java.util.Set) {
                java.util.Set<String> strings = new java.util.HashSet<>();
                for (Object item : (java.util.Set<?>) value) strings.add((String) item);
                edit.putStringSet(key, strings);
            } else throw new IllegalStateException("Unsupported original startup preference type");
        }
        check("all original startup preferences restored", edit.commit() && originalStartupPreferences.equals(startupPreferences.getAll()));
        noHardware("after startup preference restoration");
    }

    private void exerciseNativeInspection() throws Exception {
        noHardware("before native inspection");
        nativeSnapshots.put(main(() -> inspectCachedNative("application before Maps activity")));
        expectedActivity = "com.google.android.maps.MapsActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> {
            target.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(TARGET, expectedActivity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return null;
        });
        check("normal Maps activity resumed without navigation intent", activityReady.await(12, TimeUnit.SECONDS));
        Activity maps = resumed;
        nativeSnapshots.put(main(() -> inspectCachedNative("Maps resumed before Pod")));
        // A second bounded sample observes natural initialization only; it never
        // invokes a lazy provider, starts guidance, injects locations or dismisses UI.
        SystemClock.sleep(1500);
        nativeSnapshots.put(main(() -> inspectCachedNative("Maps settled before Pod")));
        host = Class.forName("dev.bettertripperpod.host.PodHost", false, target.getClassLoader());
        expectedActivity = PREFIX + "MainActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> invoke(host, "open", maps));
        check("existing Pod entry opens controls", activityReady.await(12, TimeUnit.SECONDS));
        nativeSnapshots.put(main(() -> inspectCachedNative("Pod resumed")));
        if (nativeOff) exerciseAuthoritativeIdle(resumed);
        if (nativeDispatch) exerciseNativeDispatch(resumed);
        noHardware("after native inspection");
    }

    void exerciseNativeGuidedFixtures(Object cachedManager) throws Exception {
        Class<?> podHost = Class.forName(PREFIX + "host.PodHost", false, target.getClassLoader());
        ClassLoader fixturePayload = (ClassLoader) main(() -> invoke(podHost, "loader"));
        guidedFixtureObservations = (JSONArray) main(() -> NativeGuidedFixtures.run(target, cachedManager, fixturePayload));
        for (int i = 0; i < guidedFixtureObservations.length(); i++)
            check("actual native extraction: " + guidedFixtureObservations.getJSONObject(i).getString("name"), true);
    }

    private void exerciseNativeDispatch(Activity controls) throws Exception {
        dispatchObservation = new JSONObject().put("input_kind", "exact cached OFF passed to existing bcpt.b from two callers").put("requested_inputs", 2);
        long readyUntil = SystemClock.elapsedRealtime() + 5_000;
        JSONObject initial;
        do {
            initial = (JSONObject) main(() -> idleSummary(controls));
            if (bootstrapSettled() && initial.optBoolean("source_available") && initial.optBoolean("idle_allowed")) break;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < readyUntil);
        check("native dispatch starts after settled authoritative idle", bootstrapSettled() && initial.optBoolean("installed") && initial.optBoolean("source_available") && initial.optBoolean("idle_allowed"));
        JSONObject nativeState = (JSONObject) main(() -> inspectCachedNative("before synthetic native OFF inputs"));
        nativeSnapshots.put(nativeState);
        check("native dispatch precondition is real consistent OFF", nativeState.optBoolean("available") && nativeState.optInt("mode") == 1 &&
            !nativeState.optBoolean("guided_present") && !nativeState.optBoolean("free_present") && nativeState.optBoolean("mode_consistent"));
        Object manager = firstInspectedManager;
        check("native dispatch uses exact cached manager class", manager != null && manager.getClass().getName().equals("bcpt"));
        Field current = manager.getClass().getDeclaredField("a"); current.setAccessible(true);
        Field managerMode = manager.getClass().getDeclaredField("c"); managerMode.setAccessible(true);
        Object off = current.get(manager);
        check("native dispatch uses existing OFF object", off != null && off.getClass().getName().equals("bcpd"));
        Field mode = off.getClass().getDeclaredField("c"); mode.setAccessible(true);
        Field guided = off.getClass().getDeclaredField("a"); guided.setAccessible(true);
        Field free = off.getClass().getDeclaredField("b"); free.setAccessible(true);
        check("OFF input has no guided or free navigation", mode.getInt(off) == 1 && guided.get(off) == null && free.get(off) == null && managerMode.getInt(manager) == 1);
        Field executorField = manager.getClass().getDeclaredField("d"); executorField.setAccessible(true);
        Object executorObject = executorField.get(manager);
        check("native manager retains an Executor", executorObject instanceof Executor);
        Executor executor = (Executor) executorObject;
        Method accept = manager.getClass().getDeclaredMethod("b", off.getClass()); accept.setAccessible(true);
        Class<?> bridge = Class.forName(PREFIX + "bridge.NativeTurnBridge", false, target.getClassLoader());
        check("compiled dispatch framework signature exists", bridge.getDeclaredMethod("dispatch", Executor.class, Runnable.class, Object.class).getReturnType() == void.class);
        // Exceed the native duplicate window without generating an observation.
        // A spontaneous callback here invalidates this controlled two-input fixture.
        long quietCallbacks = nativeCallbackCount();
        SystemClock.sleep(1_100);
        check("native OFF source is quiet before controlled dispatch", nativeCallbackCount() == quietCallbacks);
        JSONObject before = nativeCounters();
        JSONObject beforeSummary = (JSONObject) main(() -> idleSummary(controls));
        dispatchObservation.put("before", before).put("source_before", beforeSummary);
        CountDownLatch ready = new CountDownLatch(2), go = new CountDownLatch(1), returned = new CountDownLatch(2);
        Throwable[] callerFailures = new Throwable[2];
        Thread[] callers = new Thread[2];
        for (int i = 0; i < callers.length; i++) {
            final int caller = i;
            callers[i] = new Thread(() -> {
                try {
                    ready.countDown();
                    if (!go.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Caller start barrier timed out");
                    if (current.get(manager) != off || managerMode.getInt(manager) != 1 || mode.getInt(off) != 1 || guided.get(off) != null || free.get(off) != null)
                        throw new IllegalStateException("Native OFF precondition changed");
                    // Invoke Maps' existing input method only. It wraps OFF and
                    // runs the compiled e() execute-call replacement naturally.
                    accept.invoke(manager, off);
                } catch (Throwable error) { callerFailures[caller] = unwrap(error); }
                finally { returned.countDown(); }
            }, "PodNativeOffCaller-" + (i + 1));
            callers[i].setDaemon(true); callers[i].start();
        }
        try {
            check("two native OFF callers reached start barrier", ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            check("both native OFF submissions returned", returned.await(5, TimeUnit.SECONDS));
        } finally {
            go.countDown();
            for (Thread caller : callers) { caller.interrupt(); caller.join(1000); }
        }
        for (int i = 0; i < callerFailures.length; i++) {
            if (callerFailures[i] != null) throw new Exception("Native OFF caller " + (i + 1) + " failed", callerFailures[i]);
        }
        check("both callers used native dispatch without exceptions", true);
        CountDownLatch drained = new CountDownLatch(1);
        executor.execute(drained::countDown);
        check("original executor drained both native tasks before marker", drained.await(5, TimeUnit.SECONDS));
        dispatchObservation.put("executor_marker_completed", true);
        JSONObject after = nativeCounters();
        dispatchObservation.put("after", after);
        check("compiled e dispatch captured exactly two native inputs", after.getLong("callbacks") == before.getLong("callbacks") + 2);
        check("native dispatch introduced no capture errors", after.getLong("errors") == before.getLong("errors"));
        check("native dispatch introduced no dropped publications", after.getLong("dropped") == before.getLong("dropped"));
        long sent = after.getLong("sequence") - before.getLong("sequence");
        long duplicate = after.getLong("coalesced") - before.getLong("coalesced");
        check("OFF publications advance with bounded duplicate coalescing", sent >= 1 && sent <= 2 && duplicate >= 0 && sent + duplicate == 2);
        long deliveryUntil = SystemClock.elapsedRealtime() + 5_000;
        JSONObject delivered;
        do {
            delivered = (JSONObject) main(() -> idleSummary(controls));
            if (delivered.optLong("sequence", -1) >= after.getLong("sequence")) break;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < deliveryUntil);
        dispatchObservation.put("source_after", delivered);
        check("native OFF inputs reach installed in-process consumer", delivered.optBoolean("installed") && delivered.optBoolean("source_available") &&
            delivered.optBoolean("idle_allowed") && delivered.getLong("sequence") == after.getLong("sequence") && delivered.getLong("sequence") > beforeSummary.getLong("sequence"));
        JSONObject finalNative = (JSONObject) main(() -> inspectCachedNative("after synthetic native OFF inputs"));
        nativeSnapshots.put(finalNative);
        boolean unchanged = current.get(manager) == off;
        dispatchObservation.put("original_cached_off_identity_unchanged", unchanged);
        check("original native OFF equality path leaves cached state unchanged", unchanged);
        check("same native manager remains OFF without active navigation", finalNative.optBoolean("same_manager_as_first") && finalNative.optInt("mode") == 1 &&
            finalNative.optBoolean("mode_consistent") && !finalNative.optBoolean("guided_present") && !finalNative.optBoolean("free_present"));
        noHardware("after synthetic native dispatch");
    }

    private JSONObject nativeCounters() throws Exception {
        Class<?> bridge = Class.forName(PREFIX + "bridge.NativeTurnBridge", false, target.getClassLoader());
        Field lock = bridge.getDeclaredField("LOCK"); lock.setAccessible(true);
        JSONObject counters = new JSONObject();
        synchronized (lock.get(null)) {
            for (String name : new String[]{"callbacks", "errors", "dropped", "coalesced", "sequence"}) {
                Field value = bridge.getDeclaredField(name); value.setAccessible(true);
                counters.put(name, value.getLong(null));
            }
        }
        return counters;
    }

    private void exerciseAuthoritativeIdle(Activity controls) throws Exception {
        JSONObject nativeState = (JSONObject) main(() -> inspectCachedNative("before idle acceptance"));
        nativeSnapshots.put(nativeState);
        check("real native manager is consistently OFF", nativeState.optBoolean("available") && nativeState.optInt("mode") == 1 &&
            !nativeState.optBoolean("guided_present") && !nativeState.optBoolean("free_present") && nativeState.optBoolean("mode_consistent"));
        long readyUntil = SystemClock.elapsedRealtime() + 5_000;
        JSONObject first;
        do {
            first = (JSONObject) main(() -> idleSummary(controls));
            if (first.optBoolean("source_available") && first.optBoolean("idle_allowed")) break;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < readyUntil);
        idleObservations.put(first.put("stage", "before screen off"));
        check("cold native OFF reaches installed Pod source", first.optBoolean("installed") && first.optBoolean("source_available") && first.optBoolean("idle_allowed"));
        long firstSequence = first.getLong("sequence");
        check("native OFF is an actual publication", firstSequence > 0);
        long callbacksBefore = nativeCallbackCount();
        shell("input keyevent KEYCODE_SLEEP"); screenChanged = true; waitInteractive(false);
        check("screen off during idle persistence check", !target.getSystemService(PowerManager.class).isInteractive());
        long offStarted = SystemClock.elapsedRealtime();
        SystemClock.sleep(31_250);
        check("idle observation exceeds guidance freshness window", SystemClock.elapsedRealtime() - offStarted >= 31_000);
        JSONObject asleep = (JSONObject) main(() -> idleSummary(controls));
        idleObservations.put(asleep.put("stage", "screen off beyond 30 seconds"));
        check("authoritative OFF remains usable while screen off", asleep.optBoolean("source_available") && asleep.optBoolean("idle_allowed"));
        check("idle persistence needs no periodic publication", asleep.getLong("sequence") == firstSequence && nativeCallbackCount() == callbacksBefore);
        shell("input keyevent KEYCODE_WAKEUP"); waitInteractive(true);
        check("screen restored after idle persistence", target.getSystemService(PowerManager.class).isInteractive());
        screenChanged = false;
        // Resume naturally refreshes MapsAttachment; a recreation also exercises
        // the entry/resume bootstrap trigger without private payload reflection.
        expectedActivity = PREFIX + "MainActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> { controls.recreate(); return null; });
        check("Pod controls resume after long idle", activityReady.await(12, TimeUnit.SECONDS));
        JSONObject after = (JSONObject) main(() -> idleSummary(resumed));
        idleObservations.put(after.put("stage", "after screen wake and recreation"));
        check("normal refresh preserves known idle beyond 30 seconds", after.optBoolean("source_available") && after.optBoolean("idle_allowed"));
        check("reopening controls does not bootstrap twice", after.getLong("sequence") == firstSequence && nativeCallbackCount() == callbacksBefore);
        JSONObject finalNative = (JSONObject) main(() -> inspectCachedNative("after idle acceptance"));
        nativeSnapshots.put(finalNative);
        check("same native manager stayed OFF", finalNative.optBoolean("same_manager_as_first") && finalNative.optInt("mode") == 1 && finalNative.optBoolean("mode_consistent"));
    }

    private JSONObject idleSummary(Activity activity) throws Exception {
        StringWriter buffer = new StringWriter();
        PrintWriter writer = new PrintWriter(buffer);
        activity.dump("POD_ACCEPTANCE ", null, writer, new String[0]); writer.flush();
        JSONObject summary = new JSONObject().put("at_millis", SystemClock.elapsedRealtime());
        for (String line : buffer.toString().split("\\r?\\n")) {
            line = line.trim();
            if (line.startsWith("POD_ACCEPTANCE ")) line = line.substring("POD_ACCEPTANCE ".length());
            if (line.startsWith("BetterTripperPod embedded=")) summary.put("installed", line.contains("installed=true"));
            if (line.startsWith("In-process Maps source: ")) summary.put("source_available", line.endsWith(": available"));
            if (line.startsWith("Maps idle: ")) summary.put("idle_allowed", line.endsWith(": true"));
            if (line.startsWith("Observation sequence: ")) summary.put("sequence", Long.parseLong(line.substring("Observation sequence: ".length())));
        }
        return summary;
    }

    private long nativeCallbackCount() throws Exception {
        Class<?> bridge = Class.forName(PREFIX + "bridge.NativeTurnBridge", false, target.getClassLoader());
        Field lock = bridge.getDeclaredField("LOCK"); lock.setAccessible(true);
        Field callbacks = bridge.getDeclaredField("callbacks"); callbacks.setAccessible(true);
        synchronized (lock.get(null)) { return callbacks.getLong(null); }
    }

    /** Read only already-created caches; never Hj(), b(), get() or a provider constructor. */
    private JSONObject inspectCachedNative(String stage) throws Exception {
        JSONObject result = new JSONObject().put("stage", stage).put("read_start_nanos", SystemClock.elapsedRealtimeNanos());
        JSONArray chain = new JSONArray(); result.put("chain", chain).put("available", false);
        Object value = target.getApplicationContext();
        ClassLoader loader = target.getClassLoader();
        String[][] path = {{"jsr", "d", "byii"}, {"byii", "a", "jqj"}, {"jqj", "aG", "byja"}, {"byja", "c", "bcpt"}};
        for (String[] link : path) {
            Class<?> owner = Class.forName(link[0], false, loader);
            JSONObject read = new JSONObject().put("owner", link[0]).put("field", link[1]); chain.put(read);
            if (value == null || !owner.isInstance(value)) return result.put("unavailable_at", link[0] + "." + link[1]);
            Field field = owner.getDeclaredField(link[1]); field.setAccessible(true);
            value = field.get(value);
            read.put("present", value != null).put("value_class", value == null ? JSONObject.NULL : value.getClass().getName());
            if (value == null || !value.getClass().getName().equals(link[2])) return result.put("unavailable_at", link[0] + "." + link[1]);
        }
        Object manager = value;
        if (firstInspectedManager == null) firstInspectedManager = manager;
        Field current = manager.getClass().getDeclaredField("a"); current.setAccessible(true);
        Field managerMode = manager.getClass().getDeclaredField("c"); managerMode.setAccessible(true);
        int beforeMode = managerMode.getInt(manager);
        Object state = current.get(manager);
        if (state == null || !state.getClass().getName().equals("bcpd")) return result.put("unavailable_at", "bcpt.a");
        Field mode = state.getClass().getDeclaredField("c"); mode.setAccessible(true);
        Field guided = state.getClass().getDeclaredField("a"); guided.setAccessible(true);
        Field free = state.getClass().getDeclaredField("b"); free.setAccessible(true);
        int stateMode = mode.getInt(state);
        result.put("available", true).put("state_class", state.getClass().getName()).put("mode", stateMode)
            .put("guided_present", guided.get(state) != null).put("free_present", free.get(state) != null)
            .put("manager_mode", beforeMode).put("mode_consistent", beforeMode == stateMode && managerMode.getInt(manager) == stateMode)
            .put("state_identity_stable_during_read", current.get(manager) == state)
            .put("same_manager_as_first", manager == firstInspectedManager).put("read_end_nanos", SystemClock.elapsedRealtimeNanos());
        return result;
    }

    private void exerciseSource() throws Exception {
        settleNativeBootstrap();
        // An explicit consumer-loss fixture replaces assumptions about cold-start
        // timing. It uses the public payload facade's existing bounded queue path.
        char[] oversized = new char[16_385]; java.util.Arrays.fill(oversized, ' ');
        Class<?> facade = payload.loadClass(PREFIX + "integration.EmbeddedRuntime");
        long lossReceipt = SystemClock.elapsedRealtimeNanos();
        main(() -> invoke(facade, "onSnapshot", new String(oversized), lossReceipt));
        main(() -> null);
        check("consumer source-loss fixture clears readiness while trip is IDLE", "IDLE".equals(phase()) && !bool(main(() -> invoke(invoke(attachment, "getEmbeddedSourceAvailable"), "getValue"))));
        check("consumer source-loss fixture withdraws idle permission", !bool(main(() -> invoke(source, "getIdleCompassAllowed"))));
        String attachLabel = resourceString("mirror_maps_trip");
        check("live Compose Attach disables after consumer source loss", waitButtonEnabled(attachLabel, false));
        SystemClock.sleep(2); // Cross the conservative millisecond withdrawal barrier.
        long observed = SystemClock.elapsedRealtimeNanos();
        publish(navigation(observed, false, false, 1));
        check("source availability flow updates while trip remains IDLE", "IDLE".equals(phase()) && bool(main(() -> invoke(invoke(attachment, "getEmbeddedSourceAvailable"), "getValue"))));
        check("live Compose Attach enables without Activity recreation", waitButtonEnabled(attachLabel, true));
        check("fresh synthetic source does not attach itself", generation() == null && guidance() == null);
        // The native bootstrap established a newer monotonic watermark. Actually
        // age this ordered publication instead of backdating it across that barrier.
        SystemClock.sleep(31_250);
        main(() -> invoke(attachment, "attachEmbeddedTrip"));
        check("aged active source attaches waiting", phase().equals("WAITING_FOR_FRESH_GUIDANCE") && guidance() == null);
        check("aged source is not Compass idle", !bool(main(() -> invoke(source, "getIdleCompassAllowed"))));
        main(() -> invoke(attachment, "stop"));

        // Five seconds of original freshness remain: real deadline callback must clear it.
        observed = SystemClock.elapsedRealtimeNanos() - TimeUnit.SECONDS.toNanos(25);
        JSONObject first = manualReviewNavigation(observed);
        publish(first);
        check("passive publication does not attach", generation() == null && guidance() == null);
        main(() -> invoke(attachment, "attachEmbeddedTrip"));
        check("attachment requires symbol review", "PHONE_APPROVAL_REQUIRED".equals(reason()));
        Object review = main(() -> invoke(attachment, "embeddedCurrentTurnForReview"));
        check("review has original observation", review != null && number(invoke(review, "getObservedAtMillis")) == observed / 1_000_000);
        JSONObject heartbeat = manualReviewNavigation(observed + 1_000_000).put("metersToCurrent", 110);
        publish(heartbeat);
        approve(review, "RIGHT");
        check("pending symbol review accepts a semantic heartbeat", "RIGHT".equals(maneuver(guidance())));
        check("review enables current right", "RIGHT".equals(maneuver(guidance())));
        check("unreviewed following is independently absent", following() == null);
        long originalDeadline = number(invoke(state(), "getDeadlineMillis"));
        check("approval keeps source observation deadline", originalDeadline == observed / 1_000_000 + 30_001);
        checkPodPair("unreviewed following", "RIGHT", null, originalDeadline);
        publish(heartbeat);
        check("duplicate does not extend deadline", number(invoke(state(), "getDeadlineMillis")) == originalDeadline);
        noHardware("after explicit attach and review");
        shell("input keyevent KEYCODE_SLEEP"); screenChanged = true;
        waitInteractive(false);
        check("screen is off for callback test", !target.getSystemService(PowerManager.class).isInteractive());
        publish(manualReviewNavigation(observed + 2_000_000));
        check("screen-off callback preserves original age", "RIGHT".equals(maneuver(guidance())) && number(invoke(state(), "getDeadlineMillis")) == originalDeadline + 1);
        long until = SystemClock.elapsedRealtime() + 7_000;
        while (guidance() != null && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50);
        check("scheduled deadline withdraws guidance without another event", guidance() == null && "STALE".equals(reason()));
        check("deadline clears following", following() == null);
        checkPodPair("real scheduled source expiry", null, null, null);
        check("deadline expired while screen stayed off", !target.getSystemService(PowerManager.class).isInteractive());
        shell("input keyevent KEYCODE_WAKEUP"); waitInteractive(true);
        check("screen restored after expiry test", target.getSystemService(PowerManager.class).isInteractive());
        screenChanged = false;

        long pairObserved = SystemClock.elapsedRealtimeNanos();
        publish(navigation(pairObserved, true, false, 1));
        check("known current is recognized without saving", "LEFT".equals(maneuver(guidance())));
        check("known following is recognized without saving", "RIGHT".equals(maneuver(following())));
        Object firstPair = checkPodPair("automatically recognized pair", "LEFT", "RIGHT", pairObserved / 1_000_000 + 30_000);
        Object generation = generation();
        long replacementObserved = SystemClock.elapsedRealtimeNanos();
        publish(navigation(replacementObserved, false, false, 2));
        check("direct route replacement keeps attachment", generation.equals(generation()));
        check("direct route replacement replaces atomic pair", "RIGHT".equals(maneuver(guidance())) && "LEFT".equals(maneuver(following())));
        Object replacementPair = checkPodPair("direct route replacement", "RIGHT", "LEFT", replacementObserved / 1_000_000 + 30_000);
        exerciseSoftwareFollowing(firstPair, replacementPair);

        JSONObject warning = navigation(SystemClock.elapsedRealtimeNanos(), false, false, 2).put("rerouting", true);
        publish(warning);
        check("rerouting withdraws both arrows", guidance() == null && following() == null);
        check("active rerouting keeps attachment without recovery timeout", generation.equals(generation())
            && "WAITING_FOR_FRESH_GUIDANCE".equals(phase()) && invoke(state(), "getDeadlineMillis") == null);
        checkPodPair("rerouting", null, null, null);
        publish(navigation(SystemClock.elapsedRealtimeNanos(), true, false, 3));
        check("fresh reroute recovers same attachment", generation.equals(generation()) && "LEFT".equals(maneuver(guidance())));
        JSONObject noFollowing = navigation(SystemClock.elapsedRealtimeNanos(), false, false, 3).put("following", JSONObject.NULL).put("valid", false);
        publish(noFollowing);
        check("current remains valid without following", "RIGHT".equals(maneuver(guidance())) && following() == null);
        checkPodPair("following absent", "RIGHT", null, noFollowing.getLong("sourceElapsedRealtimeNanos") / 1_000_000 + 30_000);
        JSONObject unreadableFollowing = navigation(SystemClock.elapsedRealtimeNanos(), false, false, 3)
            .put("following", new JSONObject().put("unreadable", true));
        publish(unreadableFollowing);
        check("native following extraction failure preserves current", "RIGHT".equals(maneuver(guidance())) && following() == null);
        check("native unreadable following marker survives parser", bool(main(() -> invoke(invoke(source, "getLatest"), "getFollowingUnreadable"))));
        publish(envelope(SystemClock.elapsedRealtimeNanos(), 2).put("valid", false).put("reason", "missing-guided-state"));
        check("native extraction error envelope withdraws both arrows", guidance() == null && following() == null);
        check("native extraction reason survives missing route fields", "missing-guided-state".equals(
            main(() -> invoke(invoke(source, "getLatest"), "getError"))));
        JSONObject unknown = navigation(SystemClock.elapsedRealtimeNanos(), false, false, 3);
        unknown.getJSONObject("current").put("drawable", "da_turn_unknown");
        publish(unknown);
        check("unknown current withdraws output", guidance() == null && following() == null);
        check("unknown current cannot be reviewed", main(() -> invoke(attachment, "embeddedCurrentTurnForReview")) == null);
        publish(navigation(SystemClock.elapsedRealtimeNanos(), false, false, 3));
        check("explicit pause enters intermediate-stop state", bool(main(() -> invoke(attachment, "pauseAtStop"))));
        publish(off());
        check("paused OFF preserves only paused attachment", "PAUSED_AT_STOP".equals(phase()) && guidance() == null && generation.equals(generation()));
        check("paused OFF does not enable Compass", !bool(main(() -> invoke(source, "getIdleCompassAllowed"))));
        publish(navigation(SystemClock.elapsedRealtimeNanos(), true, false, 4));
        check("next leg still needs continuation review", guidance() == null);
        Object continuation = main(() -> invoke(attachment, "continuationForReview"));
        check("fresh continuation review available", continuation != null);
        publish(navigation(SystemClock.elapsedRealtimeNanos(), true, false, 4));
        check("explicit continuation accepted", bool(main(() -> invoke(attachment, "confirmContinuation", continuation))));
        check("pending continuation review accepts an identical heartbeat", guidance() != null);
        check("continuation restores same attachment", generation.equals(generation()) && "LEFT".equals(maneuver(guidance())));
        publish(navigation(SystemClock.elapsedRealtimeNanos(), true, true, 4));
        check("arrival ends attachment and both arrows", generation() == null && guidance() == null && following() == null && "TRIP_ENDED".equals(phase()));
        check("fresh arrival enables idle Compass before OFF", bool(main(() -> invoke(source, "getIdleCompassAllowed"))));
        publish(navigation(SystemClock.elapsedRealtimeNanos(), false, false, 5));
        check("late new generation cannot rearm after arrival", generation() == null && guidance() == null);
        main(() -> invoke(attachment, "attachEmbeddedTrip"));
        check("explicit reattachment works", generation() != null && "RIGHT".equals(maneuver(guidance())));
        publish(off());
        check("cancellation OFF ends attachment", generation() == null && guidance() == null);
        check("explicit OFF enables idle Compass", bool(main(() -> invoke(source, "getIdleCompassAllowed"))));
        publish(navigation(SystemClock.elapsedRealtimeNanos(), false, false, 6));
        check("late guidance after OFF stays disarmed", generation() == null && guidance() == null);
        main(() -> invoke(attachment, "attachEmbeddedTrip"));
        main(() -> invoke(attachment, "stop"));
        publish(navigation(SystemClock.elapsedRealtimeNanos(), true, false, 6));
        check("Stop survives later publications", generation() == null && guidance() == null && following() == null);
        main(() -> invoke(attachment, "attachEmbeddedTrip"));
        JSONObject pendingOff = off();
        SystemClock.sleep(2);
        long malformedReceipt = SystemClock.elapsedRealtimeNanos();
        main(() -> invoke(host, "publish", "{", malformedReceipt)); main(() -> null);
        check("malformed publication withdraws live cue", guidance() == null);
        publish(pendingOff);
        check("ordered OFF before withdrawal barrier still retires attachment", generation() == null && "TRIP_ENDED".equals(phase()));
        publish(navigation(SystemClock.elapsedRealtimeNanos(), true, false, 7));
        check("late guidance cannot restore barrier-preceding OFF", generation() == null && guidance() == null);
        main(() -> invoke(attachment, "attachEmbeddedTrip"));
        check("explicit intermediate-stop pause accepted", bool(main(() -> invoke(attachment, "pauseAtStop"))));
        publish(off());
        check("paused native OFF still suppresses idle Compass", !bool(main(() -> invoke(invoke(attachment, "getIdleCompassAllowed"), "getValue"))));
        main(() -> invoke(attachment, "stop"));
        check("Stop restores known idle eligibility without attachment", generation() == null && bool(main(() -> invoke(invoke(attachment, "getIdleCompassAllowed"), "getValue"))));
        check("known idle permits explicit next-trip watch", bool(main(() -> invoke(attachment, "watchNextTrip"))));
        main(() -> invoke(attachment, "stop"));
        check("Stop cancels next-trip watch", !bool(main(() -> invoke(invoke(attachment, "getWatchingNextTrip"), "getValue"))));
        publish(navigation(SystemClock.elapsedRealtimeNanos(), true, false, 8));
        check("stopped watcher cannot autoattach later navigation", generation() == null && guidance() == null);
        exerciseLongReroute();
        noHardware("after synthetic lifecycle");
    }

    private JSONObject manualReviewNavigation(long observed) throws Exception {
        JSONObject publication = navigation(observed, false, false, 1);
        // Deliberately unsupported artwork/type pair exercises explicit review.
        // Normal on-ramps (type 5) are now recognized automatically.
        publication.getJSONObject("current").put("type", "8");
        publication.getJSONObject("following").put("type", "8");
        return publication;
    }

    /** Detached production reducer with synthetic clocks; no wall wait or owner-clock mutation. */
    private void exerciseLongReroute() throws Exception {
        Class<?> function1 = payload.loadClass("kotlin.jvm.functions.Function1");
        Object recognizer = Proxy.newProxyInstance(payload, new Class<?>[]{function1}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                if (method.getName().equals("toString")) return "software-only native recognizer";
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                if (method.getName().equals("equals")) return proxy == args[0];
            }
            if (method.getName().equals("invoke") && args != null && args.length == 1)
                return invoke(args[0], "getSuggestedManeuver");
            throw new UnsupportedOperationException(method.toString());
        });
        java.lang.reflect.Constructor<?> constructor = payload.loadClass(PREFIX + "maps.EmbeddedMapsSource")
            .getDeclaredConstructor(function1, long.class);
        constructor.setAccessible(true);
        Object fixtureSource = constructor.newInstance(recognizer, 30_000L);
        Object parser = singleton("maps.EmbeddedMapsSnapshotParser");
        Object input = invoke(parser, "parse", navigation(100_000_000L, false, false, 1).toString());
        invoke(fixtureSource, "accept", input, 100L, 100L, 100_000_000L);
        Object fixtureGeneration = invoke(fixtureSource, "attach", 100L);
        check("software reroute: initial guidance available", fixtureGeneration != null
            && "RIGHT".equals(maneuver(invoke(invoke(fixtureSource, "getState"), "getGuidance"))));
        for (long time : new long[]{200L, 8_000L, 16_000L, 24_000L}) {
            JSONObject unavailable = navigation(time * 1_000_000L, false, false, 1)
                .put("rerouting", true).put("onRoute", false).put("metersToCurrent", -1)
                .put("current", JSONObject.NULL).put("following", JSONObject.NULL);
            input = invoke(parser, "parse", unavailable.toString());
            invoke(fixtureSource, "accept", input, time, time, time * 1_000_000L);
            Object state = invoke(fixtureSource, "getState");
            check("software reroute at " + time + "ms: attachment retained without arrows",
                fixtureGeneration.equals(invoke(state, "getGeneration")) && invoke(state, "getGuidance") == null
                && invoke(fixtureSource, "getFollowing") == null && invoke(state, "getDeadlineMillis") == null
                && "WAITING_FOR_FRESH_GUIDANCE".equals(String.valueOf(invoke(state, "getPhase"))));
        }
        input = invoke(parser, "parse", navigation(25_000_000_000L, true, false, 2).toString());
        invoke(fixtureSource, "accept", input, 25_000L, 25_000L, 25_000_000_000L);
        Object recovered = invoke(fixtureSource, "getState");
        check("software reroute: fresh replacement recovers same attachment after 25 seconds",
            fixtureGeneration.equals(invoke(recovered, "getGeneration"))
                && "LEFT".equals(maneuver(invoke(recovered, "getGuidance")))
                && number(invoke(recovered, "getDeadlineMillis")) == 55_000L);
        invoke(fixtureSource, "advanceTime", 55_000L);
        check("software reroute: recovered cue expires at original deadline",
            invoke(invoke(fixtureSource, "getState"), "getGuidance") == null && invoke(fixtureSource, "getFollowing") == null);
        invoke(fixtureSource, "stop");
    }

    /** One real flow value owns both slots; separate legacy flows are only cross-checked here. */
    private Object checkPodPair(String stage, String current, String next, Long deadline) throws Exception {
        Object pair = main(() -> invoke(invoke(attachment, "getPodGuidance"), "getValue"));
        Object trip = invoke(pair, "getTrip");
        Object following = invoke(pair, "getPairedFollowing");
        check(stage + ": atomic current matches", java.util.Objects.equals(current, maneuver(invoke(trip, "getGuidance"))));
        check(stage + ": atomic following matches", java.util.Objects.equals(next, maneuver(following)));
        check(stage + ": atomic trip is the published trip", trip.equals(state()));
        if (deadline != null) check(stage + ": original source deadline retained", number(invoke(trip, "getDeadlineMillis")) == deadline);
        if (following != null) {
            check(stage + ": both slots share original age", number(invoke(following, "getObservedAtMillis")) + 30_000 == number(invoke(trip, "getDeadlineMillis")));
            check(stage + ": paired following is this publication's following", following == invoke(pair, "getFollowing"));
        }
        return pair;
    }

    /** Pure memory objects only: no PodBenchTransport, service, Bluetooth or persisted evidence. */
    private void exerciseSoftwareFollowing(Object firstPair, Object replacementPair) throws Exception {
        final String fakePeer = "software-fixture-no-device";
        AtomicBoolean smallApproved = new AtomicBoolean(false);
        AtomicBoolean sourceCurrent = new AtomicBoolean(true);
        Class<?> function2 = payload.loadClass("kotlin.jvm.functions.Function2");
        Class<?> mirrorType = payload.loadClass(PREFIX + "ble.PodMirrorWriteState");
        Object mainApproval = predicate("main approval", 2, fakePeer, () -> true);
        Object smallApproval = predicate("small approval", 2, fakePeer, smallApproved::get);
        Object sourceCheck = predicate("source current", 0, fakePeer, sourceCurrent::get);
        long generation = number(invoke(invoke(firstPair, "getTrip"), "getGeneration"));
        java.lang.reflect.Constructor<?> constructor = mirrorType.getDeclaredConstructor(long.class, String.class, boolean.class, function2, function2);
        constructor.setAccessible(true);
        Object mirror = constructor.newInstance(generation, fakePeer, false, smallApproval, mainApproval);
        Object day = payload.loadClass(PREFIX + "core.protocol.PodAppearance").getField("DAY").get(null);
        Object codec = singleton("core.protocol.PodCodec");
        Object profileCompanion = payload.loadClass(PREFIX + "core.protocol.PodProfile").getField("Companion").get(null);
        Object profile = invoke(profileCompanion, "getPARKED_DISPLAY");
        Class<?> guidanceType = payload.loadClass(PREFIX + "core.model.Guidance");
        Class<?> maneuverType = payload.loadClass(PREFIX + "core.model.Maneuver");
        Class<?> appearanceType = payload.loadClass(PREFIX + "core.protocol.PodAppearance");
        Class<?> commandType = payload.loadClass(PREFIX + "core.protocol.PodCommand$Navigation");
        java.lang.reflect.Constructor<?> commandConstructor = commandType.getDeclaredConstructor(guidanceType, appearanceType, maneuverType);
        commandConstructor.setAccessible(true);

        Object firstGuidance = invoke(invoke(firstPair, "getTrip"), "getGuidance");
        Object defaultCommand = commandConstructor.newInstance(firstGuidance, day, null);
        byte[] defaultFrame = (byte[]) invoke(codec, "encode", defaultCommand, profile);
        check("software following: null candidate preserves blank byte7", (defaultFrame[7] & 255) == 255);
        check("software following: null candidate checksum valid", bool(invoke(codec, "hasValidChecksum", defaultFrame)));
        replaceSoftwareMirror(mirror, firstPair, day, sourceCheck);
        Object command = invoke(mirror, "commandAt", SystemClock.elapsedRealtime(), null);
        check("software following: main approval alone leaves small slot absent", command != null && invoke(command, "getFollowing") == null);
        check("software following: main-only bytes equal default command", equal(defaultFrame, (byte[]) invoke(codec, "encode", command, profile)));

        smallApproved.set(true);
        replaceSoftwareMirror(mirror, firstPair, day, sourceCheck);
        checkSoftwareFrame("separate small approval", mirror, codec, profile, 0x14, 0x15);
        replaceSoftwareMirror(mirror, replacementPair, day, sourceCheck);
        checkSoftwareFrame("whole current/following replacement", mirror, codec, profile, 0x15, 0x14);

        smallApproved.set(false);
        checkSoftwareFrame("small approval revoked preserves main", mirror, codec, profile, 0x15, 0xff);
        smallApproved.set(true);
        checkSoftwareFrame("small approval cannot resurrect old candidate", mirror, codec, profile, 0x15, 0xff);
        replaceSoftwareMirror(mirror, replacementPair, day, sourceCheck);
        checkSoftwareFrame("fresh explicit pair restores approved small slot", mirror, codec, profile, 0x15, 0x14);

        sourceCurrent.set(false);
        check("software following: source-current rejection removes whole pair", invoke(mirror, "commandAt", SystemClock.elapsedRealtime(), null) == null);
        sourceCurrent.set(true);
        check("software following: source identity recovery cannot resurrect old pair", invoke(mirror, "commandAt", SystemClock.elapsedRealtime(), null) == null);
        replaceSoftwareMirror(mirror, replacementPair, day, sourceCheck);
        long originalDeadline = number(invoke(invoke(replacementPair, "getTrip"), "getDeadlineMillis"));
        check("software following: mirror retains original source deadline", number(invoke(mirror, "getDisplayDeadline")) == originalDeadline);
        check("software following: exact original deadline removes whole pair", invoke(mirror, "commandAt", originalDeadline, null) == null);
        noHardware("after pure following codec and mirror checks");
    }

    private void replaceSoftwareMirror(Object mirror, Object pair, Object day, Object sourceCheck) throws Exception {
        Object trip = invoke(pair, "getTrip");
        Object next = invoke(pair, "getPairedFollowing");
        check("software following: fixture has a complete atomic pair", invoke(trip, "getGuidance") != null && next != null);
        invoke(mirror, "replace", number(invoke(trip, "getGeneration")), invoke(trip, "getGuidance"),
            invoke(trip, "getDeadlineMillis"), SystemClock.elapsedRealtime(), day, invoke(next, "getManeuver"),
            number(invoke(next, "getObservedAtMillis")) + 30_000, sourceCheck);
    }

    private void checkSoftwareFrame(String stage, Object mirror, Object codec, Object profile, int current, int next) throws Exception {
        Object command = invoke(mirror, "commandAt", SystemClock.elapsedRealtime(), null);
        check("software following: " + stage + " has current command", command != null);
        byte[] frame = (byte[]) invoke(codec, "encode", command, profile);
        check("software following: " + stage + " uses distinct slots", (frame[2] & 255) == current && (frame[7] & 255) == next);
        check("software following: " + stage + " keeps valid checksum and blank bottom line",
            bool(invoke(codec, "hasValidChecksum", frame)) && (frame[11] & 255) == 255 && (frame[12] & 255) == 255 && (frame[13] & 255) == 255);
    }

    private Object predicate(String name, int arity, String peer, BooleanSupplier permitted) throws Exception {
        Class<?> function = payload.loadClass("kotlin.jvm.functions.Function" + arity);
        return Proxy.newProxyInstance(payload, new Class<?>[]{function}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                if (method.getName().equals("toString")) return "software-only " + name;
                if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                if (method.getName().equals("equals")) return proxy == args[0];
            }
            if (method.getName().equals("invoke") && (args == null ? 0 : args.length) == arity) {
                if (arity == 2 && (!peer.equals(args[0]) || !args[1].getClass().getName().equals(PREFIX + "core.model.Maneuver")))
                    throw new AssertionError("Unexpected software approval target");
                return permitted.getAsBoolean();
            }
            throw new UnsupportedOperationException(method.toString());
        });
    }

    /** Launch through Pod's own destination action with no manual attachment fallback. */
    private void startNextTripPreview() throws Exception {
        host = Class.forName(PREFIX + "host.PodHost", true, target.getClassLoader());
        payload = (ClassLoader) main(() -> invoke(host, "loader"));
        attachment = singleton("maps.MapsAttachment");
        runtime = singleton("maps.EmbeddedMapsRuntime");
        source = main(() -> invoke(runtime, "getSource"));
        settleNativeBootstrap();
        Activity controls = resumed;
        check("next-trip preview requested while idle", bool(main(() -> invoke(attachment, "watchNextTrip"))));
        check("direct navigation retains the pending preview", bool(main(() -> {
            invoke(invoke(controls, "getModel"), "setQuery", NativeStreamAudit.DESTINATION);
            invoke(controls, "startNavigation");
            return invoke(invoke(attachment, "getWatchingNextTrip"), "getValue");
        })));
    }

    private void settleNativeBootstrap() throws Exception {
        expectedActivity = "com.google.android.maps.MapsActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> {
            target.startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(TARGET, expectedActivity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return null;
        });
        check("normal Maps warmup resumes without a route", activityReady.await(12, TimeUnit.SECONDS));
        Activity maps = resumed;
        expectedActivity = PREFIX + "MainActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> invoke(host, "open", maps));
        check("actual Pod entry ready", activityReady.await(12, TimeUnit.SECONDS));
        long end = SystemClock.elapsedRealtime() + 5_000;
        while (SystemClock.elapsedRealtime() < end) {
            if (bootstrapSettled() && bool(main(() -> invoke(source, "getSourceAvailable"))) &&
                bool(main(() -> invoke(source, "getIdleCompassAllowed")))) break;
            SystemClock.sleep(50);
        }
        check("one-shot native bootstrap settled", bootstrapSettled());
        check("authoritative idle reached Pod", "IDLE".equals(phase()) &&
            bool(main(() -> invoke(source, "getSourceAvailable"))) && bool(main(() -> invoke(source, "getIdleCompassAllowed"))));
        JSONObject nativeState = (JSONObject) main(() -> inspectCachedNative("before navigation or loss fixture"));
        nativeSnapshots.put(nativeState);
        check("real manager reports OFF", nativeState.optBoolean("available") && nativeState.optInt("mode") == 1 && nativeState.optBoolean("mode_consistent"));
    }

    private boolean bootstrapSettled() throws Exception {
        Class<?> bridge = Class.forName(PREFIX + "bridge.NativeTurnBridge", false, target.getClassLoader());
        Field lock = bridge.getDeclaredField("LOCK"); lock.setAccessible(true);
        Field idleField = bridge.getDeclaredField("IDLE"); idleField.setAccessible(true);
        synchronized (lock.get(null)) {
            Object idle = idleField.get(null);
            Field seeded = idle.getClass().getDeclaredField("seeded"); seeded.setAccessible(true);
            Field pending = idle.getClass().getDeclaredField("pending"); pending.setAccessible(true);
            return seeded.getBoolean(idle) && !pending.getBoolean(idle);
        }
    }

    private void exerciseActivities() throws Exception {
        int appName = wrapped.getResources().getIdentifier("app_name", "string", "dev.bettertripperpod.payload");
        check("payload resources use package 0x80", appName >>> 24 == 0x80);
        for (String name : calibrationOnly ? new String[]{"PodHardwareActivity"} : ACTIVITIES) {
            if (name.equals("MapsSettingsActivity") && !uiOnly) {
                check("settings starts without saved corrections", bool(main(() -> invoke(runtime, "reset"))) &&
                    ((List<?>) main(() -> invoke(attachment, "embeddedMappings"))).isEmpty());
                List<?> defaults = (List<?>) main(() -> invoke(attachment, "embeddedDefaultManeuvers"));
                check("fresh settings has all 32 unique registered defaults", defaults.size() == 32 &&
                    new java.util.HashSet<>(defaults).size() == 32);
            }
            expectedActivity = PREFIX + name;
            resumed = null; activityReady = new CountDownLatch(1);
            main(() -> { target.startActivity(new Intent().setClassName(TARGET, expectedActivity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return null; });
            check(name + " resumed within timeout", activityReady.await(12, TimeUnit.SECONDS));
            Activity actual = resumed;
            check(name + " uses payload loader", actual != null && actual.getClass().getClassLoader() == payload);
            check(name + " resolves payload resources", main(() -> actual.getString(appName)).equals("Better Tripper Pod"));
            check(name + " has attached window", bool(main(() -> actual.getWindow().getDecorView().isAttachedToWindow())));
            resumed = null; activityReady = new CountDownLatch(1);
            main(() -> { actual.recreate(); return null; });
            check(name + " recreated within timeout", activityReady.await(12, TimeUnit.SECONDS));
            Activity replacement = resumed;
            check(name + " recreation uses new payload instance", replacement != null && replacement != actual && replacement.getClass().getClassLoader() == payload);
            check(name + " recreated with saved state", bool(main(() -> restoredActivities.get(replacement))));
            check(name + " recreation resolves resources", main(() -> replacement.getString(appName)).equals("Better Tripper Pod"));
            if (name.equals("MapsSettingsActivity")) exerciseDefaultSymbolSettings();
            if (name.equals("AppearanceActivity")) exercisePhoneAutomaticAppearance();
            if (name.equals("PodHardwareActivity")) {
                exercisePodAutomaticAppearance();
                exerciseCalibrationGraphics();
            }
            if (name.equals("PodBenchActivity")) {
                exerciseNativeClockControls();
                exerciseSymbolSweepControls(replacement);
            }
            if (name.equals("PodConnectionLogActivity")) exerciseRideDiagnosticsControls(replacement);
            noHardware(name);
        }
    }

    /** Debug-only preference startup cases; never creates a remembered Pod or starts a source. */
    private void exerciseAutomaticAppearanceMigration() throws Exception {
        podAppearancePreferences = target.getSharedPreferences("better-tripper-pod.pod-display", Context.MODE_PRIVATE);
        phoneAppearancePreferences = target.getSharedPreferences("better-tripper-pod.appearance", Context.MODE_PRIVATE);
        originalPodAppearancePreferences = new java.util.HashMap<>(podAppearancePreferences.getAll());
        originalPhoneAppearancePreferences = new java.util.HashMap<>(phoneAppearancePreferences.getAll());
        phoneAppearanceOwner = singleton("ui.AppAppearancePreferences");
        phoneAppearanceCache = phoneAppearanceOwner.getClass().getDeclaredField("preferences");
        phoneAppearanceCache.setAccessible(true);
        originalPhoneAppearanceCache = main(() -> phoneAppearanceCache.get(null));
        originalPhoneAppearanceState = main(() -> invoke(fieldValue(phoneAppearanceOwner, "settings"), "getValue"));
        restoreAppearancePreferences = true;
        try {
            java.lang.reflect.Constructor<?> constructor = payload.loadClass(PREFIX + "ble.PodDisplayPreferences")
                .getDeclaredConstructor(Context.class);
            constructor.setAccessible(true);
            for (String legacy : new String[]{"DAY", "NIGHT"}) {
                // Saved alignment is not a mount confirmation or hardware approval.
                String calibration = legacy.equals("DAY") ? "0.0,10.0,20.0" : "0.0,10.0,20.0,1";
                check("seed old Pod " + legacy + " preference", podAppearancePreferences.edit().clear()
                    .putString("appearance", legacy).putBoolean("idle-compass", true)
                    .putString("compass-mode", "FIXED_MOUNT")
                    .putString("mount-calibration", calibration).commit());
                java.util.Map<String, ?> expected = new java.util.HashMap<>(podAppearancePreferences.getAll());
                expected.remove("appearance");
                Object migrated = main(() -> constructor.newInstance(wrapped));
                check("old Pod " + legacy + " resolves automatically", "BY_LOCAL_TIME".equals(invoke(migrated, "getAppearance").toString()));
                check("old Pod " + legacy + " key removed without losing Compass settings", expected.equals(podAppearancePreferences.getAll()) &&
                    bool(invoke(migrated, "getIdleCompass")) && "FIXED_MOUNT".equals(invoke(migrated, "getCompassMode").toString()));
                check("old Pod " + legacy + " calibration still decodes", invoke(migrated, "getMountCalibration") != null);
                Object reopened = main(() -> constructor.newInstance(wrapped));
                check("Pod migration remains automatic on reopen: " + legacy,
                    "BY_LOCAL_TIME".equals(invoke(reopened, "getAppearance").toString()) && expected.equals(podAppearancePreferences.getAll()));
            }
            for (String legacy : new String[]{"light", "dark", "system"}) {
                check("seed old phone " + legacy + " override", phoneAppearancePreferences.edit().clear()
                    .putString("mode", legacy).putString("palette", "amber").putBoolean("unrelated-fixture", true).commit());
                java.util.Map<String, ?> expected = new java.util.HashMap<>(phoneAppearancePreferences.getAll());
                expected.remove("mode");
                // Recreate only the lazy preference cache to exercise real startup loading.
                Object migrated = main(() -> {
                    phoneAppearanceCache.set(null, null);
                    return invoke(invoke(phoneAppearanceOwner, "observe", wrapped), "getValue");
                });
                check("old phone " + legacy + " override removed while palette survives",
                    expected.equals(phoneAppearancePreferences.getAll()) &&
                    "amber".equals(invoke(invoke(migrated, "getTheme"), "getId")));
                check("old phone " + legacy + " retains no manual mode in loaded settings",
                    java.util.Arrays.stream(migrated.getClass().getDeclaredFields()).noneMatch(field -> field.getName().equals("mode")));
            }
            Object automatic = singleton("core.display.AutomaticPodAppearance");
            check("shared appearance policy supplies Day and Night",
                "DAY".equals(invoke(automatic, "resolve", java.time.LocalTime.of(12, 0)).toString()) &&
                "NIGHT".equals(invoke(automatic, "resolve", java.time.LocalTime.of(21, 0)).toString()));
        } finally {
            restoreAutomaticAppearancePreferences();
        }
        noHardware("after automatic appearance migration");
    }

    private void restoreAutomaticAppearancePreferences() throws Exception {
        restorePreferenceMap(podAppearancePreferences, originalPodAppearancePreferences);
        restorePreferenceMap(phoneAppearancePreferences, originalPhoneAppearancePreferences);
        main(() -> {
            phoneAppearanceCache.set(null, originalPhoneAppearanceCache);
            invoke(fieldValue(phoneAppearanceOwner, "settings"), "setValue", originalPhoneAppearanceState);
            return null;
        });
        check("original appearance settings and lazy cache restored",
            originalPodAppearancePreferences.equals(podAppearancePreferences.getAll()) &&
            originalPhoneAppearancePreferences.equals(phoneAppearancePreferences.getAll()) &&
            main(() -> phoneAppearanceCache.get(null)) == originalPhoneAppearanceCache);
    }

    private static void restorePreferenceMap(android.content.SharedPreferences preferences, java.util.Map<String, ?> original) {
        android.content.SharedPreferences.Editor edit = preferences.edit().clear();
        for (java.util.Map.Entry<String, ?> entry : original.entrySet()) {
            String key = entry.getKey(); Object value = entry.getValue();
            if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
            else if (value instanceof String) edit.putString(key, (String) value);
            else if (value instanceof Integer) edit.putInt(key, (Integer) value);
            else if (value instanceof Long) edit.putLong(key, (Long) value);
            else if (value instanceof Float) edit.putFloat(key, (Float) value);
            else if (value instanceof java.util.Set) {
                java.util.Set<String> strings = new java.util.HashSet<>();
                for (Object item : (java.util.Set<?>) value) strings.add((String) item);
                edit.putStringSet(key, strings);
            } else throw new IllegalStateException("Unsupported original appearance preference type");
        }
        if (!edit.commit()) throw new IllegalStateException("Could not restore original appearance preferences");
    }

    private void exercisePhoneAutomaticAppearance() throws Exception {
        check("phone appearance explains automatic schedule", revealDiagnostic(resourceString("appearance_automatic")));
        check("phone palettes remain available", revealDiagnostic(resourceString("appearance_palette_label")));
        getUiAutomation().clearCache();
        for (String label : new String[]{"System", "Light", "Dark"})
            check("phone appearance has no manual " + label + " selector", findText(label) == null);
        for (String resource : new String[]{"appearance_default", "appearance_slate", "appearance_amber", "appearance_high_contrast"})
            check("automatic appearance retains palette " + resource, revealDiagnostic(resourceString(resource)));
    }

    private void exercisePodAutomaticAppearance() throws Exception {
        check("Pod controls show automatic appearance", revealDiagnostic(resourceString("pod_live_display_heading")));
        check("Pod controls show the local-time schedule", revealDiagnostic(resourceString("pod_live_display_time_description")));
        getUiAutomation().clearCache();
        for (String label : new String[]{resourceString("pod_live_display_day"), resourceString("pod_live_display_night"), "By local time"})
            check("Pod controls have no ongoing " + label + " selector", findText(label) == null);
    }

    /** Real calibration UI, with no connected Pod and without granting mount consent. */
    private void exerciseCalibrationGraphics() throws Exception {
        android.content.SharedPreferences settings = target.getSharedPreferences("better-tripper-pod.pod-display", Context.MODE_PRIVATE);
        java.util.Map<String, ?> original = new java.util.HashMap<>(settings.getAll());
        int requested = resumed.getRequestedOrientation();
        try {
            check("calibration UI fixture saved reversibly", settings.edit().putBoolean("idle-compass", true)
                .putString("compass-mode", "FIXED_MOUNT").remove("mount-calibration").commit());
            for (boolean landscape : new boolean[]{true, false}) {
                int orientation = landscape ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
                main(() -> { resumed.setRequestedOrientation(orientation); return null; });
                check("calibration screen orientation applied", waitOnMain(() -> resumed.getResources().getConfiguration().orientation ==
                    (landscape ? android.content.res.Configuration.ORIENTATION_LANDSCAPE : android.content.res.Configuration.ORIENTATION_PORTRAIT)));
                Activity controls = resumed;
                resumed = null; activityReady = new CountDownLatch(1);
                main(() -> { controls.recreate(); return null; });
                check("calibration controls recreated with fixture", activityReady.await(12, TimeUnit.SECONDS));
                check("calibration opens without Pod", clickDiagnostic(resourceString("compass_mount_calibrate")));
                check("calibration explains forward direction", revealDiagnostic(resourceString("compass_mount_diagram_front")));
                String[] edges = landscape ? new String[]{"top", "right", "bottom", "left"} : new String[]{"top"};
                for (String edge : edges) {
                    String label = resourceString("compass_mount_edge_" + edge);
                    // Compose does not expose a click action for the already-selected radio item.
                    if (!edge.equals("top")) check("calibration selects " + edge + " edge", clickDiagnostic(label));
                    scrollCalibrationToTop();
                    String description = String.format(java.util.Locale.ROOT, resourceString("compass_mount_diagram_description"), label);
                    check("calibration diagram identifies selected " + edge + " edge", findDescription(description));
                    check("calibration cannot save without mount consent", waitButtonEnabled(resourceString("compass_mount_save"), false));
                    saveCalibrationScreenshot("calibration-" + (landscape ? "landscape-" : "portrait-") + edge + ".png");
                }
                check("calibration cancelled without saving", clickDiagnostic(target.getString(android.R.string.cancel)));
                check("calibration leaves no saved mount", !settings.contains("mount-calibration"));
            }
            noHardware("after calibration graphic interaction");
        } finally {
            restorePreferenceMap(settings, original);
            main(() -> { if (resumed != null) resumed.setRequestedOrientation(requested); return null; });
        }
    }

    private void scrollCalibrationToTop() throws Exception {
        for (int attempt = 0; attempt < 10; attempt++) {
            getUiAutomation().clearCache();
            ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null) queue.add(root);
            boolean moved = false;
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo node = queue.removeFirst();
                if (node.isVisibleToUser() && node.isScrollable() &&
                    node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) { moved = true; break; }
                for (int i = 0; i < node.getChildCount(); i++) if (node.getChild(i) != null) queue.add(node.getChild(i));
            }
            if (!moved) break;
            SystemClock.sleep(250);
        }
        getUiAutomation().waitForIdle(100, 1_000);
    }

    private boolean findDescription(String description) throws Exception {
        long until = SystemClock.elapsedRealtime() + 4_000;
        do {
            getUiAutomation().clearCache();
            ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null) queue.add(root);
            JSONArray observed = new JSONArray();
            while (!queue.isEmpty()) {
                AccessibilityNodeInfo node = queue.removeFirst();
                if (node.isVisibleToUser() && node.getContentDescription() != null) {
                    observed.put(node.getContentDescription().toString());
                    if (description.contentEquals(node.getContentDescription())) return true;
                }
                for (int i = 0; i < node.getChildCount(); i++) if (node.getChild(i) != null) queue.add(node.getChild(i));
            }
            lastAccessibilityDiagnostic = new JSONObject().put("expected_description", description).put("observed_descriptions", observed);
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < until);
        return false;
    }

    private void saveCalibrationScreenshot(String name) throws Exception {
        // Accessibility can become idle before the dialog/window entrance animation finishes.
        SystemClock.sleep(600);
        getUiAutomation().waitForIdle(100, 1_000);
        android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
        check("calibration screenshot available", screenshot != null);
        File directory = target.getExternalFilesDir(null);
        check("calibration screenshot directory available", directory != null);
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(new File(directory, name))) {
            check("calibration screenshot saved", screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
        } finally { screenshot.recycle(); }
    }

    private void preserveRideDiagnostics() throws Exception {
        diagnostics = singleton("diagnostics.RideDiagnostics");
        diagnosticsWorker = (java.util.concurrent.ExecutorService) diagnosticField("worker").get(null);
        diagnosticsPreferences = target.getSharedPreferences("better-tripper-pod.ride-diagnostics", Context.MODE_PRIVATE);
        originalRecordingKeyPresent = diagnosticsPreferences.contains("recording_enabled");
        originalRecordingEnabled = diagnosticsPreferences.getBoolean("recording_enabled", true);
        invoke(diagnostics, "start", target);
        diagnosticWork(() -> null);
        // Finish the existing tail before freezing its snapshot. All later harness
        // publications are ignored until these focused UI checks enable recording.
        invoke(diagnostics, "setRecording", target, false);
        diagnosticWork(() -> null);
        diagnosticsFile = new File(target.getNoBackupFilesDir(), "better-tripper-pod.pod-ride-diagnostics.log");
        diagnosticsBackup = new File(diagnosticsFile.getPath() + ".bak");
        diagnosticsNew = new File(diagnosticsFile.getPath() + ".new");
        originalDiagnosticsFile = read(diagnosticsFile);
        originalDiagnosticsBackup = read(diagnosticsBackup);
        originalDiagnosticsNew = read(diagnosticsNew);
        originalDiagnosticRows = diagnosticRows();
        restoreDiagnostics = true;
    }

    private void exerciseRideDiagnosticsControls(Activity activity) throws Exception {
        String toggle = resourceString("pod_connection_log_recording");
        String marker = resourceString("pod_connection_log_mark");
        android.content.SharedPreferences settings = target.getSharedPreferences("better-tripper-pod.ride-diagnostics", Context.MODE_PRIVATE);
        boolean enabled = settings.getBoolean("recording_enabled", true);
        check("diagnostics recording switch visible", scrollSettingsToText(toggle));
        check("diagnostics switch matches saved choice or enabled default", waitChecked(toggle, enabled));
        check("diagnostics marker follows recording state", scrollSettingsToText(marker) && waitButtonEnabled(marker, enabled));
        if (uiOnly) {
            // Release has no private-state reflection. Recreate and inspect the
            // persisted choice without mutating a report that cannot be reloaded.
            recreateDiagnostics(activity);
            check("release diagnostics recording choice survives recreation", waitChecked(toggle, enabled));
            check("release diagnostics marker retains its enabled state", scrollSettingsToText(marker) && waitButtonEnabled(marker, enabled));
            return;
        }
        invoke(diagnostics, "clear", target);
        diagnosticWork(() -> null);
        check("paused diagnostics starts with an empty fixture", diagnosticRows().isEmpty());
        check("diagnostics ON toggle accepted", clickDiagnostic(toggle));
        check("recording ON enables test marker", revealDiagnostic(marker) && waitButtonEnabled(marker, true));
        check("enabled marker tap accepted", clickDiagnostic(marker));
        diagnosticWork(() -> null);
        check("enabled marker records events", diagnosticRows().stream().anyMatch(row -> row.contains("Rider marked a test moment")));
        check("diagnostics OFF toggle accepted", clickDiagnostic(toggle));
        check("recording OFF disables test marker", revealDiagnostic(marker) && waitButtonEnabled(marker, false));
        diagnosticWork(() -> null);
        List<String> pausedRows = diagnosticRows();
        byte[] pausedFile = read(diagnosticsFile);
        // Verify store behavior independently of the disabled Compose button.
        invoke(diagnostics, "mark", target);
        diagnosticWork(() -> null);
        check("paused recording ignores even a queued marker", pausedRows.equals(diagnosticRows()) && equal(pausedFile, read(diagnosticsFile)));
        recreateDiagnostics(activity);
        check("recording remains OFF after reopening", waitChecked(toggle, false) && !settings.getBoolean("recording_enabled", true));
        check("reopened paused marker stays disabled", scrollSettingsToText(marker) && waitButtonEnabled(marker, false));
        check("paused report can still be saved", scrollSettingsToText(resourceString("pod_connection_log_save")) &&
            waitButtonEnabled(resourceString("pod_connection_log_save"), true));
        check("paused report can still be copied", scrollSettingsToText(resourceString("pod_connection_log_copy")) &&
            waitButtonEnabled(resourceString("pod_connection_log_copy"), true));
        List<String> preview = new ArrayList<>(pausedRows); java.util.Collections.reverse(preview);
        check("paused report text remains readable", scrollSettingsToText(String.join("\n", preview)));
        check("paused report clear action remains available", clickDiagnostic(resourceString("pod_connection_log_clear")));
        check("paused report clear confirmation opens", waitText(resourceString("pod_connection_log_clear_title"), true));
        check("paused report clear confirmation accepted", clickDiagnostic(resourceString("pod_connection_log_clear")));
        diagnosticWork(() -> null);
        check("clear while paused erases history and preserves OFF", diagnosticRows().isEmpty() && !settings.getBoolean("recording_enabled", true));
        // Recreate resets scroll position after clearing a long report.
        recreateDiagnostics(resumed);
        check("diagnostics recording can resume", clickDiagnostic(toggle));
        check("resumed recording enables marker", revealDiagnostic(marker) && waitButtonEnabled(marker, true));
        check("resumed marker tap accepted", clickDiagnostic(marker));
        diagnosticWork(() -> null);
        check("new events recorded after resume", diagnosticRows().stream().anyMatch(row -> row.contains("Rider marked a test moment")));
        invoke(diagnostics, "setRecording", target, false);
        diagnosticWork(() -> null);
        noHardware("after diagnostics recording controls");
    }

    private void recreateDiagnostics(Activity activity) throws Exception {
        expectedActivity = PREFIX + "PodConnectionLogActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> { activity.recreate(); return null; });
        check("diagnostics activity reopened", activityReady.await(12, TimeUnit.SECONDS));
    }

    private boolean clickDiagnostic(String label) throws Exception {
        // Toolbar Clear remains visible while the report is scrolled. Other
        // controls are reached from a fresh top-of-screen activity when needed.
        if (!revealDiagnostic(label)) return false;
        AccessibilityNodeInfo node = findText(label);
        while (node != null && !node.isClickable()) node = node.getParent();
        return node != null && node.isEnabled() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private boolean revealDiagnostic(String label) throws Exception {
        getUiAutomation().clearCache();
        if (findText(label) != null) return true;
        for (int attempt = 0; attempt < 10; attempt++) {
            ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null) nodes.add(root);
            boolean moved = false;
            while (!nodes.isEmpty()) {
                AccessibilityNodeInfo node = nodes.removeFirst();
                if (node.isVisibleToUser() && node.isScrollable() &&
                    node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) { moved = true; break; }
                for (int i = 0; i < node.getChildCount(); i++) {
                    AccessibilityNodeInfo child = node.getChild(i); if (child != null) nodes.add(child);
                }
            }
            SystemClock.sleep(100); getUiAutomation().clearCache();
            if (findText(label) != null) return true;
            if (!moved) break;
        }
        return scrollSettingsToText(label);
    }

    private boolean waitChecked(String label, boolean checked) throws Exception {
        if (!revealDiagnostic(label)) return false;
        long end = SystemClock.elapsedRealtime() + 4_000;
        do {
            getUiAutomation().clearCache();
            AccessibilityNodeInfo node = findText(label);
            while (node != null && !node.isCheckable()) node = node.getParent();
            if (node != null && node.isChecked() == checked) return true;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < end);
        return false;
    }

    private Field diagnosticField(String name) throws Exception {
        Field field = diagnostics.getClass().getDeclaredField(name); field.setAccessible(true); return field;
    }

    private Object diagnosticWork(Work work) throws Exception {
        return diagnosticsWorker.submit(() -> work.run()).get(8, TimeUnit.SECONDS);
    }

    @SuppressWarnings("unchecked")
    private List<String> diagnosticRows() throws Exception {
        return (List<String>) diagnosticWork(() -> new ArrayList<>((List<String>) invoke(invoke(diagnostics, "getLines"), "getValue")));
    }

    private void restoreRideDiagnostics() throws Exception {
        invoke(diagnostics, "setRecording", target, false);
        diagnosticWork(() -> {
            android.content.SharedPreferences.Editor edit = diagnosticsPreferences.edit();
            if (originalRecordingKeyPresent) edit.putBoolean("recording_enabled", originalRecordingEnabled);
            else edit.remove("recording_enabled");
            if (!edit.commit()) throw new IllegalStateException("Could not restore diagnostic recording preference");
            Object buffer = payload.loadClass(PREFIX + "diagnostics.RideDiagnosticBuffer")
                .getDeclaredConstructor(List.class, boolean.class).newInstance(originalDiagnosticRows, originalRecordingEnabled);
            diagnosticField("buffer").set(null, buffer);
            invoke(diagnosticField("updates").get(null), "setValue", originalDiagnosticRows);
            invoke(diagnosticField("recordingUpdates").get(null), "setValue", originalRecordingEnabled);
            diagnosticField("dirty").setBoolean(null, false);
            // Any old scheduled flush observes dirty=false and cannot replace the
            // restored original bytes with a synthetic marker or cleared report.
            write(diagnosticsFile, originalDiagnosticsFile);
            write(diagnosticsBackup, originalDiagnosticsBackup);
            write(diagnosticsNew, originalDiagnosticsNew);
            return null;
        });
        check("original diagnostics report and recording preference restored", equal(read(diagnosticsFile), originalDiagnosticsFile) &&
            equal(read(diagnosticsBackup), originalDiagnosticsBackup) && equal(read(diagnosticsNew), originalDiagnosticsNew) &&
            diagnosticsPreferences.contains("recording_enabled") == originalRecordingKeyPresent &&
            diagnosticsPreferences.getBoolean("recording_enabled", true) == originalRecordingEnabled &&
            diagnosticRows().equals(originalDiagnosticRows));
        restoreDiagnostics = false;
    }

    private void exerciseNativeClockControls() throws Exception {
        noHardware("before native clock test presentation");
        check("bench shows parked native clock experiment", revealDiagnostic(resourceString("pod_clock_test_heading")));
        check("native clock test explains one-shot phone time and visual uncertainty", revealDiagnostic(resourceString("pod_clock_test_help")));
        for (String resource : new String[]{"pod_clock_test_night", "pod_clock_test_standard"}) {
            String label = resourceString(resource);
            check("native clock action disabled without remembered ready Pod: " + label,
                revealDiagnostic(label) && waitButtonEnabled(label, false));
        }
        check("native clock test explains fresh pre-display connection requirement", revealDiagnostic(resourceString("pod_clock_test_unavailable")));
        if (!uiOnly) {
            Object benchSession = singleton("ble.PodBenchSession");
            Object updates = fieldValue(benchSession, "updates");
            Object original = main(() -> invoke(updates, "getValue"));
            check("synthetic clock UI: existing disconnected snapshot available", original != null);
            Class<?> appearance = payload.loadClass(PREFIX + "core.protocol.PodAppearance");
            Object day = appearance.getField("DAY").get(null), night = appearance.getField("NIGHT").get(null);
            java.lang.reflect.Constructor<?> constructor = payload.loadClass(PREFIX + "ble.PodClockAppearanceTestState")
                .getDeclaredConstructor(boolean.class, appearance, appearance);
            constructor.setAccessible(true);
            Object[][] cases = {{night, null, "pod_clock_test_pending_night"}, {day, null, "pod_clock_test_pending_standard"},
                {null, night, "pod_clock_test_sent_night"}, {null, day, "pod_clock_test_sent_standard"}};
            try {
                for (Object[] test : cases) {
                    Object clock = constructor.newInstance(false, test[0], test[1]);
                    // Change presentation status only. Keep the actual disconnected
                    // phase, denied permission, evidence flags and transport owner.
                    Object presentation = invoke(original, "copy",
                        invoke(original, "getPhase"), invoke(original, "getMessage"), invoke(original, "getCandidates"),
                        invoke(original, "getHasRememberedPod"), invoke(original, "getSampleActive"), invoke(original, "getReceiverWrites"),
                        invoke(original, "getSampleConfirmable"), invoke(original, "getReferenceSampleActive"), invoke(original, "getReferenceClockAvailable"),
                        invoke(original, "getMode"), invoke(original, "getCanUseActiveConnection"), invoke(original, "getClockSyncPending"),
                        invoke(original, "getFollowingSampleConfirmable"), invoke(original, "getSymbolSweep"), invoke(original, "getSymbolSweepReport"), clock);
                    main(() -> { invoke(updates, "setValue", presentation); return null; });
                    String label = resourceString((String) test[2]);
                    check("synthetic clock UI distinguishes status: " + label, revealDiagnostic(label) && waitText(label, true));
                    for (String action : new String[]{"pod_clock_test_night", "pod_clock_test_standard"}) {
                        String actionLabel = resourceString(action);
                        check("synthetic clock UI keeps action disabled: " + actionLabel,
                            revealDiagnostic(actionLabel) && waitButtonEnabled(actionLabel, false));
                    }
                }
            } finally {
                main(() -> { invoke(updates, "setValue", original); return null; });
                check("synthetic clock UI restores original snapshot", main(() -> invoke(updates, "getValue")) == original);
                noHardware("after native clock presentation restoration");
            }
        }
        noHardware("after native clock test presentation");
    }

    private void exerciseSymbolSweepControls(Activity bench) throws Exception {
        noHardware("before visible symbol sweep controls");
        check("bench shows automatic symbol check", revealDiagnostic(resourceString("pod_sweep_title")));
        String start = resourceString("pod_sweep_start");
        check("bench shows the one-tap 54-symbol action", revealDiagnostic(start));
        check("symbol sweep start is disabled without a ready remembered Pod", waitButtonEnabled(start, false));
        check("bench explains the symbol sweep connection requirement", revealDiagnostic(resourceString("pod_sweep_connection_needed")));
        check("opening the bench does not show a running symbol sweep", findText(resourceString("pod_sweep_stop")) == null);
        check("idle symbol check does not keep the screen awake", !bool(main(() ->
            bench.findViewById(android.R.id.content).getKeepScreenOn())));
        // Read the actual debug/release Compose screen. Never click Start, seed
        // hardware evidence, start a service or inject a synthetic BLE link.
        SystemClock.sleep(600);
        getUiAutomation().waitForIdle(100, 3_000);
        android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
        check("symbol sweep idle layout screenshot captured", screenshot != null);
        File artifacts = target.getExternalFilesDir(null);
        check("symbol sweep screenshot directory available", artifacts != null);
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(new File(artifacts, "pod-symbol-sweep-idle.png"))) {
            check("symbol sweep idle layout screenshot saved", screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            screenshot.recycle();
        }
        noHardware("after visible symbol sweep controls");
        if (!uiOnly) exerciseSyntheticSweepUi(bench);
    }

    /** Debug-only Compose presentation fixture; it never reaches the transport's sweep owner. */
    private void exerciseSyntheticSweepUi(Activity bench) throws Exception {
        Object benchSession = singleton("ble.PodBenchSession");
        Field updatesField = benchSession.getClass().getDeclaredField("updates"); updatesField.setAccessible(true);
        Object updates = updatesField.get(null);
        Object original = main(() -> invoke(updates, "getValue"));
        check("synthetic sweep UI: existing idle bench snapshot available", original != null);
        Class<?> modelClass = payload.loadClass(PREFIX + "ble.PodSymbolSweep");
        java.lang.reflect.Constructor<?> constructor = modelClass.getDeclaredConstructor(); constructor.setAccessible(true);
        Object model = constructor.newInstance();
        Object day = payload.loadClass(PREFIX + "core.protocol.PodAppearance").getField("DAY").get(null);
        Object started = invoke(model, "start", day, 1_000L);
        Object token = invoke(invoke(started, "getCurrent"), "getToken");
        check("synthetic sweep UI: detached model accepts synthetic submission", bool(invoke(model, "onWriteSubmitted", token, 1_000L)));
        check("synthetic sweep UI: detached model accepts synthetic completion", bool(invoke(model, "onWriteCompleted", token, 1_010L)));
        Object preview = invoke(model, "getState");
        String report = "SYNTHETIC UI PREVIEW — no Pod connected, no hardware commands\n" +
            invoke(singleton("ble.PodSymbolSweepReport"), "text", preview, null);
        // Preserve every real connection/evidence flag. Only the screen's sweep
        // value and report are replaced; the transport owns no fixture model.
        Object presentation = invoke(original, "copy",
            invoke(original, "getPhase"), invoke(original, "getMessage"), invoke(original, "getCandidates"),
            invoke(original, "getHasRememberedPod"), invoke(original, "getSampleActive"), invoke(original, "getReceiverWrites"),
            invoke(original, "getSampleConfirmable"), invoke(original, "getReferenceSampleActive"), invoke(original, "getReferenceClockAvailable"),
            invoke(original, "getMode"), invoke(original, "getCanUseActiveConnection"), invoke(original, "getClockSyncPending"),
            invoke(original, "getFollowingSampleConfirmable"), preview, report, invoke(original, "getClockAppearanceTest"));
        try {
            noHardware("before synthetic sweep UI preview");
            main(() -> { invoke(updates, "setValue", presentation); return null; });
            check("synthetic sweep UI: progress visible", revealDiagnostic(String.format(java.util.Locale.ROOT,
                resourceString("pod_sweep_progress"), 1, 54)));
            check("synthetic sweep UI: current slot visible", waitText(resourceString("pod_sweep_slot_current"), true));
            check("synthetic sweep UI: straight sample visible", waitText(resourceString("guidance_straight"), true));
            check("synthetic sweep UI: frozen appearance visible", waitText(String.format(java.util.Locale.ROOT,
                resourceString("pod_sweep_appearance"), resourceString("pod_live_display_day")), true));
            check("synthetic sweep UI: missing-or-wrong marker enabled", waitButtonEnabled(resourceString("pod_sweep_mark_missing"), true));
            check("synthetic sweep UI: Stop action visible", waitText(resourceString("pod_sweep_stop"), true));
            check("synthetic sweep UI: ordinary sample controls hidden", findText(resourceString("pod_bench_library_open")) == null &&
                findText(resourceString("pod_bench_grant_nearby")) == null && findText(resourceString("pod_hardware_use_connected")) == null);
            check("synthetic sweep UI: running presentation keeps screen awake", bool(main(() ->
                bench.findViewById(android.R.id.content).getKeepScreenOn())));
            SystemClock.sleep(600);
            getUiAutomation().waitForIdle(100, 3_000);
            android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
            check("synthetic sweep UI: active layout screenshot captured", screenshot != null);
            File artifacts = target.getExternalFilesDir(null);
            check("synthetic sweep UI: screenshot directory available", artifacts != null);
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(new File(artifacts, "pod-symbol-sweep-synthetic-active.png"))) {
                check("synthetic sweep UI: active layout screenshot saved", screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
            } finally {
                screenshot.recycle();
            }
            noHardware("during synthetic sweep UI preview");
        } finally {
            main(() -> { invoke(updates, "setValue", original); return null; });
            check("synthetic sweep UI: original snapshot restored", main(() -> invoke(updates, "getValue")) == original);
            check("synthetic sweep UI: idle action restored", revealDiagnostic(resourceString("pod_sweep_start")) &&
                waitButtonEnabled(resourceString("pod_sweep_start"), false));
            check("synthetic sweep UI: screen-awake request cleared", !bool(main(() ->
                bench.findViewById(android.R.id.content).getKeepScreenOn())));
            noHardware("after synthetic sweep UI restoration");
        }
    }

    private void exerciseDefaultSymbolSettings() throws Exception {
        String title = String.format(java.util.Locale.ROOT, resourceString("maps_embedded_defaults_title"), 32);
        check("settings shows registered default count", waitText(title, true));
        check("settings explains defaults cover both arrows", waitText(resourceString("maps_embedded_defaults_status"), true));
        check("settings shows named default straight symbol", waitText(resourceString("guidance_straight"), true));
        check("settings shows named default left symbol", waitText(resourceString("guidance_left"), true));
        // Accessibility labels can arrive before the activity's slide-in finishes.
        // Keep this bounded wait in the harness so the artifact depicts the settled UI.
        SystemClock.sleep(600);
        getUiAutomation().waitForIdle(100, 3_000);
        android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
        check("default symbol layout screenshot captured", screenshot != null);
        File artifacts = target.getExternalFilesDir(null);
        check("default symbol screenshot directory available", artifacts != null);
        try (java.io.FileOutputStream output = new java.io.FileOutputStream(new File(artifacts, "pod-default-symbols.png"))) {
            check("default symbol layout screenshot saved", screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
        } finally {
            screenshot.recycle();
        }
        check("saved corrections section reachable below default grid", scrollSettingsToText(resourceString("maps_embedded_corrections_title")));
        if (!uiOnly) {
            check("empty corrections do not imply empty default registration", scrollSettingsToText(resourceString("maps_embedded_no_corrections")));
        }
    }

    private boolean scrollSettingsToText(String text) throws Exception {
        for (int attempt = 0; attempt < 12; attempt++) {
            // A screenshot/recreation can leave the framework's cached virtual
            // nodes stale. Re-read the live Compose semantics on every attempt.
            getUiAutomation().clearCache();
            AccessibilityNodeInfo found = findText(text);
            if (found != null && found.isVisibleToUser()) return true;
            ArrayDeque<AccessibilityNodeInfo> pending = new ArrayDeque<>();
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null) pending.add(root);
            boolean scrolled = false;
            JSONArray candidates = new JSONArray();
            int visited = 0;
            while (!pending.isEmpty() && visited++ < 512) {
                AccessibilityNodeInfo node = pending.removeFirst();
                if (node.isVisibleToUser() && (node.isScrollable() || node.getActionList().contains(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD))) {
                    boolean refreshed = node.refresh();
                    boolean accepted = refreshed && node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                    candidates.put(describe(node, 0).put("refreshed", refreshed).put("action_accepted", accepted));
                    if (accepted) { scrolled = true; break; }
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) pending.addLast(child);
                }
            }
            settingsScrollAttempts.put(new JSONObject().put("query", text).put("attempt", attempt)
                .put("action_accepted", scrolled).put("candidates", candidates));
            // Scroll actions animate asynchronously. A temporarily unavailable
            // action is retried from a fresh tree instead of ending the test.
            SystemClock.sleep(350);
            getUiAutomation().waitForIdle(100, 1_000);
        }
        getUiAutomation().clearCache();
        AccessibilityNodeInfo found = findText(text);
        return found != null && found.isVisibleToUser();
    }

    @Override public void callActivityOnCreate(Activity activity, Bundle savedState) {
        super.callActivityOnCreate(activity, savedState);
        restoredActivities.put(activity, savedState != null);
    }

    private void exerciseAssetsAndNativeLibrary() throws Exception {
        for (String name : new String[]{"gps-replay/sf-sunset-direct.json", "gps-replay/sf-sunset-reroute.json"}) {
            byte[] bytes;
            try (InputStream input = wrapped.getAssets().open(name)) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] block = new byte[4096]; int count;
                while ((count = input.read(block)) != -1) {
                    output.write(block, 0, count);
                    if (output.size() > 262144) throw new IllegalStateException("Replay asset too large");
                }
                bytes = output.toByteArray();
            }
            JSONArray points = new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)).getJSONArray("coordinates");
            check(name + " available through wrapped assets", points.length() >= 2 && points.length() <= 2000);
            boolean coordinates = true;
            for (int i = 0; i < points.length(); i++) {
                JSONArray point = points.getJSONArray(i);
                double lon = point.getDouble(0), lat = point.getDouble(1);
                coordinates &= point.length() == 2 && lon >= -180 && lon <= 180 && lat >= -90 && lat <= 90;
            }
            check(name + " contains bounded replay coordinates", coordinates);
        }
        // This existing native-method owner keeps its name under normal R8 JNI rules.
        // Initializing it triggers the payload's System.loadLibrary in both variants.
        Class<?> graphics = Class.forName("androidx.graphics.path.PathIteratorPreApi34Impl", true, payload);
        check("private graphics JNI library initializes through payload loader", graphics.getClassLoader() == payload);
    }

    @Override public void callActivityOnResume(Activity activity) {
        super.callActivityOnResume(activity);
        lastResumedClass = activity.getClass().getName();
        if (activity.getClass().getName().equals(expectedActivity)) {
            resumed = activity;
            if (!opened.contains(activity)) opened.add(activity);
            CountDownLatch ready = activityReady;
            activity.getWindow().getDecorView().postOnAnimation(ready::countDown);
        }
    }

    private void exerciseIncomingShare() throws Exception {
        expectedActivity = PREFIX + "MainActivity";
        resumed = null; activityReady = new CountDownLatch(1);
        main(() -> {
            target.startActivity(new Intent(Intent.ACTION_SEND).setClassName(TARGET, expectedActivity).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Golden Gate Park, San Francisco")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            return null;
        });
        check("incoming share reaches Main", activityReady.await(12, TimeUnit.SECONDS));
        String title = resourceString("shared_place_title");
        check("incoming public place opens review dialog", waitText(title, true));
        AccessibilityNodeInfo cancel = findText(resourceString("shared_place_cancel"));
        while (cancel != null && !cancel.isClickable()) cancel = cancel.getParent();
        check("shared place review can be cancelled", cancel != null && cancel.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        check("shared place review dismissed", waitText(title, false));
        check("cancelling share stays in Pod controls", (PREFIX + "MainActivity").equals(lastResumedClass));
        noHardware("after shared-place review");
    }

    private String resourceString(String name) {
        int id = wrapped.getResources().getIdentifier(name, "string", "dev.bettertripperpod.payload");
        if (id >>> 24 != 0x80) throw new IllegalStateException("Missing payload string " + name);
        return wrapped.getString(id);
    }
    private AccessibilityNodeInfo findText(String text) {
        AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
        return findText(root, text);
    }
    private AccessibilityNodeInfo findText(AccessibilityNodeInfo root, String text) {
        JSONArray visited = new JSONArray();
        JSONObject diagnostic = new JSONObject();
        lastAccessibilityDiagnostic = diagnostic;
        try {
            diagnostic.put("query", text).put("root", describe(root, 0)).put("nodes", visited);
            if (root == null || root.getPackageName() == null || !TARGET.contentEquals(root.getPackageName())) return null;
            ArrayDeque<NodeAtDepth> queue = new ArrayDeque<>();
            queue.add(new NodeAtDepth(root, 0));
            AccessibilityNodeInfo found = null;
            int count = 0;
            while (!queue.isEmpty() && count++ < 160) {
                NodeAtDepth item = queue.removeFirst();
                AccessibilityNodeInfo node = item.node;
                visited.put(describe(node, item.depth));
                if (found == null && node.isVisibleToUser() && node.getPackageName() != null && TARGET.contentEquals(node.getPackageName()) &&
                    text.contentEquals(node.getText() == null ? "" : node.getText())) found = node;
                if (item.depth < 20) {
                    for (int i = 0; i < node.getChildCount() && queue.size() < 160; i++) {
                        AccessibilityNodeInfo child = node.getChild(i);
                        if (child != null) queue.addLast(new NodeAtDepth(child, item.depth + 1));
                    }
                }
            }
            diagnostic.put("truncated", !queue.isEmpty()).put("match_found", found != null);
            return found;
        } catch (Exception error) {
            throw new IllegalStateException("Accessibility traversal failed", error);
        }
    }
    private static final class NodeAtDepth {
        final AccessibilityNodeInfo node; final int depth;
        NodeAtDepth(AccessibilityNodeInfo node, int depth) { this.node = node; this.depth = depth; }
    }
    private static JSONObject describe(AccessibilityNodeInfo node, int depth) throws Exception {
        JSONObject result = new JSONObject().put("depth", depth);
        if (node == null) return result.put("missing", true);
        String text = String.valueOf(node.getText());
        return result.put("class", String.valueOf(node.getClassName())).put("package", String.valueOf(node.getPackageName()))
            .put("text", text.length() > 100 ? text.substring(0, 100) : text).put("visible", node.isVisibleToUser())
            .put("clickable", node.isClickable()).put("enabled", node.isEnabled()).put("children", node.getChildCount())
            .put("scrollable", node.isScrollable()).put("actions", node.getActionList().toString());
    }
    private boolean waitText(String text, boolean present) {
        long end = SystemClock.elapsedRealtime() + 4_000;
        do {
            AccessibilityNodeInfo root = getUiAutomation().getRootInActiveWindow();
            if (root != null && root.getPackageName() != null && TARGET.contentEquals(root.getPackageName()) &&
                (findText(root, text) != null) == present &&
                (present || findText(root, resourceString("mirror_maps_trip")) != null)) return true;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < end);
        return false;
    }
    private boolean waitButtonEnabled(String text, boolean enabled) {
        long end = SystemClock.elapsedRealtime() + 4_000;
        do {
            AccessibilityNodeInfo node = findText(text);
            // Compose exposes the label as an enabled TextView and the actual
            // disabled action as its clickable generic-View ancestor.
            while (node != null && !node.isClickable()) node = node.getParent();
            try { lastAccessibilityDiagnostic.put("action_ancestor", describe(node, 0)); }
            catch (Exception error) { throw new IllegalStateException(error); }
            if (node != null && node.isVisibleToUser() && node.isEnabled() == enabled) return true;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < end);
        return false;
    }

    private JSONObject navigation(long observed, boolean left, boolean arrival, int route) throws Exception {
        return envelope(observed, 2).put("valid", true).put("routeId", route).put("routeGeneration", route)
            .put("metersToCurrent", 120).put("current", step(1, left)).put("following", step(2, !left))
            .put("rerouting", false).put("newRouteRequested", false).put("destinationReached", arrival)
            .put("completed", false).put("onRoute", true).put("locationPending", false);
    }
    private JSONObject step(int index, boolean left) throws Exception {
        return new JSONObject().put("index", index).put("drawable", "ic_turn_right").put("mirrored", left)
            .put("type", "3").put("side", left ? "1" : "2").put("subtype", "2");
    }
    private JSONObject envelope(long observed, int mode) throws Exception {
        return new JSONObject().put("schema", 1).put("kind", "navigation").put("profile", "11.129.0103")
            .put("sourceSession", session).put("sequence", ++sequence).put("sourceElapsedRealtimeNanos", observed).put("mode", mode);
    }
    private JSONObject off() throws Exception { return envelope(SystemClock.elapsedRealtimeNanos(), 1); }
    private void publish(JSONObject value) throws Exception {
        long received = SystemClock.elapsedRealtimeNanos();
        main(() -> invoke(host, "publish", value.toString(), received));
        main(() -> null); // Drain posted by the real façade, preserving original receipt and observation.
        check("publication " + value.getLong("sequence") + " observed by real facade",
            number(main(() -> invoke(invoke(source, "getLatest"), "getSequence"))) == value.getLong("sequence"));
    }
    private void approve(Object review, String name) throws Exception {
        Object maneuver = payload.loadClass(PREFIX + "core.model.Maneuver").getField(name).get(null);
        check("explicit " + name + " review accepted", review != null && bool(main(() -> invoke(attachment, "confirmEmbeddedTurn", review, maneuver))));
    }
    private Object state() throws Exception { return main(() -> invoke(invoke(attachment, "getState"), "getValue")); }
    private Object guidance() throws Exception { return invoke(state(), "getGuidance"); }
    private Object generation() throws Exception { return invoke(state(), "getGeneration"); }
    private Object following() throws Exception { return main(() -> invoke(invoke(attachment, "getFollowing"), "getValue")); }
    private String phase() throws Exception { return invoke(state(), "getPhase").toString(); }
    private String reason() throws Exception { return String.valueOf(invoke(state(), "getUnavailableReason")); }
    private String maneuver(Object value) throws Exception { return value == null ? null : invoke(value, "getManeuver").toString(); }

    private void noHardware(String stage) throws Exception {
        if (uiOnly || nativeInspect || nativeStream || connectionStartup) {
            for (String file : new String[]{"better-tripper-pod.pod-hardware-evidence", "better-tripper-pod.bench-pod"}) {
                check(stage + ": no stored hardware record " + file,
                    !new File(target.getNoBackupFilesDir(), file).exists() && !new File(target.getNoBackupFilesDir(), file + ".bak").exists());
            }
            boolean absent = true;
            for (ActivityManager.RunningServiceInfo running : target.getSystemService(ActivityManager.class).getRunningServices(1000)) {
                if (running.service.getClassName().equals(PREFIX + "ble.PodHardwareService")) absent = false;
            }
            check(stage + ": hardware service absent through Android", absent);
            return;
        }
        Object evidence = singleton("ble.PodHardwareEvidence");
        check(stage + ": no remembered verified Pod", main(() -> invoke(evidence, "verifiedPeer", target)) == null);
        Class<?> service = payload.loadClass(PREFIX + "ble.PodHardwareService");
        Field active = service.getDeclaredField("activeService"); active.setAccessible(true);
        check(stage + ": hardware service absent", main(() -> active.get(null)) == null);
        Object companion = service.getField("Companion").get(null);
        Object hardware = main(() -> invoke(invoke(companion, "getState"), "getValue"));
        check(stage + ": output not armed", !bool(invoke(hardware, "getMirrorArmed")) && !bool(invoke(hardware, "getActive")) && invoke(hardware, "getLink") == null);
    }

    private void cleanup() throws Exception {
        List<Throwable> failures = new ArrayList<>();
        if (screenChanged) attemptCleanup("restore screen", () -> {
            shell("input keyevent KEYCODE_WAKEUP"); waitInteractive(true);
            if (!target.getSystemService(PowerManager.class).isInteractive()) throw new IllegalStateException("Screen stayed off");
            screenChanged = false; return null;
        }, failures);
        if (attachment != null) attemptCleanup("stop attachment", () -> main(() -> invoke(attachment, "stop")), failures);
        if (!nativeStream && host != null && source != null) attemptCleanup("publish final OFF", () -> { publish(off()); return null; }, failures);
        if (restoreMappings) {
            attemptCleanup("clear test mappings", () -> main(() -> invoke(runtime, "reset")), failures);
            attemptCleanup("restore mapping base", () -> { write(mappingsFile, originalMappings); return null; }, failures);
            attemptCleanup("restore mapping backup", () -> { write(mappingsBackup, originalBackup); return null; }, failures);
            attemptCleanup("reload original mappings", () -> main(() -> invoke(runtime, "loadMappings")), failures);
            // AtomicFile.openRead can promote an existing backup; preserve the exact
            // pre-test disk state as well as its effective in-memory mappings.
            attemptCleanup("preserve exact base bytes", () -> { write(mappingsFile, originalMappings); return null; }, failures);
            attemptCleanup("preserve exact backup bytes", () -> { write(mappingsBackup, originalBackup); return null; }, failures);
            attemptCleanup("verify mapping restoration", () -> {
                check("original mapping files restored", equal(read(mappingsFile), originalMappings) && equal(read(mappingsBackup), originalBackup));
                return null;
            }, failures);
        }
        for (int i = opened.size() - 1; i >= 0; i--) {
            Activity activity = opened.get(i);
            attemptCleanup("finish " + activity.getClass().getSimpleName(), () -> main(() -> { activity.finish(); return null; }), failures);
        }
        if (restoreDiagnostics) attemptCleanup("restore original ride diagnostics", () -> { restoreRideDiagnostics(); return null; }, failures);
        if (restoreStartupPreferences) attemptCleanup("restore original startup preferences", () -> { restoreStartupPreferences(); return null; }, failures);
        if (restoreAppearancePreferences) attemptCleanup("restore original appearance preferences", () -> { restoreAutomaticAppearancePreferences(); return null; }, failures);
        if (!failures.isEmpty()) throw new Exception(failures.size() + " cleanup step(s) failed", failures.get(0));
    }

    private void attemptCleanup(String name, Work action, List<Throwable> failures) {
        try { action.run(); }
        catch (Throwable error) { failures.add(unwrap(error)); report("cleanup: " + name, unwrap(error).toString(), false); }
    }

    private void shell(String command) throws Exception {
        try (InputStream stream = new ParcelFileDescriptor.AutoCloseInputStream(getUiAutomation().executeShellCommand(command))) {
            byte[] buffer = new byte[512];
            while (stream.read(buffer) != -1) { /* Drain command completion; no device selection in app. */ }
        }
    }
    private void waitInteractive(boolean desired) {
        long end = SystemClock.elapsedRealtime() + 4_000;
        while (target.getSystemService(PowerManager.class).isInteractive() != desired && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50);
    }

    private Object singleton(String name) throws Exception { return payload.loadClass(PREFIX + name).getField("INSTANCE").get(null); }
    private interface Work { Object run() throws Exception; }
    private Object main(Work work) throws Exception {
        Object[] result = new Object[1]; Throwable[] failure = new Throwable[1];
        runOnMainSync(() -> { try { result[0] = work.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw new Exception(unwrap(failure[0]));
        return result[0];
    }
    private static Object invoke(Object owner, String name, Object... args) throws Exception {
        Class<?> type = owner instanceof Class<?> ? (Class<?>) owner : owner.getClass();
        for (Class<?> search = type; search != null; search = search.getSuperclass()) {
            for (Method method : search.getDeclaredMethods()) {
                if (!(method.getName().equals(name) || method.getName().startsWith(name + "$")) || method.getParameterTypes().length != args.length) continue;
                boolean matches = true;
                Class<?>[] types = method.getParameterTypes();
                for (int i = 0; i < types.length; i++) {
                    Class<?> expected = types[i] == long.class ? Long.class : types[i] == boolean.class ? Boolean.class : types[i] == int.class ? Integer.class : types[i];
                    if (args[i] != null && !expected.isInstance(args[i])) matches = false;
                }
                if (!matches) continue;
                method.setAccessible(true);
                return method.invoke(owner instanceof Class<?> ? null : owner, args);
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name + "/" + args.length);
    }
    private static Throwable unwrap(Throwable error) {
        while ((error instanceof InvocationTargetException || error.getClass() == Exception.class) && error.getCause() != null) error = error.getCause();
        return error;
    }
    private static long number(Object value) { return ((Number) value).longValue(); }
    private static boolean bool(Object value) { return Boolean.TRUE.equals(value); }
    private static byte[] read(File file) throws Exception { return file.exists() ? Files.readAllBytes(file.toPath()) : null; }
    private static void write(File file, byte[] bytes) throws Exception {
        if (bytes == null) Files.deleteIfExists(file.toPath()); else Files.write(file.toPath(), bytes);
    }
    private static boolean equal(byte[] a, byte[] b) { return java.util.Arrays.equals(a, b); }
    private void check(String name, boolean success) { report(name, success ? "PASS" : "FAIL", success); if (!success) throw new AssertionError(name); }
    private void report(String name, String detail, boolean success) {
        try { assertions.put(new JSONObject().put("name", name).put("result", detail)); }
        catch (Exception impossible) { throw new AssertionError(impossible); }
        if (success) passed++;
        Bundle progress = new Bundle(); progress.putString("stream", (success ? "PASS " : "FAIL ") + name + ": " + detail + "\n"); sendStatus(success ? 1 : -1, progress);
    }
}
