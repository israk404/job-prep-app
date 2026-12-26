package com.israk.jobprep.core

import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/** One question as it is shown, with its options in the order chosen for this time. */
data class Shown(val question: Question, val order: List<Int>)

object Shuffle {
    private val pointing = Regex("(^|[\\s(‘'])[ক-ঙ]\\s*(ও|এবং|বা|,|\\+)\\s*[ক-ঙ]|উভয়|দুটিই|দু’টিই|\\bboth\\b|\\b[a-d] (and|&|or) [a-d]\\b", RegexOption.IGNORE_CASE)
    private val last = Regex("কোনোটি|কোনটিই|কোনোটাই|কোনটাই|উপরের|ওপরের|সবগুলো|সবকয়টি|সবকটি|সব কয়টি|none of|all of|no error", RegexOption.IGNORE_CASE)
    private val letterInText = Regex("(উত্তর|অপশন|option|answer)\\s*[ঃ:–-]?\\s*\\(?[ক-ঙa-d]\\)?([\\s।.,)]|$)", RegexOption.IGNORE_CASE)

    /** Options that speak about other options keep everything in place; "none of these" stays where it is. */
    fun order(options: List<String>, explanation: String?, random: Random): List<Int> {
        val plain = options.map(BanglaText::tidy)
        val point = Regex(BanglaText.tidy(pointing.pattern), RegexOption.IGNORE_CASE); val end = Regex(BanglaText.tidy(last.pattern), RegexOption.IGNORE_CASE)
        if (plain.any { point.containsMatchIn(it) } || (explanation != null && letterInText.containsMatchIn(explanation))) return options.indices.toList()
        val free = options.indices.filter { !end.containsMatchIn(plain[it]) }
        val mixed = free.shuffled(random).iterator()
        return options.indices.map { if (it in free) mixed.next() else it }
    }
}

data class Goals(val fresh: Int, val test: Int, val cap: Int, val desk: Int, val exam: LocalDate?, val examName: String?)

/** The daily plan, the learning sessions and what every answer means for the next time. */
class Study(private val store: Store, private val random: Random = Random.Default) {
    private val db = store.db
    val mix = Mix(store)

    companion object {
        /** Approved questions with options and a right answer: the only ones for tests, pop-ups and the home screen. */
        const val USABLE = "q.review = 1 AND q.kind = 'mcq' AND q.answer IS NOT NULL AND q.status <> 'NO_CORRECT_OPTION'"
        /** Everything that can be learned in between: also notes, words, and written questions with a short answer. The long ones need paper and time. */
        const val LEARN = "($USABLE OR (q.review = 1 AND (q.kind IN ('note', 'word') OR (q.kind = 'written' AND q.explanation IS NOT NULL AND COALESCE(q.form, 'short') = 'short'))))"
        /** Missed before and not known well yet, or put to rest. A question leaves the list of mistakes when it is remembered for three weeks. */
        const val MISSED = "(c.hold = 1 OR ((c.lapses > 0 OR c.stability < 2) AND c.stability < 21))"
        /** Fits on one small screen without scrolling much. */
        const val SHORT = "$USABLE AND q.picture = 0 AND LENGTH(q.text) < 180 AND LENGTH(q.options) < 220"
        const val AWAY = 3
        const val STUBBORN = 5
        /** Aiming at 85% instead of 90% lets the same daily minutes cover far more questions. */
        private const val RECALL = 0.85
        private const val COUNTED = "mode <> 'again'"
        private const val WEEK = 7
    }

    fun today() = store.day()

    fun goals() = Goals(
        store.setting("goal.new")?.toIntOrNull() ?: 15, store.setting("goal.test")?.toIntOrNull() ?: 10, store.setting("goal.cap")?.toIntOrNull() ?: 60, store.setting("goal.desk")?.toIntOrNull() ?: 20,
        store.setting("exam.date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, store.setting("exam.name")
    )

    // ---- days ----

    /** Days with enough done. Reviewing questions one by one counts too, because it is real work with them. Approving many at once does not. */
    private fun work(): Map<Long, Int> {
        val out = HashMap<Long, Int>()
        db.query("SELECT day, COUNT(*) FROM answer WHERE $COUNTED GROUP BY day") { it.long(0) to it.int(1) }.forEach { (d, n) -> out[d] = n }
        db.query("SELECT day, done FROM desk WHERE done > 0") { it.long(0) to it.int(1) }.forEach { (d, n) -> out[d] = (out[d] ?: 0) + n }
        return out
    }

    fun streak(): StreakState {
        val work = work()
        return Streak.replay(work.filterValues { it >= Streak.LEAST }.keys, db.query("SELECT day FROM day WHERE complete = 1") { it.long(0) }.toSet(), db.query("SELECT day FROM day WHERE pause = 1") { it.long(0) }.toSet(), today())
    }

    /** Whole days without any work before today. */
    fun away() = away(work())

    private fun away(work: Map<Long, Int>): Int {
        val t = today()
        val last = work.keys.filter { it < t }.maxOrNull() ?: return 0
        val paused = db.count("SELECT COUNT(*) FROM day WHERE pause = 1 AND day > $last AND day < $t")
        return (t - last - 1 - paused).toInt().coerceAtLeast(0)
    }

    class Plan(
        val day: Long, val freshDone: Int, val freshTarget: Int, val unseen: Int, val oldDone: Int, val oldTarget: Int, val due: Int,
        val testNeeded: Boolean, val testDone: Boolean, val deskDone: Int, val deskTarget: Int, val answers: Int, val work: Int, val away: Int, val eased: Boolean, val full: Boolean
    ) {
        val left get() = (freshTarget - freshDone).coerceAtLeast(0) + (oldTarget - oldDone).coerceAtLeast(0)
        val complete get() = left == 0 && (!testNeeded || testDone) && deskDone >= deskTarget && work >= Streak.LEAST
    }

    fun plan(): Plan {
        val t = today(); val g = goals(); val work = work()
        val away = away(work)
        val freshDone = db.count("SELECT COUNT(*) FROM card WHERE first = $t")
        val oldDone = db.count("SELECT COUNT(DISTINCT question_id) FROM answer WHERE day = $t AND mode IN ('review', 'popup', 'gate') AND question_id NOT IN (SELECT question_id FROM card WHERE first = $t)")
        val due = db.count("SELECT COUNT(*) FROM card c JOIN question q ON q.id = c.question_id WHERE c.hold = 0 AND c.due <= $t AND c.last < $t AND $LEARN")
        val unseen = db.count("SELECT COUNT(*) FROM question q WHERE $LEARN AND NOT EXISTS (SELECT 1 FROM card c WHERE c.question_id = q.id)")
        // After days away, or with a pile of old questions, the day is made smaller instead of larger.
        val back = away >= AWAY
        val cap = if (back) maxOf(10, g.cap / 3) else g.cap
        val waiting = due + oldDone
        val wish = when { back -> minOf(5, g.fresh); waiting > 2 * g.cap -> 0; waiting > g.cap -> g.fresh / 2; else -> g.fresh }
        val pool = db.count("SELECT COUNT(*) FROM card c JOIN question q ON q.id = c.question_id WHERE c.first < $t AND $USABLE")
        // New questions only come from the review desk, so it joins the plan when the supply runs low.
        val deskDone = db.count("SELECT done + bulk FROM desk WHERE day = $t")
        val desk = db.count("SELECT COUNT(*) FROM question WHERE review = 0")
        val deskTarget = if (back || unseen + freshDone >= 2 * g.fresh) 0 else minOf(g.desk, desk + deskDone)
        return Plan(
            t, freshDone, minOf(wish, unseen + freshDone), unseen, oldDone, minOf(cap, waiting), due, !back && g.test > 0 && pool >= 5, db.count("SELECT COUNT(*) FROM test WHERE kind = 'daily' AND day = $t AND finished IS NOT NULL") > 0, deskDone, deskTarget,
            db.count("SELECT COUNT(*) FROM answer WHERE day = $t AND $COUNTED"), work[t] ?: 0, away, back, waiting > g.cap
        )
    }

    fun markDay(): Plan = plan().also { if (it.complete) { db.run("INSERT OR IGNORE INTO day(day) VALUES(?)", it.day); db.run("UPDATE day SET complete = 1 WHERE day = ?", it.day) } }

    fun pause(days: Int) = db.together {
        val t = today()
        db.run("DELETE FROM day WHERE day >= $t AND pause = 1 AND complete = 0")
        for (d in 0 until days.coerceIn(0, 60)) { db.run("INSERT OR IGNORE INTO day(day) VALUES(?)", t + d); db.run("UPDATE day SET pause = 1 WHERE day = ?", t + d) }
    }

    fun pausedUntil(): Long? = db.one("SELECT MAX(day) FROM day WHERE pause = 1 AND day >= ${today()}") { if (it.isNull(0)) null else it.long(0) }

    fun secondsPerQuestion(): Double = db.query("SELECT ms FROM answer WHERE $COUNTED AND ms > 0 ORDER BY id DESC LIMIT 200") { it.long(0) }.sorted().let { if (it.size < 10) 30.0 else it[it.size / 2] / 1000.0 + 6 }

    // ---- choosing questions ----

    fun show(q: Question) = Shown(q, if (q.kind == Kind.MCQ) Shuffle.order(q.options, q.explanation, random) else q.options.indices.toList())

    /** Free practice in one folder: first what is due, then what is new with the often-asked first, then what is fading most. Nothing that was answered today. */
    private fun folder(size: Int, where: String, vararg args: Any?): List<Shown> = today().let { t ->
        store.questions("LEFT JOIN card c ON c.question_id = q.id WHERE $LEARN AND $where AND COALESCE(c.hold, 0) = 0 AND q.id NOT IN (SELECT question_id FROM answer WHERE day = $t) ORDER BY CASE WHEN c.due <= $t THEN 0 WHEN c.question_id IS NULL THEN 1 ELSE 2 END, " +
            "CASE WHEN c.question_id IS NOT NULL THEN c.due WHEN q.kind = 'mcq' THEN -(SELECT COUNT(DISTINCT s.exam_id) FROM seen s WHERE s.question_id = q.id) ELSE -2 END, RANDOM() LIMIT $size", *args).shuffled(random).map(::show)
    }

    /** kind: today, more (beyond the goal), mistakes, week, a kind of card, a subject code, or topic with [subject] and [topic]. */
    fun session(kind: String, size: Int = 10, subject: String? = null, topic: String? = null): List<Shown> {
        val t = today()
        when {
            kind == "mistakes" -> return store.questions(", card c WHERE c.question_id = q.id AND $LEARN AND c.hold = 0 AND $MISSED AND q.id NOT IN (SELECT question_id FROM answer WHERE day = $t) ORDER BY c.lapses DESC, c.stability LIMIT 60").shuffled(random).take(size).map(::show)
            // What was missed in these days comes first.
            kind == "week" -> return store.questions("JOIN (SELECT question_id, MAX(grade = 1) AS bad FROM answer WHERE day > ${t - WEEK} AND $COUNTED GROUP BY question_id) a ON a.question_id = q.id LEFT JOIN card c ON c.question_id = q.id WHERE $LEARN AND COALESCE(c.hold, 0) = 0 AND q.id NOT IN (SELECT question_id FROM answer WHERE day = $t) ORDER BY a.bad DESC, RANDOM() LIMIT $size").shuffled(random).map(::show)
            kind == "topic" -> return folder(size, "q.subject = ? AND COALESCE(q.topic, '') = ?", subject.orEmpty(), topic.orEmpty())
            kind in Kind.ALL -> return folder(size, "q.kind = ?", kind)
            Subjects.find(kind) != null -> return folder(size, "q.subject = ?", kind)
        }
        val p = plan()
        val more = kind == "more"
        var olds = due(if (more) size else minOf(size, (p.oldTarget - p.oldDone).coerceAtLeast(0)), p)
        val news = fresh(if (more) size else (p.freshTarget - p.freshDone).coerceAtLeast(0))
        // About two old questions for each new one, so new ones never come in a block.
        val newShare = if (olds.isEmpty()) size else maxOf(size - olds.size, minOf(news.size, size / 3))
        val pickNew = news.take(minOf(size, newShare))
        olds = olds.take(size - pickNew.size)
        val mixed = ArrayList<Question>(size)
        val a = olds.iterator(); val b = pickNew.iterator()
        val every = if (pickNew.isEmpty()) Int.MAX_VALUE else maxOf(1, (olds.size + pickNew.size) / pickNew.size)
        while (a.hasNext() || b.hasNext()) { if (b.hasNext() && (!a.hasNext() || mixed.size % every == every - 1)) mixed += b.next() else mixed += a.next() }
        return apart(mixed).map(::show)
    }

    /** Neighbours from different subjects where possible: mixing kinds of questions makes each one count more. */
    private fun apart(list: MutableList<Question>): List<Question> {
        for (i in 1 until list.size) if (list[i].subject == list[i - 1].subject) {
            val j = (i + 1 until list.size).firstOrNull { list[it].subject != list[i - 1].subject } ?: break
            list.add(i, list.removeAt(j))
        }
        return list
    }

    private fun due(n: Int, p: Plan): List<Question> {
        if (n <= 0) return emptyList()
        val rows = db.query("SELECT c.question_id, c.stability, c.last FROM card c JOIN question q ON q.id = c.question_id WHERE c.hold = 0 AND c.due <= ${p.day} AND c.last < ${p.day} AND $LEARN") { it.long(0) to Fsrs.recall(p.day - it.long(2), it.real(1)) }
        // With more waiting than fits, the ones still best remembered come first: they are quick, and none of them is lost.
        val ids = (if (p.eased || p.full) rows.sortedByDescending { it.second } else rows.shuffled(random)).take(n).map { it.first }
        return ids.mapNotNull(store::question)
    }

    /**
     * New things to learn. Questions come in the subject balance of the person's papers, often-asked ones first, those approved today last.
     * Notes and words the person has added get at least every third place, the oldest first.
     */
    private fun fresh(n: Int): List<Question> {
        if (n <= 0) return emptyList()
        val dayStart = LocalDate.ofEpochDay(today()).atTime(3, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val unseen = "NOT EXISTS (SELECT 1 FROM card c WHERE c.question_id = q.id)"
        val cards = db.query("SELECT q.id FROM question q WHERE $LEARN AND q.kind <> 'mcq' AND $unseen ORDER BY COALESCE(q.reviewed, q.created), q.id LIMIT $n") { it.long(0) }
        class New(val id: Long, val subject: String, val asked: Int, val late: Boolean, val chance: Double)
        val all = db.query("SELECT q.id, COALESCE(q.subject, 'other'), (SELECT COUNT(DISTINCT s.exam_id) FROM seen s WHERE s.question_id = q.id), COALESCE(q.reviewed, 0) FROM question q WHERE $USABLE AND $unseen") {
            New(it.long(0), it.text(1)!!, it.int(2), it.long(3) >= dayStart, random.nextDouble())
        }
        val shelves = all.groupBy { it.subject }.mapValues { (_, v) -> v.sortedWith { x, y -> compareValues(x.late, y.late).let { c -> if (c != 0) c else y.asked.compareTo(x.asked).let { d -> if (d != 0) d else x.chance.compareTo(y.chance) } } }.toMutableList() }
        val had = HashMap(db.query("SELECT COALESCE(q.subject, 'other'), COUNT(*) FROM card c JOIN question q ON q.id = c.question_id WHERE q.kind = 'mcq' GROUP BY 1") { it.text(0)!! to it.int(1) }.toMap())
        val weights = mix.weights()
        val mcq = mutableListOf<Long>()
        while (mcq.size < n) {
            val open = shelves.filterValues { it.isNotEmpty() }
            if (open.isEmpty()) break
            // The subject furthest behind its share is next.
            val s = open.keys.minByOrNull { ((had[it] ?: 0) + 1.0) / maxOf(weights[it] ?: 0.0, Mix.LEAST) }!!
            mcq += open.getValue(s).removeAt(0).id; had[s] = (had[s] ?: 0) + 1
        }
        val own = minOf(cards.size, maxOf((n + 2) / 3, n - mcq.size)); val a = cards.take(own).iterator(); val b = mcq.take(n - own).iterator()
        val out = mutableListOf<Long>()
        while (a.hasNext() || b.hasNext()) out += if (a.hasNext() && (out.size % 3 == 0 || !b.hasNext())) a.next() else b.next()
        return out.mapNotNull(store::question)
    }

    // ---- answers ----

    private class CardRow(val stability: Double, val difficulty: Double, val due: Long, val last: Long, val first: Long, val reps: Int, val lapses: Int, val hold: Int)
    private fun card(id: Long) = db.one("SELECT stability, difficulty, due, last, first, reps, lapses, hold FROM card WHERE question_id = ?", id) { CardRow(it.real(0), it.real(1), it.long(2), it.long(3), it.long(4), it.int(5), it.int(6), it.int(7)) }

    class Outcome(val days: Int, val mode: String, val answerId: Long, val stubborn: Boolean)

    /**
     * Records an answer. For notes and words [chosen] is 1 when the person knew it, else 0; for written questions it may also be how many percent of the points were there. [feel]: "guess" counts like a wrong answer, "easy" gives a longer pause.
     * [mode]: session, again (repeated in the same session), popup, gate, test or model.
     */
    fun answer(id: Long, chosen: Int?, feel: String?, ms: Long, mode: String): Outcome = db.together {
        val q = store.question(id) ?: throw Refused("This question no longer exists.")
        val right = chosen != null && when (q.kind) { Kind.MCQ -> chosen == q.answer; Kind.WRITTEN -> Written.known(chosen); else -> chosen == 1 }
        val grade = when { !right || feel == "guess" -> Fsrs.AGAIN; feel == "easy" -> Fsrs.EASY; else -> Fsrs.GOOD }
        val t = today(); val c = card(id)
        val kind = when (mode) { "session" -> if (c == null) "learn" else "review"; else -> mode }
        val before = c?.let { buildJsonArray { add(it.stability); add(it.difficulty); add(it.due); add(it.last); add(it.first); add(it.reps); add(it.lapses); add(it.hold) }.toString() }
        val saved = db.insert("INSERT INTO answer(question_id, time, day, mode, chosen, correct, grade, ms, before) VALUES(?,?,?,?,?,?,?,?,?)", id, store.now().toEpochMilli(), t, kind, chosen, if (right) 1 else 0, grade, ms.coerceIn(0, 600_000), before)
        // A right answer to an unseen question in a model test proves little, so it stays new.
        if (c == null && (mode == "model" || mode == "test") && grade != Fsrs.AGAIN) return@together Outcome(0, kind, saved, false)
        val m = Fsrs.next(c?.let { Memory(it.stability, it.difficulty) }, c?.let { t - it.last } ?: 0, grade)
        val days = place(m.stability, t, id)
        val lapses = (c?.lapses ?: 0) + if (grade == Fsrs.AGAIN && c != null && c.last < t) 1 else 0
        db.run("INSERT OR REPLACE INTO card(question_id, stability, difficulty, due, last, first, reps, lapses, hold) VALUES(?,?,?,?,?,?,?,?,?)", id, m.stability, m.difficulty, t + days, t, c?.first ?: t, (c?.reps ?: 0) + 1, lapses, c?.hold ?: 0)
        Outcome(days, kind, saved, lapses >= STUBBORN && grade == Fsrs.AGAIN)
    }

    /** Picks the least busy of the days that are equally good for memory, and keeps everything before the exam. */
    private fun place(stability: Double, t: Long, id: Long): Int {
        // Close to the exam more is asked of the memory.
        val g = goals(); val left = g.exam?.toEpochDay()?.minus(t)?.takeIf { it > 0 }
        var days = Fsrs.interval(stability, if (left != null && left <= 45) 0.9 else RECALL)
        if (left != null && left > 2) days = minOf(days, (left - 1).toInt())
        val near = Fsrs.around(days)
        if (near.first == near.last) return days
        val load = db.query("SELECT due, COUNT(*) FROM card WHERE hold = 0 AND question_id <> $id AND due BETWEEN ${t + near.first} AND ${t + near.last} GROUP BY due") { it.long(0) to it.int(1) }.toMap()
        return near.minWithOrNull { x, y -> (load[t + x] ?: 0).compareTo(load[t + y] ?: 0).let { if (it != 0) it else kotlin.math.abs(x - days).compareTo(kotlin.math.abs(y - days)) } }!!
    }

    fun undoAnswer(answerId: Long): Long = db.together {
        val (id, before) = db.one("SELECT question_id, before FROM answer WHERE id = ?", answerId) { it.long(0) to it.text(1) } ?: throw Refused("This can no longer be undone.")
        if (before == null) db.run("DELETE FROM card WHERE question_id = ?", id) else Json.parseToJsonElement(before).jsonArray.let { a ->
            fun n(i: Int) = a[i].jsonPrimitive.long
            db.run("INSERT OR REPLACE INTO card(question_id, stability, difficulty, due, last, first, reps, lapses, hold) VALUES(?,?,?,?,?,?,?,?,?)", id, a[0].jsonPrimitive.double, a[1].jsonPrimitive.double, n(2), n(3), n(4), n(5), n(6), n(7))
        }
        db.run("DELETE FROM answer WHERE id = ?", answerId)
        id
    }

    // ---- the home screen ----

    /** One missed question for the home screen. It changes every three hours, or at once with [next]. */
    fun glance(next: Boolean = false): Question? {
        val slot = "${today()}-${store.now().atZone(ZoneId.systemDefault()).hour / 3}"
        val had = store.setting("glance")?.split("|")
        val old = had?.getOrNull(1)?.toLongOrNull()
        val short = "$USABLE AND q.picture = 0 AND LENGTH(q.text) < 140"
        if (!next && had?.get(0) == slot && old != null) store.questions("WHERE q.id = ? AND $short", old).firstOrNull()?.let { return it }
        val pick = missed(old) ?: return null
        store.set("glance", "$slot|${pick.id}")
        return pick
    }

    /** One short question that was answered wrong lately, but not [not] again if there is another. */
    fun missed(not: Long?): Question? {
        val pool = db.query("SELECT a.question_id FROM (SELECT question_id, time FROM answer WHERE correct = 0 ORDER BY id DESC LIMIT 300) a JOIN question q ON q.id = a.question_id WHERE $USABLE AND q.picture = 0 AND LENGTH(q.text) < 140 GROUP BY a.question_id ORDER BY MAX(a.time) DESC LIMIT 60") { it.long(0) }
        return (pool.filter { it != not }.randomOrNull(random) ?: pool.firstOrNull())?.let(store::question)
    }

    // ---- written questions ----

    /** The next ones to practise on paper: what is due, then those with an answer that were never done, then what was done longest ago. [again]: also what was done today, if there is nothing else. */
    fun written(form: String?, n: Int, not: Long? = null, again: Boolean = false): List<Long> = if (n <= 0) emptyList() else today().let { t ->
        db.query("SELECT q.id FROM question q LEFT JOIN card c ON c.question_id = q.id WHERE ${Written.WHERE}" + (form?.takeIf { it in Written.FORMS }?.let { " AND COALESCE(q.form, 'short') = '$it'" } ?: "") +
            " AND COALESCE(c.hold, 0) = 0 AND q.id <> ${not ?: 0}" + (if (again) "" else " AND q.id NOT IN (SELECT question_id FROM answer WHERE day = $t)") + " ORDER BY q.id IN (SELECT question_id FROM answer WHERE day = $t), CASE WHEN c.due <= $t THEN 0 WHEN c.question_id IS NOT NULL THEN 2 WHEN q.explanation IS NOT NULL THEN 1 ELSE 3 END, COALESCE(c.last, 0), RANDOM() LIMIT ${n.coerceAtMost(40)}") { it.long(0) }
    }

    /** How many percent of the points were there the last time a written question was done. */
    fun lastTime(id: Long): Int? = db.one("SELECT chosen FROM answer WHERE question_id = ? AND mode <> 'again' ORDER BY id DESC LIMIT 1", id) { it.intOrNull(0) }?.let { if (it == 1) 100 else it }

    // ---- lists to read ----

    /** [day]: when it was last answered. [missed]: at least one wrong answer or guess in these days. */
    class Seen(val question: Question, val day: Long, val missed: Boolean)

    /** What the last seven days brought, the newest first. CROSS JOIN makes the database begin with the few answers and not with all questions. */
    fun week(): List<Seen> {
        val t = today()
        val rows = db.query("SELECT a.question_id, MAX(a.day), MAX(a.grade = 1) FROM answer a CROSS JOIN question q ON q.id = a.question_id WHERE a.day > ${t - WEEK} AND $COUNTED AND $LEARN GROUP BY a.question_id ORDER BY 2 DESC, MAX(a.id) DESC LIMIT 1500") { Triple(it.long(0), it.long(1), it.int(2) == 1) }
        val all = HashMap<Long, Question>(); rows.map { it.first }.chunked(400).forEach { ids -> store.questions("WHERE q.id IN (${ids.joinToString(",")})").forEach { all[it.id] = it } }
        return rows.mapNotNull { (id, day, bad) -> all[id]?.let { Seen(it, day, bad) } }
    }

    /** What is read aloud: week and mistakes with the missed ones first, a topic with its notes first, all notes or words, or what is due today. */
    fun toHear(kind: String, subject: String?, topic: String?): List<Question> {
        val t = today()
        return when (kind) {
            "week" -> week().sortedByDescending { it.missed }.map { it.question }
            "mistakes" -> store.questions(", card c WHERE c.question_id = q.id AND $LEARN AND c.hold = 0 AND $MISSED ORDER BY c.lapses DESC, c.last DESC LIMIT 300")
            "topic" -> store.questions("WHERE $LEARN AND q.subject = ? AND COALESCE(q.topic, '') = ? ORDER BY q.kind = 'mcq', (SELECT COUNT(DISTINCT s.exam_id) FROM seen s WHERE s.question_id = q.id) DESC, q.id LIMIT 300", subject.orEmpty(), topic.orEmpty())
            in Kind.ALL -> store.questions("WHERE $LEARN AND q.kind = ? ORDER BY COALESCE(q.reviewed, q.created) DESC, q.id LIMIT 300", kind)
            else -> store.questions(", card c WHERE c.question_id = q.id AND $LEARN AND c.hold = 0 AND c.due <= $t AND c.last < $t ORDER BY c.due, q.id LIMIT 300")
        }
    }

    fun weekCount() = db.count("SELECT COUNT(DISTINCT a.question_id) FROM answer a CROSS JOIN question q ON q.id = a.question_id WHERE a.day > ${today() - WEEK} AND $COUNTED AND $LEARN")
    fun mistakes() = db.count("SELECT COUNT(*) FROM card c JOIN question q ON q.id = c.question_id WHERE c.hold = 0 AND $MISSED AND $LEARN")

    fun hold(id: Long, on: Boolean) = db.run("UPDATE card SET hold = ? WHERE question_id = ?", if (on) 1 else 0, id)

    /** Short questions for the gate and the alarm: what is due, what was missed, new ones while today wants some, then the least known. Calculations and what was answered today come last. */
    fun short(n: Int): List<Shown> {
        val t = today(); val p = plan(); val new = if (p.freshDone < p.freshTarget) 2 else 4
        return store.questions("LEFT JOIN card c ON c.question_id = q.id WHERE $SHORT AND COALESCE(c.hold, 0) = 0 ORDER BY q.id IN (SELECT question_id FROM answer WHERE day = $t), COALESCE(q.subject, '') = 'math', CASE WHEN c.due <= $t THEN 0 WHEN c.lapses > 0 AND c.stability < 21 THEN 1 WHEN c.question_id IS NULL THEN $new ELSE 3 END, RANDOM() LIMIT $n").map(::show)
    }

    // ---- pop-up questions after a missed goal ----

    /** How many pop-ups are still owed today. Finishing today's goal clears them. */
    fun popupsLeft(): Int {
        if (store.setting("pop.on") != "1") return 0
        val t = today()
        val y = t - 1
        val started = db.one("SELECT MIN(first) FROM card") { if (it.isNull(0)) null else it.long(0) } ?: return 0
        if (started > y) return 0
        if (db.count("SELECT COUNT(*) FROM day WHERE day = $y AND (complete = 1 OR pause = 1)") > 0 || db.count("SELECT COUNT(*) FROM day WHERE day = $t AND (complete = 1 OR pause = 1)") > 0) return 0
        val did = db.count("SELECT COUNT(*) FROM answer WHERE day = $y AND $COUNTED")
        val owed = minOf(goals().fresh + goals().test - did, 20)
        return (owed - db.count("SELECT COUNT(*) FROM answer WHERE day = $t AND mode = 'popup'")).coerceAtLeast(0)
    }

    /** A short question for a pop-up. One that was closed without an answer comes back later. */
    fun popup(): Shown? {
        val t = today()
        store.setting("pop.open")?.toLongOrNull()?.let { id -> store.questions("WHERE q.id = ? AND $USABLE", id).firstOrNull() }?.let { if (random.nextInt(3) > 0 && db.count("SELECT COUNT(*) FROM answer WHERE question_id = ${it.id} AND day = $t") == 0) return show(it) }
        val pool = store.questions("LEFT JOIN card c ON c.question_id = q.id WHERE $USABLE AND q.picture = 0 AND LENGTH(q.text) < 140 AND LENGTH(q.options) < 170 AND COALESCE(q.subject, '') <> 'math' AND COALESCE(c.hold, 0) = 0 AND q.id NOT IN (SELECT question_id FROM answer WHERE day = $t) ORDER BY CASE WHEN c.due <= $t THEN 0 WHEN c.lapses > 0 THEN 1 WHEN c.question_id IS NULL THEN 2 ELSE 3 END LIMIT 30")
        val q = pool.take(12).randomOrNull(random) ?: return null
        store.set("pop.open", q.id.toString())
        return show(q)
    }
}
