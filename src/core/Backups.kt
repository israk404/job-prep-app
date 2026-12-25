package com.israk.jobprep.core

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.IsoFields

data class BackupFile(val name: String, val time: Instant, val questions: Int)

/** Keeps the last 10 days plus 5 older weeks: 15 files at most. */
object Backups {
    const val DAILY = 10
    const val WEEKLY = 5

    /** [last]: the file written just now. It is the newest even when another one has the same second. */
    fun toDelete(files: List<BackupFile>, zone: ZoneId, last: String? = null): List<BackupFile> {
        val newestFirst = files.sortedByDescending { it.name == last }.sortedByDescending { it.time }
        val daily = newestFirst.distinctBy { it.time.atZone(zone).toLocalDate() }.take(DAILY)
        val oldestDaily = daily.lastOrNull()?.time ?: return emptyList()
        val weekOf = { f: BackupFile -> f.time.atZone(zone).let { it.get(IsoFields.WEEK_BASED_YEAR) to it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) } }
        val weekly = newestFirst.filter { it.time < oldestDaily }.distinctBy(weekOf).take(WEEKLY)
        val keep = (daily + weekly).toSet()
        return files.filter { it !in keep }
    }

    /** A sudden drop means something went wrong, so old backups must not be deleted. */
    fun looksWrong(before: Int, now: Int): Boolean = before >= 20 && now < before * 0.8
}
