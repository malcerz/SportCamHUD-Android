package com.sportcamhud.core.export

/** Half-open intervals in the original source clock. Never modify source files. */
object ProjectCuts {
    fun normalize(ranges: List<Pair<Long, Long>>, duration: Long): List<Pair<Long, Long>> {
        val limit = duration.coerceAtLeast(0L)
        val sorted = ranges.map { (a,b) -> minOf(a,b).coerceIn(0L,limit) to maxOf(a,b).coerceIn(0L,limit) }
            .filter { it.second > it.first }.sortedBy { it.first }
        val result = mutableListOf<Pair<Long, Long>>()
        for ((a,b) in sorted) {
            val last = result.lastOrNull()
            if (last != null && a <= last.second) result[result.lastIndex] = last.first to maxOf(last.second,b)
            else result.add(a to b)
        }
        return result
    }

    fun kept(cuts: List<Pair<Long,Long>>, duration: Long): List<Pair<Long,Long>> {
        val result = mutableListOf<Pair<Long,Long>>()
        var start = 0L
        for ((a,b) in normalize(cuts,duration)) {
            if (a > start) result.add(start to a)
            start = b
        }
        if (start < duration) result.add(start to duration)
        return result
    }

    /** Find a retained segment and relative position from the original source clock.
     * Seeking into a cut snaps forward to the next retained frame, or to the
     * end of the last retained segment when the cut extends to project end.
     */
    fun locateKept(kept: List<Pair<Long, Long>>, sourcePosition: Long): Pair<Int, Long>? {
        for ((i, range) in kept.withIndex()) {
            val (start, end) = range
            if (sourcePosition < end) return i to (sourcePosition - start).coerceAtLeast(0L)
        }
        val last = kept.lastOrNull() ?: return null
        return kept.lastIndex to (last.second - last.first - 1).coerceAtLeast(0L)
    }

    /** Intersect an absolute project range with a single chapter, then localize. */
    fun local(range: Pair<Long,Long>, offset: Long, duration: Long): Pair<Long,Long>? {
        val a = maxOf(minOf(range.first, range.second), offset)
        val b = minOf(maxOf(range.first, range.second), offset + duration)
        return if (b > a) a-offset to b-offset else null
    }
}
