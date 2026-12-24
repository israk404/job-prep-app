package com.israk.jobprep

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.israk.jobprep.core.Db
import com.israk.jobprep.core.Files
import com.israk.jobprep.core.KeyBox
import com.israk.jobprep.core.Row
import com.israk.jobprep.core.Shelf
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class PhoneDb(context: Context) : Db {
    private val db: SQLiteDatabase = context.openOrCreateDatabase("jobprep.db", Context.MODE_PRIVATE, null)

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
        (resolver.openOutputStream(target, "w") ?: throw IOException("The folder does not accept files.")).use { it.write(bytes) }
    }
    override fun read(name: String): ByteArray? = uri(name)?.let { u -> resolver.openInputStream(u)?.use { it.readBytes() } }
    override fun delete(name: String) { uri(name)?.let { DocumentsContract.deleteDocument(resolver, it) } }

    companion object {
        fun title(tree: Uri): String = DocumentsContract.getTreeDocumentId(tree).substringAfterLast('/').substringAfterLast(':').ifEmpty { "Phone storage" }
    }
}
