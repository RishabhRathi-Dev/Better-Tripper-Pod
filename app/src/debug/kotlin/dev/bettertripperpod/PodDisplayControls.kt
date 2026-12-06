package dev.bettertripperpod

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.ble.PodDisplayPreferences
import dev.bettertripperpod.ble.PodHardwareService
import dev.bettertripperpod.core.display.PodAppearancePreference
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsProbe
import dev.bettertripperpod.route.ForegroundCourse

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PodDisplayControls(ready: Boolean, mapsAttached: Boolean) {
    val context = LocalContext.current
    val preferences = remember(context) { PodDisplayPreferences(context) }
    val course = remember(context) { ForegroundCourse(context) }
    var appearance by remember(preferences) { mutableStateOf(preferences.appearance) }
    var compass by remember(preferences) { mutableStateOf(preferences.idleCompass) }
    var locationAllowed by remember(course) { mutableStateOf(course.authorized()) }
    var notificationsAllowed by remember(context) { mutableStateOf(MapsProbe.hasNotificationAccess(context)) }
    val mapsIdle by MapsAttachment.idleCompassAllowed.collectAsStateWithLifecycle()
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationAllowed = course.authorized()
    }
    LifecycleResumeEffect(context) {
        locationAllowed = course.authorized()
        notificationsAllowed = MapsProbe.hasNotificationAccess(context)
        onPauseOrDispose {}
    }
    val watchMaps = compass && ready && locationAllowed && notificationsAllowed
    LifecycleResumeEffect(watchMaps) {
        if (watchMaps) MapsAttachment.watchIdleCompass(context.applicationContext, true)
        onPauseOrDispose {
            if (watchMaps) MapsAttachment.watchIdleCompass(context.applicationContext, false)
        }
    }
    val useCourse = watchMaps && mapsIdle && !mapsAttached
    LifecycleResumeEffect(useCourse) {
        val owner = Any()
        if (useCourse) course.start { PodHardwareService.offerForegroundCompass(owner, it) }
        onPauseOrDispose {
            course.stop()
            PodHardwareService.offerForegroundCompass(owner, null)
        }
    }

    SectionTitle(stringResource(R.string.pod_live_display_heading))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (mode in PodDisplayPreferences.appearances) {
            val name = when (mode) {
                PodAppearancePreference.DAY -> R.string.pod_live_display_day
                PodAppearancePreference.NIGHT -> R.string.pod_live_display_night
                PodAppearancePreference.BY_LOCAL_TIME -> R.string.pod_live_display_by_time
                PodAppearancePreference.FOLLOW_APP -> continue
            }
            FilterChip(
                selected = appearance == mode,
                onClick = {
                    preferences.appearance = mode
                    appearance = mode
                },
                label = { Text(stringResource(name)) },
            )
        }
    }
    if (appearance == PodAppearancePreference.BY_LOCAL_TIME) {
        Text(stringResource(R.string.pod_live_display_time_description), style = MaterialTheme.typography.bodyMedium)
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
            value = compass,
            role = Role.Switch,
            onValueChange = {
                preferences.idleCompass = it
                compass = it
            },
        ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.pod_live_display_show_compass), modifier = Modifier.weight(1f))
        Switch(checked = compass, onCheckedChange = null)
    }
    if (compass) {
        Text(stringResource(R.string.pod_live_display_compass_description), style = MaterialTheme.typography.bodyMedium)
        if (!locationAllowed) {
            OutlinedButton(
                onClick = {
                    locationPermission.launch(arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.pod_live_display_grant_location))
            }
        }
        if (!notificationsAllowed) {
            Text(stringResource(R.string.pod_live_display_compass_notification_help), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
