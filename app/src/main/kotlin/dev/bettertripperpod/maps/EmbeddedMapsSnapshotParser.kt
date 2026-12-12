package dev.bettertripperpod.maps

import dev.bettertripperpod.ble.PodDistanceMotion

/** Bounded JSON input independent of Android so the actual wire parser is exercised on the JVM. */
internal object EmbeddedMapsSnapshotParser {
    fun parse(text: String): EmbeddedMapsPublication? = runCatching {
        val root = Json(text).read() as? Map<*, *> ?: error("object")
        fun number(name: String): Long = root[name] as? Long ?: error(name)
        fun bool(name: String): Boolean = root[name] as? Boolean ?: error(name)
        fun string(name: String, maximum: Int): String = (root[name] as? String)?.takeIf {
            it.length in 1..maximum && it.none(Char::isISOControl)
        } ?: error(name)
        check(number("schema") == 1L && string("kind", 32) == "navigation")
        val profile = string("profile", 80)
        val session = string("sourceSession", 80)
        val sequence = number("sequence")
        val observedNanos = number("sourceElapsedRealtimeNanos")
        check(observedNanos >= 0 && sequence > 0)
        val mode = number("mode").also { check(it in Int.MIN_VALUE..Int.MAX_VALUE) }.toInt()
        val reason = root["reason"]?.let { it as? String ?: error("reason") }?.also { check(it.length <= 80) }
        // A native extraction failure may occur before route/step fields exist.
        // Preserve its envelope for diagnostics, but never retain any attached
        // cue or terminal flag from a failed snapshot.
        if (mode != 2 || reason != null) return@runCatching EmbeddedMapsPublication(profile, session, sequence, observedNanos / 1_000_000, mode,
            error = reason, observedAtNanos = observedNanos)
        // Publisher 'valid' is historically all-or-nothing; independently validate
        // current and following availability instead of trusting that coarse flag.
        bool("valid")
        val routeId = number("routeId")
        val routeGeneration = number("routeGeneration")
        val meters = (root["metersToCurrent"] as? Number)?.toDouble() ?: error("distance")
        check(meters.isFinite())
        val rawFollowing = root["following"]
        val following = runCatching { step(rawFollowing) }.getOrNull()
        val nativeGuidanceVisible = root["nativeGuidanceVisible"]?.let { it as? Boolean ?: error("nativeGuidanceVisible") }
        EmbeddedMapsPublication(profile, session, sequence, observedNanos / 1_000_000, mode,
            routeGeneration, routeId, meters, runCatching { step(root["current"]) }.getOrNull(),
            following,
            bool("rerouting"), bool("newRouteRequested"), bool("destinationReached"), bool("completed"),
            bool("onRoute"), bool("locationPending"), reason, observedNanos,
            followingUnreadable = rawFollowing != null && following == null,
            nativeGuidanceVisible = nativeGuidanceVisible,
            motion = runCatching { motion(root["motion"], observedNanos) }.getOrNull())
    }.getOrNull()

    /** Bad optional motion disables prediction without losing an otherwise usable Maps turn. */
    private fun motion(value: Any?, cueNanos: Long): PodDistanceMotion? {
        val motion = value as? Map<*, *> ?: return null
        val speed = (motion["speedMetersPerSecond"] as? Number)?.toDouble() ?: return null
        val accuracy = (motion["speedAccuracyMetersPerSecond"] as? Number)?.toDouble() ?: return null
        val observed = motion["observedElapsedRealtimeNanos"] as? Long ?: return null
        if (!speed.isFinite() || speed !in 0.0..55.0 || !accuracy.isFinite() || accuracy !in 0.0..2.0 ||
            observed <= 0 || observed > cueNanos || cueNanos - observed > 1_000_000_000L) return null
        return PodDistanceMotion(speed, accuracy, observed / 1_000_000)
    }

    private fun step(value: Any?): EmbeddedMapsStep? {
        if (value == null) return null
        val step = value as? Map<*, *> ?: error("step")
        fun string(key: String): String = (step[key] as? String)?.takeIf {
            it.length in 1..128 && it.all { char -> char.isLetterOrDigit() || char in "_-" }
        } ?: error(key)
        val index = (step["index"] as? Long)?.takeIf { it in 0..Int.MAX_VALUE }?.toInt() ?: error("index")
        val drawable = string("drawable").also { check(it.first().isLowerCase()) }
        val mirrored = step["mirrored"] as? Boolean ?: error("mirrored")
        val exit = step["roundaboutExit"]?.let { (it as? Long)?.takeIf { n -> n in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt() ?: error("exit") }
        val drivingSide = step["drivingSide"]?.let { it as? String ?: error("drivingSide") }?.also { check(it in setOf("0", "1", "2")) }
        return EmbeddedMapsStep(index, drawable, mirrored, string("type"), string("side"), string("subtype"), exit, drivingSide)
    }

    private class Json(private val input: String) {
        private var at = 0
        private var nodes = 0
        fun read(): Any? {
            require(input.length in 1..16_384)
            val value = value(0)
            whitespace()
            check(at == input.length)
            return value
        }

        private fun value(depth: Int): Any? {
            check(depth <= 8 && ++nodes <= 256)
            whitespace()
            check(at < input.length)
            return when (input[at]) {
                '{' -> {
                    at++
                    val values = linkedMapOf<String, Any?>()
                    whitespace()
                    if (consume('}')) values else {
                        do {
                            whitespace(); val key = string(); check(!values.containsKey(key))
                            whitespace(); check(consume(':')); values[key] = value(depth + 1); whitespace()
                        } while (consume(','))
                        check(consume('}')); values
                    }
                }
                '[' -> {
                    at++
                    val values = mutableListOf<Any?>()
                    whitespace()
                    if (consume(']')) values else {
                        do { values += value(depth + 1); check(values.size <= 64); whitespace() } while (consume(','))
                        check(consume(']')); values
                    }
                }
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun string(): String {
            check(consume('"'))
            val result = StringBuilder()
            while (at < input.length) {
                val char = input[at++]
                if (char == '"') return result.toString()
                check(char >= ' ')
                if (char != '\\') result.append(char) else {
                    check(at < input.length)
                    result.append(when (val escaped = input[at++]) {
                        '"', '\\', '/' -> escaped
                        'b' -> '\b'; 'f' -> '\u000c'; 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'
                        'u' -> {
                            check(at + 4 <= input.length)
                            val code = input.substring(at, at + 4).toInt(16); at += 4; code.toChar()
                        }
                        else -> error("escape")
                    })
                }
                check(result.length <= 1024)
            }
            error("string")
        }

        private fun number(): Number {
            val start = at
            consume('-')
            if (!consume('0')) {
                check(at < input.length && input[at] in '1'..'9')
                while (at < input.length && input[at] in '0'..'9') at++
            }
            var decimal = false
            if (consume('.')) {
                decimal = true; check(at < input.length && input[at] in '0'..'9')
                while (at < input.length && input[at] in '0'..'9') at++
            }
            if (at < input.length && input[at] in "eE") {
                decimal = true; at++
                if (at < input.length && input[at] in "+-") at++
                check(at < input.length && input[at] in '0'..'9')
                while (at < input.length && input[at] in '0'..'9') at++
            }
            val token = input.substring(start, at)
            return if (decimal) token.toDouble().also { check(it.isFinite()) } else token.toLong()
        }
        private fun literal(token: String, result: Any?): Any? {
            check(input.startsWith(token, at)); at += token.length; return result
        }
        private fun consume(char: Char): Boolean = if (at < input.length && input[at] == char) { at++; true } else false
        private fun whitespace() { while (at < input.length && input[at] in " \t\r\n") at++ }
    }
}
