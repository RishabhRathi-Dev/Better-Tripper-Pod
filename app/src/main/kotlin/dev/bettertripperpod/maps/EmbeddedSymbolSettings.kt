package dev.bettertripperpod.maps

import dev.bettertripperpod.core.model.Maneuver
import java.util.Properties

/** Persist only rider overrides. Built-in rules are registered from the Maps profile catalog. */
internal object EmbeddedSymbolSettings {
    const val MAX_CORRECTIONS = 64

    fun read(profile: EmbeddedSymbolProfile, properties: Properties): List<EmbeddedSymbolMapping> {
        if (!profile.accepts(properties.getProperty("profile"))) return emptyList()
        return properties.stringPropertyNames().filter { it.startsWith("symbol.") }.sorted().take(MAX_CORRECTIONS)
            .mapNotNull { name ->
                val key = name.removePrefix("symbol.")
                val value = properties.getProperty(name).split(':')
                if (key.length !in 1..512 || value.size != 2 || value[1] !in setOf("true", "false")) return@mapNotNull null
                val maneuver = runCatching { Maneuver.valueOf(value[0]) }.getOrNull() ?: return@mapNotNull null
                EmbeddedSymbolMapping(key, maneuver, value[1] == "true")
            }
    }

    fun write(profile: EmbeddedSymbolProfile, values: Collection<EmbeddedSymbolMapping>): Properties {
        require(values.size <= MAX_CORRECTIONS)
        return Properties().apply {
            setProperty("profile", profile.storageKey)
            values.forEach { setProperty("symbol.${it.symbolKey}", "${it.maneuver.name}:${it.enabled}") }
        }
    }
}
