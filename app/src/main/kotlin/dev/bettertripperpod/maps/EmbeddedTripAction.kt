package dev.bettertripperpod.maps

/** The native feed can be available while Maps is idle or has no usable route. */
internal enum class TripOffer { WAITING, WATCH_NEXT, CANCEL_WATCH, ATTACH, DETACH }

internal val EmbeddedMapsSource.tripOffer: TripOffer
    get() {
        val publication = latest
        return when {
            state.generation != null -> TripOffer.DETACH
            !sourceAvailable -> TripOffer.WAITING
            watchingNextTrip -> TripOffer.CANCEL_WATCH
            idleCompassAllowed -> TripOffer.WATCH_NEXT
            publication?.mode == 2 && publication.error == null &&
                !publication.completed && !publication.destinationReached -> TripOffer.ATTACH
            else -> TripOffer.WAITING
        }
    }

/** Only a previously requested one-shot preview may follow an explicit route launch.
 * Move the time boundary forward so a queued older trip cannot consume that request.
 */
internal fun EmbeddedMapsSource.routeOpened(nowMillis: Long) {
    if (!watchingNextTrip || !watchNextTrip(nowMillis)) stop()
}

/** The visible button's explicit choice; native publications never call this command. */
internal enum class EmbeddedTripAction {
    PREVIEW, SEND_TO_POD;

    fun start(attach: () -> Long?, arm: (Long) -> Unit) {
        val generation = attach() ?: return
        if (this == SEND_TO_POD) arm(generation)
    }
}
