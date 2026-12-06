package dev.bettertripperpod.maps

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Local-only share decoding. A URL's map viewport is never treated as its destination. */
internal object SharedPlaceImport {
    data class Draft(val place: String?, val mapsUrl: String?)

    private val urlPattern = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
    private val schemePattern = Regex("\\b[a-z][a-z0-9+.-]*:(?=\\S)", RegexOption.IGNORE_CASE)
    private val hosts = setOf("maps.google.com", "www.google.com", "google.com", "maps.app.goo.gl", "goo.gl")

    fun parse(text: String): Draft? {
        if (text.length !in 1..4_096 || text.any { it.isISOControl() && it !in "\r\n\t" }) return null
        val urls = urlPattern.findAll(text).map { it.value }.toList()
        if (urls.size > 1) return null
        val url = urls.singleOrNull()
        if (url == null) {
            if (schemePattern.containsMatchIn(text)) return null
            return MapsLauncher.validateDestination(text.trim())?.let { Draft(it, null) }
        }
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!isMapsLink(uri)) return null
        val parameters = runCatching {
            uri.rawQuery.orEmpty().split('&').mapNotNull { part ->
                val pair = part.split('=', limit = 2)
                if (pair.isNotEmpty() && pair[0].isNotEmpty()) decode(pair[0]) to decode(pair.getOrElse(1) { "" }) else null
            }
        }.getOrNull() ?: return null
        // Directions can contain multiple places. Import only an explicit destination, never origin/viewport.
        val queryPlaces = parameters.filter { it.first in setOf("query", "q", "destination") }
        if (queryPlaces.size > 1) return null
        if (queryPlaces.any { schemePattern.containsMatchIn(it.second) }) return null
        val explicit = queryPlaces.singleOrNull()?.second?.let(MapsLauncher::validateDestination)
        if (queryPlaces.isNotEmpty() && explicit == null) return null
        val surrounding = text.replace(url, "")
        if (schemePattern.containsMatchIn(surrounding)) return null
        val label = surrounding.lineSequence().map(String::trim)
            .filter(String::isNotEmpty).joinToString(", ").let(MapsLauncher::validateDestination)
        return Draft(explicit ?: label, url)
    }

    fun allowedUrl(url: String): Boolean = url.length <= 4_096 && runCatching { isMapsLink(URI(url)) }.getOrDefault(false)

    fun acceptsTextPayload(hasStream: Boolean, clipItems: Int, clipHasUriOrIntent: Boolean): Boolean =
        !hasStream && clipItems in 0..4 && !clipHasUriOrIntent

    private fun isMapsLink(uri: URI): Boolean {
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http") || uri.userInfo != null || uri.port !in setOf(-1, 443, 80)) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        if (host !in hosts) return false
        return when (host) {
            "www.google.com", "google.com" -> uri.path == "/maps" || uri.path.startsWith("/maps/")
            "goo.gl" -> uri.path.startsWith("/maps/")
            else -> true
        }
    }

    private fun decode(value: String): String = URLDecoder.decode(value, Charsets.UTF_8.name())
}
