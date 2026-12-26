package com.israk.jobprep.core

interface Row {
    fun long(i: Int): Long
    fun text(i: Int): String?
    fun real(i: Int): Double
    fun isNull(i: Int): Boolean
    fun int(i: Int): Int = long(i).toInt()
    fun intOrNull(i: Int): Int? = if (isNull(i)) null else int(i)
}

/**
 * The few database operations the app needs, so the same code runs on the phone and in tests.
 * Two files are open behind it: the questions (main) and the person's own progress (me). No table name exists in both.
 */
interface Db {
    fun run(sql: String, vararg args: Any?)
    fun insert(sql: String, vararg args: Any?): Long
    fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T>
    fun <T> together(block: () -> T): T
}

fun <T> Db.one(sql: String, vararg args: Any?, map: (Row) -> T): T? = query(sql, *args, map = map).firstOrNull()
fun Db.count(sql: String, vararg args: Any?): Int = one(sql, *args) { it.int(0) } ?: 0

/** From UTC to the start of a learning day, which is 3 am here. */
fun dayOffset(now: java.time.Instant = java.time.Instant.now()): Long = java.time.ZoneId.systemDefault().rules.getOffset(now).totalSeconds * 1000L - 3 * 3_600_000L

/** Which of the two databases something is about. */
enum class Part { BOTH, QUESTIONS, PROGRESS }

object Schema {
    const val VERSION = 6
    private const val TODO = "CREATE TABLE todo(id INTEGER PRIMARY KEY, batch_id INTEGER NOT NULL, file_id INTEGER NOT NULL, no INTEGER NOT NULL, tries INTEGER NOT NULL DEFAULT 0, problem TEXT, created INTEGER NOT NULL)"
    private const val TODO_PAGE = "CREATE UNIQUE INDEX todo_page ON todo(file_id, no)"

    /** Everything about the questions. */
    private val QUESTIONS = listOf(
        "CREATE TABLE exam(id INTEGER PRIMARY KEY, name TEXT NOT NULL, post TEXT, year INTEGER, date TEXT, minutes INTEGER, marks INTEGER, named INTEGER NOT NULL DEFAULT 1, created INTEGER NOT NULL)",
        // makes: what the pages are turned into (mcq, written, note, word). way: one = all from this exam, none = not from an exam, find = the pages name their exams.
        // single: questions of other exams are left out. low, high: only these question numbers. wish: what the person told the AI
        "CREATE TABLE batch(id INTEGER PRIMARY KEY, created INTEGER NOT NULL, grouped INTEGER NOT NULL DEFAULT 0, makes TEXT, way TEXT NOT NULL DEFAULT 'find', exam TEXT, single INTEGER NOT NULL DEFAULT 0, low INTEGER, high INTEGER, wish TEXT)",
        // Pages the phone still has to get ready. problem: set when it gave up
        TODO,
        TODO_PAGE,
        // kept: 1 while the app holds its own copy of a PDF whose pages are not all done
        "CREATE TABLE file(id INTEGER PRIMARY KEY, sha TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, pages INTEGER NOT NULL, created INTEGER NOT NULL, kept INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX file_sha ON file(sha)",
        // PDF pages that need no reading. state: 1 left out by the person, 2 empty
        "CREATE TABLE leaf(file_id INTEGER NOT NULL, no INTEGER NOT NULL, state INTEGER NOT NULL, PRIMARY KEY(file_id, no))",
        // state: new (still being cut), wait (left out until the person decides), queue, done, fail. next: how the following PDF page begins
        // omitted: what was left out on the page, and why. limits: 0 when the page is read once more without any limits
        "CREATE TABLE page(id INTEGER PRIMARY KEY, batch_id INTEGER NOT NULL, file_id INTEGER NOT NULL, no INTEGER NOT NULL, part INTEGER NOT NULL, mode TEXT NOT NULL, text TEXT NOT NULL, whole INTEGER NOT NULL, images INTEGER NOT NULL, state TEXT NOT NULL, problem TEXT, heading TEXT, book TEXT, book_page INTEGER, created INTEGER NOT NULL, lines TEXT, next TEXT, omitted TEXT, limits INTEGER NOT NULL DEFAULT 1)",
        "CREATE INDEX page_batch ON page(batch_id)",
        "CREATE INDEX page_file ON page(file_id, no)",
        // review: 0 waiting, 1 approved, 2 rejected. changes: 1 when the right answer can change with time, null when nobody has judged it. fresh: when the answer was last confirmed. mine: 1 when the person chose the subject. made: 1 when an AI made it from a text
        // form, marks: only for written questions: short, sum, translate or long, and the printed marks. tip: one line that helps to remember it
        // kind: mcq; written: options are the key points, explanation the model answer; note: options are its lines, with [[hidden]] words; word: options are meaning, same, opposite, example
        "CREATE TABLE question(id INTEGER PRIMARY KEY, kind TEXT NOT NULL, text TEXT NOT NULL, options TEXT NOT NULL, answer INTEGER, printed TEXT, status TEXT NOT NULL, note TEXT, explanation TEXT, source TEXT, old_explanation TEXT, subject TEXT, topic TEXT, picture INTEGER NOT NULL DEFAULT 0, doubt TEXT, checked INTEGER NOT NULL DEFAULT 0, similar_to INTEGER, page_id INTEGER, created INTEGER NOT NULL, review INTEGER NOT NULL DEFAULT 0, reviewed INTEGER, place TEXT, reread INTEGER NOT NULL DEFAULT 0, more TEXT, changes INTEGER, fresh INTEGER, mine INTEGER NOT NULL DEFAULT 0, made INTEGER NOT NULL DEFAULT 0, form TEXT, marks INTEGER, tip TEXT)",
        "CREATE INDEX question_subject ON question(subject, topic)",
        "CREATE INDEX question_checked ON question(checked)",
        "CREATE INDEX question_review ON question(review)",
        "CREATE INDEX question_page ON question(page_id)",
        "CREATE TABLE seen(question_id INTEGER NOT NULL, exam_id INTEGER, page_id INTEGER, number INTEGER, PRIMARY KEY(question_id, page_id))",
        "CREATE INDEX seen_exam ON seen(exam_id)",
        "CREATE TABLE vote(question_id INTEGER NOT NULL, role TEXT NOT NULL, model TEXT NOT NULL, option INTEGER, reason TEXT, subject TEXT, topic TEXT, changes INTEGER, PRIMARY KEY(question_id, role))"
    )

    /** Everything about the person: learning, tests, settings, spending. Days are numbered from 1970 and start at 3 am. */
    private val PROGRESS = listOf(
        "CREATE TABLE me.card(question_id INTEGER PRIMARY KEY, stability REAL NOT NULL, difficulty REAL NOT NULL, due INTEGER NOT NULL, last INTEGER NOT NULL, first INTEGER NOT NULL, reps INTEGER NOT NULL, lapses INTEGER NOT NULL, hold INTEGER NOT NULL DEFAULT 0)",
        "CREATE INDEX me.card_due ON card(due)",
        // mode: learn, review, again (repeated in the same session), test, model, popup
        "CREATE TABLE me.answer(id INTEGER PRIMARY KEY, question_id INTEGER NOT NULL, time INTEGER NOT NULL, day INTEGER NOT NULL, mode TEXT NOT NULL, chosen INTEGER, correct INTEGER NOT NULL, grade INTEGER NOT NULL, ms INTEGER NOT NULL, before TEXT)",
        "CREATE INDEX me.answer_day ON answer(day, mode)",
        "CREATE INDEX me.answer_question ON answer(question_id)",
        "CREATE TABLE me.day(day INTEGER PRIMARY KEY, complete INTEGER NOT NULL DEFAULT 0, pause INTEGER NOT NULL DEFAULT 0)",
        // Work at the review desk: done one by one, and approved many at once
        "CREATE TABLE me.desk(day INTEGER PRIMARY KEY, done INTEGER NOT NULL DEFAULT 0, bulk INTEGER NOT NULL DEFAULT 0)",
        "CREATE TABLE me.test(id INTEGER PRIMARY KEY, kind TEXT NOT NULL, title TEXT NOT NULL, created INTEGER NOT NULL, day INTEGER NOT NULL, minutes INTEGER, negative REAL NOT NULL DEFAULT 0, finished INTEGER)",
        "CREATE TABLE me.test_item(test_id INTEGER NOT NULL, position INTEGER NOT NULL, question_id INTEGER NOT NULL, options TEXT NOT NULL, chosen INTEGER, flag INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(test_id, position))",
        "CREATE TABLE me.setting(name TEXT PRIMARY KEY, value TEXT NOT NULL)",
        "CREATE TABLE me.usage(id INTEGER PRIMARY KEY, time INTEGER NOT NULL, provider TEXT NOT NULL, model TEXT NOT NULL, purpose TEXT NOT NULL, input INTEGER NOT NULL, output INTEGER NOT NULL, cost REAL NOT NULL)"
    )

    /** Makes both files ready, whatever version they were left in. Either everything here happens or nothing. */
    fun prepare(db: Db, offset: Long = dayOffset()) {
        val questions = db.count("PRAGMA main.user_version"); val me = db.count("PRAGMA me.user_version")
        if (questions >= VERSION && me >= VERSION) return
        db.together {
            if (me == 0) PROGRESS.forEach { db.run(it) }
            if (questions == 0) QUESTIONS.forEach { db.run(it) }
            else {
                if (questions < 2) TWO.forEach { db.run(it) }
                if (questions < 3) three(db, me == 0, offset)
                if (questions < 4) FOUR.forEach { db.run(it) }
                if (questions < 5) FIVE.forEach { db.run(it) }
                if (questions < 6) db.run("ALTER TABLE question ADD COLUMN tip TEXT")
            }
            db.run("PRAGMA main.user_version = $VERSION"); db.run("PRAGMA me.user_version = $VERSION")
        }
    }

    /** From version 0.1 to 0.2: every question needs the person's approval, and learning begins. */
    private val TWO = listOf(
        "ALTER TABLE question ADD COLUMN review INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE question ADD COLUMN reviewed INTEGER",
        "ALTER TABLE question ADD COLUMN place TEXT",
        "ALTER TABLE question ADD COLUMN reread INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE question ADD COLUMN more TEXT",
        "ALTER TABLE page ADD COLUMN lines TEXT",
        "UPDATE question SET review = 1, reviewed = created WHERE note IN ('You set this answer.', 'You accepted this answer.')",
        "CREATE INDEX question_review ON question(review)",
        "CREATE INDEX question_page ON question(page_id)"
    )

    /** From 0.2 to 0.3: progress moves into its own file, book names go, and questions without a real subject wait to be sorted. */
    private fun three(db: Db, move: Boolean, offset: Long) {
        val old = db.query("SELECT name FROM main.sqlite_master WHERE type = 'table'") { it.text(0)!! }.toSet()
        for (t in listOf("card", "answer", "day", "test", "test_item", "setting", "usage")) if (t in old) {
            if (move) db.run("INSERT INTO me.$t SELECT * FROM main.$t")
            db.run("DROP TABLE main.$t")
        }
        listOf(
            "ALTER TABLE question ADD COLUMN changes INTEGER", "ALTER TABLE question ADD COLUMN fresh INTEGER", "ALTER TABLE question ADD COLUMN mine INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE vote ADD COLUMN subject TEXT", "ALTER TABLE vote ADD COLUMN topic TEXT", "ALTER TABLE vote ADD COLUMN changes INTEGER",
            "ALTER TABLE page ADD COLUMN next TEXT", "ALTER TABLE file ADD COLUMN kept INTEGER NOT NULL DEFAULT 0",
            "CREATE TABLE leaf(file_id INTEGER NOT NULL, no INTEGER NOT NULL, state INTEGER NOT NULL, PRIMARY KEY(file_id, no))",
            "UPDATE page SET book = NULL, book_page = NULL", "UPDATE question SET fresh = reviewed WHERE review = 1",
            // Until 0.2 a subject the AI wrote in other words became "other".
            "UPDATE question SET subject = NULL, topic = NULL WHERE subject = 'other'"
        ).forEach { db.run(it) }
        // The same PDF added twice becomes one, so its finished pages are known.
        for ((sha, keep) in db.query("SELECT sha, MIN(id) FROM file GROUP BY sha HAVING COUNT(*) > 1") { it.text(0)!! to it.long(1) }) {
            db.run("UPDATE page SET file_id = ? WHERE file_id IN (SELECT id FROM file WHERE sha = ?)", keep, sha)
            db.run("DELETE FROM file WHERE sha = ? AND id <> ?", sha, keep)
        }
        db.run("CREATE INDEX page_file ON page(file_id, no)")
        // Until 0.2 pages that were left out or empty left no trace. Whatever lies before the last page read was looked at.
        for ((file, last) in db.query("SELECT f.id, MAX(p.no) FROM file f JOIN page p ON p.file_id = f.id WHERE f.kind = 'pdf' GROUP BY f.id") { it.long(0) to it.int(1) }) {
            val had = db.query("SELECT DISTINCT no FROM page WHERE file_id = ?", file) { it.int(0) }.toSet()
            for (no in 1..last) if (no !in had) db.run("INSERT INTO leaf(file_id, no, state) VALUES(?, ?, 1)", file, no)
        }
        if (move) deskFromQuestions(db, offset)
    }

    /** From 0.3 to 0.4: work goes on in the background, the person says what a page is for, and notes and words join the questions. */
    private val FOUR = listOf(
        TODO, TODO_PAGE,
        "ALTER TABLE batch ADD COLUMN makes TEXT", "ALTER TABLE batch ADD COLUMN way TEXT NOT NULL DEFAULT 'find'", "ALTER TABLE batch ADD COLUMN exam TEXT", "ALTER TABLE batch ADD COLUMN single INTEGER NOT NULL DEFAULT 0",
        "ALTER TABLE batch ADD COLUMN low INTEGER", "ALTER TABLE batch ADD COLUMN high INTEGER", "ALTER TABLE batch ADD COLUMN wish TEXT",
        "ALTER TABLE page ADD COLUMN omitted TEXT", "ALTER TABLE page ADD COLUMN limits INTEGER NOT NULL DEFAULT 1", "ALTER TABLE question ADD COLUMN made INTEGER NOT NULL DEFAULT 0"
    )

    /** From 0.5 to 0.6: written questions are practised in their own way. */
    private val FIVE = listOf("ALTER TABLE question ADD COLUMN form TEXT", "ALTER TABLE question ADD COLUMN marks INTEGER")

    /** Before 0.3 the work at the review desk was only written on the questions themselves. [offset]: from UTC to the start of a learning day. */
    fun deskFromQuestions(db: Db, offset: Long) =
        db.run("INSERT OR REPLACE INTO me.desk(day, done) SELECT (reviewed + $offset) / 86400000, COUNT(*) FROM question WHERE review > 0 AND reviewed IS NOT NULL GROUP BY 1")
}
