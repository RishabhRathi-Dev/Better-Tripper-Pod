package dev.bettertripperpod.host;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;
import dalvik.system.DelegateLastClassLoader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.WeakHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import dev.bettertripperpod.bridge.NativeTurnBridge;

/** In-process, public-API host boundary. Only Android values cross the loader boundary. */
public final class PodHost {
    private static final Object SOURCE_LOCK = new Object();
    private static final WeakHashMap<Activity, Button> BUTTONS = new WeakHashMap<>();
    private static final WeakHashMap<Resources, ResourcesLoader> ATTACHED = new WeakHashMap<>();
    private static ClassLoader hostLoader;
    private static ApplicationInfo hostInfo;
    private static Application application;
    private static DelegateLastClassLoader payloadLoader;
    private static AppComponentFactory payloadFactory;
    private static ResourcesLoader resourcesLoader;
    private static volatile Method snapshotMethod;
    private static Method foregroundMethod;
    private static Throwable initializationFailure;
    private static boolean installed;
    private static String latest;
    private static long latestReceived;

    private PodHost() {}

    static synchronized void configure(ClassLoader loader, ApplicationInfo info) {
        hostLoader = loader;
        hostInfo = info;
    }

    static synchronized void applicationCreated(Application app) { application = app; }

    /** Called by the existing jkl.onCreate hook after Android attached the Application. */
    public static synchronized void install(Context context) {
        if (installed) return;
        Context app = context.getApplicationContext();
        if (!(app instanceof Application)) throw new IllegalStateException("Maps Application unavailable");
        application = (Application) app;
        if (hostLoader == null) hostLoader = context.getClassLoader();
        if (hostInfo == null) hostInfo = context.getApplicationInfo();
        installed = true;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity activity) {
                if (activity.getClass().getName().equals("com.google.android.maps.MapsActivity")) {
                    activity.getWindow().getDecorView().post(() -> addButton(activity));
                    // Only a boolean loader hint crosses this boundary. The payload
                    // rechecks its verified Pod record and runtime BLE permission.
                    if (payloadReady() || application.getSharedPreferences(
                            "better-tripper-pod.connection-startup", Context.MODE_PRIVATE)
                            .getBoolean("foreground_enabled", false)) {
                        try {
                            loader();
                            foregroundMethod.invoke(null, activity);
                        } catch (Exception | LinkageError unavailable) {
                            Log.e("PodHost", "Pod app-open handling failed: " + unavailable.getClass().getSimpleName());
                        }
                    }
                }
                if (payloadReady() && (activity.getClass().getName().equals("com.google.android.maps.MapsActivity")
                        || PayloadConfig.isComponent("activity", activity.getClass().getName())))
                    NativeTurnBridge.requestIdle();
            }
            @Override public void onActivityCreated(Activity activity, Bundle state) {}
            @Override public void onActivityStarted(Activity activity) {}
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {}
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {}
            @Override public void onActivityDestroyed(Activity activity) { BUTTONS.remove(activity); }
        });
    }

    private static void addButton(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        Button previous = BUTTONS.get(activity);
        if (previous != null && previous.getParent() != null) { previous.bringToFront(); return; }
        Button button = new Button(activity);
        button.setText("Pod"); button.setAllCaps(false); button.setContentDescription("Open Pod controls");
        button.setOnClickListener(view -> open(activity));
        float density = activity.getResources().getDisplayMetrics().density;
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams((int)(80 * density), (int)(48 * density), Gravity.END | Gravity.CENTER_VERTICAL);
        params.rightMargin = (int)(12 * density);
        activity.addContentView(button, params);
        BUTTONS.put(activity, button);
    }

    public static void open(Activity activity) {
        try {
            loader();
            activity.startActivity(new Intent().setClassName(activity.getPackageName(), "dev.bettertripperpod.MainActivity"));
        } catch (Exception | LinkageError unavailable) {
            Log.e("PodHost", "Pod initialization failed: " + unavailable.getClass().getSimpleName());
            Toast.makeText(activity, "Pod controls could not start", Toast.LENGTH_LONG).show();
        }
    }

    /** Cache passive source availability before the user ever opens Pod controls. */
    public static boolean isInterested() { return true; }

    private static synchronized boolean payloadReady() { return snapshotMethod != null; }

    public static void publish(String snapshot, long receivedNanos) {
        if (snapshot == null || snapshot.length() > 16_384) return;
        Method delivery;
        synchronized (SOURCE_LOCK) {
            latest = snapshot; latestReceived = receivedNanos; delivery = snapshotMethod;
        }
        if (delivery != null) deliver(delivery, snapshot, receivedNanos);
    }

    private static void deliver(Method method, String value, long received) {
        try { method.invoke(null, value, received); }
        catch (ReflectiveOperationException | LinkageError failure) {
            Log.e("PodHost", "Pod source delivery failed: " + failure.getClass().getSimpleName());
        }
    }

    public static synchronized ClassLoader loader() {
        if (initializationFailure != null) throw new IllegalStateException("Pod initialization previously failed in this process", initializationFailure);
        if (payloadLoader != null) return payloadLoader;
        if (application == null || hostInfo == null || hostLoader == null) throw new IllegalStateException("Host not attached");
        ResourcesLoader addedResources = null;
        ResourcesProvider addedProvider = null;
        try {
            android.content.pm.PackageInfo info = application.getPackageManager().getPackageInfo(application.getPackageName(), 0);
            if (!"11.129.0103".equals(info.versionName) || info.getLongVersionCode() != 1067529190L)
                throw new IllegalStateException("Unknown Maps profile");
            File payload = payloadFile();
            String abi = null;
            try (ZipFile zip = new ZipFile(payload)) {
                for (String candidate : Build.SUPPORTED_ABIS) {
                    if (zip.getEntry("lib/" + candidate + "/libandroidx.graphics.path.so") != null) { abi = candidate; break; }
                }
            }
            if (abi == null) throw new IllegalStateException("No payload native library for device ABI");
            DelegateLastClassLoader candidate = new DelegateLastClassLoader(payload.getAbsolutePath(),
                    payload.getAbsolutePath() + "!/lib/" + abi, hostLoader, false);
            ResourcesLoader resources = new ResourcesLoader();
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(payload, ParcelFileDescriptor.MODE_READ_ONLY)) {
                addedProvider = ResourcesProvider.loadFromApk(fd);
                resources.addProvider(addedProvider);
            }
            addedResources = resources;
            AppComponentFactory factory = (AppComponentFactory) candidate.loadClass("androidx.core.app.CoreComponentFactory").getDeclaredConstructor().newInstance();
            Class<?> facade = candidate.loadClass("dev.bettertripperpod.integration.EmbeddedRuntime");
            Method install = facade.getMethod("install", Application.class);
            Method onSnapshot = facade.getMethod("onSnapshot", String.class, long.class);
            Method isInterested = facade.getMethod("isInterested");
            Method onHostResumed = facade.getMethod("onHostResumed", Activity.class);
            // Publish the loader before facade initialization so attach wrappers can reenter.
            payloadLoader = candidate; resourcesLoader = resources; payloadFactory = factory; foregroundMethod = onHostResumed;
            attachResources(application.getResources());
            install.invoke(null, application);
            if (!Boolean.TRUE.equals(isInterested.invoke(null))) throw new IllegalStateException("Payload refused host profile");
            String replay; long replayReceived;
            synchronized (SOURCE_LOCK) {
                replay = latest; replayReceived = latestReceived; snapshotMethod = onSnapshot;
            }
            if (replay != null) deliver(onSnapshot, replay, replayReceived);
            // Post outside loader initialization/locks; a restored service also gets one attempt.
            new Handler(Looper.getMainLooper()).post(NativeTurnBridge::requestIdle);
            return payloadLoader;
        } catch (Exception | LinkageError error) {
            // Initialization may have run child static initializers or loaded JNI. Do not
            // retry with a second loader in this process or leave resource providers attached.
            initializationFailure = error;
            payloadLoader = null; resourcesLoader = null; payloadFactory = null; snapshotMethod = null; foregroundMethod = null;
            if (addedResources != null) {
                for (java.util.Iterator<java.util.Map.Entry<Resources, ResourcesLoader>> iterator = ATTACHED.entrySet().iterator(); iterator.hasNext();) {
                    java.util.Map.Entry<Resources, ResourcesLoader> entry = iterator.next();
                    if (entry.getValue() == addedResources) {
                        try { entry.getKey().removeLoaders(addedResources); } catch (RuntimeException ignored) { }
                        iterator.remove();
                    }
                }
                addedResources.clearProviders();
            }
            if (addedProvider != null) { try { addedProvider.close(); } catch (RuntimeException ignored) { } }
            throw new IllegalStateException("Embedded Pod payload unavailable", error);
        }
    }

    static synchronized AppComponentFactory componentFactory() { loader(); return payloadFactory; }

    /** Called from the payload's shared Activity/Service attachBaseContext wrappers. */
    public static Context wrap(Context base) {
        ClassLoader loader = loader();
        // ResourcesManager owns this Resources object. New package 0x80 cannot replace 0x7f;
        // the assembler additionally forbids asset path collisions with Maps.
        Resources resources = base.getResources();
        attachResources(resources);
        return new ContextWrapper(base) {
            @Override public ClassLoader getClassLoader() { return loader; }
            @Override public Resources getResources() { return resources; }
            @Override public AssetManager getAssets() { return resources.getAssets(); }
            @Override public Object getSystemService(String name) {
                if (LAYOUT_INFLATER_SERVICE.equals(name)) return LayoutInflater.from(base).cloneInContext(this);
                return super.getSystemService(name);
            }
            @Override public Context createConfigurationContext(Configuration configuration) {
                return wrap(base.createConfigurationContext(configuration));
            }
        };
    }

    private static synchronized void attachResources(Resources resources) {
        if (ATTACHED.get(resources) != resourcesLoader) {
            resources.addLoaders(resourcesLoader);
            ATTACHED.put(resources, resourcesLoader);
        }
    }

    private static File payloadFile() throws Exception {
        File directory = new File(application.getCodeCacheDir(), "better-tripper-pod");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new java.io.IOException("Payload directory unavailable");
        File target = new File(directory, "payload-" + PayloadConfig.SHA256 + ".apk");
        if (!target.isFile()) {
            File temporary = new File(directory, ".payload-" + PayloadConfig.SHA256 + "-" + android.os.Process.myPid() + "-" + System.nanoTime() + ".tmp");
            try (ZipFile apk = new ZipFile(hostInfo.sourceDir)) {
                ZipEntry entry = apk.getEntry(PayloadConfig.ASSET);
                if (entry == null || entry.getSize() != PayloadConfig.SIZE) throw new java.io.IOException("Payload asset absent");
                if (!temporary.createNewFile()) throw new java.io.IOException("Payload temporary file exists");
                try (InputStream input = apk.getInputStream(entry); FileOutputStream output = new FileOutputStream(temporary)) {
                    // Android 14 requires the DCL file read-only before any bytes are written.
                    if (!temporary.setReadOnly()) throw new java.io.IOException("Cannot protect payload");
                    byte[] buffer = new byte[65_536]; int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    output.getFD().sync();
                }
                if (temporary.length() != PayloadConfig.SIZE || !PayloadConfig.SHA256.equals(sha256(temporary)))
                    throw new SecurityException("Extracted payload integrity mismatch");
                if (!temporary.renameTo(target) && !target.isFile()) throw new java.io.IOException("Cannot publish payload");
            } finally {
                // A partial extraction is never published as executable code.
                if (temporary.exists() && !temporary.delete()) Log.w("PodHost", "Unused payload temporary file retained");
            }
        }
        if (target.length() != PayloadConfig.SIZE || !PayloadConfig.SHA256.equals(sha256(target)))
            throw new SecurityException("Payload integrity mismatch");
        if (!target.setReadOnly()) throw new java.io.IOException("Cannot protect existing payload");
        return target;
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[65_536]; int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        StringBuilder value = new StringBuilder();
        for (byte b : digest.digest()) value.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return value.toString();
    }
}
