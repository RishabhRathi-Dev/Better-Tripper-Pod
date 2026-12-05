package dev.bettertripperpod.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bettertripperpod.R
import dev.bettertripperpod.SectionTitle
import dev.bettertripperpod.TravelModeChoices
import dev.bettertripperpod.maps.MapsLaunchResult
import dev.bettertripperpod.maps.MapsLauncher
import dev.bettertripperpod.maps.MapsRouteRequest
import dev.bettertripperpod.maps.MapsTravelMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class RouteStopDraft(val id: Int, val place: String = "")

internal data class RouteEditorState(
    val stops: List<RouteStopDraft> = listOf(RouteStopDraft(0)),
    val destination: String = "",
    val mode: MapsTravelMode = MapsTravelMode.Driving,
    val error: MapsLaunchResult? = null,
) {
    fun request(): MapsRouteRequest = MapsRouteRequest(stops.map { it.place }, destination, mode)
}

internal class RouteEditorViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(RouteEditorState())
    val state = mutableState.asStateFlow()

    fun setStop(id: Int, place: String) = edit {
        copy(stops = stops.map { if (it.id == id) it.copy(place = place) else it })
    }

    fun addStop() = edit {
        if (stops.size < MapsLauncher.MAX_INTERMEDIATE_STOPS) {
            copy(stops = stops + RouteStopDraft(stops.maxOf { it.id } + 1))
        } else {
            this
        }
    }

    fun removeStop(id: Int) = edit {
        if (stops.size > 1) copy(stops = stops.filterNot { it.id == id }) else this
    }

    fun moveStop(id: Int, offset: Int) = edit {
        val source = stops.indexOfFirst { it.id == id }
        val target = source + offset
        if (source !in stops.indices || target !in stops.indices) return@edit this
        val reordered = stops.toMutableList()
        reordered.add(target, reordered.removeAt(source))
        copy(stops = reordered.toList())
    }

    fun setDestination(value: String) = edit { copy(destination = value) }

    fun setMode(value: MapsTravelMode) = edit { copy(mode = value) }

    fun setLaunchResult(result: MapsLaunchResult) = mutableState.update {
        it.copy(error = result.takeUnless { it == MapsLaunchResult.Opened })
    }

    private fun edit(transform: RouteEditorState.() -> RouteEditorState) =
        mutableState.update { it.transform().copy(error = null) }
}

@Composable
internal fun RouteEditorScreen(
    model: RouteEditorViewModel,
    onBack: () -> Unit,
    onOpenRoute: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val showInvalid = state.error == MapsLaunchResult.InvalidDestination
    AppScreen(title = stringResource(R.string.route_editor_title), onBack = onBack) {
        state.stops.forEachIndexed { index, stop ->
            key(stop.id) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RoutePlaceField(
                        value = stop.place,
                        label = stringResource(R.string.route_editor_stop, index + 1),
                        showInvalid = showInvalid,
                        onChange = { model.setStop(stop.id, it) },
                    )
                    StopActions(
                        position = index + 1,
                        canMoveEarlier = index > 0,
                        canMoveLater = index < state.stops.lastIndex,
                        canRemove = state.stops.size > 1,
                        onMove = { model.moveStop(stop.id, it) },
                        onRemove = { model.removeStop(stop.id) },
                    )
                }
            }
        }
        OutlinedButton(
            onClick = model::addStop,
            enabled = state.stops.size < MapsLauncher.MAX_INTERMEDIATE_STOPS,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.route_editor_add_stop))
        }
        RoutePlaceField(
            value = state.destination,
            label = stringResource(R.string.route_editor_final_destination),
            showInvalid = showInvalid,
            onChange = model::setDestination,
        )
        SectionTitle(stringResource(R.string.route_editor_travel_mode))
        TravelModeChoices(state.mode, model::setMode)
        Text(stringResource(R.string.route_editor_check_in_maps))
        val errorMessage = when (state.error) {
            MapsLaunchResult.InvalidDestination -> R.string.route_editor_check_places
            MapsLaunchResult.RouteTooLong -> R.string.route_editor_too_long
            MapsLaunchResult.Unavailable -> R.string.maps_unavailable
            MapsLaunchResult.Opened, null -> null
        }
        if (errorMessage != null) {
            Text(
                stringResource(errorMessage),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Button(onClick = onOpenRoute, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.route_editor_open_maps))
        }
    }
}

@Composable
private fun RoutePlaceField(value: String, label: String, showInvalid: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        isError = showInvalid && MapsLauncher.validateRoutePlace(value) == null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun StopActions(
    position: Int,
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    canRemove: Boolean,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val earlier = stringResource(R.string.route_editor_stop_up, position)
    val later = stringResource(R.string.route_editor_stop_down, position)
    val remove = stringResource(R.string.route_editor_remove_stop, position)
    Row(modifier = Modifier.fillMaxWidth()) {
        TextButton(
            onClick = { onMove(-1) },
            enabled = canMoveEarlier,
            modifier = Modifier.weight(1f).semantics { contentDescription = earlier },
        ) {
            Text(stringResource(R.string.route_editor_up))
        }
        TextButton(
            onClick = { onMove(1) },
            enabled = canMoveLater,
            modifier = Modifier.weight(1f).semantics { contentDescription = later },
        ) {
            Text(stringResource(R.string.route_editor_down))
        }
        TextButton(
            onClick = onRemove,
            enabled = canRemove,
            modifier = Modifier.weight(1f).semantics { contentDescription = remove },
        ) {
            Text(stringResource(R.string.route_editor_remove))
        }
    }
}
