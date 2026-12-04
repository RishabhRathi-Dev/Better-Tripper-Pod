package dev.bettertripperpod.maps

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import java.math.BigDecimal
import java.net.URLEncoder

internal const val MAPS_PACKAGE = "com.google.android.apps.maps"

enum class MapsTravelMode(internal val intentValue: String) {
    Driving("d"),
    TwoWheeler("l"),
}

enum class MapsLaunchResult {
    Opened,
    InvalidDestination,
    Unavailable,
}

object MapsLauncher {
    const val MAX_DESTINATION_LENGTH = 200
    const val MAX_QUERY_LENGTH = 200

    private val decimal = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)")
    private val latitudeLimit = BigDecimal.valueOf(90)
    private val longitudeLimit = BigDecimal.valueOf(180)

    fun launch(activity: Activity, rawDestination: String, mode: MapsTravelMode): MapsLaunchResult {
        val destination = validateDestination(rawDestination)
            ?: return MapsLaunchResult.InvalidDestination
        return openMaps(
            activity,
            "google.navigation:q=${Uri.encode(destination)}&mode=${mode.intentValue}",
        )
    }

    fun search(activity: Activity, rawQuery: String): MapsLaunchResult {
        val uri = searchUri(rawQuery) ?: return MapsLaunchResult.InvalidDestination
        return openMaps(activity, uri)
    }

    internal fun searchUri(rawQuery: String): String? {
        if (rawQuery.length > MAX_QUERY_LENGTH || rawQuery.any(Char::isISOControl)) return null
        val query = rawQuery.trim()
        if (query.isEmpty()) return null
        val encodedQuery = URLEncoder.encode(query, Charsets.UTF_8.name()).replace("+", "%20")
        return "geo:0,0?q=$encodedQuery"
    }

    private fun openMaps(activity: Activity, uri: String): MapsLaunchResult {
        val intent = Intent(Intent.ACTION_VIEW, uri.toUri()).setPackage(MAPS_PACKAGE)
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
