package com.estundnzettl.core.calc

import com.estundnzettl.core.model.PauseInterval

private val clock = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")

/** Minutes relative to shift start keep post-midnight times on the correct day. */
fun intervalPauseMinutes(start: String, end: String, intervals: List<PauseInterval>): Int? {
    if (!clock.matches(start) || !clock.matches(end)) return null
    val origin = parseTime(start)
    fun offset(time: String) = (parseTime(time) - origin + 1440) % 1440
    val shiftEnd = offset(end)
    val ranges = intervals.map { interval ->
        if (!clock.matches(interval.start) || !clock.matches(interval.end)) return null
        val from = offset(interval.start)
        val until = offset(interval.end)
        if (from >= until || until > shiftEnd) return null
        from to until
    }.sortedBy { it.first }
    if (ranges.zipWithNext().any { (a, b) -> a.second > b.first }) return null
    return ranges.sumOf { (from, until) -> until - from }
}
