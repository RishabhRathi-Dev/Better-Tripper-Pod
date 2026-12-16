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
    private var icon: Icon? = null

    fun storageName(name: String): String = "better-tripper-pod.$name"

    fun wrap(base: Context): Context {
        // The payload requires the host's isolated resources and class loader.
        val host = base.classLoader.loadClass(HOST)
        return host.getMethod("wrap", Context::class.java).invoke(null, base) as Context
    }

    fun notificationIcon(context: Context): Icon {
        return icon ?: Icon.createWithBitmap(
            checkNotNull(context.getDrawable(R.drawable.ic_launcher)).toBitmap(64, 64),
        ).also { icon = it }
    }
}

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
        // Android's protected dumpsys path; no command receiver or test control.
        writer.println("${prefix}BetterTripperPod embedded=true installed=${EmbeddedMapsRuntime.installed}")
        writer.println("$prefix${EmbeddedMapsRuntime.summary()}")
    }
}

abstract class PodService : Service() {
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(PodEnvironment.wrap(newBase))
}
