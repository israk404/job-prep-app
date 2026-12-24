package com.israk.jobprep.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** How well one question is remembered. Stability is the number of days after which 90% would still be remembered. */
data class Memory(val stability: Double, val difficulty: Double)

/** FSRS-6, the scheduling method used by Anki, with its published default numbers. */
object Fsrs {
    const val AGAIN = 1
    const val HARD = 2
    const val GOOD = 3
    const val EASY = 4

    private val w = doubleArrayOf(0.212, 1.2931, 2.3065, 8.2956, 6.4133, 0.8334, 3.0194, 0.001, 1.8722, 0.1666, 0.796, 1.4835, 0.0614, 0.2629, 1.6483, 0.6014, 1.8729, 0.5425, 0.0912, 0.0658, 0.1542)
    private val decay = -w[20]
    private val factor = 0.9.pow(1 / decay) - 1
    private const val LEAST = 0.001
    private const val MOST = 36500.0

    /** The chance of remembering after this many days, 0 to 1. */
    fun recall(days: Long, stability: Double): Double = (1 + factor * days.coerceAtLeast(0) / stability).pow(decay)

    private fun firstDifficulty(grade: Int) = w[4] - exp((grade - 1) * w[5]) + 1

    /** [days] is the number of days since the last answer; 0 means a second answer on the same day. */
    fun next(m: Memory?, days: Long, grade: Int): Memory {
        if (m == null) return Memory(max(w[grade - 1], 0.1), firstDifficulty(grade).coerceIn(1.0, 10.0))
        val s = m.stability; val d = m.difficulty
        val r = recall(days, s)
        val stability = when {
            days <= 0L -> { val k = s.pow(-w[19]) * exp(w[17] * (grade - 3 + w[18])); s * if (grade >= HARD) max(k, 1.0) else k }
            grade == AGAIN -> min(w[11] * d.pow(-w[12]) * ((s + 1).pow(w[13]) - 1) * exp((1 - r) * w[14]), s / exp(w[17] * w[18]))
            else -> s * (1 + exp(w[8]) * (11 - d) * s.pow(-w[9]) * (exp((1 - r) * w[10]) - 1) * (if (grade == HARD) w[15] else 1.0) * (if (grade == EASY) w[16] else 1.0))
        }.coerceIn(LEAST, MOST)
        val moved = d - w[6] * (grade - 3) * (10 - d) / 9
        return Memory(stability, (w[7] * firstDifficulty(EASY) + (1 - w[7]) * moved).coerceIn(1.0, 10.0))
    }

    /** Days until the chance of remembering falls to [wanted]. */
    fun interval(stability: Double, wanted: Double = 0.9): Int = (stability / factor * (wanted.pow(1 / decay) - 1)).coerceIn(1.0, MOST).roundToInt()

    /** The days near [interval] that are just as good, so that busy days can be avoided. */
    fun around(interval: Int): IntRange = if (interval < 3) interval..interval else { val room = max(1, (interval * 0.06 + 0.5).toInt()); (interval - room)..(interval + room) }
}
