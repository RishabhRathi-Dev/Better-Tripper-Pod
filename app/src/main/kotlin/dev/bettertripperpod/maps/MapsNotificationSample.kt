package dev.bettertripperpod.maps

import android.app.Notification
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Bundle
import android.widget.RemoteViews
import dev.bettertripperpod.core.maps.DistanceTokenHint
import dev.bettertripperpod.core.maps.DistanceTokenPosition
import dev.bettertripperpod.core.maps.DistanceTokenProbe
import java.util.Locale

internal data class MapsNotificationSample(
    val timeline: String,
    val hints: List<String>,
    val details: List<String>,
    val bitmap: MapsBitmapObservation? = null,
) {
    companion object {
        private const val MAX_TEXT_LINES = 4
        private const val MAX_PROGRESS = 1_000_000
        private val wording = listOf(
            Regex("^turn left\\b", RegexOption.IGNORE_CASE) to "left",
            Regex("^turn right\\b", RegexOption.IGNORE_CASE) to "right",
            Regex("^(continue|head|proceed) straight\\b", RegexOption.IGNORE_CASE) to "straight",
            Regex("^(your destination is|you have arrived)\\b", RegexOption.IGNORE_CASE) to "destination",
            Regex("^(rerouting|recalculating|gps signal lost)\\b", RegexOption.IGNORE_CASE) to "route interrupted",
                Regex("^resume navigation$", RegexOption.IGNORE_CASE) to "resume navigation wording",
        )
        private val textFields = listOf(
            Notification.EXTRA_TITLE to "Title",
            Notification.EXTRA_TITLE_BIG to "Expanded title",
            Notification.EXTRA_TEXT to "Text",
            Notification.EXTRA_BIG_TEXT to "Expanded text",
            Notification.EXTRA_SUB_TEXT to "Subtext",
            Notification.EXTRA_SUMMARY_TEXT to "Summary",
            Notification.EXTRA_INFO_TEXT to "Info text",
        )

        fun inspect(
            notification: Notification,
            locale: Locale,
            sessionElapsed: Long,
            displayState: String,
            sameKey: Boolean?,
            bitmapContext: Context? = null,
        ): MapsNotificationSample {
            val category = when (notification.category) {
                Notification.CATEGORY_NAVIGATION -> "navigation"
                Notification.CATEGORY_STATUS -> "status"
                Notification.CATEGORY_PROGRESS -> "progress"
                null -> "no category"
                else -> "other category"
            }
            val keyLabel = when (sameKey) {
                true -> "same key"
                false -> "first or different key"
                null -> "active snapshot"
            }
            val timeline = "${sessionElapsed / 1_000.0} s · $displayState · $category · $keyLabel"
            return try {
                val bitmap = if (bitmapContext != null && notification.category == Notification.CATEGORY_NAVIGATION) {
                    MapsBitmapProbe.inspect(bitmapContext, notification.getLargeIcon())
                } else {
                    null
                }
                describe(notification, locale, timeline, bitmap)
            } catch (_: RuntimeException) {
                MapsNotificationSample(timeline, listOf("The notification fields could not be read."), emptyList())
            }
        }

        @Suppress("DEPRECATION")
        private fun describe(
            notification: Notification,
            locale: Locale,
            timeline: String,
            bitmap: MapsBitmapObservation?,
        ): MapsNotificationSample {
            val extras = notification.extras
            val fields = textFields.map { (key, label) -> singleText(extras, key, label, locale) } +
                multipleText(extras, locale)
            val flags = notification.flags.toUInt().toString(16)
            val channel = if (notification.channelId.isNullOrEmpty()) "no channel ID" else "channel ID present"
            val largeIcon = iconLabel(notification.getLargeIcon())
            val layout = listOfNotNull(
                layoutLabel("compact", notification.contentView),
                layoutLabel("expanded", notification.bigContentView),
            ).joinToString().ifEmpty { "no custom layout" }
            val maneuverHints = fields.flatMap { it.maneuvers }.distinct().joinToString().ifEmpty { "none" }
            val allDistances = fields.flatMap { it.distances }.distinct()
            val standalone = allDistances.filter { it.position == DistanceTokenPosition.WHOLE_FIELD }
                .joinToString { "${it.meters} m" }.ifEmpty { "none" }
            val combined = fields.mapNotNull { field ->
                val tokens = field.distances.filterNot { it.position == DistanceTokenPosition.WHOLE_FIELD }
                if (tokens.isEmpty()) null else "${field.label} ${tokens.joinToString { describeDistance(it) }}"
            }.joinToString(" · ").ifEmpty { "none" }
            val hints = buildList {
                add("Large icon $largeIcon · $layout")
                if (bitmap != null) {
                    add("Bitmap ${bitmap.width} × ${bitmap.height} px · SHA-256 ${bitmap.fingerprint}")
                }
                add("English maneuver wording hints · $maneuverHints")
                add("Whole-field distance tokens · $standalone")
                add("Distances within text · $combined")
            }
            val details = listOfNotNull("Flags 0x$flags · $channel", progressLabel(extras)) + fields.map { field ->
                val fieldHints = field.maneuvers + field.distances.map(::describeDistance)
                val suffix = if (fieldHints.isEmpty()) "" else " · ${fieldHints.joinToString()}"
                "${field.label} · ${field.state}$suffix"
            }
            return MapsNotificationSample(timeline, hints, details, bitmap)
        }

        private fun describeDistance(distance: DistanceTokenHint): String {
            val position = when (distance.position) {
                DistanceTokenPosition.WHOLE_FIELD -> "whole field"
                DistanceTokenPosition.LEADING -> "leading"
                DistanceTokenPosition.EMBEDDED -> "embedded"
            }
            return "${distance.meters} m ($position)"
        }

        private fun progressLabel(extras: Bundle?): String? {
            if (extras == null) return null
            if (extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return "Progress · indeterminate"
            if (!extras.containsKey(Notification.EXTRA_PROGRESS) && !extras.containsKey(Notification.EXTRA_PROGRESS_MAX)) {
                return null
            }
            val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, -1)
            val value = extras.getInt(Notification.EXTRA_PROGRESS, -1)
            return if (max in 1..MAX_PROGRESS && value in 0..max) {
                "Progress indicator · $value / $max (unitless)"
            } else {
                "Progress indicator · unavailable"
            }
        }

        private fun iconLabel(icon: Icon?): String {
            if (icon == null) return "absent"
            return when (icon.type) {
                Icon.TYPE_RESOURCE -> if (icon.resPackage == MAPS_PACKAGE) "resource ${hex(icon.resId)}" else "resource"
                Icon.TYPE_BITMAP -> "bitmap"
                Icon.TYPE_ADAPTIVE_BITMAP -> "adaptive bitmap"
                Icon.TYPE_URI, Icon.TYPE_URI_ADAPTIVE_BITMAP -> "URI reference"
                Icon.TYPE_DATA -> "embedded data"
                else -> "other"
            }
        }

        private fun layoutLabel(label: String, layout: RemoteViews?): String? = layout?.let {
            if (it.`package` == MAPS_PACKAGE) "$label layout ${hex(it.layoutId)}" else "$label layout present"
        }

        private fun hex(id: Int): String = "0x${id.toUInt().toString(16)}"

        private fun singleText(extras: Bundle?, key: String, label: String, locale: Locale): Field {
            if (extras?.containsKey(key) != true) return Field(label, "absent")
            val text = extras.getCharSequence(key) ?: return Field(label, "unexpected field type")
            return shape(label, listOf(text), locale)
        }

        private fun multipleText(extras: Bundle?, locale: Locale): Field {
            val key = Notification.EXTRA_TEXT_LINES
            val label = "Text lines"
            if (extras?.containsKey(key) != true) return Field(label, "absent")
            val lines = extras.getCharSequenceArray(key) ?: return Field(label, "unexpected field type")
            if (lines.size > MAX_TEXT_LINES) return Field(label, "over size limit")
            return shape(label, lines.asList(), locale)
        }

        private fun shape(label: String, values: List<CharSequence?>, locale: Locale): Field {
            if (values.any { it == null }) return Field(label, "unexpected field type")
            if (values.any { checkNotNull(it).length > DistanceTokenProbe.MAX_FIELD_LENGTH }) {
                return Field(label, "over size limit")
            }
            val text = values.map { checkNotNull(it).toString().trim() }
            if (text.all(String::isEmpty)) return Field(label, "empty")
            val distancesByLine = text.map { DistanceTokenProbe.inspect(it, locale) }
            val instructionStarts = text.zip(distancesByLine).map { (line, distances) ->
                if (distances.any { it.position == DistanceTokenPosition.LEADING }) {
                    line.substringAfter('·', line).trimStart()
                } else {
                    line
                }
            }
            val maneuvers = wording.filter { (pattern, _) ->
                instructionStarts.any(pattern::containsMatchIn)
            }.map { it.second }
            val distances = distancesByLine.flatten().distinct()
            return Field(label, "text present", maneuvers, distances)
        }

        private data class Field(
            val label: String,
            val state: String,
            val maneuvers: List<String> = emptyList(),
            val distances: List<DistanceTokenHint> = emptyList(),
        )
    }
}
