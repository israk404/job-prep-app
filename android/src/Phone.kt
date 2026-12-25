package com.israk.jobprep

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.israk.jobprep.core.Db
import com.israk.jobprep.core.Files
import com.israk.jobprep.core.KeyBox
import com.israk.jobprep.core.Part
import com.israk.jobprep.core.Row
import com.israk.jobprep.core.Shelf
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The questions and the person's progress are two files. Both are open through one connection, so they can be looked at together.
 * Android would delete both files when one is damaged. Here a damaged file is put aside and only that part starts anew.
 */
class PhoneDb(context: Context) : Db {
    private val questions = context.getDatabasePath("jobprep.db").also { it.parentFile?.mkdirs() }
    private val progress = context.getDatabasePath("progress.db")
    private val alarm = File(context.filesDir, "damaged.txt")
    /** Parts that had to start empty. They are filled from the newest backup. */
    val lost = LinkedHashSet<Part>()
    private val db: SQLiteDatabase

    init {
        var d = connect()
        val good = listOf("main", "me").map { sound(d, it) }
        if (false in good) {
            d.close()
            if (!good[0]) { aside(questions); lost += Part.QUESTIONS }
            if (!good[1]) { aside(progress); lost += Part.PROGRESS }
            d = connect()
        }
        alarm.delete()
        db = d
    }

    /** Opens both files. One that is no database any more is put aside. Any other trouble, such as a full phone, is no reason to touch them. */
    private fun connect(): SQLiteDatabase {
        val d = try { open() } catch (e: SQLiteDatabaseCorruptException) { aside(questions); lost += Part.QUESTIONS; open() }
        try {
            try { attach(d) } catch (e: SQLiteDatabaseCorruptException) { aside(progress); lost += Part.PROGRESS; attach(d) }
        } catch (e: SQLiteException) { d.close(); throw e }
        return d
    }

    private fun open(): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(questions.path, null, DatabaseErrorHandler { try { alarm.writeText("damaged") } catch (e: IOException) { } })
        // One change may touch both files. Only without this mode does it reach both or neither.
        .also { try { it.disableWriteAheadLogging() } catch (e: SQLiteException) { it.close(); throw e } }

    fun close() = db.close()

    private fun attach(d: SQLiteDatabase) = d.execSQL("ATTACH DATABASE '${progress.path.replace("'", "''")}' AS me")

    /** Keeps the questions file as it was before a new version of the app changes it. It is cleared after two months. */
    fun keepOld(changes: Boolean) {
        val copy = File(questions.path + ".before")
        if (changes) try { questions.copyTo(copy, overwrite = true) } catch (e: IOException) { copy.delete() }
        else if (copy.exists() && System.currentTimeMillis() - copy.lastModified() > 60 * 86_400_000L) copy.delete()
    }

    /** The thorough look takes time, so it is only taken after Android has reported damage. */
    private fun sound(d: SQLiteDatabase, name: String): Boolean = try {
        fun first(sql: String) = d.rawQuery(sql, null).let { c -> try { if (c.moveToFirst()) c.getString(0) else null } finally { c.close() } }
        first("SELECT COUNT(*) FROM $name.sqlite_master"); !alarm.exists() || first("PRAGMA $name.quick_check(1)") == "ok"
    } catch (e: SQLiteDatabaseCorruptException) { false }

    private fun aside(f: File) = listOf("", "-journal", "-wal", "-shm").forEach { end -> File(f.path + end).let { if (it.exists()) it.renameTo(File(it.path + ".damaged")) } }

    private fun plain(args: Array<out Any?>): Array<Any?> = Array(args.size) { i -> args[i].let { if (it is Int) it.toLong() else it } }

    override fun run(sql: String, vararg args: Any?) = if (args.isEmpty()) db.execSQL(sql) else db.execSQL(sql, plain(args))

    override fun insert(sql: String, vararg args: Any?): Long = db.compileStatement(sql).use { s ->
        args.forEachIndexed { i, v ->
            when (v) { null -> s.bindNull(i + 1); is Double -> s.bindDouble(i + 1, v); is Number -> s.bindLong(i + 1, v.toLong()); else -> s.bindString(i + 1, v.toString()) }
        }
        s.executeInsert()
    }

    override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> {
        val c = db.rawQuery(sql, Array(args.size) { args[it].toString() })
        try {
            val row = object : Row {
                override fun long(i: Int) = c.getLong(i)
                override fun text(i: Int): String? = c.getString(i)
                override fun real(i: Int) = c.getDouble(i)
                override fun isNull(i: Int) = c.isNull(i)
            }
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out.add(map(row))
            return out
        } finally { c.close() }
    }

    override fun <T> together(block: () -> T): T {
        db.beginTransaction()
        try { val r = block(); db.setTransactionSuccessful(); return r } finally { db.endTransaction() }
    }
}

class PhoneFolder(private val dir: File) : Files, Shelf {
    init { dir.mkdirs() }
    fun file(name: String) = File(dir, File(name).name)
    override fun write(name: String, bytes: ByteArray) {
        val part = File(dir, File(name).name + ".part")
        part.writeBytes(bytes)
        if (!part.renameTo(file(name))) throw IOException("The phone could not save a file. Is it full?")
    }
    override fun read(name: String): ByteArray? = file(name).takeIf { it.isFile }?.readBytes()
    override fun delete(name: String) { file(name).delete() }
    override fun list(): List<String> = dir.list()?.toList().orEmpty()
    override fun size(name: String): Long = file(name).length()
    override fun append(name: String, at: Long, bytes: ByteArray) = RandomAccessFile(file(name), "rw").use { it.setLength(at); it.seek(at); it.write(bytes) }
}

/** Since Android 10 a plain "w" leaves the end of a longer old file in place, but not every place knows "wt". */
fun ContentResolver.rewrite(target: Uri): OutputStream? = try { openOutputStream(target, "wt") } catch (e: Exception) { openOutputStream(target, "w") }

/** Download, Job Prep: a folder of the phone that outlives the app. From Android 10 on an app may write there without asking. */
class DownloadShelf(context: Context) : Shelf {
    private val resolver = context.contentResolver
    private val all = Uri.parse("content://media/external/downloads")
    override val optional get() = true

    private fun ids(): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        val c = resolver.query(all, arrayOf("_id", "_display_name"), "relative_path = ?", arrayOf("$PLACE/"), null) ?: return out
        try { while (c.moveToNext()) c.getString(1)?.let { out[it] = c.getLong(0) } } finally { c.close() }
        return out
    }
    private fun uri(name: String): Uri? = ids()[name]?.let { ContentUris.withAppendedId(all, it) }

    override fun list(): List<String> = ids().keys.toList()
    override fun write(name: String, bytes: ByteArray) {
        val v = ContentValues(); v.put("_display_name", name); v.put("mime_type", "application/zip"); v.put("relative_path", PLACE)
        val target = uri(name) ?: resolver.insert(all, v) ?: throw IOException("The phone did not accept the file.")
        (resolver.rewrite(target) ?: throw IOException("The phone did not accept the file.")).use { it.write(bytes) }
    }
    override fun read(name: String): ByteArray? = uri(name)?.let { u -> resolver.openInputStream(u)?.use { it.readBytes() } }
    override fun delete(name: String) { uri(name)?.let { resolver.delete(it, null, null) } }

    companion object { const val PLACE = "Download/Job Prep" }
}

/** Lets one other app read one file that the person hands over, such as a backup for Google Drive. Nothing else can be reached. */
class ShareFile : ContentProvider() {
    companion object {
        /** Puts a file where the other app may fetch it, and gives its address. Older ones are cleared away. */
        fun offer(context: Context, name: String, bytes: ByteArray): Uri {
            val dir = folder(context)
            dir.listFiles()?.forEach { it.delete() }
            File(dir, name).writeBytes(bytes)
            return Uri.parse("content://com.israk.jobprep.share/" + Uri.encode(name))
        }
        private fun folder(context: Context) = File(context.cacheDir, "share").also { it.mkdirs() }
    }

    private fun file(uri: Uri): File = File(folder(context!!), File(uri.lastPathSegment.orEmpty()).name).takeIf { it.isFile } ?: throw FileNotFoundException("This file is no longer offered.")
    override fun onCreate() = true
    override fun getType(uri: Uri): String = when (uri.lastPathSegment?.substringAfterLast('.')) { "zip" -> "application/zip"; "jpg" -> "image/jpeg"; else -> "application/octet-stream" }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("This file can only be read.")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        val f = file(uri); val names = columns ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(names).apply { addRow(names.map<String, Any?> { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } }.toTypedArray()) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
}

/** AI keys, locked with a key that never leaves the phone's secure hardware. */
class LockedKeys(context: Context) : KeyBox {
    private val saved = context.getSharedPreferences("keys", Context.MODE_PRIVATE)

    private fun lock(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("jobprep", null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("jobprep", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private val open = HashMap<String, String?>()

    @Synchronized override fun get(provider: String): String? = open.getOrPut(provider) { unlock(provider) }

    private fun unlock(provider: String): String? = saved.getString(provider, null)?.let { s ->
        try {
            val all = Base64.decode(s, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, lock(), GCMParameterSpec(128, all, 0, 12))
            String(c.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
        } catch (e: Exception) { null }
    }

    @Synchronized override fun set(provider: String, key: String?) {
        open.remove(provider)
        if (key == null) { saved.edit().remove(provider).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, lock())
        saved.edit().putString(provider, Base64.encodeToString(c.iv + c.doFinal(key.toByteArray()), Base64.NO_WRAP)).apply()
    }
}

/** A folder the person chose, reached through Android's own file access. */
class ChosenFolder(private val context: Context, private val tree: Uri) : Shelf {
    private val resolver = context.contentResolver
    private val root = DocumentsContract.getTreeDocumentId(tree)

    private fun ids(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val c = resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, root), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null) ?: throw IOException("The folder cannot be opened.")
        try { while (c.moveToNext()) c.getString(0)?.let { out[it] = c.getString(1) } } finally { c.close() }
        return out
    }
    private fun uri(name: String): Uri? = ids()[name]?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it) }

    override fun list(): List<String> = ids().keys.toList()
    override fun write(name: String, bytes: ByteArray) {
        val target = uri(name) ?: DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, root), "application/zip", name) ?: throw IOException("The folder does not accept files.")
        (resolver.rewrite(target) ?: throw IOException("The folder does not accept files.")).use { it.write(bytes) }
    }
    override fun read(name: String): ByteArray? = uri(name)?.let { u -> resolver.openInputStream(u)?.use { it.readBytes() } }
    override fun delete(name: String) { uri(name)?.let { DocumentsContract.deleteDocument(resolver, it) } }

    companion object {
        fun title(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree).substringAfterLast('/').substringAfterLast(':').ifEmpty { "Phone storage" }
    }
}
