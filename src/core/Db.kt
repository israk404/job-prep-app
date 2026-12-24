package com.israk.jobprep.core

interface Row {
    fun long(i: Int): Long
    fun text(i: Int): String?
    fun real(i: Int): Double
    fun isNull(i: Int): Boolean
    fun int(i: Int): Int = long(i).toInt()
    fun intOrNull(i: Int): Int? = if (isNull(i)) null else int(i)
}

/** The few database operations the app needs, so the same code runs on the phone and in tests. */
interface Db {
    fun run(sql: String, vararg args: Any?)
    fun insert(sql: String, vararg args: Any?): Long
    fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T>
    fun <T> together(block: () -> T): T
}

fun <T> Db.one(sql: String, vararg args: Any?, map: (Row) -> T): T? = query(sql, *args, map = map).firstOrNull()
fun Db.count(sql: String, vararg args: Any?): Int = one(sql, *args) { it.int(0) } ?: 0

object Schema {
    const val VERSION = 2

    fun prepare(db: Db) {
        val has = db.count("PRAGMA user_version")
        if (has >= VERSION) return
        db.together {
            if (has < 1) V1.forEach { db.run(it) }
            if (has < 2) V2.forEach { db.run(it) }
            db.run("PRAGMA user_version = $VERSION")
        }
    }

    private val V1 = listOf(
        "CREATE TABLE exam(id INTEGER PRIMARY KEY, name TEXT NOT NULL, post TEXT, year INTEGER, date TEXT, minutes INTEGER, marks INTEGER, named INTEGER NOT NULL DEFAULT 1, created INTEGER NOT NULL)",
        "CREATE TABLE batch(id INTEGER PRIMARY KEY, created INTEGER NOT NULL, grouped INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE file(id INTEGER PRIMARY KEY, sha TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, pages INTEGER NOT NULL, created INTEGER NOT NULL)",
        "CREATE INDEX file_sha ON file(sha)",
        // state: wait (user has to choose), skip, queue, done, fail
        "CREATE TABLE page(id INTEGER PRIMARY KEY, batch_id INTEGER NOT NULL, file_id INTEGER NOT NULL, no INTEGER NOT NULL, part INTEGER NOT NULL, mode TEXT NOT NULL, text TEXT NOT NULL, whole INTEGER NOT NULL, images INTEGER NOT NULL, state TEXT NOT NULL, problem TEXT, heading TEXT, book TEXT, book_page INTEGER, created INTEGER NOT NULL)",
        "CREATE INDEX page_batch ON page(batch_id)",
        "CREATE TABLE question(id INTEGER PRIMARY KEY, kind TEXT NOT NULL, text TEXT NOT NULL, options TEXT NOT NULL, answer INTEGER, printed TEXT, status TEXT NOT NULL, note TEXT, explanation TEXT, source TEXT, old_explanation TEXT, subject TEXT, topic TEXT, picture INTEGER NOT NULL DEFAULT 0, doubt TEXT, checked INTEGER NOT NULL DEFAULT 0, similar_to INTEGER, page_id INTEGER, created INTEGER NOT NULL)",
        "CREATE INDEX question_subject ON question(subject, topic)",
        "CREATE INDEX question_checked ON question(checked)",
        "CREATE TABLE seen(question_id INTEGER NOT NULL, exam_id INTEGER, page_id INTEGER, number INTEGER, PRIMARY KEY(question_id, page_id))",
        "CREATE INDEX seen_exam ON seen(exam_id)",
        "CREATE TABLE vote(question_id INTEGER NOT NULL, role TEXT NOT NULL, model TEXT NOT NULL, option INTEGER, reason TEXT, PRIMARY KEY(question_id, role))",
        "CREATE TABLE usage(id INTEGER PRIMARY KEY, time INTEGER NOT NULL, provider TEXT NOT NULL, model TEXT NOT NULL, purpose TEXT NOT NULL, input INTEGER NOT NULL, output INTEGER NOT NULL, cost REAL NOT NULL)",
        "CREATE TABLE setting(name TEXT PRIMARY KEY, value TEXT NOT NULL)"
    )

    /** Version 0.2: every question needs the person's approval, and learning begins. Days are numbered from 1970 and start at 3 am. */
    private val V2 = listOf(
        // review: 0 waiting, 1 approved, 2 rejected
        "ALTER TABLE question ADD COLUMN review INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE question ADD COLUMN reviewed INTEGER",
        "ALTER TABLE question ADD COLUMN place TEXT",
        "ALTER TABLE question ADD COLUMN reread INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE question ADD COLUMN more TEXT",
        "ALTER TABLE page ADD COLUMN lines TEXT",
        "UPDATE question SET review = 1, reviewed = created WHERE note IN ('You set this answer.', 'You accepted this answer.')",
        "CREATE INDEX question_review ON question(review)",
        "CREATE INDEX question_page ON question(page_id)",
        "CREATE TABLE card(question_id INTEGER PRIMARY KEY, stability REAL NOT NULL, difficulty REAL NOT NULL, due INTEGER NOT NULL, last INTEGER NOT NULL, first INTEGER NOT NULL, reps INTEGER NOT NULL, lapses INTEGER NOT NULL, hold INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX card_due ON card(due)",
        // mode: learn, review, again (repeated in the same session), test, model, popup
        "CREATE TABLE answer(id INTEGER PRIMARY KEY, question_id INTEGER NOT NULL, time INTEGER NOT NULL, day INTEGER NOT NULL, mode TEXT NOT NULL, chosen INTEGER, correct INTEGER NOT NULL, grade INTEGER NOT NULL, ms INTEGER NOT NULL, before TEXT)",
        "CREATE INDEX answer_day ON answer(day)",
        "CREATE INDEX answer_question ON answer(question_id)",
        "CREATE TABLE day(day INTEGER PRIMARY KEY, complete INTEGER NOT NULL DEFAULT 0, pause INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE test(id INTEGER PRIMARY KEY, kind TEXT NOT NULL, title TEXT NOT NULL, created INTEGER NOT NULL, day INTEGER NOT NULL, minutes INTEGER, negative REAL NOT NULL DEFAULT 0, finished INTEGER)",
        "CREATE TABLE test_item(test_id INTEGER NOT NULL, position INTEGER NOT NULL, question_id INTEGER NOT NULL, options TEXT NOT NULL, chosen INTEGER, flag INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(test_id, position))"
    )
}
