package dev.bettertripperpod.integration

import android.app.Application
import android.app.Activity
import dev.bettertripperpod.ble.PodAppVisibility
import dev.bettertripperpod.maps.EmbeddedMapsRuntime

/** Reflection boundary uses only boot-classloader types; no Kotlin type crosses into Maps. */
object EmbeddedRuntime {
    @JvmStatic fun install(application: Application) {
        PodEnvironment.markEmbedded()
        PodAppVisibility.install(application)
        EmbeddedMapsRuntime.install(application)
    }
    @JvmStatic fun onSnapshot(snapshot: String, receivedElapsedRealtimeNanos: Long) =
        EmbeddedMapsRuntime.onSnapshot(snapshot, receivedElapsedRealtimeNanos)
    @JvmStatic fun onHostResumed(activity: Activity) = PodAppVisibility.resumed(activity)
    @JvmStatic fun isInterested(): Boolean = EmbeddedMapsRuntime.installed
}
