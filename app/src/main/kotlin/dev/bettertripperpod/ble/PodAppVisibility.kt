package dev.bettertripperpod.ble

import android.app.Activity
import android.app.Application
import android.os.Bundle
import dev.bettertripperpod.integration.PodEnvironment

/** One app-open session across Maps and its Pod screens; internal navigation is not a new opening. */
internal object PodAppVisibility : Application.ActivityLifecycleCallbacks {
    private var installed: Application? = null
    private val session = PodAppOpenSession()

    fun install(application: Application) {
        if (installed === application) return
        check(installed == null)
        installed = application
        application.registerActivityLifecycleCallbacks(this)
    }

    /** Also seeds the already-resumed Maps activity when its lazy payload is first loaded. */
    fun resumed(activity: Activity) {
        if (!owns(activity)) return
        if (session.resumed(activity)) PodHardwareService.newForegroundSession()
        PodHardwareService.foreground(activity)
    }

    private fun owns(activity: Activity): Boolean = activity.javaClass.name.startsWith("dev.bettertripperpod.") ||
        PodEnvironment.isEmbedded() && activity.javaClass.name == "com.google.android.maps.MapsActivity"

    override fun onActivityStarted(activity: Activity) { if (owns(activity)) session.started(activity) }
    override fun onActivityResumed(activity: Activity) = resumed(activity)
    override fun onActivityStopped(activity: Activity) {
        if (owns(activity)) session.stopped(activity, activity.isChangingConfigurations)
    }
    override fun onActivityDestroyed(activity: Activity) { session.destroyed(activity) }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
