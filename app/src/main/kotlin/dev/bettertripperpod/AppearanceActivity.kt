package dev.bettertripperpod

import android.content.Intent
import android.os.Bundle
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bettertripperpod.ui.AppAppearancePreferences
import dev.bettertripperpod.ui.AppPalette
import dev.bettertripperpod.ui.AppScreen
import dev.bettertripperpod.ui.AppTheme
import dev.bettertripperpod.ui.AppearanceMode
import dev.bettertripperpod.ui.appAppearance

class AppearanceActivity : PodComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appearance by appAppearance()
            AppTheme {
                AppScreen(title = stringResource(R.string.appearance_title), onBack = ::finish) {
                    SectionTitle(stringResource(R.string.appearance_mode_label))
                    Column(Modifier.selectableGroup()) {
                        AppearanceMode.entries.forEach { mode ->
                            AppearanceChoice(stringResource(mode.label), appearance.mode == mode, onClick = {
                                AppAppearancePreferences.save(this@AppearanceActivity, appearance.copy(mode = mode))
                            })
                        }
                    }
                    HorizontalDivider()
                    SectionTitle(stringResource(R.string.appearance_palette_label))
                    val dark = appearance.mode.isDark(isSystemInDarkTheme())
                    Column(Modifier.selectableGroup()) {
                        AppPalette.entries.forEach { palette ->
                            AppearanceChoice(stringResource(palette.label), appearance.theme == palette, onClick = {
                                AppAppearancePreferences.save(this@AppearanceActivity, appearance.copy(theme = palette))
                            }) {
                                val colors = palette.colors(dark)
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (color in listOf(colors.primary, colors.surfaceVariant, colors.onSurface)) {
                                        Box(Modifier.size(18.dp).background(color, CircleShape))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppearanceAction() {
    val context = LocalContext.current
    val label = stringResource(R.string.appearance_title)
    val color = MaterialTheme.colorScheme.onSurface
    IconButton(
        onClick = { context.startActivity(Intent(context, AppearanceActivity::class.java)) },
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Canvas(Modifier.size(20.dp)) {
            drawArc(color, -90f, 180f, useCenter = true)
            drawCircle(color, style = Stroke(1.6.dp.toPx()))
        }
    }
}

@Composable
private fun AppearanceChoice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    preview: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = null)
        Text(label, Modifier.weight(1f))
        preview?.invoke()
    }
}
