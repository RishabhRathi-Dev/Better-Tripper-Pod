package dev.bettertripperpod.maps

/** The visible button's explicit choice; native publications never call this command. */
internal enum class EmbeddedTripAction {
    PREVIEW, SEND_TO_POD;

    fun start(attach: () -> Long?, arm: (Long) -> Unit) {
        val generation = attach() ?: return
        if (this == SEND_TO_POD) arm(generation)
    }
}
