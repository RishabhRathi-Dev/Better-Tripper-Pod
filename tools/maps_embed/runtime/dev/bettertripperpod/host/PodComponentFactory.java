package dev.bettertripperpod.host;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;

/** Public framework component boundary; Maps retains its original factory and loader. */
public final class PodComponentFactory extends AppComponentFactory {
    private AppComponentFactory original;

    private synchronized AppComponentFactory original(ClassLoader loader) {
        if (original == null) {
            try {
                original = (AppComponentFactory) loader.loadClass(PayloadConfig.ORIGINAL_FACTORY).getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException error) { throw new IllegalStateException("Original Maps component factory unavailable", error); }
        }
        return original;
    }

    @Override public ClassLoader instantiateClassLoader(ClassLoader loader, ApplicationInfo info) {
        ClassLoader result = original(loader).instantiateClassLoader(loader, info);
        PodHost.configure(result, info);
        return result;
    }

    @Override public Application instantiateApplication(ClassLoader loader, String name)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        Application app = original(loader).instantiateApplication(loader, name);
        PodHost.applicationCreated(app);
        return app;
    }

    @Override public Activity instantiateActivity(ClassLoader loader, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (PayloadConfig.isComponent("activity", name)) {
            ClassLoader isolated = PodHost.loader();
            if (intent != null) intent.setExtrasClassLoader(isolated);
            return PodHost.componentFactory().instantiateActivity(isolated, name, intent);
        }
        return original(loader).instantiateActivity(loader, name, intent);
    }

    @Override public Service instantiateService(ClassLoader loader, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (PayloadConfig.isComponent("service", name)) {
            ClassLoader isolated = PodHost.loader();
            if (intent != null) intent.setExtrasClassLoader(isolated);
            return PodHost.componentFactory().instantiateService(isolated, name, intent);
        }
        return original(loader).instantiateService(loader, name, intent);
    }

    @Override public BroadcastReceiver instantiateReceiver(ClassLoader loader, String name, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        if (PayloadConfig.isComponent("receiver", name)) {
            ClassLoader isolated = PodHost.loader();
            if (intent != null) intent.setExtrasClassLoader(isolated);
            return PodHost.componentFactory().instantiateReceiver(isolated, name, intent);
        }
        return original(loader).instantiateReceiver(loader, name, intent);
    }

    @Override public ContentProvider instantiateProvider(ClassLoader loader, String name)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        // Payload providers are forbidden by the assembler. Maps providers stay unchanged.
        return original(loader).instantiateProvider(loader, name);
    }
}
