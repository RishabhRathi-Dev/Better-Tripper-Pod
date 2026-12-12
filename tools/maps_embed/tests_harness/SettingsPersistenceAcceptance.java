package dev.bettertripperpod.embeddedtest;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/** Three guarded phases separated by the operator's real am force-stop. Debug payload only. */
public final class SettingsPersistenceAcceptance extends Instrumentation {
    private static final String TARGET = "app.bettertripper.android.apps.maps";
    private static final String PREFIX = "dev.bettertripperpod.";
    private static final String BACKUP = "embedded-settings-persistence-backup.json";
    private static final String[] NAMES = {"pod-display", "appearance", "ride-diagnostics", "connection-startup"};
    private static final String[] LOGS = {"better-tripper-pod.pod-ride-diagnostics.log",
        "better-tripper-pod.pod-ride-diagnostics.log.bak", "better-tripper-pod.pod-ride-diagnostics.log.new"};
    private final JSONArray assertions = new JSONArray();
    private Context target, wrapped;
    private ClassLoader payload;
    private AtomicFile backup;
    private String phase;
    private int passed;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        phase = arguments == null ? "" : arguments.getString("phase", "");
        start();
    }

    @Override public void onStart() {
        Throwable failure = null;
        try {
            check("known persistence phase", phase.equals("seed") || phase.equals("verify") || phase.equals("restore"));
            target = getTargetContext();
            guard();
            backup = new AtomicFile(new File(target.getNoBackupFilesDir(), BACKUP));
            if (phase.equals("seed")) seed();
            else if (phase.equals("verify")) verify();
            else restore();
            noHardware();
        } catch (Throwable error) {
            failure = unwrap(error);
        }
        try {
            JSONObject report = new JSONObject().put("schema", 1).put("phase", phase)
                .put("package", TARGET).put("pid", Process.myPid()).put("success", failure == null)
                .put("passed", passed).put("hardware_commands", 0).put("assertions", assertions)
                .put("evidence", "saved settings across externally forced process death; no connection or sensor delivery proof");
            if (failure != null) report.put("failure", failure.getClass().getName() + ": " + failure.getMessage());
            Bundle result = new Bundle();
            result.putString("report", report.toString());
            result.putString("stream", "\nSETTINGS_PERSISTENCE " + (failure == null ? "PASS" : "FAIL") +
                " phase=" + phase + " assertions=" + passed + "\n" + report + "\n");
            finish(failure == null ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
        } catch (Exception error) { throw new AssertionError(error); }
    }

    private void guard() throws Exception {
        check("Google SDK phone user emulator only", "user".equals(Build.TYPE) &&
            ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)) &&
            "Google".equalsIgnoreCase(Build.MANUFACTURER) && Build.PRODUCT.startsWith("sdk_gphone"));
        check("exact target package", TARGET.equals(target.getPackageName()));
        PackageInfo info = target.getPackageManager().getPackageInfo(TARGET, 0);
        check("pinned Maps version", info.getLongVersionCode() == 1067529190L && "11.129.0103".equals(info.versionName));
        check("debug host for private payload reflection", (target.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        noHardware();
    }

    private void noHardware() throws Exception {
        check("Bluetooth connect permission denied", target.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED);
        check("Bluetooth scan permission denied", target.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED);
        for (String record : new String[]{"better-tripper-pod.pod-hardware-evidence", "better-tripper-pod.bench-pod"}) {
            for (String suffix : new String[]{"", ".bak", ".new"})
                check("no stored hardware record " + record + suffix, !new File(target.getNoBackupFilesDir(), record + suffix).exists());
        }
        boolean absent = true;
        for (ActivityManager.RunningServiceInfo service : target.getSystemService(ActivityManager.class).getRunningServices(1000)) {
            if (service.service.getClassName().startsWith(PREFIX) &&
                (service.service.getClassName().contains("PodHardware") || service.service.getClassName().contains("MockRouteReplay"))) absent = false;
        }
        check("no Pod or replay service is running", absent);
    }

    private void seed() throws Exception {
        check("no previous persistence backup", !backupExists());
        // Leave unfinished AtomicFile recovery to the app so this test cannot alter history.
        check("diagnostic history has no pending atomic recovery", !logFile(LOGS[1]).exists() && !logFile(LOGS[2]).exists());
        JSONObject original = new JSONObject().put("schema", 1).put("package", TARGET)
            .put("seed_pid", Process.myPid()).put("seed_complete", false).put("preferences", encodePreferences())
            .put("logs", logHashes());
        writeBackup(original); // Durable before the first preference setter.
        loadPayload();
        Object settings = newPodPreferences();
        Object calibration = newCalibration();
        Object fixed = payload.loadClass(PREFIX + "core.display.CompassMode").getField("FIXED_MOUNT").get(null);
        main(() -> {
            invoke(settings, "setIdleCompass", true);
            invoke(settings, "setCompassMode", fixed);
            invoke(settings, "setMountCalibration", calibration);
            Object palette = payload.loadClass(PREFIX + "ui.AppPalette").getField("AMBER").get(null);
            Object appearance = payload.loadClass(PREFIX + "ui.AppAppearance")
                .getDeclaredConstructor(palette.getClass()).newInstance(palette);
            invoke(singleton("ui.AppAppearancePreferences"), "save", wrapped, appearance);
            return null;
        });
        Object diagnostics = singleton("diagnostics.RideDiagnostics");
        invoke(diagnostics, "setRecording", wrapped, false);
        drainDiagnostics(diagnostics);
        check("save nonauthorizing startup hint", preferences("connection-startup").edit().putBoolean("foreground_enabled", true).commit());
        flushPreferences();
        assertSavedSettings(settings, calibration, diagnostics);
        Object confirmation = singleton("route.MountConfirmation");
        main(() -> { invoke(confirmation, "confirm", calibration); return null; });
        check("detached in-memory assertion exists only in seed process", bool(invoke(confirmation, "allows", calibration)));
        assertLogsUnchanged(original);
        noHardware();
        original.put("seed_complete", true);
        writeBackup(original);
        check("seed completion is durable", readBackup().getBoolean("seed_complete"));
    }

    private void verify() throws Exception {
        JSONObject original = readBackup();
        check("seed completed before verification", original.getBoolean("seed_complete"));
        check("verification runs in a new PID after force-stop", original.getInt("seed_pid") != Process.myPid());
        assertLogsUnchanged(original);
        loadPayload();
        Object diagnostics = singleton("diagnostics.RideDiagnostics");
        invoke(diagnostics, "start", wrapped);
        drainDiagnostics(diagnostics);
        Object settings = newPodPreferences();
        Object calibration = newCalibration();
        assertSavedSettings(settings, calibration, diagnostics);
        check("mount confirmation does not survive process death", !bool(invoke(singleton("route.MountConfirmation"), "allows", calibration)));
        assertLogsUnchanged(original);
    }

    private void assertSavedSettings(Object settings, Object calibration, Object diagnostics) throws Exception {
        check("idle Compass setting survives", bool(invoke(settings, "getIdleCompass")));
        check("mounted source survives", "FIXED_MOUNT".equals(invoke(settings, "getCompassMode").toString()));
        check("exact mount alignment and sensor basis survive", calibration.equals(invoke(settings, "getMountCalibration")));
        check("Pod appearance stays automatic", "BY_LOCAL_TIME".equals(invoke(settings, "getAppearance").toString()) &&
            !preferences("pod-display").contains("appearance"));
        Object appearance = main(() -> invoke(invoke(singleton("ui.AppAppearancePreferences"), "observe", wrapped), "getValue"));
        check("Amber palette survives without a manual brightness override", "amber".equals(invoke(invoke(appearance, "getTheme"), "getId")) &&
            !preferences("appearance").contains("mode"));
        check("diagnostic recording OFF survives in storage and worker state", preferences("ride-diagnostics").contains("recording_enabled") &&
            !preferences("ride-diagnostics").getBoolean("recording_enabled", true) &&
            !bool(invoke(invoke(diagnostics, "getRecordingEnabled"), "getValue")));
        check("loader startup hint survives without verified hardware evidence", preferences("connection-startup").getBoolean("foreground_enabled", false));
    }

    private void restore() throws Exception {
        if (!backupExists()) { check("no persistence backup needs restoration", true); return; }
        JSONObject original = readBackup();
        Map<String, Map<String, Object>> maps = decodePreferences(original.getJSONObject("preferences"));
        // No payload loading: restored legacy keys must not be immediately migrated again.
        for (String name : NAMES) {
            SharedPreferences.Editor editor = preferences(name).edit().clear();
            for (Map.Entry<String, Object> entry : maps.get(name).entrySet()) put(editor, entry.getKey(), entry.getValue());
            check("restore complete original " + name + " map", editor.commit() && maps.get(name).equals(preferences(name).getAll()));
        }
        assertLogsUnchanged(original);
        noHardware();
        backup.delete();
        check("own backup removed only after successful restoration", !backupExists());
    }
    private void loadPayload() throws Exception {
        Class<?> host = Class.forName(PREFIX + "host.PodHost", true, target.getClassLoader());
        Field loader = host.getDeclaredField("payloadLoader"); loader.setAccessible(true);
        check("cold process has not already loaded the payload", main(() -> loader.get(null)) == null);
        payload = (ClassLoader) main(() -> invoke(host, "loader"));
        wrapped = (Context) main(() -> invoke(host, "wrap", target));
        check("private payload class loader loaded", payload != target.getClassLoader());
    }

    private Object newPodPreferences() throws Exception {
        return main(() -> payload.loadClass(PREFIX + "ble.PodDisplayPreferences").getDeclaredConstructor(Context.class).newInstance(wrapped));
    }

    private Object newCalibration() throws Exception {
        return payload.loadClass(PREFIX + "core.display.MountCalibration")
            .getDeclaredConstructor(double.class, double.class, double.class, int.class).newInstance(0.0, -25.0, 3.0, 1);
    }

    private void drainDiagnostics(Object diagnostics) throws Exception {
        Field worker = diagnostics.getClass().getDeclaredField("worker"); worker.setAccessible(true);
        ((ExecutorService) worker.get(null)).submit(() -> {}).get(8, TimeUnit.SECONDS);
    }

    private SharedPreferences preferences(String name) { return target.getSharedPreferences("better-tripper-pod." + name, Context.MODE_PRIVATE); }
    private void flushPreferences() throws Exception {
        for (String name : NAMES) check("flush queued " + name + " writes", preferences(name).edit().commit());
    }

    private JSONObject encodePreferences() throws Exception {
        JSONObject result = new JSONObject();
        for (String name : NAMES) {
            JSONObject map = new JSONObject();
            for (Map.Entry<String, ?> entry : preferences(name).getAll().entrySet()) {
                Object value = entry.getValue(); JSONObject encoded = new JSONObject();
                if (value instanceof String) encoded.put("type", "string").put("value", value);
                else if (value instanceof Boolean) encoded.put("type", "boolean").put("value", value);
                else if (value instanceof Integer) encoded.put("type", "int").put("value", value.toString());
                else if (value instanceof Long) encoded.put("type", "long").put("value", value.toString());
                else if (value instanceof Float) encoded.put("type", "float").put("value", value.toString());
                else if (value instanceof Set) {
                    List<String> strings = new ArrayList<>();
                    for (Object item : (Set<?>) value) strings.add((String) item);
                    Collections.sort(strings); encoded.put("type", "string-set").put("value", new JSONArray(strings));
                } else throw new IllegalStateException("Unsupported saved preference type: " + name + "/" + entry.getKey());
                map.put(entry.getKey(), encoded);
            }
            result.put(name, map);
        }
        return result;
    }

    private Map<String, Map<String, Object>> decodePreferences(JSONObject encoded) throws Exception {
        if (encoded.length() != NAMES.length) throw new IllegalStateException("Unexpected preference scope in backup");
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (String name : NAMES) {
            JSONObject map = encoded.getJSONObject(name); Map<String, Object> decoded = new HashMap<>();
            java.util.Iterator<String> keys = map.keys();
            while (keys.hasNext()) {
                String key = keys.next(); JSONObject item = map.getJSONObject(key); Object value;
                switch (item.getString("type")) {
                    case "string": value = item.getString("value"); break;
                    case "boolean": value = item.getBoolean("value"); break;
                    case "int": value = Integer.valueOf(item.getString("value")); break;
                    case "long": value = Long.valueOf(item.getString("value")); break;
                    case "float": value = Float.valueOf(item.getString("value")); break;
                    case "string-set":
                        Set<String> strings = new HashSet<>(); JSONArray values = item.getJSONArray("value");
                        for (int i = 0; i < values.length(); i++) strings.add(values.getString(i));
                        value = strings; break;
                    default: throw new IllegalStateException("Unknown preference type in backup");
                }
                decoded.put(key, value);
            }
            result.put(name, decoded);
        }
        return result;
    }

    @SuppressWarnings("unchecked") private static void put(SharedPreferences.Editor editor, String key, Object value) {
        if (value instanceof String) editor.putString(key, (String) value);
        else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
        else if (value instanceof Integer) editor.putInt(key, (Integer) value);
        else if (value instanceof Long) editor.putLong(key, (Long) value);
        else if (value instanceof Float) editor.putFloat(key, (Float) value);
        else if (value instanceof Set) editor.putStringSet(key, (Set<String>) value);
        else throw new IllegalStateException("Unsupported restored preference type");
    }

    private boolean backupExists() {
        File base = backup.getBaseFile();
        return base.exists() || new File(base + ".bak").exists() || new File(base + ".new").exists();
    }

    private void writeBackup(JSONObject value) throws Exception {
        byte[] encoded = value.toString().getBytes(StandardCharsets.UTF_8);
        if (encoded.length > 1_048_576) throw new IllegalStateException("Unexpectedly large persistence backup");
        FileOutputStream stream = backup.startWrite();
        try {
            stream.write(encoded);
            stream.getFD().sync(); backup.finishWrite(stream);
        } catch (Exception error) { backup.failWrite(stream); throw error; }
    }

    private JSONObject readBackup() throws Exception {
        byte[] bytes = backup.readFully();
        if (bytes.length > 1_048_576) throw new IllegalStateException("Unexpectedly large persistence backup");
        JSONObject value = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (value.getInt("schema") != 1 || !TARGET.equals(value.getString("package")))
            throw new IllegalStateException("Unrecognized persistence backup");
        return value;
    }

    private File logFile(String name) { return new File(target.getNoBackupFilesDir(), name); }
    private JSONObject logHashes() throws Exception {
        JSONObject result = new JSONObject();
        for (String name : LOGS) result.put(name, hashOrAbsent(logFile(name)));
        return result;
    }
    private void assertLogsUnchanged(JSONObject original) throws Exception {
        JSONObject hashes = original.getJSONObject("logs");
        for (String name : LOGS) check("diagnostic history unchanged: " + name, hashes.getString(name).equals(hashOrAbsent(logFile(name))));
    }
    private String hashOrAbsent(File file) throws Exception {
        if (!file.exists()) return "absent";
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] bytes = new byte[8192]; int count;
            while ((count = input.read(bytes)) != -1) digest.update(bytes, 0, count);
        }
        StringBuilder hex = new StringBuilder();
        for (byte value : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return hex.toString();
    }

    private void check(String name, boolean condition) throws Exception {
        assertions.put(new JSONObject().put("name", name).put("passed", condition));
        if (!condition) throw new AssertionError(name);
        passed++;
    }
    private Object singleton(String name) throws Exception { return payload.loadClass(PREFIX + name).getField("INSTANCE").get(null); }
    private static boolean bool(Object value) { return Boolean.TRUE.equals(value); }
    private interface Work { Object run() throws Exception; }
    private Object main(Work work) throws Exception {
        Object[] result = new Object[1]; Throwable[] failure = new Throwable[1];
        runOnMainSync(() -> { try { result[0] = work.run(); } catch (Throwable error) { failure[0] = error; } });
        if (failure[0] != null) throw new Exception(unwrap(failure[0]));
        return result[0];
    }
    private static Object invoke(Object owner, String name, Object... args) throws Exception {
        Class<?> type = owner instanceof Class ? (Class<?>) owner : owner.getClass();
        for (Class<?> search = type; search != null; search = search.getSuperclass()) for (Method method : search.getDeclaredMethods()) {
            if (!(method.getName().equals(name) || method.getName().startsWith(name + "$")) || method.getParameterTypes().length != args.length) continue;
            boolean matches = true; Class<?>[] types = method.getParameterTypes();
            for (int i = 0; i < types.length; i++) {
                Class<?> expected = types[i] == boolean.class ? Boolean.class : types[i] == int.class ? Integer.class : types[i] == long.class ? Long.class : types[i];
                if (args[i] != null && !expected.isInstance(args[i])) matches = false;
            }
            if (matches) { method.setAccessible(true); return method.invoke(owner instanceof Class ? null : owner, args); }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }
    private static Throwable unwrap(Throwable error) {
        while ((error instanceof InvocationTargetException || error.getClass() == Exception.class) && error.getCause() != null) error = error.getCause();
        return error;
    }
}
