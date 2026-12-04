package dev.bettertripperpod.core.maps

import java.util.Locale

enum class DistanceTokenPosition {
    WHOLE_FIELD,
    LEADING,
    EMBEDDED,
}

data class DistanceTokenHint(val meters: Int, val position: DistanceTokenPosition)

/** Exposes bounded diagnostic hints without copying the surrounding notification text. */
object DistanceTokenProbe {
    const val MAX_FIELD_LENGTH = 160
    private const val MAX_HINTS = 4
    private const val WORD = """\p{L}\p{M}\p{N}\p{Pc}"""
    private const val SIGN = """+\-−﹢﹣＋－⁺⁻₊₋"""
    private const val NUMBER_SEPARATOR = """.,'’\u066B\u066C/\u2044:"""
    private const val SPACE = """[\p{Zs}\t]"""
    private const val NUMBER_RUN = """[\p{Nd}$NUMBER_SEPARATOR]+"""
    private val unitSymbols = mapOf(
        "km" to "km", "kilometer" to "km", "kilometers" to "km", "kilometre" to "km", "kilometres" to "km",
        "mi" to "mi", "mile" to "mi", "miles" to "mi",
        "ft" to "ft", "foot" to "ft", "feet" to "ft",
        "m" to "m", "meter" to "m", "meters" to "m", "metre" to "m", "metres" to "m",
    )
    private val unitPattern = unitSymbols.keys.joinToString("|")

    // Capture a whole number-like run so the strict parser can reject malformed values as a unit.
    private val candidates = Regex(
        """((?:[$SIGN]$SPACE*|(?<![$WORD$SIGN$NUMBER_SEPARATOR]))""" +
            """$NUMBER_RUN(?:$SPACE+$NUMBER_RUN)*)$SPACE*($unitPattern)(?![$WORD])""",
        RegexOption.IGNORE_CASE,
    )

    /** A token's position is evidence about the layout. Its role as a step distance is unknown. */
    fun inspect(field: String, locale: Locale): List<DistanceTokenHint> {
        if (field.length > MAX_FIELD_LENGTH) return emptyList()
        val text = field.filterNot(::isDirectionalControl).trim()
        return candidates.findAll(text).mapNotNull { candidate ->
            if (candidate.value.length > DistanceParser.MAX_TOKEN_LENGTH) return@mapNotNull null
            val (number, unit) = candidate.destructured
            val symbol = unitSymbols[unit.lowercase(Locale.ROOT)] ?: return@mapNotNull null
            val meters = DistanceParser.parseMeters("$number $symbol", locale) ?: return@mapNotNull null
            val position = when {
                candidate.range.first != 0 -> DistanceTokenPosition.EMBEDDED
                candidate.range.last == text.lastIndex -> DistanceTokenPosition.WHOLE_FIELD
                else -> DistanceTokenPosition.LEADING
            }
            DistanceTokenHint(meters, position)
        }.distinct().take(MAX_HINTS).toList()
    }

    private fun isDirectionalControl(character: Char): Boolean = character == '\u061C' ||
        character == '\u200E' || character == '\u200F' || character in '\u202A'..'\u202E' ||
        character in '\u2066'..'\u2069'
}
