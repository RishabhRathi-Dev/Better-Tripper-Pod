package dev.bettertripperpod.integration

import android.app.Service
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.graphics.drawable.toBitmap
import dev.bettertripperpod.R
import dev.bettertripperpod.maps.EmbeddedMapsRuntime
import java.io.FileDescriptor
import java.io.PrintWriter

/** Only framework types cross the boundary to Maps' separate class loader. */
internal object PodEnvironment {
    private const val HOST = "dev.bettertripperpod.host.PodHost"
    private var embedded = false
    private var icon: Icon? = null

    fun isEmbedded(): Boolean = embedded
    fun markEmbedded() { embedded = true }
    fun storageName(name: String): String = if (embedded) "better-tripper-pod.$name" else name

    fun wrap(base: Context): Context {
        val host = try {
            base.classLoader.loadClass(HOST)
        } catch (_: ClassNotFoundException) {
            return base
        }
        // A present but broken host is an integration error; never fall back to
        // Maps' unrelated classes/resources and continue with an ambiguous context.
        val wrapped = host.getMethod("wrap", Context::class.java).invoke(null, base) as Context
        embedded = true
        return wrapped
    }

    fun notificationIcon(context: Context): Icon {
        if (!embedded) return Icon.createWithResource(context, R.drawable.ic_launcher)
        return icon ?: Icon.createWithBitmap(
            checkNotNull(context.getDrawable(R.drawable.ic_launcher)).toBitmap(64, 64),
        ).also { icon = it }
    }
}

/** Shared by standalone and embedded variants; no build-type feature switch. */
abstract class PodComponentActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(PodEnvironment.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        dev.bettertripperpod.ble.PodAppVisibility.install(application)
        savedInstanceState?.classLoader = javaClass.classLoader
        setTheme(R.style.Theme_BetterTripperPod)
        super.onCreate(savedInstanceState)
    }

    override fun dump(prefix: String, fd: FileDescriptor?, writer: PrintWriter, args: Array<out String>?) {
        super.dump(prefix, fd, writer, args)
        if (PodEnvironment.isEmbedded()) {
            // Android's protected dumpsys path; no command receiver or test control.
            writer.println("${prefix}BetterTripperPod embedded=true installed=${EmbeddedMapsRuntime.installed}")
            writer.println("$prefix${EmbeddedMapsRuntime.summary()}")
        }
    }
}

abstract class PodService : Service() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(PodEnvironment.wrap(newBase))
}
