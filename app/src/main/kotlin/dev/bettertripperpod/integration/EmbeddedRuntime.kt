package dev.bettertripperpod.integration

import android.app.Application
import dev.bettertripperpod.maps.EmbeddedMapsRuntime

/** Reflection boundary uses only boot-classloader types; no Kotlin type crosses into Maps. */
object EmbeddedRuntime {
    @JvmStatic fun install(application: Application) {
        PodEnvironment.markEmbedded()
        EmbeddedMapsRuntime.install(application)
    }
    @JvmStatic fun onSnapshot(snapshot: String, receivedElapsedRealtimeNanos: Long) =
        EmbeddedMapsRuntime.onSnapshot(snapshot, receivedElapsedRealtimeNanos)
    @JvmStatic fun isInterested(): Boolean = EmbeddedMapsRuntime.installed
}
