package dev.bettertripperpod

import android.os.Bundle
import android.content.Intent
import android.view.View
import dev.bettertripperpod.integration.PodComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.bettertripperpod.maps.MapsLaunchResult
import dev.bettertripperpod.maps.MapsAttachment
import dev.bettertripperpod.maps.MapsLauncher
import dev.bettertripperpod.maps.MapsTravelMode
import dev.bettertripperpod.maps.SharedPlaceImport
import dev.bettertripperpod.ui.AppTheme
import dev.bettertripperpod.ui.RouteEditorScreen
import dev.bettertripperpod.ui.RouteEditorViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class MainActivity : PodComponentActivity() {
    private val model: DestinationViewModel by viewModels {
        viewModelFactory { initializer { DestinationViewModel() } }
    }
    private val routeEditor: RouteEditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        if (savedInstanceState == null) receiveShare(intent)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            AppTheme {
                state.sharedPlace?.let { draft ->
                    AlertDialog(
                        onDismissRequest = model::dismissShare,
                        title = { Text(stringResource(R.string.shared_place_title)) },
                        text = { Text(draft.place ?: stringResource(R.string.shared_place_opaque)) },
                        confirmButton = {
                            TextButton(onClick = {
                                if (draft.place != null) model.useSharedPlace() else {
                                    val result = draft.mapsUrl?.let { MapsLauncher.openSharedPlace(this@MainActivity, it) }
                                        ?: MapsLaunchResult.InvalidDestination
                                    if (result == MapsLaunchResult.Opened) MapsAttachment.stop()
                                    model.setShareLaunchResult(result)
                                }
                            }) { Text(stringResource(if (draft.place != null) R.string.shared_place_use else R.string.shared_place_open)) }
                        },
                        dismissButton = { TextButton(onClick = model::dismissShare) { Text(stringResource(R.string.shared_place_cancel)) } },
                    )
                }
                state.shareError?.let { error ->
                    AlertDialog(
                        onDismissRequest = model::dismissShare,
                        title = { Text(stringResource(R.string.shared_place_title)) },
                        text = { Text(stringResource(error)) },
                        confirmButton = {
                            TextButton(onClick = model::dismissShare) { Text(stringResource(android.R.string.ok)) }
                        },
                    )
                }
                BackHandler(enabled = state.editingRoute && state.sharedPlace == null && state.shareError == null) {
                    model.setEditingRoute(false)
                }
                if (state.editingRoute) {
                    RouteEditorScreen(
                        model = routeEditor,
                        onBack = { model.setEditingRoute(false) },
                        onOpenRoute = ::openDirections,
                    )
                } else {
                    VariantHome(this@MainActivity) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            VariantGuidance(this@MainActivity)
                            DestinationActions(
                                state = state,
                                onQueryChange = model::setQuery,
                                onModeChange = model::setMode,
                                onSearch = ::openSearch,
                                onStart = ::startNavigation,
                                onPlanRoute = { model.setEditingRoute(true) },
                            )
                            OfflinePreparation()
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShare(intent)
    }

    private fun receiveShare(incoming: Intent) {
        if (incoming.action != Intent.ACTION_SEND || incoming.type != "text/plain") return
        val shared = runCatching {
            val clip = incoming.clipData
            val count = clip?.itemCount ?: 0
            val attachment = count > 4 || (0 until count).any { index ->
                val item = checkNotNull(clip).getItemAt(index)
                item.uri != null || item.intent != null
            }
            if (!SharedPlaceImport.acceptsTextPayload(incoming.hasExtra(Intent.EXTRA_STREAM), count, attachment)) null
            else incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)?.takeIf { it.length <= 4_096 }?.toString()
        }.getOrNull()
        // Keep only the reviewed draft in memory, not the original external payload on the activity.
        incoming.replaceExtras(null as Bundle?)
        incoming.clipData = null
        incoming.setDataAndType(null, null)
        model.offerShare(shared?.let(SharedPlaceImport::parse))
    }

    private fun openSearch() {
        val result = MapsLauncher.search(this, model.state.value.query)
        if (result == MapsLaunchResult.Opened) MapsAttachment.stop()
        model.setLaunchResult(result, R.string.invalid_search_query)
    }

    private fun startNavigation() {
        val (query, mode) = model.state.value
        val result = MapsLauncher.launch(this, query, mode)
        if (result == MapsLaunchResult.Opened) MapsAttachment.routeOpened()
        model.setLaunchResult(result, R.string.invalid_destination)
    }

    private fun openDirections() {
        val result = MapsLauncher.launchDirections(this, routeEditor.state.value.request())
        if (result == MapsLaunchResult.Opened) MapsAttachment.routeOpened()
        routeEditor.setLaunchResult(result)
    }
}

internal data class DestinationUiState(
    val query: String = "",
    val mode: MapsTravelMode = MapsTravelMode.Driving,
    val errorMessage: Int? = null,
    val editingRoute: Boolean = false,
    val sharedPlace: SharedPlaceImport.Draft? = null,
    val shareError: Int? = null,
)

internal class DestinationViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(DestinationUiState())
    val state = mutableState.asStateFlow()

    fun setQuery(query: String) = mutableState.update { it.copy(query = query, errorMessage = null) }

    fun setMode(mode: MapsTravelMode) = mutableState.update { it.copy(mode = mode) }

    fun setEditingRoute(editing: Boolean) = mutableState.update { it.copy(editingRoute = editing) }

    fun offerShare(draft: SharedPlaceImport.Draft?) = mutableState.update {
        it.copy(sharedPlace = draft, shareError = if (draft == null) R.string.shared_place_invalid else null)
    }

    fun dismissShare() = mutableState.update { it.copy(sharedPlace = null, shareError = null) }

    fun useSharedPlace() = mutableState.update {
        val place = it.sharedPlace?.place ?: return@update it
        it.copy(query = place, sharedPlace = null, shareError = null, editingRoute = false, errorMessage = null)
    }

    fun setShareLaunchResult(result: MapsLaunchResult) = mutableState.update {
        val error = when (result) {
            MapsLaunchResult.Opened -> null
            MapsLaunchResult.InvalidDestination -> R.string.shared_place_invalid
            MapsLaunchResult.RouteTooLong -> R.string.route_editor_too_long
            MapsLaunchResult.Unavailable -> R.string.maps_unavailable
        }
        it.copy(sharedPlace = null, shareError = error)
    }

    fun setLaunchResult(result: MapsLaunchResult, invalidMessage: Int) {
        val message = when (result) {
            MapsLaunchResult.Opened -> null
            MapsLaunchResult.InvalidDestination -> invalidMessage
            MapsLaunchResult.RouteTooLong -> R.string.route_editor_too_long
            MapsLaunchResult.Unavailable -> R.string.maps_unavailable
        }
        mutableState.update { it.copy(errorMessage = message) }
    }
}

@Composable
private fun DestinationActions(
    state: DestinationUiState,
    onQueryChange: (String) -> Unit,
    onModeChange: (MapsTravelMode) -> Unit,
    onSearch: () -> Unit,
    onStart: () -> Unit,
    onPlanRoute: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionTitle(stringResource(R.string.navigation_heading))
            val error = state.errorMessage
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                label = { Text(stringResource(R.string.destination_label)) },
                isError = error != null,
                supportingText = if (error != null) ({ Text(stringResource(error)) }) else null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    errorContainerColor = MaterialTheme.colorScheme.surface,
                ),
            )
            Button(onClick = onSearch, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.search_maps))
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.28f))
            SectionTitle(stringResource(R.string.direct_navigation_heading))
            Text(
                stringResource(R.string.direct_navigation_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TravelModeChoices(state.mode, onModeChange)
            OutlinedButton(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.launch_maps))
            }
            TextButton(onClick = onPlanRoute, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.route_editor_title))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TravelModeChoices(mode: MapsTravelMode, onModeChange: (MapsTravelMode) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        TravelModeOption(stringResource(R.string.driving), mode == MapsTravelMode.Driving) {
            onModeChange(MapsTravelMode.Driving)
        }
        TravelModeOption(stringResource(R.string.two_wheeler), mode == MapsTravelMode.TwoWheeler) {
            onModeChange(MapsTravelMode.TwoWheeler)
        }
    }
}

@Composable
private fun TravelModeOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.heightIn(min = 48.dp).selectable(
            selected = selected,
            onClick = onClick,
            role = Role.RadioButton,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label)
    }
}

@Composable
internal fun SectionTitle(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}
