package dev.bettertripperpod.route

import android.content.res.AssetManager
import android.location.Location
import org.json.JSONObject

internal data class MockRoutePoint(val latitude: Double, val longitude: Double)

internal data class MockRouteSample(val point: MockRoutePoint, val bearing: Float)

internal class MockRoutePath private constructor(private val segments: List<Segment>) {
    val lengthMeters: Double = segments.last().endMeters

    fun sample(meters: Double): MockRouteSample {
        val distance = meters.coerceIn(0.0, lengthMeters)
        val found = segments.binarySearchBy(distance) { it.endMeters }
        val segment = segments[if (found < 0) -found - 1 else found]
        val fraction = (distance - segment.startMeters) / (segment.endMeters - segment.startMeters)
        val point = MockRoutePoint(
            latitude = segment.from.latitude + (segment.to.latitude - segment.from.latitude) * fraction,
            longitude = segment.from.longitude + (segment.to.longitude - segment.from.longitude) * fraction,
        )
        return MockRouteSample(point, segment.bearing)
    }

    private data class Segment(
        val from: MockRoutePoint,
        val to: MockRoutePoint,
        val startMeters: Double,
        val endMeters: Double,
        val bearing: Float,
    )

    companion object {
        private const val MAX_POINTS = 2_000
        private const val MAX_METERS = 5_000

        fun load(assets: AssetManager, mode: MockRouteMode): MockRoutePath {
            val json = assets.open(mode.asset).bufferedReader().use { JSONObject(it.readText()) }
            val coordinates = json.getJSONArray("coordinates")
            require(coordinates.length() in 2..MAX_POINTS)
            val points = List(coordinates.length()) { index ->
                val position = coordinates.getJSONArray(index)
                require(position.length() == 2)
                val longitude = position.getDouble(0)
                val latitude = position.getDouble(1)
                require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
                MockRoutePoint(latitude, longitude)
            }
            val results = FloatArray(2)
            var distance = 0.0
            val segments = points.zipWithNext().mapNotNull { (from, to) ->
                Location.distanceBetween(from.latitude, from.longitude, to.latitude, to.longitude, results)
                if (results[0] <= 0f) return@mapNotNull null
                val end = distance + results[0]
                val segment = Segment(from, to, distance, end, (results[1] + 360f) % 360f)
                distance = end
                segment
            }
            require(distance in 0.1..MAX_METERS.toDouble())
            return MockRoutePath(segments)
        }
    }
}
