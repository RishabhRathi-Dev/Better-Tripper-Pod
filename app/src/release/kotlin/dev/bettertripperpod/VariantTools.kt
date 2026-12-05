@file:Suppress("UNUSED_PARAMETER")

package dev.bettertripperpod

import android.app.Activity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.bettertripperpod.ui.AppScreen

@Composable
internal fun VariantHome(activity: Activity, podContent: @Composable ColumnScope.() -> Unit) {
    AppScreen(title = stringResource(R.string.app_name), actions = { AppearanceAction() }, content = podContent)
}

@Composable
internal fun VariantGuidance(activity: Activity) = Unit

@Composable
internal fun VariantPodStatus() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle(stringResource(R.string.pod_status_heading))
        Text(stringResource(R.string.pod_status_description))
    }
}

internal fun stopVariantGuidance() = Unit
