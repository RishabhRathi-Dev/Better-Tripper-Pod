package dev.bettertripperpod.maps

/** Converts publication age once; wall-clock corrections never order notification callbacks. */
internal class MapsPostClock(private val maxAgeMillis: Long = 30_000) {
    data class Stamp(val observedAtMillis: Long?, val obsolete: Boolean = false)
    private var orderingPost: Long? = null
    private var latestPublication: Long? = null
    private val publications = linkedMapOf<Long, Long?>()
    private val retired = mutableListOf<LongRange>()
    private val previousEpochs = mutableListOf<LongRange>()
    private var currentEpoch: LongRange? = null
    private var ambiguousAfter: Long? = null
    private var clockOffset: Long? = null
    private var newClockEpoch = false

    fun reset() {
        orderingPost = null
        latestPublication = null
        publications.clear()
        retired.clear()
        previousEpochs.clear()
        currentEpoch = null
        ambiguousAfter = null
        clockOffset = null
        newClockEpoch = false
    }

    fun seed(postedAt: Long, observedAt: Long?, receivedAt: Long, wallNow: Long) {
        reset()
        remember(postedAt, observedAt)
        latestPublication = postedAt
        if (wallNow >= postedAt && wallNow - postedAt <= receivedAt) orderingPost = postedAt
        if (freshMapsObservation(observedAt, receivedAt, maxAgeMillis)) currentEpoch = postedAt..postedAt
        clockOffset = wallNow - receivedAt
    }

    fun capture(postedAt: Long, receivedAt: Long, wallNow: Long): Stamp {
        val offset = wallNow - receivedAt
        val shifted = clockOffset?.let { kotlin.math.abs(offset - it) > 100 } == true
        clockOffset = offset
        if (shifted) {
            currentEpoch?.let { retainRange(previousEpochs, it) }
            currentEpoch = null
            newClockEpoch = true
        }
        // An older callback may follow a newer active snapshot or pending post. It must not
        // replace that observation, even when its own publication is already too old to parse.
        val known = publications.containsKey(postedAt)
        if (known && postedAt != latestPublication) return Stamp(null, obsolete = true)
        if (!newClockEpoch && orderingPost?.let { postedAt < it } == true) {
            if (!known) remember(postedAt, null)
            return Stamp(null, obsolete = true)
        }
        // Eviction cannot erase evidence that this timestamp already belonged to a publication.
        // Merged retired ranges deliberately reject ambiguous new timestamps inside their bounds.
        if (!known) retired.firstOrNull { postedAt in it }?.let { range ->
            // Compacted range endpoints are exact retired identities. Interior timestamps may
            // be unseen gaps, so they withdraw rather than silently preserve the previous cue.
            if ((postedAt == range.first || postedAt == range.last) && postedAt != latestPublication) {
                return Stamp(null, obsolete = true)
            }
            return rejectAmbiguous(postedAt, receivedAt, wallNow)
        }
        // postTime alone cannot distinguish a delayed old-epoch post from a genuine new post
        // inside that epoch's observed span. Withdraw that ambiguity; timestamps outside it
        // remain eligible, and exact known publications retain their original age above.
        if (!known && previousEpochs.any { postedAt in it }) {
            // Withdrawal is a newer publication decision too. A delayed duplicate of the
            // preceding cue cannot restore it after this rejected publication took its place.
            // Only plausible past timestamps may advance the wall-time ordering fence.
            return rejectAmbiguous(postedAt, receivedAt, wallNow)
        }
        val original = publications[postedAt]
        val age = wallNow - postedAt
        // Future/pre-boot timestamps are retained as rejected identities, never ordering fences.
        if (wallNow >= postedAt && age in 0..receivedAt) orderingPost = postedAt
        if (known && original == null) return Stamp(null)
        if (age !in 0 until maxAgeMillis || age > receivedAt || wallNow < postedAt) {
            if (!known) {
                latestPublication = postedAt
                remember(postedAt, null)
            }
            // A delayed old-clock callback must leave the new epoch open for a genuine post.
            return Stamp(null)
        }
        val observation = receivedAt - age
        val stamped = if (known) minOf(checkNotNull(original), observation) else observation
        if (ambiguousAfter?.let { stamped < it } == true) {
            if (!known) remember(postedAt, null)
            return Stamp(null, obsolete = true)
        }
        if (!known) latestPublication = postedAt
        remember(postedAt, stamped)
        if (!freshMapsObservation(stamped, receivedAt, maxAgeMillis)) return Stamp(null)
        if (!known) currentEpoch = currentEpoch?.let { minOf(it.first, postedAt)..maxOf(it.last, postedAt) }
            ?: (postedAt..postedAt)
        if (!known) newClockEpoch = false
        return Stamp(stamped)
    }

    private fun rejectAmbiguous(postedAt: Long, receivedAt: Long, wallNow: Long): Stamp {
        latestPublication = postedAt
        remember(postedAt, null)
        val age = wallNow - postedAt
        if (wallNow >= postedAt && age in 0..receivedAt) orderingPost = postedAt
        ambiguousAfter = maxOf(ambiguousAfter ?: receivedAt, receivedAt)
        // Do not close a pending clock epoch. A fresh publication outside the ambiguous span
        // may use a lower wall timestamp, but must be observed after this withdrawal.
        return Stamp(null)
    }

    private fun remember(postedAt: Long, observedAt: Long?) {
        publications[postedAt] = observedAt
        if (publications.size <= 64) return
        val oldest = publications.keys.first()
        publications.remove(oldest)
        retainRange(retired, oldest..oldest)
    }

    private fun retainRange(ranges: MutableList<LongRange>, range: LongRange) {
        var merged = range
        val iterator = ranges.iterator()
        while (iterator.hasNext()) {
            val current = iterator.next()
            if (current.first <= merged.last && current.last >= merged.first) {
                merged = minOf(current.first, merged.first)..maxOf(current.last, merged.last)
                iterator.remove()
            }
        }
        ranges += merged
        ranges.sortBy { it.first }
        if (ranges.size > 8) {
            // Keep memory bounded without ever reviving an evicted publication. Combining the
            // closest intervals may withhold an ambiguous cue until a new timestamp or reattach.
            val index = (0 until ranges.lastIndex).minBy { i ->
                val gap = ranges[i + 1].first - ranges[i].last
                if (gap < 0) Long.MAX_VALUE else gap
            }
            ranges[index] = ranges[index].first..ranges[index + 1].last
            ranges.removeAt(index + 1)
        }
    }
}

/** Retain source histories across replacements; exceeding the bound requires explicit reattachment. */
internal class MapsSourceClocks {
    private val sources = mutableMapOf<String, MapsPostClock>()

    fun reset() = sources.clear()

    fun seed(source: String, postedAt: Long, observedAt: Long?, receivedAt: Long, wallNow: Long) {
        reset()
        if (source.isBlank() || source.length > 512) return
        sources[source] = MapsPostClock().apply { seed(postedAt, observedAt, receivedAt, wallNow) }
    }

    fun capture(source: String, postedAt: Long, receivedAt: Long, wallNow: Long): MapsPostClock.Stamp {
        if (source.isBlank() || source.length > 512 || source !in sources && sources.size >= 8) return MapsPostClock.Stamp(null)
        val clock = sources.getOrPut(source) { MapsPostClock() }
        return clock.capture(postedAt, receivedAt, wallNow)
    }
}

internal fun freshMapsObservation(observedAt: Long?, now: Long, maxAgeMillis: Long = 30_000): Boolean =
    observedAt != null && observedAt in 0..now && now - observedAt < maxAgeMillis

/** A one-shot, in-memory authorization; reconnects and process restarts cannot rearm it. */
internal class NextMapsTripWatch {
    var armedAt: Long? = null
        private set

    fun arm(now: Long, listenerReady: Boolean, accessGranted: Boolean, activeNavigationCount: Int?): Boolean {
        stop()
        if (!listenerReady || !accessGranted || activeNavigationCount != 0) return false
        armedAt = now
        return true
    }

    fun accepts(observedAt: Long?, now: Long): Boolean =
        armedAt?.let { armed -> observedAt != null && observedAt in armed..now && now - observedAt < 30_000 } == true

    fun acceptsSource(expectedSource: String, actualSource: String?, observedAt: Long?, now: Long): Boolean =
        actualSource != null && actualSource.length in 1..512 && actualSource.isNotBlank() &&
            actualSource == expectedSource && accepts(observedAt, now)

    fun stop() { armedAt = null }
}
