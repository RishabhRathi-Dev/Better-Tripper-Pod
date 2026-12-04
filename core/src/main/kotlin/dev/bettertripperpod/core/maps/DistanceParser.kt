package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.Guidance
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.util.Locale

object DistanceParser {
    const val MAX_TOKEN_LENGTH = 64

    private val metersPerUnit = mapOf(
        "m" to BigDecimal.ONE,
        "km" to BigDecimal("1000"),
        "ft" to BigDecimal("0.3048"),
        "mi" to BigDecimal("1609.344"),
    )
    private val distancePattern = Regex("""(.+?)(km|mi|ft|m)""")
    private val maxMeters = BigDecimal.valueOf(Guidance.MAX_DISTANCE_METERS.toLong())

    /** Parses a complete distance token. The caller supplies the context for the distance. */
    fun parseMeters(token: String, locale: Locale): Int? {
        if (token.length !in 1..MAX_TOKEN_LENGTH) return null
        val normalized = normalize(token).trim(' ').lowercase(Locale.ROOT)
        val match = distancePattern.matchEntire(normalized) ?: return null
        val (number, unit) = match.destructured
        val decimal = parseNumber(number.trimEnd(' '), DecimalFormatSymbols.getInstance(locale))
            ?: return null
        val factor = metersPerUnit.getValue(unit)
        val meters = decimal.multiply(factor).setScale(0, RoundingMode.HALF_UP)
        return meters.takeIf { it <= maxMeters }?.intValueExact()
    }

    private fun parseNumber(number: String, symbols: DecimalFormatSymbols): BigDecimal? {
        val decimalSeparator = symbols.decimalSeparator
        val groupingSeparator = normalize(symbols.groupingSeparator.toString()).single()
        val parts = number.split(decimalSeparator, limit = 3)
        if (parts.size > 2) return null

        val groups = parts[0].split(groupingSeparator)
        if (groups.any { !it.isAsciiNumber() }) return null
        if (groups.size > 1 && (groups[0].length > 3 || groups.drop(1).any { it.length != 3 })) {
            return null
        }

        val fraction = parts.getOrNull(1)
        if (fraction != null && !fraction.isAsciiNumber()) return null
        val whole = groups.joinToString("")
        return (if (fraction == null) whole else "$whole.$fraction").toBigDecimalOrNull()
    }

    private fun normalize(value: String): String = buildString(value.length) {
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            val digit = Character.digit(codePoint, 10)
            when {
                digit >= 0 -> append('0' + digit)
                Character.getType(codePoint) == Character.SPACE_SEPARATOR.toInt() -> append(' ')
                else -> appendCodePoint(codePoint)
            }
            index += Character.charCount(codePoint)
        }
    }

    private fun String.isAsciiNumber(): Boolean = isNotEmpty() && all { it in '0'..'9' }
}
