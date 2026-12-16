package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Maneuver

/** Persisted corrections contain only an image digest, dimensions and a typed display symbol. */
internal data class MapsSymbolKey(val width: Int, val height: Int, val digest: String) {
    init {
        require(width in 1..512 && height in 1..512 && width * height <= 131_072)
        require(digest.length == 64 && digest.all { it in '0'..'9' || it in 'a'..'f' })
    }

    fun encode(): String = "$width:$height:$digest"

    companion object {
        fun decode(value: String): MapsSymbolKey? = runCatching {
            val parts = value.split(':')
            require(parts.size == 3)
            MapsSymbolKey(parts[0].toInt(), parts[1].toInt(), parts[2])
        }.getOrNull()
    }
}

internal data class MapsSymbolMapping(val key: MapsSymbolKey, val maneuver: Maneuver, val enabled: Boolean = true) {
    fun encode(): String = "${maneuver.name}:$enabled"

    companion object {
        /** Toggle only the current review's enabled flag; rendered UI state cannot rewrite its maneuver. */
        fun enabledUpdate(current: List<MapsSymbolMapping>, key: MapsSymbolKey, enabled: Boolean): MapsSymbolMapping? =
            current.firstOrNull { it.key == key }?.copy(enabled = enabled)

        fun decode(key: String, value: String): MapsSymbolMapping? = runCatching {
            val parts = value.split(':')
            require(parts.size == 2 && parts[1] in setOf("true", "false"))
            MapsSymbolMapping(requireNotNull(MapsSymbolKey.decode(key)), Maneuver.valueOf(parts[0]), parts[1] == "true")
        }.getOrNull()

        fun forProfile(current: String?, saved: String?, entries: Map<String, *>): List<MapsSymbolMapping> {
            if (current == null || current != saved) return emptyList()
            return entries.asSequence().filter { it.key != "profile" }.take(64)
                .mapNotNull { (key, value) -> (value as? String)?.let { decode(key, it) } }
                .sortedBy { it.key.encode() }.toList()
        }
    }
}
