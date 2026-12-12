package dev.bettertripperpod.maps

/** Maps semantics survive a Pod payload update; a different Maps/Android profile does not. */
internal data class EmbeddedSymbolProfile(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val androidBuild: String,
) {
    val storageKey: String get() = "2|$packageName|$versionCode|$versionName|$androidBuild"

    fun accepts(stored: String?): Boolean {
        if (stored == storageKey) return true
        // R7/R8 bound overrides to APK installation time. Migrate only that
        // reviewed Maps profile, keeping package and Android identity exact.
        if (versionCode != 1067529190L || versionName != EmbeddedMapsSource.PROFILE) return false
        val prefix = "$packageName|$versionCode|"
        val legacy = stored?.takeIf { it.startsWith(prefix) }?.removePrefix(prefix) ?: return false
        val boundary = legacy.indexOf('|')
        if (boundary <= 0) return false
        val updatedAt = legacy.substring(0, boundary).toLongOrNull() ?: return false
        return updatedAt > 0 && legacy.substring(boundary + 1) == androidBuild
    }
}
