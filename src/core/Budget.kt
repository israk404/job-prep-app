package com.israk.jobprep.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Price(val input: Double, val output: Double) {
    /** Dollars. Prices are per million tokens. */
    fun cost(inputTokens: Long, outputTokens: Long): Double = (inputTokens * input + outputTokens * output) / 1_000_000
}

object Budget {
    private val pacific = ZoneId.of("America/Los_Angeles")

    /** Google's free daily limits restart at midnight Pacific time. */
    fun freeDay(now: Instant): LocalDate = now.atZone(pacific).toLocalDate()

    fun nextFreeReset(now: Instant): Instant = freeDay(now).plusDays(1).atStartOfDay(pacific).toInstant()

    fun allowed(spentThisMonth: Double, nextCost: Double, monthlyLimit: Double): Boolean = spentThisMonth + nextCost <= monthlyLimit
}
