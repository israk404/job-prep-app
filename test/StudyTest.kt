import com.israk.jobprep.core.*
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files as Disk
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

private const val SIZE = 2500
private const val DAYS = 160

class StudyTest {
    /** Written by ts-fsrs 5.4 (FSRS-6), the reference library: sequence, days since last answer, grade, stability, difficulty, interval, recall after 10 days. */
    private val reference = listOf(
        doubleArrayOf(0.0, 0.0, 3.0, 2.3065, 2.11810397, 2.0, 0.77436692),
        doubleArrayOf(0.0, 2.0, 3.0, 10.96433194, 2.11121424, 11.0, 0.90619914),
        doubleArrayOf(0.0, 7.0, 3.0, 36.12363618, 2.1043314, 36.0, 0.96365238),
        doubleArrayOf(0.0, 30.0, 3.0, 119.29265785, 2.09745544, 119.0, 0.98789553),
        doubleArrayOf(1.0, 0.0, 1.0, 0.212, 6.4133, 1.0, 0.5518455),
        doubleArrayOf(1.0, 0.0, 3.0, 0.24668919, 6.40211507, 1.0, 0.56459173),
        doubleArrayOf(1.0, 1.0, 3.0, 2.02147724, 6.39094132, 2.0, 0.76156772),
        doubleArrayOf(1.0, 9.0, 1.0, 0.65055173, 8.79895532, 1.0, 0.6516803),
        doubleArrayOf(1.0, 2.0, 3.0, 2.31054311, 8.78538473, 2.0, 0.7745362),
        doubleArrayOf(2.0, 0.0, 4.0, 8.2956, 1.0, 8.0, 0.88665722),
        doubleArrayOf(2.0, 8.0, 4.0, 65.62422648, 1.0, 66.0, 0.97875963),
        doubleArrayOf(2.0, 40.0, 3.0, 186.85656036, 1.0, 187.0, 0.99214596),
        doubleArrayOf(2.0, 60.0, 2.0, 289.08983762, 4.01060897, 289.0, 0.99487076),
        doubleArrayOf(2.0, 200.0, 1.0, 5.31812837, 8.01655626, 5.0, 0.85117345),
        doubleArrayOf(2.0, 3.0, 3.0, 9.5064277, 8.00376807, 10.0, 0.89648499),
        doubleArrayOf(3.0, 0.0, 3.0, 2.3065, 2.11810397, 2.0, 0.77436692),
        doubleArrayOf(3.0, 0.0, 3.0, 2.3065, 2.11121424, 2.0, 0.77436692),
        doubleArrayOf(3.0, 1.0, 3.0, 7.31918604, 2.1043314, 7.0, 0.87716948),
        doubleArrayOf(3.0, 20.0, 4.0, 96.03016597, 1.0, 96.0, 0.98512262),
        doubleArrayOf(4.0, 0.0, 2.0, 1.2931, 5.11217071, 1.0, 0.71786966),
        doubleArrayOf(4.0, 1.0, 3.0, 4.54602939, 5.10228691, 5.0, 0.83757304),
        doubleArrayOf(4.0, 3.0, 1.0, 0.86271635, 8.37538339, 1.0, 0.67856565),
        doubleArrayOf(4.0, 0.0, 1.0, 0.30928977, 9.45122793, 1.0, 0.58406811),
        doubleArrayOf(4.0, 1.0, 3.0, 0.95448835, 9.43700507, 1.0, 0.68831609),
        doubleArrayOf(4.0, 4.0, 3.0, 2.84743862, 9.42279643, 3.0, 0.79456553),
        doubleArrayOf(4.0, 15.0, 3.0, 8.11942856, 9.408602, 8.0, 0.88506118)
    )

    @Test fun schedulingMatchesTheReference() {
        var m: Memory? = null; var row = -1.0
        for (r in reference) {
            if (r[0] != row) { m = null; row = r[0] }
            m = Fsrs.next(m, r[1].toLong(), r[2].toInt())
            assertEquals(r[3], m.stability, r[3] * 1e-4); assertEquals(r[4], m.difficulty, 1e-3); assertEquals(r[5].toInt(), Fsrs.interval(m.stability)); assertEquals(r[6], Fsrs.recall(10, m.stability), 1e-4)
        }
    }

    @Test fun streaksForgiveButDoNotLie() {
        fun s(kept: List<Long>, today: Long, pause: List<Long> = emptyList()) = Streak.replay(kept.toSet(), emptySet(), pause.toSet(), today)
        assertEquals(3, s(listOf(1, 2, 3), 3).length)
        assertEquals("today does not count against you", 3, s(listOf(1, 2, 3), 4).length)
        s(listOf(1, 2, 3, 5), 5).let { assertEquals(4, it.length); assertEquals(1, it.spare); assertEquals(DayMark.SPARE, it.marks[4]) }
        assertEquals("two spare days, the third missed day ends it", 1, s(listOf(1, 2, 3, 7), 7).length)
        assertEquals("seven days earn a spare day back", 2, s(listOf(1, 3, 4, 5, 6, 7, 8), 8).spare)
        assertEquals(4, s(listOf(1, 2, 3, 10), 10, (4L..9L).toList()).let { it.length })
        assertEquals(3, s(listOf(1, 2, 3, 20), 20).best)
        assertEquals(0, s(emptyList(), 9).length)
    }

    @Test fun remindersAreFewAndNeverNag() {
        val now = LocalDateTime.of(2027, 1, 5, 12, 0); val r = Random(1)
        fun st(kept: Boolean = false, complete: Boolean = false, pop: Int = 0, away: Int = 0, paused: Boolean = false) = NudgeState(kept, complete, pop, away, true, paused, LocalTime.of(20, 0), LocalTime.of(9, 0), LocalTime.of(22, 0))
        assertEquals(now.withHour(20) to Nudge.STUDY, Nudges.next(now, st(), r))
        assertEquals(Nudge.EVENING, Nudges.next(now.withHour(20).withMinute(30), st(), r)!!.second)
        assertEquals("done for today: quiet until tomorrow", 6, Nudges.next(now, st(kept = true, complete = true), r)!!.first.dayOfMonth)
        Nudges.next(now, st(kept = true, pop = 3), r)!!.let { assertEquals(Nudge.POPUP, it.second); assertTrue(it.first.isAfter(now.plusMinutes(15)) && it.first.isBefore(now.plusHours(1))) }
        assertEquals("no pop-ups at night", 6, Nudges.next(now.withHour(21).withMinute(50), st(kept = true, pop = 3), r)!!.first.dayOfMonth)
        assertEquals(6, Nudges.next(now, st(away = 4), r)!!.first.dayOfMonth); assertEquals(5, Nudges.next(now, st(away = 5), r)!!.first.dayOfMonth)
        assertEquals(6, Nudges.next(now, st(paused = true), r)!!.first.dayOfMonth)
        assertEquals(LocalTime.of(23, 30), Nudges.usual(listOf(LocalTime.of(23, 30), LocalTime.of(0, 40), LocalTime.of(23, 0), LocalTime.of(23, 32))))
    }

    @Test fun optionsThatSpeakOfOthersStayInPlace() {
        val r = Random(3)
        assertEquals(listOf(0, 1, 2, 3), Shuffle.order(listOf("আম", "জাম", "লিচু", "খ ও গ উভয়ই"), null, r))
        assertEquals(listOf(0, 1, 2, 3), Shuffle.order(listOf("আম", "জাম", "লিচু", "কাঁঠাল"), "সঠিক উত্তর: গ।", r))
        val mixed = (1..40).map { Shuffle.order(listOf("আম", "জাম", "লিচু", "কোনোটিই নয়"), "জাম একটি ফল।", r) }
        assertTrue(mixed.all { it[3] == 3 && it.sorted() == listOf(0, 1, 2, 3) }); assertTrue(mixed.toSet().size > 3)
    }

    @Test fun testsFollowTheExamSplit() {
        val bcs = Mix.BCS.mapValues { it.value.toDouble() }
        val plenty = Mix.BCS.keys.associateWith { 500 }
        assertEquals(Mix.BCS, Tests.split(200, bcs, plenty))
        assertEquals(50, Tests.split(50, bcs, plenty).values.sum()); assertTrue(Tests.split(50, bcs, plenty).values.all { it >= 2 })
        val few = plenty + ("bangla" to 3)
        assertEquals(3, Tests.split(100, bcs, few)["bangla"]); assertEquals(100, Tests.split(100, bcs, few).values.sum())
    }

    @Test fun theMixMovesTowardThePersonsOwnPapers() {
        val a = app(dir, null); val db = a.store.db; val mix = Mix(a.store)
        assertEquals("nobody has added a paper yet", 100.0, mix.weights().values.sum(), 1e-6); assertEquals(0, mix.paperCount())
        for ((name, w) in listOf(Mix.BCS, Mix.BANK, Mix.PRIMARY).map { it.toString() to it }) assertTrue(name, w.values.sum() in 90..210)
        val start = mix.weights()
        fun paper(id: Int, parts: Map<String, Int>) { db.run("INSERT INTO exam(id, name, year, created) VALUES(?, ?, 2024, 0)", id, "Paper $id"); var n = 0; for ((s, k) in parts) repeat(k) { val q = id * 1000L + n++; db.run("INSERT INTO question(id, kind, text, options, answer, status, subject, checked, review, created) VALUES(?, 'mcq', 'x', '[]', 0, 'VERIFIED', ?, 1, 1, 0)", q, s); db.run("INSERT INTO seen(question_id, exam_id, page_id, number) VALUES(?, ?, 1, ?)", q, id, n) } }
        paper(1, mapOf("bangla" to 5, "math" to 4)); assertEquals("too small to tell anything", 0, mix.paperCount())
        for (i in 2..10) paper(i, mapOf("technical" to 40, "english" to 20, "math" to 20))
        val now = mix.weights(); assertEquals(9, mix.paperCount()); assertEquals(100.0, now.values.sum(), 1e-6)
        assertTrue("half of these papers is technical: $now", now.getValue("technical") > 35); assertTrue(now.getValue("bangla") < start.getValue("bangla") / 2); assertTrue("nothing disappears", now.getValue("bangla") > 0)
        assertEquals(30.0, mix.weights("bcs").getValue("bangla") * 2, 1e-6); assertEquals(25.0, mix.weights("bank").getValue("english"), 1e-6)
    }

    @Test fun notesAndWordsAreLearnedBetweenTheQuestions() {
        var now = LocalDateTime.of(2027, 1, 1, 20, 0).atZone(ZoneId.systemDefault()).toInstant()
        val store = app(dir, null, { now }).store; fill(store, 200); val study = Study(store, Random(3)); val tests = Tests(store, study, Random(3))
        fun card(kind: String, text: String, lines: List<String>, why: String? = null) = store.db.insert("INSERT INTO question(kind, text, options, status, explanation, checked, review, reviewed, created, made) VALUES(?, ?, ?, 'VERIFIED', ?, 1, 1, 0, 0, 1)", kind, text, lines.packed(), why)
        val note = card("note", "মুজিবনগর সরকার", listOf("শপথ নেয় [[১৭ এপ্রিল ১৯৭১]]")); val words = (1..9).map { card("word", "word$it", listOf("অর্থ $it", "", "", "")) }
        val open = card("written", "ভাবসম্প্রসারণ লিখুন", emptyList()); val written = card("written", "প্রশ্নটির উত্তর দিন", listOf("এক", "দুই"), "আদর্শ উত্তর")
        assertEquals("a written question without an answer cannot be learned yet", 211, study.plan().unseen)
        val first = study.session("today"); assertEquals(10, first.size); assertEquals("a third are the person's own", 4, first.count { it.question.kind != "mcq" }); assertTrue(first.none { it.question.id == open })
        assertTrue("the lines of a note keep their order", first.filter { it.question.kind == "word" }.all { it.order == listOf(0, 1, 2, 3) })
        for (s in first) study.answer(s.question.id, if (s.question.kind == "mcq") s.question.answer else 1, null, 4000, "session")
        assertEquals(10, study.plan().freshDone)
        val known = store.db.count("SELECT COUNT(*) FROM card WHERE lapses = 0"); assertEquals(10, known)
        val again = study.answer(note, 0, null, 4000, "session"); assertEquals("not known: it comes back tomorrow", 1, again.days); assertTrue(study.answer(words[8], 1, null, 4000, "session").days >= 1)
        now = now.plusSeconds(86400); assertTrue(study.session("today").any { it.question.id == note })
        assertEquals(listOf("word"), study.session("word").map { it.question.kind }.distinct()); assertEquals(listOf(written), study.session("written").map { it.question.id })
        // Tests, pop-ups and the home screen ask only questions with options.
        assertTrue(tests.items(tests.daily()).all { it.shown.question.kind == "mcq" }); store.set("pop.on", "1"); repeat(20) { store.set("pop.open", null); study.popup()?.let { assertEquals("mcq", it.question.kind) } }
    }

    /** Gives every question of [fill] one of four topics. */
    private fun topics(store: Store) = store.db.run("UPDATE question SET topic = 'বিষয় ' || ((id / 10) % 4) WHERE topic = 'x'")

    @Test fun oneTopicAfterTheOther() {
        var now = LocalDateTime.of(2027, 1, 1, 20, 0).atZone(ZoneId.systemDefault()).toInstant(); fun tomorrow() { now = now.plusSeconds(86400) }
        val a = app(dir, null, { now }); val store = a.store; fill(store, 400); topics(store); val study = a.study; val t = a.topics
        assertEquals(400, t.states().sumOf { it.all }); assertEquals(0, t.states().sumOf { it.met }); assertEquals(40, t.states("bangla").sumOf { it.all })
        val first = t.next()!!; assertTrue("where most can be won: ${first.subject}", first.subject in setOf("bangla", "english", "math")); assertEquals(first.topic, t.next()!!.topic)
        fun play(n: Int, know: Boolean = true) = study.session("topic", n, first.subject, first.topic).also { l -> l.forEach { study.answer(it.question.id, if (know) it.question.answer else null, null, 1000, "session") } }
        val round = play(6); assertEquals(6, round.size); assertTrue(round.all { it.question.subject == first.subject && it.question.topic == first.topic }); assertEquals(6, t.states(first.subject, first.topic).single().met)
        assertTrue("nothing twice on one day", play(100).none { x -> round.any { it.question.id == x.question.id } }); assertEquals(0, study.session("topic", 10, first.subject, first.topic).size)
        assertEquals("all of it was learned today, so it is known for now", true, t.states(first.subject, first.topic).single().mastered); val second = t.next()!!
        assertNotEquals(first.subject to first.topic, second.subject to second.topic); assertNotEquals("another subject for a change", first.subject, second.subject)
        repeat(3) { tomorrow(); assertEquals("it stays for some days", second.topic, t.next()!!.topic) }; tomorrow(); val third = t.next()!!; assertNotEquals("left alone, so another one comes", second.subject to second.topic, third.subject to third.topic)
        // The person may ask for another one, again and again, and sees each only once in a round.
        val seen = (1..12).map { t.next(skip = true)!!.let { it.subject to it.topic } }; assertEquals(12, seen.toSet().size)
        // What is due comes before what is new.
        repeat(20) { tomorrow() }; val due = study.session("topic", 5, first.subject, first.topic); assertEquals(5, due.size); assertTrue(due.all { store.db.count("SELECT COUNT(*) FROM card WHERE question_id = ${it.question.id}") == 1 })
        val page = a.topics.page(first.subject, first.topic).jsonObject; assertEquals("10", page["all"]!!.jsonPrimitive.content); assertEquals("0", page["new"]!!.jsonPrimitive.content); assertEquals("10", page["due"]!!.jsonPrimitive.content)
        assertEquals(4, a.topics.subject("bangla").jsonObject["topics"]!!.jsonArray.size)
    }

    @Test fun theLastSevenDaysAndTheMistakes() {
        var now = LocalDateTime.of(2027, 1, 1, 20, 0).atZone(ZoneId.systemDefault()).toInstant()
        val a = app(dir, null, { now }); val store = a.store; fill(store, 60); val study = a.study
        fun q(n: Int) = store.question(n.toLong())!!
        fun say(n: Int, right: Boolean, mode: String = "session") = study.answer(n.toLong(), if (right) q(n).answer else (q(n).answer!! + 1) % 4, null, 1000, mode)
        say(1, true); say(2, false); say(2, true, "again"); now = now.plusSeconds(3 * 86400); say(1, true); say(3, true); now = now.plusSeconds(5 * 86400); say(4, false); say(4, true, "again")
        val w = study.week(); assertEquals("question 2 is eight days old", listOf(4L, 3L, 1L), w.map { it.question.id }); assertEquals(listOf(true, false, false), w.map { it.missed }); assertEquals(3, study.weekCount())
        assertEquals("missed ones first, none of today", listOf(1L, 3L), study.session("week").map { it.question.id }.sorted())
        // Missed the first time is a mistake until it was right once more. Missed again it stays until it is remembered for three weeks.
        assertEquals(2, study.mistakes()); assertEquals(listOf(2L), study.session("mistakes").map { it.question.id })
        now = now.plusSeconds(86400); say(4, true); assertEquals(1, study.mistakes()); say(2, false); assertEquals(1, store.db.count("SELECT lapses FROM card WHERE question_id = 2"))
        var days = 0; while (study.mistakes() > 0 && days < 90) { now = now.plusSeconds(86400); days++; if (store.db.count("SELECT COUNT(*) FROM card WHERE question_id = 2 AND due <= ${study.today()}") == 1) say(2, true) }
        assertTrue("it left the list after $days days", days in 3..60)
        study.hold(3, true); assertEquals(0, study.mistakes()); val list = a.call("mistakes", kotlinx.serialization.json.JsonObject(emptyMap())).jsonArray; assertEquals(1, list.size); assertEquals("true", list[0].jsonObject["hold"]!!.jsonPrimitive.content)
    }

    @Test fun guessingIsCountedApart() {
        var now = LocalDateTime.of(2027, 1, 1, 20, 0).atZone(ZoneId.systemDefault()).toInstant()
        val a = app(dir, null, { now }); val store = a.store; fill(store, 100); val study = a.study; val tests = a.tests
        val id = tests.model(kotlinx.serialization.json.buildJsonObject { put("count", kotlinx.serialization.json.JsonPrimitive(20)); put("negative", kotlinx.serialization.json.JsonPrimitive("0.5")) }); val items = tests.items(id)
        fun mark(i: Int, right: Boolean, unsure: Boolean) = tests.mark(id, items[i].position, items[i].shown.question.answer!!.let { if (right) it else (it + 1) % 4 }, unsure)
        for (i in 0..9) mark(i, true, false); for (i in 10..12) mark(i, true, true); for (i in 13..16) mark(i, false, true); mark(17, false, false); tests.mark(id, items[18].position, null, true); assertEquals("an open test does not count", 0 to 0, tests.luck()); tests.finish(id)
        val s = tests.score(id); assertEquals(13, s.right); assertEquals(5, s.wrong); assertEquals(2, s.skipped); assertEquals(3 to 4, s.luck); assertEquals(3 to 4, tests.luck()); assertEquals(10.5, s.marks, 1e-9)
        assertEquals("right, but only guessed: it is learned", 3, (10..12).count { store.db.count("SELECT COUNT(*) FROM card WHERE question_id = ${items[it].shown.question.id}") == 1 }); assertEquals("right and sure: it stays new", 0, (0..9).count { store.db.count("SELECT COUNT(*) FROM card WHERE question_id = ${items[it].shown.question.id}") == 1 })
    }

    @Test fun aQuestionWithoutOptionsIsShownDownToTheNext() {
        val a = listOf(Spot(0, .10, .13, .1, .6)); val b = listOf(Spot(0, .30, .40)); val c = listOf(Spot(0, .90, .93)); val d = listOf(Spot(1, .15, .30)); val all = listOf(a, b, c, d)
        assertEquals(listOf(Spot(0, .10, .30)), Place.reaching(a, all))
        // At the foot of a column the options may stand at the top of the next one.
        assertEquals(listOf(Spot(0, .90, 1.0), Spot(1, .0, .15)), Place.reaching(c, all))
        assertEquals(listOf(Spot(1, .15, .55)), Place.reaching(d, all)); assertEquals(emptyList<Spot>(), Place.reaching(emptyList(), all))
    }

    @Test fun questionsAreFoundOnTheirPage() {
        fun l(i: Int, y: Double, t: String) = Line(i, 0.05, y, 0.95, y + 0.03, t)
        val lines = listOf(l(0, .10, "১২. দেশের রাজধানীর নাম লেখা আছে কোথায়?"), l(0, .14, "ক) প্রথম পাতায় খ) শেষ পাতায়"), l(0, .18, "ব্যাখ্যা: বইয়ের ভূমিকায় এ নিয়ে বিস্তারিত আলোচনা আছে।"),
            l(0, .86, "১৩. পতাকার ছবিতে মোট কতটি রঙ দেখা যায়"), l(1, .06, "এবং সেগুলো কী কী বলা হয়েছে সেখানে?"), l(1, .10, "ক) লাল সবুজ খ) নীল হলুদ"), l(1, .3, "১৪. অন্য একটি প্রশ্ন এখানে শুরু"))
        assertEquals("{\"q\":[[0,0.1,0.17,0.05,0.95]],\"x\":[]}", Place.pack(Place.find("দেশের রাজধানীর নাম লেখা আছে কোথায়?", listOf("প্রথম পাতায়", "শেষ পাতায়"), lines)))
        val two = Place.find("পতাকার ছবিতে মোট কতটি রঙ দেখা যায় এবং সেগুলো কী কী বলা হয়েছে সেখানে?", listOf("লাল সবুজ", "নীল হলুদ"), lines)
        assertEquals(listOf(0, 1), two.map { it.image })
        // The explanation is what stands between a question and the next one.
        val first = Place.find("দেশের রাজধানীর নাম লেখা আছে কোথায়?", listOf("প্রথম পাতায়", "শেষ পাতায়"), lines)
        Place.explanations(mapOf(1L to first, 2L to two), lines)[1L]!!.single().let { assertEquals(0.18, it.y0, 0.001); assertEquals(0.21, it.y1, 0.001) }
        assertEquals(emptyList<Spot>(), Place.find("কম্পিউটারের মস্তিষ্ক বলা হয় কাকে?", listOf("সিপিইউ", "র‍্যাম"), lines))
    }

    // ---- a long run with a pretend student ----

    private lateinit var dir: File
    @Before fun open() { dir = Disk.createTempDirectory("study").toFile() }
    @After fun close() { dir.deleteRecursively() }

    private fun fill(store: Store, n: Int) = store.db.together {
        val subjects = Mix.BCS.keys.toList()
        repeat(n) { i -> store.db.run("INSERT INTO question(kind, text, options, answer, status, subject, topic, checked, review, reviewed, created) VALUES('mcq', ?, ?, ?, 'VERIFIED', ?, 'x', 1, 1, ${store.now().toEpochMilli() - 86400000L}, 0)", "প্রশ্ন নম্বর $i কোনটি?", listOf("এক $i", "দুই $i", "তিন $i", "চার $i").packed(), i % 4, subjects[i % subjects.size]) }
    }

    @Test fun monthsOfDailyUseStayManageable() {
        var now = LocalDateTime.of(2027, 1, 1, 20, 0).atZone(ZoneId.systemDefault()).toInstant()
        val store = app(dir, null, { now }).store; fill(store, SIZE)
        val study = Study(store, Random(7)); val tests = Tests(store, study, Random(7)); val r = Random(11)
        val loads = mutableListOf<Int>(); var complete = 0
        val holidays = (100..112).toSet() + setOf(50, 51, 70)
        for (d in 0 until DAYS) {
            if (d !in holidays) {
                var rounds = 0; var answered = 0
                while (true) {
                    val items = study.session("today"); if (items.isEmpty() || rounds++ > 20) break
                    for (s in items) {
                        val c = store.db.one("SELECT stability, last FROM card WHERE question_id = ?", s.question.id) { it.real(0) to it.long(1) }
                        val knows = r.nextDouble() < (c?.let { Fsrs.recall(study.today() - it.second, it.first) } ?: 0.45)
                        study.answer(s.question.id, if (knows) s.question.answer else (s.question.answer!! + 1) % 4, null, 15000, "session"); answered++
                        if (!knows) study.answer(s.question.id, s.question.answer, null, 5000, "again")
                    }
                }
                if (study.plan().testNeeded) { val t = tests.daily(); tests.items(t).forEach { i -> tests.mark(t, i.position, if (r.nextDouble() < .85) i.shown.question.answer else (i.shown.question.answer!! + 1) % 4, false) }; tests.finish(t) }
                loads += answered; if (study.markDay().complete) complete++
                if (d == 113) assertTrue("the first day back is short: $answered", answered <= 25)
            }
            now = now.plusSeconds(86400)
        }
        val s = study.streak(); val met = store.db.count("SELECT COUNT(*) FROM card"); val known = store.db.query("SELECT stability, last FROM card") { Fsrs.recall(study.today() - it.long(1), it.real(0)) }
        println("simulated: ${loads.size} days, ${loads.average().toInt()} questions a day on average, busiest ${loads.max()}, complete days $complete, met $met, likely remembered ${known.sum().toInt()}, best streak ${s.best}")
        assertTrue(loads.max() <= 75); assertTrue(complete >= loads.size * 0.85); assertTrue(met > 900); assertTrue(known.average() > 0.82)
        val per = store.db.query("SELECT q.subject, COUNT(*) FROM card c JOIN question q ON q.id = c.question_id GROUP BY 1") { it.text(0)!! to it.int(1) }.toMap()
        assertTrue("subjects follow the exam: $per", per.getValue("english") > 1.5 * per.getValue("geography"))
    }

    @Test fun aMissedGoalBringsPopupsUntilTodayIsDone() {
        var now = LocalDateTime.of(2027, 3, 1, 10, 0).atZone(ZoneId.systemDefault()).toInstant()
        val store = app(dir, null, { now }).store; fill(store, 100); store.set("pop.on", "1"); store.set("goal.test", "0")
        val study = Study(store, Random(2))
        fun play(n: Int) = repeat(n) { study.session("today", 1).firstOrNull()?.let { study.answer(it.question.id, it.question.answer, null, 1000, "session") } }
        play(6); assertEquals(0, study.popupsLeft())
        now = now.plusSeconds(86400); assertEquals(9, study.popupsLeft())
        val first = study.popup()!!; store.set("x", null)
        assertNotNull(study.popup()); study.answer(first.question.id, first.question.answer, null, 1000, "popup"); assertEquals(8, study.popupsLeft())
        play(40); assertTrue(study.markDay().complete); assertEquals(0, study.popupsLeft())
        now = now.plusSeconds(86400); assertEquals("yesterday was complete", 0, study.popupsLeft())
    }

    @Test fun undoPutsAQuestionBackExactly() {
        var now = Instant.parse("2027-01-01T12:00:00Z")
        val store = app(dir, null, { now }).store; fill(store, 3); val study = Study(store, Random(1))
        fun card() = store.db.query("SELECT stability, difficulty, due, last, first, reps, lapses FROM card WHERE question_id = 1") { r -> (0..6).map { r.text(it) } }
        val a = study.answer(1, 0, null, 1000, "session"); val was = card()
        now = now.plusSeconds(3 * 86400); val b = study.answer(1, 2, null, 1000, "session"); assertEquals("1", card()[0][6])
        study.undoAnswer(b.answerId); assertEquals(was, card())
        study.undoAnswer(a.answerId); assertEquals(0, card().size)
    }
}
