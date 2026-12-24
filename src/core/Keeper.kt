package com.israk.jobprep.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A place that holds backup files: the app's own storage, or a folder the person chose. */
interface Shelf {
    fun list(): List<String>
    fun write(name: String, bytes: ByteArray)
    fun read(name: String): ByteArray?
    fun delete(name: String)
}

class Keeper(private val store: Store, private val inside: Shelf, private val outside: () -> Shelf?) {
    private val backup = Backup(store)
    private val zone get() = ZoneId.systemDefault()
    private var offered: ByteArray? = null

    companion object {
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss")
        private val NAME = Regex("JobPrep-(\\d{4}-\\d{2}-\\d{2}-\\d{6})-(\\d+)q\\.zip")
    }

    private fun parse(name: String): BackupFile? = NAME.matchEntire(name)?.let { m ->
        runCatching { BackupFile(name, java.time.LocalDateTime.parse(m.groupValues[1], STAMP).atZone(zone).toInstant(), m.groupValues[2].toInt()) }.getOrNull()
    }

    fun list(): List<BackupFile> = inside.list().mapNotNull(::parse).sortedByDescending { it.time }

    /** Makes a backup, reads it back to be sure it works, and only then clears old ones. Returns a warning, or null. */
    @Synchronized fun save(): String? {
        val out = ByteArrayOutputStream()
        val info = backup.save(out)
        val bytes = out.toByteArray()
        val name = "JobPrep-" + STAMP.withZone(zone).format(Instant.ofEpochMilli(info.time)) + "-${info.questions}q.zip"
        val before = list().firstOrNull()?.questions ?: 0
        val odd = Backups.looksWrong(before, info.questions)
        put(inside, name, bytes, !odd)
        store.set("lastBackup", info.time.toString())
        val folder = outside()
        val trouble = if (folder == null) null else try { put(folder, name, bytes, !odd); null } catch (e: Exception) { "The backup is saved inside the app, but not in your folder. Choose the folder again." }
        return trouble ?: if (odd) "You have far fewer questions than before ($before then, ${info.questions} now), so no old backup was cleared." else null
    }

    private fun put(shelf: Shelf, name: String, bytes: ByteArray, clear: Boolean) {
        shelf.write(name, bytes)
        val back = shelf.read(name) ?: throw BadBackup("The backup could not be read back.")
        backup.check(ByteArrayInputStream(back))
        if (clear) Backups.toDelete(shelf.list().mapNotNull(::parse), zone).forEach { shelf.delete(it.name) }
    }

    /** Once a day, when there is something to save. */
    fun saveIfDue(): String? {
        val last = store.setting("lastBackup")?.toLongOrNull() ?: 0L
        if (store.now().toEpochMilli() - last < 20 * 3_600_000L || store.db.count("SELECT COUNT(*) FROM question") == 0) return null
        return save()
    }

    fun newest(): Pair<String, ByteArray>? = list().firstOrNull()?.let { f -> inside.read(f.name)?.let { f.name to it } }

    fun offer(bytes: ByteArray): BackupInfo = backup.check(ByteArrayInputStream(bytes)).also { offered = bytes }

    fun offerOwn(name: String): BackupInfo = offer(inside.read(name) ?: throw BadBackup("This backup is gone."))

    /** Restores the offered file. What is on the phone is saved first. Returns the number of questions now stored. */
    @Synchronized fun restore(merge: Boolean): Int {
        val bytes = offered ?: throw BadBackup("Choose a backup first.")
        if (store.db.count("SELECT COUNT(*) FROM question") > 0) save()
        if (merge) backup.merge(ByteArrayInputStream(bytes)) else { backup.replace(ByteArrayInputStream(bytes)); store.refresh() }
        offered = null
        return store.db.count("SELECT COUNT(*) FROM question")
    }
}
