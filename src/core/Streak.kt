package com.israk.jobprep.core

enum class DayMark { NONE, KEPT, COMPLETE, SPARE, PAUSE, MISSED, TODAY }

data class StreakState(val length: Int, val spare: Int, val toNextSpare: Int, val best: Int, val marks: Map<Long, DayMark>)

/**
 * A day counts when at least [LEAST] questions were answered or reviewed, however big the daily goal is.
 * Two spare days are ready from the start and one more is earned every seven days. A missed day uses one by itself.
 */
object Streak {
    const val LEAST = 5
    const val SPARES = 3
    private const val AT_START = 2
    private const val EARN = 7

    fun replay(kept: Set<Long>, complete: Set<Long>, pause: Set<Long>, today: Long): StreakState {
        val marks = HashMap<Long, DayMark>()
        val first = kept.minOrNull() ?: return StreakState(0, AT_START, EARN, 0, mapOf(today to DayMark.TODAY))
        var length = 0; var spare = AT_START; var run = 0; var best = 0
        for (d in first..today) {
            when {
                d in kept -> {
                    length++; run++
                    if (run == EARN) { run = 0; if (spare < SPARES) spare++ }
                    marks[d] = if (d in complete) DayMark.COMPLETE else DayMark.KEPT
                }
                d in pause -> marks[d] = DayMark.PAUSE
                d == today -> marks[d] = DayMark.TODAY
                length > 0 && spare > 0 -> { spare--; marks[d] = DayMark.SPARE }
                else -> { length = 0; run = 0; spare = AT_START; marks[d] = DayMark.MISSED }
            }
            best = maxOf(best, length)
        }
        return StreakState(length, spare, EARN - run, best, marks)
    }
}
