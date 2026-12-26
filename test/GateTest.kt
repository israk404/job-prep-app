import com.israk.jobprep.core.*
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files as Disk
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The rules: which apps open, what they cost, and what the strong lock holds back. */
class GateTest {
    private lateinit var dir: File
    /** A Friday afternoon. */
    private var now: Instant = at(1, 15, 0)
    private fun later(minutes: Int) { now = now.plusSeconds(60L * minutes) }
    private fun at(day: Int, hour: Int, minute: Int) = LocalDateTime.of(2027, 1, day, hour, minute).atZone(ZoneId.systemDefault()).toInstant()

    @Before fun open() { dir = Disk.createTempDirectory("jobprep").toFile() }
    @After fun close() { dir.deleteRecursively() }

    private fun phone(questions: Int = 200, name: String = "a"): Api = app(File(dir, name), null, { now }).also { a ->
        val subjects = Mix.BCS.keys.toList()
        a.store.db.together { repeat(questions) { i -> a.store.db.run("INSERT INTO question(kind, text, options, answer, status, subject, topic, checked, review, reviewed, created) VALUES('mcq', ?, ?, ?, 'VERIFIED', ?, ?, 1, 1, 0, 0)", "প্রশ্ন নম্বর $i কোনটি?", listOf("এক $i", "দুই $i", "তিন $i", "চার $i").packed(), i % 4, subjects[i % subjects.size], "t${i % 3}") } }
    }

    private fun Api.ask(name: String, args: String = "{}"): JsonElement = call(name, Json.parseToJsonElement(args).jsonObject)
    private fun Api.rule(field: String, value: String) = ask("rule", """{"f":"$field","v":$value}""").jsonPrimitive.longOrNull
    private fun Api.gated(id: String, game: Boolean = false, on: Boolean = true) = ask("rule", """{"f":"app","p":"$id","n":"${id.uppercase()}","g":$game,"on":$on}""").jsonPrimitive.longOrNull
    private fun Api.pass(id: String): Int { val d = gate.look(id); assertEquals("ask", d.why); val r = Round(study, d.price, "gate", 0); while (r.now != null) r.answer(r.now!!.order.indexOf(r.now!!.question.answer), 5000); gate.buy(); return r.need }
    /** Learns until today's sheet is full. */
    private fun Api.fill() { while (true) { val s = study.session("today"); if (s.isEmpty()) break; s.forEach { study.answer(it.question.id, it.question.answer, null, 5000, "session") } }; val p = study.plan(); if (p.testNeeded && !p.testDone) tests.finish(tests.daily()); assertTrue(study.markDay().complete) }

    @Test fun rightAnswersBuyMinutes() {
        val a = phone()
        assertTrue("nothing is chosen yet", a.gate.look("fb").open); assertNull(a.gated("fb")); assertTrue("the gate itself is still off", a.gate.look("fb").open)
        a.rule("gate", "true")
        val d = a.gate.look("fb"); assertEquals("ask", d.why); assertEquals(3, d.price); assertEquals(15, d.minutes); assertTrue("others stay free", a.gate.look("wa").open)
        assertEquals(3, a.pass("fb")); a.gate.look("fb").let { assertEquals(900, it.seconds); assertEquals("until 3:15 pm", it.text) }; assertEquals("Open until 3:15 pm", a.gate.line()); assertEquals(at(1, 15, 15).toEpochMilli(), a.gate.ends)
        a.gated("ig"); later(14); assertEquals("the minutes run by the clock, for all chosen apps", 60, a.gate.look("ig").seconds)
        later(1); assertEquals("each time costs one more", 4, a.gate.look("ig").price); assertEquals(0L, a.gate.ends); assertEquals("4 questions for 15 minutes", a.gate.line()); a.pass("ig"); later(15); assertEquals(5, a.gate.look("fb").price)
        a.rule("rise", "false"); assertEquals(3, a.gate.look("fb").price); a.rule("rise", "true")
        a.ask("set", """{"name":"goal.new","value":"150"}"""); repeat(9) { a.pass("fb"); later(15) }; assertEquals("never more than ten", 10, a.gate.look("fb").price)
        val p = a.study.plan(); assertTrue("these answers count for the day’s sheet", p.freshDone > 60 && p.work > 60); assertEquals("new questions are not counted as old ones too", 0, p.oldDone); a.ask("set", """{"name":"goal.new","value":"15"}""")
        assertEquals("the sheet is full now", 1, a.pass("fb")); later(15)
        now = at(2, 2, 50); assertEquals("ask", a.gate.look("fb").why); a.pass("fb"); now = at(2, 3, 1); assertEquals("a new day does not end bought minutes", 240, a.gate.look("fb").seconds); later(4); assertEquals("a new day, a new beginning", 3, a.gate.look("fb").price)
        // Nobody gains by turning the clock back.
        a.rule("minutes", "60"); a.pass("fb"); assertEquals(3600, a.gate.look("fb").seconds); later(-10); assertEquals("ask", a.gate.look("fb").why); later(20); assertEquals(3000, a.gate.look("fb").seconds); later(50)
        a.fill(); assertEquals("a full sheet makes it cheap", 1, a.gate.look("fb").price)
        now = at(3, 9, 0); a.study.pause(1); assertTrue("ill or travelling", a.gate.look("fb").open); a.gate.locked = true; assertEquals("no way round the strong lock", "ask", a.gate.look("fb").why)
    }

    @Test fun aWrongAnswerComesBack() {
        val a = phone(); val r = Round(a.study, 3, "gate", 0); assertEquals(3, r.need)
        val first = r.now!!; val wrong = first.order.indexOf((first.question.answer!! + 1) % 4)
        assertFalse(r.answer(wrong, 4000)); assertEquals(0, r.right); assertNotEquals(first.question.id, r.now!!.question.id)
        repeat(2) { assertTrue(r.answer(r.now!!.order.indexOf(r.now!!.question.answer), 4000)) }
        assertEquals(first.question.id, r.now!!.question.id); assertTrue(r.answer(r.now!!.order.indexOf(first.question.answer), 4000)); assertNull(r.now); assertEquals(3, r.right)
        assertEquals("the repeated answer is not counted again", 3, a.study.plan().answers); assertEquals(1, a.study.mistakes())
        assertTrue(Round.least(first) in 1200..3500)
        assertEquals("a small bank asks what it has", 2, Round(phone(2, "b").study, 5, "gate", 0).need)
        assertTrue("nothing to ask, nothing to close", phone(0, "c").let { it.gated("fb"); it.rule("gate", "true"); it.gate.look("fb").open })
    }

    @Test fun nightGamesAndEmergencies() {
        val a = phone(); a.gated("fb"); a.gated("ludo", game = true); a.rule("night", "true")
        fun dark(h: Int, m: Int) = Rules.of(a.store.setting("rules")).dark(LocalTime.of(h, m))
        assertTrue(dark(23, 0)); assertTrue(dark(2, 0)); assertTrue(dark(5, 59)); assertFalse(dark(6, 0)); assertFalse(dark(22, 59)); assertFalse(dark(12, 0))
        a.rule("from", "\"00:30\""); assertFalse(dark(0, 10)); assertTrue(dark(0, 30)); a.rule("from", "\"23:00\"")
        now = at(1, 23, 30); assertEquals("night", a.gate.look("fb").why); assertEquals("It opens again at 6:00 am.", a.gate.look("fb").text)
        assertTrue(a.gate.sos()); assertEquals(300, a.gate.look("fb").seconds); now = now.plusSeconds(301); assertEquals("night", a.gate.look("fb").why)
        assertTrue(a.gate.sos()); assertFalse("two a day", a.gate.sos())
        now = at(2, 10, 0); assertEquals(2, a.gate.sosLeft()); a.rule("games", "true"); assertTrue(a.gate.look("fb").open)
        a.gate.look("ludo").let { assertEquals("sheet", it.why); assertEquals("Today’s sheet still needs 15 questions.", it.text) }; assertEquals("Today’s sheet still needs 15 questions.", a.ask("rules").jsonObject["rest"]!!.jsonPrimitive.content)
        // Bought minutes do not open a game before the sheet is full.
        a.rule("gate", "true"); a.pass("fb"); assertTrue(a.gate.look("fb").open); assertEquals("sheet", a.gate.look("ludo").why)
        a.study.session("today").take(5).forEach { a.study.answer(it.question.id, it.question.answer, null, 5000, "session") }; val p = a.study.plan(); if (p.testNeeded) assertEquals("Today’s sheet still needs ${p.left} questions and the daily test.", a.gate.look("ludo").text) else assertEquals("Today’s sheet still needs ${p.left} questions.", a.gate.look("ludo").text)
        a.fill(); assertTrue(a.gate.look("ludo").open); assertEquals(JsonNull, a.ask("rules").jsonObject["rest"])
    }

    @Test fun milestonesCloseAndGive() {
        val a = phone(); a.gated("fb"); a.gated("ludo", game = true)
        fun mile(s: String) = a.ask("rule", """{"f":"mile","v":{$s}}""")
        mile(""""kind":"right","n":5,"turn":"daily","closes":"games","gives":"cheap""""); a.rule("gate", "true")
        assertEquals("Milestones close games", "milestone", a.gate.look("ludo").why); assertEquals("5 right answers: 0 of 5 done.", a.gate.look("ludo").text); assertEquals("ask", a.gate.look("fb").why)
        fun right(n: Int) = a.study.session("more", n).map { a.ask("answer", """{"id":${it.question.id},"chosen":${it.question.answer},"ms":4000}""").jsonObject["reached"]!!.jsonArray.map { r -> r.jsonPrimitive.content } }
        assertTrue(right(4).all { it.isEmpty() }); assertEquals(listOf("5 right answers"), right(1).single()); assertTrue("told only once", right(1).single().isEmpty())
        assertEquals("ask", a.gate.look("ludo").why); assertEquals(1, a.gate.look("fb").price)
        now = at(2, 15, 0); assertEquals("every day anew", "milestone", a.gate.look("ludo").why); assertEquals(3, a.gate.look("fb").price)
        // Friday the 1st: a milestone for Sundays and Mondays only.
        a.ask("rule", """{"f":"mileDrop","v":1}"""); mile(""""kind":"new","n":3,"turn":"days","days":[7,1],"closes":"all","gives":"free""""); assertEquals("ask", a.gate.look("fb").why)
        now = at(3, 15, 0); assertEquals("milestone", a.gate.look("fb").why); right(3); assertEquals("30 free minutes for you", a.gate.line()); assertEquals(30, a.ask("rules").jsonObject["gift"]!!.jsonPrimitive.int); later(60); assertEquals("half an hour is a gift, and begins with the first app", 1800, a.gate.look("fb").seconds); assertEquals(0, a.ask("rules").jsonObject["gift"]!!.jsonPrimitive.int)
        later(10); assertEquals(1200, a.gate.look("ludo").seconds); assertEquals(at(3, 16, 30).toEpochMilli(), a.ask("rules").jsonObject["until"]!!.jsonPrimitive.long); later(-10)
        // Once: a whole topic of one subject.
        mile(""""kind":"topic","subject":"bangla","topic":"t0","turn":"daily","closes":"none"""")
        fun aim() = a.ask("rules").jsonObject["aims"]!!.jsonArray.last().jsonObject
        assertEquals("once", aim()["turn"]!!.jsonPrimitive.content); val need = aim()["need"]!!.jsonPrimitive.int; assertTrue(need in 5..10)
        a.study.session("topic", 60, "bangla", "t0").forEach { a.study.answer(it.question.id, it.question.answer, null, 4000, "session") }
        assertTrue(aim()["reached"]!!.jsonPrimitive.boolean); assertTrue(aim()["done"]!!.jsonPrimitive.long > 0)
        // A model test and a written answer, where there is nothing written to practise.
        mile(""""kind":"test","n":1,"turn":"once","closes":"all""""); assertEquals("milestone", a.gate.look("fb").why)
        val t = a.ask("testModel", """{"count":10,"minutes":10,"negative":"0"}""").jsonObject["id"]!!.jsonPrimitive.long
        assertEquals("1 model test", a.ask("testFinish", """{"id":$t}""").jsonObject["reached"]!!.jsonArray.single().jsonPrimitive.content); assertTrue(a.gate.look("fb").open)
        mile(""""kind":"written","n":2,"turn":"daily","closes":"all","gives":"free""""); assertTrue("nothing to write, so nothing is closed", a.gate.look("fb").open); assertEquals("and nothing is given", 1800, a.gate.look("fb").seconds)
        assertThrows(Refused::class.java) { mile(""""kind":"right","n":5,"turn":"days","days":[]""") }; assertThrows(Refused::class.java) { mile(""""kind":"topic","subject":"bangla"""") }
    }

    @Test fun theStrongLockHoldsBackWhatIsEasier() {
        val a = phone(); a.gated("fb"); a.gated("ludo", game = true); a.rule("gate", "true"); a.rule("night", "true"); a.rule("alarm", "true"); a.gate.locked = true
        val day = 24 * 3_600_000L; val later = now.toEpochMilli() + day
        // Harder at once, easier tomorrow.
        assertNull(a.rule("ask", "4")); assertEquals(later, a.rule("ask", "2")); assertNull(a.rule("minutes", "10")); assertEquals(later, a.rule("minutes", "20"))
        assertNull(a.rule("from", "\"22:30\"")); assertEquals(later, a.rule("from", "\"00:15\"")); assertNull(a.rule("to", "\"06:30\"")); assertEquals(later, a.rule("to", "\"05:00\""))
        assertNull(a.rule("games", "true")); assertEquals(later, a.rule("games", "false")); assertEquals(later, a.rule("gate", "false")); assertNull(a.gated("ig")); assertEquals(later, a.gated("fb", on = false)); assertEquals(later, a.gated("ludo", game = false))
        assertNull(a.rule("wake", "\"05:30\"")); assertEquals(later, a.rule("wake", "\"07:00\"")); assertEquals(later, a.rule("days", "[1,2]")); assertNull("a fact on the lock screen binds nobody", a.rule("fact", "true").also { a.rule("fact", "false") })
        fun waits() = a.ask("rules").jsonObject["later"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertTrue(waits().toString(), waits().containsAll(listOf("2 questions instead of 4", "20 minutes instead of 10", "FB opens without questions", "LUDO is no longer a game", "The night begins at 12:15 am", "No questions before an app opens")))
        assertEquals("nothing has changed yet", 4, a.gate.look("fb").price)
        // The daily goal is part of the rules, too.
        assertEquals(later, a.ask("set", """{"name":"goal.new","value":"5"}""").jsonObject["later"]!!.jsonPrimitive.long); assertEquals(15, a.study.goals().fresh); assertEquals(JsonNull, a.ask("set", """{"name":"goal.new","value":"20"}""").jsonObject["later"]); assertEquals(20, a.study.goals().fresh)
        assertFalse("the newer wish replaces the older one", waits().any { "new question" in it })
        a.ask("set", """{"name":"pop.on","value":"1"}"""); assertEquals(later, a.ask("set", """{"name":"pop.on","value":""}""").jsonObject["later"]!!.jsonPrimitive.long)
        // A milestone that closes something can be added at once, but one with a gift cannot.
        assertNull(a.ask("rule", """{"f":"mile","v":{"kind":"right","n":50,"turn":"daily","closes":"all"}}""").jsonPrimitive.longOrNull); assertEquals(later, a.ask("rule", """{"f":"mile","v":{"kind":"right","n":1,"turn":"daily","closes":"none","gives":"free"}}""").jsonPrimitive.long)
        assertEquals(later, a.ask("rule", """{"f":"mile","v":{"id":1,"kind":"right","n":10,"turn":"daily","closes":"all"}}""").jsonPrimitive.long); assertEquals("the same milestone: its newest wish counts", later, a.rule("mileDrop", "1")); assertEquals(50, a.gate.rules().milestones.single().n)
        val i = waits().indexOf("No questions before an app opens"); a.ask("ruleForget", """{"i":$i}"""); assertFalse(waits().any { it == "No questions before an app opens" })
        // No way round it with an old backup.
        val out = ByteArrayOutputStream(); Backup(phone(20, "b").store).save(out); Backup(a.store).replace(ByteArrayInputStream(out.toByteArray())); assertEquals("the rules of this phone stay", 4, a.gate.rules().ask); assertEquals(3, a.gate.rules().apps.size)
        now = now.plusMillis(day - 1000); assertEquals(4, a.gate.rules().ask); now = now.plusMillis(2000)
        a.gate.rules().let { r -> assertEquals(2, r.ask); assertEquals(20, r.minutes); assertTrue(r.gate); assertFalse(r.games); assertEquals(listOf("ig", "ludo"), r.apps.map { it.id }); assertFalse(r.apps.last().game); assertEquals("07:00", r.wake); assertEquals("free", r.milestones.single().gives) }
        assertNull(a.store.setting("pop.on")); assertTrue(waits().isEmpty())
        // When the lock ends, what still waits starts at once.
        assertNotNull(a.rule("ask", "1")); a.gate.locked = false; assertEquals(1, a.gate.rules().ask)
    }

    @Test fun theAlarmKnowsItsDays() {
        val r = Rules(alarm = true, wake = "06:30", days = listOf(1, 2, 5)); fun next(day: Int, h: Int, m: Int) = r.nextWake(LocalDateTime.of(2027, 1, day, h, m))
        assertEquals("a Friday", LocalDateTime.of(2027, 1, 1, 6, 30), next(1, 2, 0)); assertEquals("then Monday", LocalDateTime.of(2027, 1, 4, 6, 30), next(1, 6, 30)); assertEquals(LocalDateTime.of(2027, 1, 8, 6, 30), r.copy(days = listOf(5)).nextWake(LocalDateTime.of(2027, 1, 1, 7, 0))); assertNull(r.copy(alarm = false).nextWake(LocalDateTime.now()))
    }

    @Test fun screenTimeIsAddedUp() {
        val s = ScreenTime { it / 1000 }
        s.event(100, 1, "fb"); s.event(300, 2, "fb"); s.event(301, 1, "fb"); s.event(401, 1, "wa"); s.event(405, 2, "fb"); s.event(500, 16, "android"); s.event(600, 2, "wa"); s.event(700, 1, "wa"); s.event(1200, 23, "x"); s.event(1300, 2, "wa"); s.event(1900, 1, "fb")
        assertEquals(mapOf("fb" to 300L, "wa" to 699L), s.of(0)); assertTrue(s.of(1).isEmpty())
    }

    @Test fun rulesGoWithTheBackupToANewPhone() {
        val a = phone(20); a.gated("fb"); a.rule("gate", "true"); a.rule("ask", "5"); a.rule("days", "[1,3]"); val out = ByteArrayOutputStream(); Backup(a.store).save(out)
        val b = app(File(dir, "new"), null, { now }); Backup(b.store).replace(ByteArrayInputStream(out.toByteArray())); b.gate.rules().let { assertTrue(it.gate); assertEquals(5, it.ask); assertEquals("fb", it.apps.single().id); assertEquals(listOf(1, 3), it.days) }
        assertEquals("a damaged value is no reason to close anything", Rules(), Rules.of("{\"gate\":")); a.store.set("gate.now", "x"); assertEquals("ask", a.gate.look("fb").why)
        assertThrows(Refused::class.java) { a.rule("ask", "0") }; assertThrows(Refused::class.java) { a.rule("from", "\"25:00\"") }; assertThrows(Refused::class.java) { a.rule("days", "[]") }
    }

    @Test fun aDoorTellsWhyItIsOpen() {
        val a = phone(0); a.gated("fb"); a.gated("ludo", true); a.rule("gate", "true"); assertTrue(a.ask("rules").jsonObject["empty"]!!.jsonPrimitive.boolean)
        a.gate.look("fb").let { assertTrue(it.open); assertEquals("no question to ask", it.text) }; assertEquals("No approved question yet, so your apps are open", a.gate.line())
        // Approved, but too long or with a picture: still nothing for the gate.
        fun add(text: String, picture: Int, review: Int) = a.store.db.run("INSERT INTO question(kind, text, options, answer, status, subject, topic, checked, review, reviewed, created, picture) VALUES('mcq', ?, ?, 0, 'VERIFIED', 'bangla', 't', 1, ?, 0, 0, ?)", text, listOf("ক", "খ", "গ", "ঘ").packed(), review, picture)
        add("দীর্ঘ ".repeat(60), 0, 1); add("ছবি?", 1, 1); add("অপেক্ষা?", 0, 0); assertTrue(a.gate.look("fb").open)
        add("ছোট প্রশ্ন?", 0, 1); assertFalse(a.ask("rules").jsonObject["empty"]!!.jsonPrimitive.boolean); assertEquals("ask", a.gate.look("fb").why); assertEquals("3 questions for 15 minutes", a.gate.line())
        a.gate.sos(); assertEquals("until 3:05 pm", a.gate.look("fb").text); assertEquals("Emergency: open until 3:05 pm", a.gate.line()); now = at(1, 15, 6); a.study.pause(2); assertEquals("a pause", a.gate.look("fb").text)
        // Which openings a guard must not miss.
        val fb = GateApp("fb", "Facebook", false); val ludo = GateApp("ludo", "Ludo", true); val noon = LocalTime.of(12, 0); val late = LocalTime.of(23, 30)
        fun guards(r: Rules) = listOf(r.guards(fb, noon), r.guards(ludo, noon), r.guards(fb, late))
        val aim = Milestone(1, "right", 30, null, null, "daily", emptyList(), "games", "none", 0)
        assertEquals(listOf(false, false, false), guards(Rules())); assertEquals(listOf(true, true, true), guards(Rules(gate = true))); assertEquals(listOf(false, true, false), guards(Rules(games = true))); assertEquals(listOf(false, false, true), guards(Rules(night = true)))
        assertEquals(listOf(false, true, false), guards(Rules(milestones = listOf(aim)))); assertEquals(listOf(true, true, true), guards(Rules(milestones = listOf(aim.copy(closes = "all"))))); assertEquals(listOf(false, false, false), guards(Rules(milestones = listOf(aim.copy(closes = "all", done = 1L)))))
    }

    @Test fun theWeekIsCounted() {
        val a = phone(); a.gated("fb"); a.rule("gate", "true"); a.pass("fb"); a.gate.no(); a.gate.no(); a.gate.sos(); now = at(2, 12, 0); a.pass("fb"); later(15); a.pass("fb"); a.fill()
        val days = a.ask("report").jsonObject["days"]!!.jsonArray.map { it.jsonObject }; assertEquals(7, days.size); fun n(i: Int, k: String) = days[i][k]!!.jsonPrimitive.int
        assertEquals(1, n(5, "bought")); assertEquals(2, n(5, "no")); assertEquals(1, n(5, "sos")); assertEquals(3, n(5, "gate")); assertEquals(15, n(5, "study")); assertEquals(2, n(6, "bought")); assertEquals(7, n(6, "gate")); assertTrue(n(6, "answers") > 7); assertEquals(0, n(4, "answers"))
    }
}
