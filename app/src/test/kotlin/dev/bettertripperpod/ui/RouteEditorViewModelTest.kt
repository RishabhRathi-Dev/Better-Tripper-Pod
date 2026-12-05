package dev.bettertripperpod.ui

import dev.bettertripperpod.maps.MapsLauncher
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteEditorViewModelTest {
    @Test
    fun routeRequestUsesTheEditedStopOrderAndPreservesTheFinalDestination() {
        val model = RouteEditorViewModel()
        val first = model.state.value.stops.single().id
        model.setStop(first, "First")
        model.addStop()
        val second = model.state.value.stops.last().id
        model.setStop(second, "Second")
        model.setDestination("Destination")

        model.moveStop(first, 1)
        model.moveStop(first, 1)
        assertEquals(listOf("Second", "First"), model.state.value.request().intermediateStops)
        assertEquals("Destination", model.state.value.request().destination)

        model.removeStop(second)
        model.removeStop(first)
        assertEquals(listOf("First"), model.state.value.request().intermediateStops)
    }

    @Test
    fun capsTheEditableListAtEightIntermediateStops() {
        val model = RouteEditorViewModel()
        repeat(MapsLauncher.MAX_INTERMEDIATE_STOPS + 1) { model.addStop() }
        assertEquals(MapsLauncher.MAX_INTERMEDIATE_STOPS, model.state.value.stops.size)
    }
}
