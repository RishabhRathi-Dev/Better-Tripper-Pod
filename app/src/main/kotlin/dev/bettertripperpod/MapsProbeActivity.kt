package dev.bettertripperpod

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.bettertripperpod.integration.PodComponentActivity
import dev.bettertripperpod.ui.AppTheme

class MapsProbeActivity : PodComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppTheme { EmbeddedMapsProbe(this, ::finish) } }
    }
}
