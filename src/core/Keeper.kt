package com.israk.jobprep.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A place that holds backup files: the app's own storage, or a folder outside it. */
interface Shelf {
    fun list(): List<String>
    fun write(name: String, bytes: ByteArray)
    fun read(name: String): ByteArray?
    fun delete(name: String)
    /** True for a place nobody chose: when it does not work, the person is not bothered with it. */
    val optional: Boolean get() = false
}

/**
 * Keeps copies in several places. [inside]: the app's own storage. [outside]: a folder of the phone that outlives the app.
 * [cloud]: one small file that Android itself may put into the person's Google account and bring back when the app is installed again.
 */
class Keeper(private val store: Store, private val inside: Shelf, private val outside: () -> Shelf?, private val cloud: Shelf? = null) {
    private val backup = Backup(store)
    private val zone get() = ZoneId.systemDefault()
    private var offered: ByteArray? = null
    private var latest: String? = null

    companion object {
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")
        private val NAME = Regex("JobPrep-(\\d{4}-\\d{2}-\\d{2}-\\d{6})-(\\d+)q\\.zip")
        private const val LATEST = "latest.zip"
        /** Android takes at most 25 MB for an app. */
        private const val MOST = 24_000_000
    }

    private fun parse(name: String): BackupFile? = NAME.matchEntire(name)?.let { m ->
        runCatching { BackupFile(name, java.time.LocalDateTime.parse(m.groupValues[1], STAMP).atZone(zone).toInstant(), m.groupValues[2].toInt()) }.getOrNull()
    }
    private fun nameOf(info: BackupInfo) = "JobPrep-" + STAMP.withZone(zone).format(Instant.ofEpochMilli(info.time)) + "-${info.questions}q.zip"

    fun list(): List<BackupFile> = inside.list().mapNotNull(::parse).sortedByDescending { it.time }

    /** Makes a backup, reads it back to be sure it works, and only then clears old ones. Returns a warning, or null. */
    @Synchronized fun save(): String? {
        val out = ByteArrayOutputStream()
        val info = backup.save(out)
        val bytes = out.toByteArray()
        val name = nameOf(info)
        val before = list().firstOrNull()?.questions ?: 0
        val odd = Backups.looksWrong(before, info.questions)
        put(inside, name, bytes, !odd)
        latest = name
        store.set("lastBackup", info.time.toString())
        if (bytes.size < MOST && !odd) runCatching {
            // A copy that came back from the Google account is kept until it was put aside.
            if (store.setting("cloud.own") == null) { putAside(); store.set("cloud.own", "1") }
            cloud?.write(LATEST, bytes)
        }
        val folder = outside()
        val trouble = if (folder == null) null else try { put(folder, name, bytes, !odd); store.set("lastOutside", info.time.toString()); null } catch (e: Exception) { if (folder.optional) null else "The backup is saved inside the app, but not in your folder. Choose the folder again." }
        return trouble ?: if (odd) "You have far fewer questions than before ($before then, ${info.questions} now), so no old backup was cleared." else null
    }

    private fun put(shelf: Shelf, name: String, bytes: ByteArray, clear: Boolean) {
        shelf.write(name, bytes)
        val back = shelf.read(name) ?: throw BadBackup("The backup could not be read back.")
        backup.check(ByteArrayInputStream(back))
        if (clear) Backups.toDelete(shelf.list().mapNotNull(::parse), zone, name).forEach { shelf.delete(it.name) }
    }

    /** Once a day, when there is something to save. */
    fun saveIfDue(): String? {
        val last = store.setting("lastBackup")?.toLongOrNull() ?: 0L
        if (store.now().toEpochMilli() - last < 20 * 3_600_000L || store.db.count("SELECT COUNT(*) FROM question") == 0) return null
        return save()
    }

    /** A new backup to hand over, for example to Google Drive. */
    @Synchronized fun fresh(): Pair<String, ByteArray> { save(); return latest?.let { n -> inside.read(n)?.let { n to it } } ?: newest() ?: throw BadBackup("The backup could not be made.") }

    fun newest(): Pair<String, ByteArray>? = list().firstOrNull()?.let { f -> inside.read(f.name)?.let { f.name to it } }

    // ---- a copy that Android brought back ----

    private fun putAside() {
        val old = cloud?.read(LATEST) ?: return
        val info = runCatching { backup.check(ByteArrayInputStream(old)) }.getOrNull() ?: return
        inside.write(nameOf(info), old)
    }

    /** On a freshly installed app: the copy that came back from the person's Google account, if there is one. */
    fun found(): BackupInfo? {
        if (cloud == null || store.setting("cloud.own") != null) return null
        if (store.db.count("SELECT COUNT(*) FROM question") > 0 || store.db.count("SELECT COUNT(*) FROM answer") > 0) return null
        val bytes = cloud.read(LATEST) ?: return null
        return runCatching { offer(bytes) }.getOrNull()?.takeIf { it.questions > 0 }
    }

    /** A damaged database starts empty and is filled from the newest backup in the app. Returns what to tell the person. */
    @Synchronized fun rescue(lost: Set<Part>): String? {
        if (lost.isEmpty()) return null
        val what = if (lost.size > 1) "Your questions and your progress were" else if (Part.QUESTIONS in lost) "The file with your questions was" else "The file with your progress was"
        for (f in list()) {
            val bytes = inside.read(f.name) ?: continue
            val info = try { backup.replace(ByteArrayInputStream(bytes), lost.singleOrNull() ?: Part.BOTH) } catch (e: BadBackup) { continue }
            store.refresh()
            return "$what damaged. The backup from " + DateTimeFormatter.ofPattern("d MMM, h:mm a", java.util.Locale.ENGLISH).withZone(zone).format(Instant.ofEpochMilli(info.time)) + " was brought back."
        }
        return "$what damaged, and there is no backup in the app. If you saved one to Google Drive, bring it back in Settings, Backup."
    }

    // ---- bringing something back ----

    fun offer(bytes: ByteArray): BackupInfo = backup.check(ByteArrayInputStream(bytes)).also { offered = bytes }

    fun offerOwn(name: String): BackupInfo = offer(inside.read(name) ?: throw BadBackup("This backup is gone."))

    /**
     * Restores the offered file. What is on the phone is saved first. [part] says which of the two databases is replaced;
     * with [merge] its questions are only added to those on the phone. Returns the number of questions now stored.
     */
    @Synchronized fun restore(part: Part, merge: Boolean): Int {
        val bytes = offered ?: throw BadBackup("Choose a backup first.")
        if (store.db.count("SELECT COUNT(*) FROM question") > 0) save()
        if (merge) backup.merge(ByteArrayInputStream(bytes)) else backup.replace(ByteArrayInputStream(bytes), part)
        store.refresh()
        offered = null
        return store.db.count("SELECT COUNT(*) FROM question")
    }
}
