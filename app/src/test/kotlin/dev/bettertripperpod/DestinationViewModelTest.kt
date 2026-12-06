package dev.bettertripperpod

import dev.bettertripperpod.maps.MapsLaunchResult
import dev.bettertripperpod.maps.SharedPlaceImport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DestinationViewModelTest {
    @Test
    fun invalidShareReportsAGlobalErrorWithoutClosingTheRouteEditor() {
        val model = editingRoute()
        model.offerShare(null)

        assertTrue(model.state.value.editingRoute)
        assertEquals("Existing destination", model.state.value.query)
        assertEquals(R.string.shared_place_invalid, model.state.value.shareError)
        assertNull(model.state.value.sharedPlace)
        assertNull(model.state.value.errorMessage)
    }

    @Test
    fun opaqueHandoffFailureStaysVisibleAboveTheEditorAndPreservesInputErrors() {
        val model = editingRoute()
        model.setLaunchResult(MapsLaunchResult.InvalidDestination, R.string.invalid_destination)
        model.offerShare(opaque)
        model.setShareLaunchResult(MapsLaunchResult.Unavailable)

        assertTrue(model.state.value.editingRoute)
        assertEquals("Existing destination", model.state.value.query)
        assertNull(model.state.value.sharedPlace)
        assertEquals(R.string.maps_unavailable, model.state.value.shareError)
        assertEquals(R.string.invalid_destination, model.state.value.errorMessage)
    }

    @Test
    fun newReviewCancelAndSuccessfulHandoffClearShareStateWithoutClosingTheEditor() {
        val model = editingRoute()
        model.offerShare(null)
        model.offerShare(opaque)
        assertNull(model.state.value.shareError)
        model.dismissShare()
        assertNull(model.state.value.sharedPlace)
        assertNull(model.state.value.shareError)

        model.offerShare(null)
        model.dismissShare()
        assertNull(model.state.value.shareError)
        model.offerShare(opaque)
        model.setShareLaunchResult(MapsLaunchResult.Opened)
        assertNull(model.state.value.sharedPlace)
        assertNull(model.state.value.shareError)
        assertTrue(model.state.value.editingRoute)
        assertEquals("Existing destination", model.state.value.query)
    }

    @Test
    fun usingAReviewedPlaceReturnsToTheEditableDestinationAndClearsItsOldError() {
        val model = editingRoute()
        model.setLaunchResult(MapsLaunchResult.InvalidDestination, R.string.invalid_destination)
        model.offerShare(SharedPlaceImport.Draft("Reviewed cafe", null))
        model.useSharedPlace()

        assertEquals("Reviewed cafe", model.state.value.query)
        assertFalse(model.state.value.editingRoute)
        assertNull(model.state.value.sharedPlace)
        assertNull(model.state.value.shareError)
        assertNull(model.state.value.errorMessage)
    }

    private fun editingRoute() = DestinationViewModel().apply {
        setQuery("Existing destination")
        setEditingRoute(true)
    }

    private val opaque = SharedPlaceImport.Draft(null, "https://maps.app.goo.gl/example")
}
