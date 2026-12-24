package com.israk.jobprep.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.random.Random

enum class Nudge { STUDY, EVENING, POPUP }

data class NudgeState(
    val kept: Boolean, val complete: Boolean, val popups: Int, val away: Int, val started: Boolean, val paused: Boolean,
    val study: LocalTime, val from: LocalTime, val to: LocalTime
)

/** Decides when the phone may speak up. Only ever one next moment is planned. */
object Nudges {
    /** After long absence the reminders become rarer instead of louder. */
    private val rare = setOf(3, 5, 7, 10, 14, 21, 30, 45, 60, 90)
    val EVENING: LocalTime = LocalTime.of(21, 15)

    fun next(now: LocalDateTime, s: NudgeState, random: Random, soonAgain: Boolean = false): Pair<LocalDateTime, Nudge>? {
        if (!s.started) return null
        val out = mutableListOf<Pair<LocalDateTime, Nudge>>()
        val today = now.toLocalDate()
        if (!s.paused) {
            if (!s.complete && speaks(s.away)) {
                if (!s.kept && now.toLocalTime() < s.study) out += today.atTime(s.study) to Nudge.STUDY
                if (!s.kept && s.away < 3 && now.toLocalTime() < EVENING && s.study < EVENING.minusMinutes(45)) out += today.atTime(EVENING) to Nudge.EVENING
            }
            if (s.popups > 0 && !s.complete) {
                // The phone was locked or busy: try again a little later.
                val soon = now.plusMinutes(if (soonAgain) 6L + random.nextLong(6) else 18L + random.nextLong(40))
                val at = if (soon.toLocalTime() < s.from) today.atTime(s.from).plusMinutes(random.nextLong(40)) else soon
                if (at.toLocalDate() == today && at.toLocalTime() < s.to) out += at to Nudge.POPUP
            }
        }
        return out.minByOrNull { it.first } ?: (today.plusDays(1).atTime(minOf(s.study, if (s.popups > 0) s.from else s.study)) to Nudge.STUDY)
    }

    fun speaks(away: Int) = away < 3 || away in rare

    /** The usual time of day, taken from when the last study days began. */
    fun usual(firsts: List<LocalTime>): LocalTime? {
        if (firsts.size < 4) return null
        // Counted from 3 am, so late evenings and early mornings do not mix.
        val m = firsts.map { (it.toSecondOfDay() / 60 - 180 + 1440) % 1440 }.sorted()[firsts.size / 2]
        return LocalTime.ofSecondOfDay(((m + 180) % 1440 / 5 * 5) * 60L)
    }

    fun text(kind: Nudge, streak: Int, spare: Int, left: Int, away: Int, minutes: Int, day: Long): Pair<String, String> = when {
        away >= 3 -> "Five questions, two minutes" to "Your questions waited for you. Today is a short day, with nothing to catch up."
        kind == Nudge.EVENING && streak > 0 && spare == 0 -> "Your $streak-day streak ends tonight" to "Five questions keep it."
        kind == Nudge.EVENING && streak > 0 -> "Five questions keep your $streak days going" to "Or let today use one of your $spare spare days."
        kind == Nudge.EVENING -> "Five questions before the day ends?" to "It takes about two minutes."
        else -> listOf(
            "Time for today's questions" to (if (left > 0) "$left questions, about $minutes minutes." else "Start with five."),
            (if (streak > 1) "Day ${streak + 1} is ready" else "Today's questions are ready") to (if (left > 0) "About $minutes minutes. Five are enough to keep the day." else "Start with five."),
            "Ready for a quick round?" to "Ten questions, then stop or go on."
        )[(day % 3).toInt()]
    }

    fun parse(s: String?, usual: LocalTime): LocalTime = s?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: usual
    fun date(s: String?): LocalDate? = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
