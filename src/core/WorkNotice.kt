package com.israk.jobprep.core

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the phone's notification line says about the work in the background. */
object WorkNotice {
    class Line(val title: String, val text: String, val done: Int = 0, val total: Int = 0, val open: String = "add")

    private fun new(n: Int) = if (n == 1) "1 new" else "$n new"

    fun running(p: Progress): Line = when {
        p.resting -> Line(p.stage, "It goes on by itself.")
        p.total > 0 -> Line("${p.stage}, ${minOf(p.done + 1, p.total)} of ${p.total}", if (p.added > 0) "${new(p.added)} so far. You can close the app." else "You can close the app.", p.done, p.total)
        else -> Line(if (p.stage == "Starting") "Job Prep is at work" else p.stage, "You can close the app.")
    }

    /** Said once at the end, or null when the person stopped the work. [again]: when it goes on by itself. */
    fun ended(p: Progress, again: Long?): Line? = when {
        p.trouble == Trouble.STOPPED -> null
        p.trouble == Trouble.DAILY_LIMIT -> Line("Done for today" + if (p.added > 0) ", ${new(p.added)}" else "", "The free requests are used up." + (again?.let { " It goes on by itself at " + DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(it)) + "." } ?: ""), open = if (p.added > 0) "review" else "add")
        p.trouble != null || p.stage == "Stopped" -> Line("The work has stopped", p.message?.lineSequence()?.first() ?: "Open the app to go on.")
        p.added > 0 -> Line("${new(p.added)} in Review", "Everything is read and checked.", open = "review")
        else -> Line("Finished", "There was nothing new.")
    }
}
