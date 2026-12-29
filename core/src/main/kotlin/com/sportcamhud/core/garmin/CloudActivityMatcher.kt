package com.sportcamhud.core.garmin

/** Automatic cloud import requires one activity that covers every selected clip.
 * A short chapter inside a long activity is a valid match, unlike a duration-ratio test.
 */
object CloudActivityMatcher {
    data class Clip(val start: Long, val end: Long)
    fun best(candidates: List<ActivityCandidate>, clips: List<Clip>): ActivityCandidate? {
        if (clips.isEmpty() || clips.any { it.end <= it.start }) return null
        val tolerance = 10000L
        fun coverage(c: ActivityCandidate, v: Clip): Double =
            (minOf(c.end+tolerance,v.end)-maxOf(c.start-tolerance,v.start)).coerceAtLeast(0L).toDouble() / (v.end-v.start)
        val ranked = candidates.map { c -> c to clips.minOf { coverage(c,it) } }
            .filter { it.second >= 0.9 }
            .sortedWith(compareByDescending<Pair<ActivityCandidate,Double>> { it.second }
                .thenBy { kotlin.math.abs(it.first.start-clips.minOf { v -> v.start }) })
        // Avoid silently using an unrelated activity where two different records overlap the entire project.
        if (ranked.size>1 && ranked[0].second-ranked[1].second<0.05 &&
            kotlin.math.abs(ranked[0].first.start-ranked[1].first.start)<60000L) return null
        return ranked.firstOrNull()?.first
    }
}
