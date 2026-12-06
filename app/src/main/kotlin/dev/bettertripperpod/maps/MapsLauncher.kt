package dev.bettertripperpod.maps

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import java.math.BigDecimal
import java.net.URLEncoder

internal const val MAPS_PACKAGE = "com.google.android.apps.maps"

enum class MapsTravelMode(internal val intentValue: String, internal val directionsValue: String) {
    Driving("d", "driving"),
    TwoWheeler("l", "two-wheeler"),
}

enum class MapsLaunchResult {
    Opened,
    InvalidDestination,
    RouteTooLong,
    Unavailable,
}

internal data class MapsRouteRequest(
    val intermediateStops: List<String>,
    val destination: String,
    val mode: MapsTravelMode,
)

object MapsLauncher {
    const val MAX_DESTINATION_LENGTH = 200
    const val MAX_QUERY_LENGTH = 200
    internal const val MAX_INTERMEDIATE_STOPS = 8
    private const val MAX_DIRECTIONS_URI_LENGTH = 2_048
    private const val DIRECTIONS_ENDPOINT = "https://www.google.com/maps/dir/"

    private val decimal = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)")
    private val latitudeLimit = BigDecimal.valueOf(90)
    private val longitudeLimit = BigDecimal.valueOf(180)

    fun launch(activity: Activity, rawDestination: String, mode: MapsTravelMode): MapsLaunchResult {
        val destination = validateDestination(rawDestination)
            ?: return MapsLaunchResult.InvalidDestination
        return openMaps(
            activity,
            "google.navigation:q=${Uri.encode(destination)}&mode=${mode.intentValue}".toUri(),
        )
    }

    internal fun launchDirections(activity: Activity, request: MapsRouteRequest): MapsLaunchResult {
        val parameters = directionsParameters(request) ?: return MapsLaunchResult.InvalidDestination
        val builder = DIRECTIONS_ENDPOINT.toUri().buildUpon()
        parameters.forEach { (name, value) -> builder.appendQueryParameter(name, value) }
        val uri = builder.build()
        if (uri.toString().length > MAX_DIRECTIONS_URI_LENGTH) return MapsLaunchResult.RouteTooLong
        return openMaps(activity, uri)
    }

    internal fun directionsParameters(request: MapsRouteRequest): Map<String, String>? {
        if (request.intermediateStops.size !in 1..MAX_INTERMEDIATE_STOPS) return null
        val destination = validateRoutePlace(request.destination) ?: return null
        val waypoints = request.intermediateStops.map { validateRoutePlace(it) ?: return null }
        return mapOf(
            "api" to "1",
            "destination" to destination,
            "waypoints" to waypoints.joinToString("|"),
            "travelmode" to request.mode.directionsValue,
            "dir_action" to "navigate",
        )
    }

    internal fun validateRoutePlace(raw: String): String? =
        raw.takeUnless { '|' in it }?.let(::validateDestination)

    fun search(activity: Activity, rawQuery: String): MapsLaunchResult {
        val uri = searchUri(rawQuery) ?: return MapsLaunchResult.InvalidDestination
        return openMaps(activity, uri.toUri())
    }

    internal fun openSharedPlace(activity: Activity, url: String): MapsLaunchResult =
        if (SharedPlaceImport.allowedUrl(url)) openMaps(activity, url.toUri()) else MapsLaunchResult.InvalidDestination

    internal fun searchUri(rawQuery: String): String? {
        if (rawQuery.length > MAX_QUERY_LENGTH || rawQuery.any(Char::isISOControl)) return null
        val query = rawQuery.trim()
        if (query.isEmpty()) return null
        val encodedQuery = URLEncoder.encode(query, Charsets.UTF_8.name()).replace("+", "%20")
        return "geo:0,0?q=$encodedQuery"
    }

    private fun openMaps(activity: Activity, uri: Uri): MapsLaunchResult {
        val target = if (dev.bettertripperpod.integration.PodEnvironment.isEmbedded()) activity.packageName else MAPS_PACKAGE
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(target)
        return try {
            activity.startActivity(intent)
            MapsLaunchResult.Opened
        } catch (_: ActivityNotFoundException) {
            MapsLaunchResult.Unavailable
        } catch (_: SecurityException) {
            MapsLaunchResult.Unavailable
        }
    }

    internal fun validateDestination(raw: String): String? {
        if (raw.length > MAX_DESTINATION_LENGTH || raw.any(Char::isISOControl)) return null
        val destination = raw.trim()
        val parts = destination.split(',', limit = 3).map(String::trim)
        if (parts.size == 2 && parts.all { it.isEmpty() || it.toDoubleOrNull() != null }) {
            val (latitude, longitude) = parts
            if (!decimal.matches(latitude) || !decimal.matches(longitude)) return null
            if (latitude.toBigDecimal().abs() > latitudeLimit || longitude.toBigDecimal().abs() > longitudeLimit) {
                return null
            }
            return "$latitude,$longitude"
        }
        return destination.takeIf { it.any(Char::isLetter) }
    }
}
