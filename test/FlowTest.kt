import com.israk.jobprep.core.*
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files as Disk
import java.time.Instant

/** Runs whole imports against a pretend AI. The questions are made up for these tests. */
class FlowTest {
    private lateinit var server: HttpServer
    private lateinit var dir: File
    private val asked = mutableListOf<Pair<String, String>>()
    /** model name and prompt in, reply text out; null means "daily limit used up". */
    private var reply: (String, String) -> String? = { _, _ -> "{}" }
    /** What each pretend company says it offers. */
    private val offered = HashMap<String, List<String>>()
    private val b64 = "/9j/4AAQ"

    @Before fun open() {
        dir = Disk.createTempDirectory("jobprep").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            if (x.requestMethod == "GET") {
                val google = x.requestURI.path.startsWith("/google"); val company = if (google) "google" else x.requestURI.path.split("/")[2]
                val list = offered[company]
                val b = (if (list == null) "{}" else if (google) """{"models":[${list.joinToString(",") { """{"name":"models/$it"}""" }}]}""" else """{"data":[${list.joinToString(",") { """{"id":"$it","pricing":{"prompt":"0.0000004","completion":"0.000002"}}""" }}]}""").toByteArray()
                x.sendResponseHeaders(if (list == null) 404 else 200, b.size.toLong()); x.responseBody.use { it.write(b) }; return@createContext
            }
            val body = Json.parseToJsonElement(x.requestBody.readBytes().toString(Charsets.UTF_8)).jsonObject
            val google = x.requestURI.path.startsWith("/google/")
            val model = if (google) x.requestURI.path.substringAfterLast('/').substringBefore(':') else body["model"]!!.jsonPrimitive.content
            val prompt = if (google) body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray.last().jsonObject["text"]!!.jsonPrimitive.content else body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray.last().jsonObject["text"]!!.jsonPrimitive.content
            synchronized(asked) { asked += model to prompt }
            val r = reply(model, prompt)
            val out = if (r == null) """{"error":{"code":429,"message":"Quota exceeded","details":[{"quotaId":"GenerateRequestsPerDayPerProject"}]}}""" else if (google)
                buildJsonObject { putJsonArray("candidates") { addJsonObject { putJsonObject("content") { putJsonArray("parts") { addJsonObject { put("text", r) } } } } }; putJsonObject("usageMetadata") { put("promptTokenCount", 1000); put("candidatesTokenCount", 500) } }.toString()
            else buildJsonObject { putJsonArray("choices") { addJsonObject { putJsonObject("message") { put("content", r) } } }; putJsonObject("usage") { put("prompt_tokens", 1000); put("completion_tokens", 500); put("cost", 0.002) } }.toString()
            val b = out.toByteArray(); x.sendResponseHeaders(if (r == null) 429 else 200, b.size.toLong()); x.responseBody.use { it.write(b) }
        }
        server.start()
    }

    @After fun close() { server.stop(0); dir.deleteRecursively() }

    private fun phone(name: String = "a", now: () -> Instant = { Instant.now() }) = app(File(dir, name), "http://127.0.0.1:${server.address.port}", now)
    private fun Api.ask(name: String, args: String = "{}"): JsonElement = call(name, Json.parseToJsonElement(args).jsonObject)
    /** The number of the n-th stored question. */
    private fun Api.id(n: Int) = store.db.query("SELECT id FROM question ORDER BY id") { it.long(0) }[n - 1]
    private fun JsonElement.at(vararg k: String): JsonElement = k.fold(this) { e, n -> n.toIntOrNull()?.let { e.jsonArray[it] } ?: e.jsonObject.getValue(n) }
    private fun JsonElement.s() = jsonPrimitive.content

    private data class Q(val n: Int, val q: String, val o: List<String>, val key: String?, val x: String? = null)
    private val river = Q(1, "দেশের দীর্ঘতম নদীর নাম লেখা আছে কোন বইয়ে?", listOf("সবুজ বই", "নীল বই", "লাল বই", "সাদা বই"), "ক", "সবুজ বইয়ের প্রথম পাতায় আছে।")
    private val sum = Q(2, "১৫ ও ২৭ এর যোগফল কত?", listOf("৪০", "৪১", "৪২", "৪৩"), "গ")
    private val color = Q(3, "পতাকার ছবিতে মোট কতটি রঙ দেখা যায়?", listOf("একটি", "দুটি", "তিনটি", "চারটি"), null)

    private fun page(qs: List<Q>, exam: String? = null) = buildJsonObject {
        put("exam", exam?.let { buildJsonObject { put("name", it); put("year", 2024) } } ?: JsonNull)
        putJsonArray("questions") { qs.forEach { q -> addJsonObject { put("n", q.n); put("q", q.q); putJsonArray("o") { q.o.forEach { add(it) } }; put("key", q.key); put("x", q.x) } } }
    }.toString()
    private fun phoneText(qs: List<Q>) = qs.joinToString("\n") { q -> "${q.n}. ${q.q} ${q.o.joinToString(" ")} ${q.x.orEmpty()}" }

    /** Answers every question with the given option numbers, found by the question's text. */
    private fun solve(prompt: String, answers: Map<String, String>) = buildJsonObject {
        putJsonArray("answers") { Regex("(?m)^(\\d+)\\. (.+)$").findAll(prompt).forEach { m -> answers[m.groupValues[2]]?.let { a -> addJsonObject { put("id", m.groupValues[1].toInt()); put("a", a); put("why", "কারণ"); put("s", "math"); put("t", 1); put("v", false) } } } }
    }.toString()

    private fun Api.importPage(qs: List<Q>, name: String = "photo.jpg", no: Int = 1, batch: Long? = null, file: Long? = null): Pair<Long, Long> {
        val b = batch ?: ask("batch").s().toLong(); val f = file ?: ask("file", """{"sha":"$name","name":"$name","kind":"image","pages":1}""").s().toLong()
        call("page", buildJsonObject { put("batch", b); put("file", f); put("no", no); put("part", 0); put("mode", "image"); put("whole", true); put("text", phoneText(qs)); putJsonArray("images") { add(b64) } })
        return b to f
    }
    private fun Api.readAll() { val ids = ask("plan").at("pages").jsonArray.map { it.at("id").s() }; ask("decide", """{"read":$ids}"""); run() }
    /** Approves everything as it stands, choosing the first option where no answer is known. */
    private fun Api.approveAll(): Int { val ids = ask("queue").at("ids").jsonArray.map { it.s() }; ids.forEach { id -> val q = ask("cards", """{"ids":[$id]}""").at("0"); ask("approve", if (q.at("answer") is JsonNull) """{"id":$id,"answer":0}""" else """{"id":$id}""") }; return ids.size }
    private fun Api.run() { ask("start"); job.join() }

    private val right = mapOf(river.q to "ক", sum.q to "গ", color.q to "খ")
    private fun normal(m: String, p: String, pages: String): String = when {
        p.startsWith("Answer these") -> solve(p, right)
        p.startsWith("Each item") -> """{"checks":[{"id":1,"ok":true,"problem":null,"better":null}]}"""
        else -> pages
    }

    @Test fun aPageIsReadCheckedAndFiled() {
        val a = phone(); a.ask("importKeys", """{"text":"{\"gemini\":[\"k1\",\"k2\"],\"openrouter\":\"k3\"}"}""").let { assertEquals("1", it.at("extra").s()) }
        reply = { m, p -> normal(m, p, page(listOf(river, sum, color), "Test Officer Exam")) }
        a.importPage(listOf(river, sum, color)); a.readAll()
        assertNull(a.job.progress.message)
        // Nothing is in the bank before it is approved.
        assertEquals("0", a.ask("list").at("total").s()); assertEquals(3, a.approveAll())
        val items = a.ask("list").at("items").jsonArray
        assertEquals(setOf("VERIFIED", "AI_ANSWER"), items.map { it.at("status").s() }.toSet())
        val c = items.first { it.at("text").s() == color.q }
        assertEquals("AI_ANSWER", c.at("status").s()); assertEquals("1", c.at("answer").s())
        val r = a.ask("question", """{"id":${items.first { it.at("text").s() == river.q }.at("id").s()}}""")
        assertEquals("printed", r.at("source").s()); assertEquals("Test Officer Exam, 2024", r.at("seen", "0", "title").s()); assertEquals("গণিত", r.at("subjectName").s())
        assertEquals("3", a.ask("folders").at("exams", "0", "count").s())
        assertEquals(1, a.ask("backups").jsonArray.size)
        assertTrue(a.ask("home").at("spent").s().toDouble() > 0)
    }

    @Test fun theSamePageIsNoticedBeforeAnyAiIsAsked() {
        val a = phone(); a.ask("setKey", """{"provider":"gemini","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum, color), "Test Officer Exam")) }
        a.importPage(listOf(river, sum, color)); a.readAll()
        val before = asked.size
        assertEquals("photo.jpg", a.ask("known", """{"sha":"photo.jpg"}""").at("name").s())
        a.importPage(listOf(river, sum, color), "other.jpg")
        val plan = a.ask("plan")
        assertEquals("true", plan.at("pages", "0", "match", "same").s()); assertEquals("Test Officer Exam, 2024", plan.at("pages", "0", "match", "where").s())
        assertEquals("3", plan.at("pages", "0", "match", "known").s())
        assertEquals(before, asked.size)
        // Reading it anyway adds nothing twice.
        a.readAll()
        assertEquals("3", a.ask("home").at("questions").s())
        // Leaving it out removes its picture again.
        a.importPage(listOf(river, sum, color), "third.jpg"); val id = a.ask("plan").at("pages", "0", "id").s()
        a.ask("decide", """{"skip":[$id]}"""); assertFalse(File(dir, "a/pictures/p${id}_0.jpg").exists())
        assertEquals("null", a.ask("known", """{"sha":"third.jpg"}""").toString())
    }

    @Test fun aSecondSourceFillsMissingAnswers() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        var now = listOf(color)
        reply = { m, p -> normal(m, p, page(now, if (now.size == 1) "First Exam" else "Second Exam")) }
        a.importPage(now, "one"); a.readAll()
        now = listOf(river, color.copy(n = 9, key = "খ", x = "দুটি রঙ আছে।")); a.importPage(now, "two"); a.readAll()
        assertEquals("2", a.ask("home").at("questions").s())
        val q = a.ask("question", """{"id":${a.id(1)}}""")
        assertEquals("VERIFIED", q.at("status").s()); assertEquals("printed", q.at("source").s()); assertEquals(2, q.at("seen").jsonArray.size)
    }

    @Test fun wrongPrintedAnswersGoToReview() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(sum.copy(key = "ক")), "Test Officer Exam")) }
        a.importPage(listOf(sum)); a.readAll()
        assertEquals(3, asked.count { it.second.startsWith("Answer these") })
        val queue = a.ask("queue", """{"filter":"differ"}"""); assertEquals("1", queue.at("counts", "differ").s())
        val id = queue.at("ids", "0").s(); val item = a.ask("cards", """{"ids":[$id]}""").at("0")
        assertEquals("The source says ক, but the AI check says গ.", item.at("note").s()); assertEquals(3, item.at("votes").jsonArray.size)
        val done = a.ask("approve", """{"id":$id,"answer":2}""")
        assertEquals("0", done.at("left").s()); a.ask("question", """{"id":$id}""").let { assertEquals("2", it.at("answer").s()); assertEquals("VERIFIED", it.at("status").s()) }
        // Undo brings it back to the desk just as it was.
        a.ask("undo", """{"token":${done.at("undo").s()}}"""); a.ask("question", """{"id":$id}""").let { assertEquals("0", it.at("answer").s()); assertEquals("NEEDS_REVIEW", it.at("status").s()); assertEquals("0", it.at("review").s()) }
    }

    @Test fun workContinuesAfterTheDailyLimit() {
        val a = phone(); a.ask("setKey", """{"provider":"gemini","key":"k"}""")
        var left = 2
        val pages = listOf(river, sum, color).map { page(listOf(it), if (it.n == 1) "Test Officer Exam" else null) }
        var read = 0
        reply = { m, p -> if (left-- <= 0) null else if (p.startsWith("These images")) pages[read++] else normal(m, p, "") }
        val (b, f) = a.importPage(listOf(river)); a.importPage(listOf(sum), no = 2, batch = b, file = f); a.importPage(listOf(color), no = 3, batch = b, file = f)
        a.readAll()
        assertTrue(a.job.progress.message!!.contains("used up for today")); assertEquals("2", a.ask("home").at("questions").s()); assertEquals("1", a.ask("home").at("queued").s())
        left = 100; a.run()
        assertEquals("3", a.ask("home").at("questions").s()); assertEquals("0", a.ask("home").at("unchecked").s())
        assertEquals("3", a.ask("folders").at("exams", "0", "count").s())
    }

    @Test fun misreadLettersAreRepairedByTheSecondLook() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val wrong = river.copy(q = river.q.replace("নদীর", "নদীড়"))
        reply = { m, p -> if (p.startsWith("These images") && m.contains("gemini")) page(listOf(wrong), "Test Officer Exam") else if (p.startsWith("These images")) page(listOf(river)) else normal(m, p, "") }
        a.importPage(listOf(river)); a.readAll()
        assertEquals(river.q, a.ask("question", """{"id":${a.id(1)}}""").at("text").s())
        // Two readings that the phone's own reading cannot tell apart are left to the person.
        val x = sum.copy(n = 1, q = "রহিমের বয়স কত বছর ছিল সেদিন?"); val y = x.copy(q = "করিমের বয়স কত বছর ছিল সেদিন?")
        reply = { m, p -> if (p.startsWith("These images")) page(listOf(if (m.contains("gemini")) x else y)) else if (p.startsWith("Answer these")) solve(p, right + (x.q to "গ")) else normal(m, p, "") }
        a.importPage(listOf(color), "b.jpg"); a.readAll()
        assertEquals(y.q, a.ask("question", """{"id":${a.id(2)}}""").at("other", "text").s()); assertEquals("1", a.ask("queue", """{"filter":"differ"}""").at("counts", "differ").s())
        a.ask("approve", """{"id":${a.id(2)},"text":"${y.q}","answer":0}"""); assertEquals(y.q, a.ask("question", """{"id":${a.id(2)}}""").at("text").s())
    }

    @Test fun theMonthlyLimitStopsSpending() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); a.ask("set", """{"name":"limit","value":"0.001"}""")
        reply = { m, p -> normal(m, p, page(listOf(river))) }
        a.importPage(listOf(river)); a.readAll()
        assertEquals(0, asked.size); assertTrue(a.job.progress.message!!.contains("limit"))
    }

    @Test fun anUnnamedExamIsAskedForAndJoined() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river), "Test Officer Exam")) }
        a.importPage(listOf(river), "one"); a.readAll()
        reply = { m, p -> normal(m, p, page(listOf(sum.copy(n = 31)))) }
        a.importPage(listOf(sum), "two"); a.readAll()
        val r = a.ask("unnamed"); assertEquals("31", r.at("exams", "0", "first").s())
        a.ask("nameExam", """{"id":${r.at("exams", "0", "id").s()},"into":${r.at("known", "0", "id").s()}}""")
        assertEquals("2", a.ask("folders").at("exams", "0", "count").s()); assertEquals(0, a.ask("unnamed").at("exams").jsonArray.size)
    }

    @Test fun backupsComeBackCompleteAndWithoutKeys() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"secret-key-123"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll()
        a.approveAll(); a.ask("answer", """{"id":${a.id(1)},"chosen":0,"ms":4000}"""); Thread.sleep(1100); a.ask("backupNow")
        val (name, bytes) = a.keeper.newest()!!
        assertTrue(name.endsWith("-2q.zip"))
        java.util.zip.ZipInputStream(ByteArrayInputStream(bytes)).use { z -> while (z.nextEntry != null) assertFalse(z.readBytes().toString(Charsets.UTF_8).contains("secret-key")) }
        val b = phone("b"); b.keeper.offer(bytes); b.ask("restore")
        assertEquals(a.ask("list").toString(), b.ask("list").toString())
        assertEquals(a.ask("question", """{"id":${a.id(1)}}""").toString(), b.ask("question", """{"id":${a.id(1)}}""").toString())
        // Merging into a phone that has one of the two questions already.
        val c = phone("c"); c.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(sum, color), "Another Exam")) }
        c.importPage(listOf(sum, color), "c.jpg"); c.readAll(); c.approveAll()
        c.keeper.offer(bytes); c.ask("restore", """{"merge":true}""")
        assertEquals("3", c.ask("home").at("questions").s()); assertEquals("2", c.ask("home").at("exams").s())
        assertEquals("3", c.store.db.count("SELECT COUNT(DISTINCT question_id) FROM seen").toString())
        c.keeper.offer(bytes); c.ask("restore", """{"merge":true}"""); assertEquals("3", c.ask("home").at("questions").s())
        assertEquals(1, c.store.db.count("SELECT COUNT(*) FROM card")); assertEquals(1, c.store.db.count("SELECT COUNT(*) FROM answer"))
        try { a.keeper.offer(bytes.copyOf(bytes.size / 2)); fail() } catch (e: BadBackup) { }
    }

    @Test fun rejectedQuestionsStayAwayAndComeBackOnRequest() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll()
        a.ask("reject", """{"ids":[${a.id(1)}]}"""); a.approveAll()
        assertEquals("1", a.ask("list").at("total").s()); assertEquals("1", a.ask("queue").at("counts", "rejected").s())
        a.importPage(listOf(river, sum), "again.jpg"); a.readAll()
        assertEquals("0", a.ask("home").at("review").s()); assertEquals("1", a.ask("list").at("total").s())
        a.ask("reopen", """{"ids":[${a.id(1)}]}"""); assertEquals("1", a.ask("home").at("review").s())
    }

    @Test fun chosenQuestionsAreCheckedAgain() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll(); asked.clear()
        // The second reading of the cut-out picture finds another word.
        val seen = river.q.replace("দীর্ঘতম", "বৃহত্তম")
        reply = { m, p -> if (p.startsWith("Each of these")) buildJsonObject { putJsonArray("questions") { addJsonObject { put("n", 1); put("q", seen); putJsonArray("o") { river.o.forEach { add(it) } } } } }.toString() else normal(m, p, "") }
        a.ask("crop", """{"id":${a.id(1)},"data":"$b64"}"""); a.ask("recheck", """{"ids":[${a.id(1)}],"answers":true,"reading":true}"""); a.run()
        assertEquals(1, asked.count { it.second.startsWith("Each of these") }); assertEquals(2, asked.count { it.second.startsWith("Answer these") })
        a.ask("cards", """{"ids":[${a.id(1)}]}""").at("0").let { assertEquals(seen, it.at("other", "text").s()); assertEquals("VERIFIED", it.at("status").s()) }
        assertFalse(File(dir, "a/pictures/q${a.id(1)}.jpg").exists())
    }

    @Test fun aLongerExplanationIsAskedForOnce() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> if (p.startsWith("A student")) "সহজ ব্যাখ্যা" else normal(m, p, page(listOf(river), "Test Officer Exam")) }
        a.importPage(listOf(river)); a.readAll(); val before = asked.size
        repeat(2) { assertEquals("সহজ ব্যাখ্যা", a.ask("more", """{"id":${a.id(1)}}""").s()) }
        assertEquals(before + 1, asked.size)
    }

    @Test fun testsRunFromStartToResult() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum, color), "Test Officer Exam")) }
        a.importPage(listOf(river, sum, color)); a.readAll(); a.approveAll()
        val t = a.ask("testModel", """{"count":5,"minutes":3,"negative":"0.5","from":"all","subjects":[]}"""); val id = t.at("id").s()
        assertEquals(3, t.at("items").jsonArray.size); assertEquals("null", t.at("finished").toString())
        // One right, one wrong, one left open.
        fun mark(i: Int, right: Boolean) { val item = t.at("items", "$i"); val r = item.at("right").s().toInt(); a.ask("testMark", """{"id":$id,"position":$i,"chosen":${item.at("order", "${if (right) r else (r + 1) % 4}").s()}}""") }
        mark(0, true); mark(1, false)
        assertEquals("the open test is kept", id, a.ask("testOpen").at("id").s())
        val s = a.ask("testFinish", """{"id":$id}""").at("score")
        assertEquals(listOf("1", "1", "1", "0.5"), listOf("right", "wrong", "skipped", "marks").map { s.at(it).s() })
        assertEquals("only the mistake goes into learning", 1, a.store.db.count("SELECT COUNT(*) FROM card"))
        assertEquals("1", a.ask("testChoices").at("past", "0", "right").s())
        a.ask("progress"); a.ask("today")
    }

    /** A database as version 0.2 left it. */
    private fun older(name: String): File = File(dir, name).also { d ->
        d.mkdirs()
        java.sql.DriverManager.getConnection("jdbc:sqlite:" + File(d, "app.db").path).use { c -> c.createStatement().use { st ->
            listOf(
                "CREATE TABLE exam(id INTEGER PRIMARY KEY, name TEXT NOT NULL, post TEXT, year INTEGER, date TEXT, minutes INTEGER, marks INTEGER, named INTEGER NOT NULL DEFAULT 1, created INTEGER NOT NULL)",
                "CREATE TABLE batch(id INTEGER PRIMARY KEY, created INTEGER NOT NULL, grouped INTEGER NOT NULL DEFAULT 0)", "CREATE TABLE file(id INTEGER PRIMARY KEY, sha TEXT NOT NULL, name TEXT NOT NULL, kind TEXT NOT NULL, pages INTEGER NOT NULL, created INTEGER NOT NULL)", "CREATE INDEX file_sha ON file(sha)",
                "CREATE TABLE page(id INTEGER PRIMARY KEY, batch_id INTEGER NOT NULL, file_id INTEGER NOT NULL, no INTEGER NOT NULL, part INTEGER NOT NULL, mode TEXT NOT NULL, text TEXT NOT NULL, whole INTEGER NOT NULL, images INTEGER NOT NULL, state TEXT NOT NULL, problem TEXT, heading TEXT, book TEXT, book_page INTEGER, created INTEGER NOT NULL)", "CREATE INDEX page_batch ON page(batch_id)",
                "CREATE TABLE question(id INTEGER PRIMARY KEY, kind TEXT NOT NULL, text TEXT NOT NULL, options TEXT NOT NULL, answer INTEGER, printed TEXT, status TEXT NOT NULL, note TEXT, explanation TEXT, source TEXT, old_explanation TEXT, subject TEXT, topic TEXT, picture INTEGER NOT NULL DEFAULT 0, doubt TEXT, checked INTEGER NOT NULL DEFAULT 0, similar_to INTEGER, page_id INTEGER, created INTEGER NOT NULL)", "CREATE INDEX question_subject ON question(subject, topic)", "CREATE INDEX question_checked ON question(checked)",
                "CREATE TABLE seen(question_id INTEGER NOT NULL, exam_id INTEGER, page_id INTEGER, number INTEGER, PRIMARY KEY(question_id, page_id))", "CREATE INDEX seen_exam ON seen(exam_id)", "CREATE TABLE vote(question_id INTEGER NOT NULL, role TEXT NOT NULL, model TEXT NOT NULL, option INTEGER, reason TEXT, PRIMARY KEY(question_id, role))",
                "CREATE TABLE usage(id INTEGER PRIMARY KEY, time INTEGER NOT NULL, provider TEXT NOT NULL, model TEXT NOT NULL, purpose TEXT NOT NULL, input INTEGER NOT NULL, output INTEGER NOT NULL, cost REAL NOT NULL)", "CREATE TABLE setting(name TEXT PRIMARY KEY, value TEXT NOT NULL)",
                "ALTER TABLE question ADD COLUMN review INTEGER NOT NULL DEFAULT 0", "ALTER TABLE question ADD COLUMN reviewed INTEGER", "ALTER TABLE question ADD COLUMN place TEXT", "ALTER TABLE question ADD COLUMN reread INTEGER NOT NULL DEFAULT 0", "ALTER TABLE question ADD COLUMN more TEXT", "ALTER TABLE page ADD COLUMN lines TEXT",
                "CREATE INDEX question_review ON question(review)", "CREATE INDEX question_page ON question(page_id)",
                "CREATE TABLE card(question_id INTEGER PRIMARY KEY, stability REAL NOT NULL, difficulty REAL NOT NULL, due INTEGER NOT NULL, last INTEGER NOT NULL, first INTEGER NOT NULL, reps INTEGER NOT NULL, lapses INTEGER NOT NULL, hold INTEGER NOT NULL DEFAULT 0)", "CREATE INDEX card_due ON card(due)",
                "CREATE TABLE answer(id INTEGER PRIMARY KEY, question_id INTEGER NOT NULL, time INTEGER NOT NULL, day INTEGER NOT NULL, mode TEXT NOT NULL, chosen INTEGER, correct INTEGER NOT NULL, grade INTEGER NOT NULL, ms INTEGER NOT NULL, before TEXT)", "CREATE INDEX answer_day ON answer(day)", "CREATE INDEX answer_question ON answer(question_id)",
                "CREATE TABLE day(day INTEGER PRIMARY KEY, complete INTEGER NOT NULL DEFAULT 0, pause INTEGER NOT NULL DEFAULT 0)", "CREATE TABLE test(id INTEGER PRIMARY KEY, kind TEXT NOT NULL, title TEXT NOT NULL, created INTEGER NOT NULL, day INTEGER NOT NULL, minutes INTEGER, negative REAL NOT NULL DEFAULT 0, finished INTEGER)",
                "CREATE TABLE test_item(test_id INTEGER NOT NULL, position INTEGER NOT NULL, question_id INTEGER NOT NULL, options TEXT NOT NULL, chosen INTEGER, flag INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(test_id, position))",
                "INSERT INTO exam(id, name, year, created) VALUES(1, 'Test Officer Exam', 2024, 1)", "INSERT INTO batch VALUES(1, 1, 1), (2, 2, 1)", "INSERT INTO file VALUES(1, 'aaa', 'paper.pdf', 'pdf', 8, 1), (2, 'aaa', 'paper again.pdf', 'pdf', 8, 2)",
                "INSERT INTO page(id, batch_id, file_id, no, part, mode, text, whole, images, state, book, book_page, created) VALUES(1, 1, 1, 1, 0, 'text', 'x', 1, 0, 'done', 'Some Guide', 12, 1), (2, 2, 2, 3, 0, 'text', 'y', 1, 0, 'done', NULL, NULL, 1)",
                "INSERT INTO question(id, kind, text, options, answer, status, subject, checked, page_id, created, review, reviewed) VALUES(1, 'mcq', '${river.q}', '${river.o.packed()}', 0, 'VERIFIED', 'other', 1, 1, 1, 1, ${Instant.now().toEpochMilli()}), (2, 'mcq', 'নিচের কোন বানানটি শুদ্ধ?', '${listOf("পাখী", "পাখি", "পাখিই", "পাকি").packed()}', 1, 'VERIFIED', 'other', 1, 1, 1, 0, NULL), (3, 'mcq', '${sum.q}', '${sum.o.packed()}', 2, 'VERIFIED', 'math', 1, 2, 1, 1, ${Instant.now().toEpochMilli()})",
                "INSERT INTO seen VALUES(1, 1, 1, 1), (2, 1, 1, 2), (3, 1, 2, 3)", "INSERT INTO vote VALUES(1, 'FIRST', 'm', 0, 'why')",
                "INSERT INTO card VALUES(1, 3.5, 5.0, 20900, 20800, 20790, 4, 1, 0)", "INSERT INTO answer VALUES(1, 1, 1000, 20800, 'learn', 0, 1, 3, 4000, NULL)", "INSERT INTO day VALUES(20800, 1, 0)", "INSERT INTO setting VALUES('goal.new', '25')", "INSERT INTO usage VALUES(1, 5, 'openrouter', 'm', 'read', 1, 2, 0.5)",
                "PRAGMA user_version = 2"
            ).forEach { st.execute(it) }
        } }
    }

    private fun tables(f: File): Set<String> = java.sql.DriverManager.getConnection("jdbc:sqlite:" + f.path).use { c -> c.createStatement().use { st -> st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'").use { r -> generateSequence { if (r.next()) r.getString(1) else null }.toSet() } } }

    @Test fun olderDataMovesIntoTwoSeparateFiles() {
        val d = older("old"); val a = phone("old")
        assertEquals("nothing of the person among the questions", setOf("exam", "batch", "file", "leaf", "page", "question", "seen", "vote"), tables(File(d, "app.db")))
        assertEquals(setOf("card", "answer", "day", "desk", "test", "test_item", "setting", "usage"), tables(File(d, "progress.db")))
        val db = a.store.db
        assertEquals(1, db.count("SELECT COUNT(*) FROM card WHERE stability = 3.5 AND due = 20900")); assertEquals("25", a.store.setting("goal.new")); assertEquals(1, db.count("SELECT COUNT(*) FROM usage WHERE cost = 0.5"))
        assertEquals("work at the desk stays counted", 2, db.count("SELECT done FROM desk WHERE day = ${a.store.day()}"))
        assertEquals("book names are gone", 0, db.count("SELECT COUNT(*) FROM page WHERE book IS NOT NULL"))
        assertEquals("one file for the same PDF", 1, db.count("SELECT COUNT(*) FROM file")); assertEquals("dod-----", a.ask("pdf", """{"sha":"aaa","name":"x","pages":8}""").at("marks").s())
        val q = a.ask("cards", """{"ids":[1,2,3]}""")
        assertEquals("a clear case is filed at once", "bangla", q.at("1", "subject").s()); assertEquals("null", q.at("0", "subject").toString()); assertEquals("math", q.at("2", "subject").s())
        // Opening it again changes nothing.
        assertEquals(1, phone("old").store.db.count("SELECT COUNT(*) FROM card"))
        // The rest is sorted by the AI, together with the question whether an answer can change.
        a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); assertEquals("1", a.ask("status").at("unsorted").s())
        reply = { _, p -> if (p.startsWith("File these")) """{"files":[{"id":1,"s":"বাংলাদেশ বিষয়াবলি","t":1,"v":true},{"id":2,"s":"english","t":0,"v":false},{"id":3,"s":"Mathematics","t":2,"v":false}]}""" else "{}" }
        a.run(); assertEquals(1, asked.size)
        a.ask("cards", """{"ids":[1,2,3]}""").let { assertEquals("bangladesh", it.at("0", "subject").s()); assertEquals("true", it.at("0", "changes").s()); assertEquals("a question about spelling stays in its language", "bangla", it.at("1", "subject").s()); assertEquals("শতকরা", it.at("2", "topic").s()) }
        assertEquals("0", a.ask("status").at("unsorted").s()); asked.clear(); a.run(); assertEquals("asked only once", 0, asked.size)
    }

    @Test fun questionsAndProgressComeBackSeparately() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll(); a.approveAll()
        a.ask("answer", """{"id":${a.id(1)},"chosen":0,"ms":4000}"""); a.ask("set", """{"name":"goal.new","value":"7"}"""); a.ask("backupNow"); val early = a.keeper.newest()!!.second
        Thread.sleep(1100)
        reply = { m, p -> normal(m, p, page(listOf(color), "Another Exam")) }
        a.importPage(listOf(color), "c.jpg"); a.readAll(); a.approveAll(); val third = a.id(3)
        a.ask("answer", """{"id":$third,"chosen":1,"ms":4000}"""); a.ask("set", """{"name":"goal.new","value":"30"}""")
        // Only the questions go back: progress stays, also for the question that is gone for now.
        a.keeper.offer(early); a.ask("restore", """{"part":"questions"}""")
        assertEquals("2", a.ask("home").at("questions").s()); assertEquals(2, a.store.db.count("SELECT COUNT(*) FROM card")); assertEquals("30", a.store.setting("goal.new"))
        // A new question never takes the number, and with it the progress, of the lost one.
        reply = { m, p -> normal(m, p, page(listOf(color.copy(q = "একটি নতুন প্রশ্ন এখানে আছে কি?")), "Third Exam")) }
        a.importPage(listOf(color.copy(q = "একটি নতুন প্রশ্ন এখানে আছে কি?")), "d.jpg"); a.readAll(); assertTrue(a.id(3) > third)
        // Only the progress goes back.
        a.keeper.offer(early); a.ask("restore", """{"part":"progress"}""")
        assertEquals("3", a.ask("home").at("questions").s()); assertEquals(1, a.store.db.count("SELECT COUNT(*) FROM card")); assertEquals("7", a.store.setting("goal.new"))
        a.ask("today"); a.ask("progress")
        // The file itself keeps the two apart.
        java.util.zip.ZipInputStream(ByteArrayInputStream(early)).use { z -> val names = generateSequence { z.nextEntry?.name }.toList(); assertTrue("questions/question.jsonl" in names && "progress/card.jsonl" in names) }
    }

    @Test fun aDamagedFileIsFilledFromTheNewestBackup() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll(); a.approveAll(); a.ask("answer", """{"id":${a.id(1)},"chosen":0,"ms":4000}"""); Thread.sleep(1100); a.ask("backupNow")
        // The phone puts a damaged file aside, so the app starts with an empty one.
        File(dir, "a/progress.db").delete(); val b = phone()
        assertEquals(2, b.store.db.count("SELECT COUNT(*) FROM question")); assertEquals(0, b.store.db.count("SELECT COUNT(*) FROM card"))
        assertTrue(b.keeper.rescue(setOf(Part.PROGRESS))!!.contains("was brought back")); assertEquals(1, b.store.db.count("SELECT COUNT(*) FROM card"))
        File(dir, "a/app.db").delete(); val c = phone(); assertEquals(0, c.store.db.count("SELECT COUNT(*) FROM question")); c.keeper.rescue(setOf(Part.QUESTIONS))
        assertEquals("2", c.ask("list").at("total").s()); assertEquals("progress fits its questions again", 1, c.store.db.count("SELECT COUNT(*) FROM card c JOIN question q ON q.id = c.question_id"))
        assertNull(c.keeper.rescue(emptySet()))
    }

    @Test fun aCopyFromTheGoogleAccountIsOffered() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll(); a.approveAll(); a.ask("backupNow")
        // The app is removed and installed again: only the one file comes back.
        val copy = File(dir, "a/cloud/latest.zip"); File(dir, "new/cloud").mkdirs(); copy.copyTo(File(dir, "new/cloud/latest.zip"))
        val b = phone("new"); assertEquals("2", b.ask("today").at("found", "questions").s())
        b.ask("restore"); assertEquals("2", b.ask("home").at("questions").s()); assertFalse("found" in b.ask("today").jsonObject)
        // Whoever starts anew instead does not lose the copy.
        File(dir, "fresh/cloud").mkdirs(); copy.copyTo(File(dir, "fresh/cloud/latest.zip")); val c = phone("fresh"); c.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(color), "Another Exam")) }; c.importPage(listOf(color)); c.readAll()
        assertEquals(listOf(1, 2), c.keeper.list().map { it.questions }.sorted())
    }

    @Test fun aPdfIsDoneInParts() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val pdf = a.ask("pdf", """{"sha":"p1","name":"paper.pdf","pages":6}"""); val f = pdf.at("id").s().toLong()
        assertEquals("false", pdf.at("known").s()); assertEquals("------", pdf.at("marks").s())
        a.ask("pdfPart", """{"id":$f,"at":0,"data":"$b64"}"""); a.ask("pdfPart", """{"id":$f,"at":6,"data":"$b64","last":true}"""); assertEquals("true", a.ask("pdfInfo", """{"id":$f}""").at("kept").s())
        val qs = (1..6).map { n -> Q(n, "প্রশ্ন নম্বর ${"কখগঘঙচ"[n - 1].toString().repeat(8)} এর উত্তর কোনটি হবে?", listOf("উত্তর এক$n", "উত্তর দুই$n", "উত্তর তিন$n", "উত্তর চার$n"), "ক") }
        fun part(pages: IntRange, heading: String?) { val b = a.ask("batch").s().toLong(); for (n in pages) a.importPage(listOf(qs[n - 1]), no = n, batch = b, file = f); reply = { m, p -> if (p.startsWith("Answer these")) solve(p, qs.associate { it.q to "ক" }) else if (p.startsWith("These")) { val n = pages.first { qs[it - 1].q !in seen }; seen += qs[n - 1].q; page(listOf(qs[n - 1]), heading.takeIf { n == pages.first }) } else normal(m, p, "") }; a.readAll() }
        // Pages 3 and 4 first: nobody knows the exam yet.
        part(3..4, null); assertEquals(1, a.ask("unnamed").at("exams").jsonArray.size)
        assertEquals("--dd--", a.ask("pdfInfo", """{"id":$f}""").at("marks").s()); assertEquals("4", a.ask("status").at("next", "left").s())
        // The first pages bring the name, and it reaches the pages read before.
        part(1..2, "Test Officer Exam"); assertEquals(0, a.ask("unnamed").at("exams").jsonArray.size); assertEquals("4", a.ask("folders").at("exams", "0", "count").s())
        // Adding the same file again shows what is done; an empty page and one left out are not asked for again.
        assertEquals("true", a.ask("pdf", """{"sha":"p1","name":"copy.pdf","pages":6}""").at("known").s())
        a.ask("leaf", """{"file":$f,"no":5}"""); a.importPage(listOf(qs[5]), no = 6, file = f); val id = a.ask("plan").at("pages", "0", "id").s(); assertEquals("ddddew", a.ask("pdfInfo", """{"id":$f}""").at("marks").s())
        a.ask("decide", """{"skip":[$id]}"""); assertEquals("ddddeo", a.ask("pdfInfo", """{"id":$f}""").at("marks").s())
        assertTrue(File(dir, "a/papers/$f.pdf").exists()); assertEquals("nothing is left", 0, a.ask("pdfs").jsonArray.size); assertFalse("the copy is thrown away", File(dir, "a/papers/$f.pdf").exists())
        assertEquals(1, a.ask("folders").at("exams").jsonArray.size)
    }
    private val seen = HashSet<String>()

    @Test fun clearQuestionsAreApprovedTogether() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        // Read by one AI alone, and one word is unknown to the phone and to the word list.
        val odd = river.copy(n = 4, q = "দেশের দীর্ঘতম নদীর নাম লেখা আছে কোন খজঝটে?"); val old = sum.copy(n = 5, q = "বর্তমানে সংস্থাটির সদস্য দেশ কতটি?")
        reply = { m, p -> if (p.startsWith("Answer these")) solve(p, right + (odd.q to "ক") + (old.q to "গ")).let { r -> val n = Regex("(\\d+)\\. ${old.q}").find(p)!!.groupValues[1]; r.replace("\"id\":$n,\"a\":\"গ\",\"why\":\"কারণ\",\"s\":\"math\",\"t\":1,\"v\":false", "\"id\":$n,\"a\":\"গ\",\"why\":\"কারণ\",\"s\":\"world\",\"t\":1,\"v\":true") } else if (p.contains("listed below")) "{}" else normal(m, p, page(listOf(river, sum, odd, old), "Test Officer Exam")) }
        a.importPage(listOf(river, sum, odd.copy(q = "দেশের দীর্ঘতম নদীর নাম লেখা আছে কোন"), old)); a.readAll()
        val q = a.ask("queue", """{"filter":"ready"}"""); assertEquals("4", q.at("counts", "ready").s()); assertEquals(2, q.at("clear").jsonArray.size)
        assertEquals("1", q.at("held", "word").s()); assertEquals("1", q.at("held", "time").s())
        val r = a.ask("approveMany", """{"ids":${q.at("ids")}}"""); assertEquals("2", r.at("approved").s()); assertEquals("2", r.at("held").s()); assertEquals("2", r.at("left").s())
        assertEquals("one tap does not keep the day", "0", a.ask("today").at("work").s()); assertEquals("2", a.ask("today").at("desk", "done").s())
        a.ask("undo", """{"token":${r.at("undo").s()}}"""); assertEquals("4", a.ask("home").at("review").s()); assertEquals("0", a.ask("today").at("desk", "done").s())
        try { a.ask("approveMany", """{"ids":${q.at("ids").jsonArray.filter { it !in q.at("clear").jsonArray }}}"""); fail() } catch (e: Refused) { }
    }

    @Test fun answersThatChangeWithTimeComeBackForALook() {
        var now = Instant.parse("2027-01-10T10:00:00Z"); val a = phone(now = { now }); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll(); a.approveAll(); val id = a.id(1)
        a.ask("approve", """{"id":$id,"changes":true}"""); assertEquals("0", a.ask("today").at("outdated").s())
        now = now.plusSeconds(200 * 86400L); assertEquals("1", a.ask("today").at("outdated").s()); assertEquals(id.toString(), a.ask("queue", """{"filter":"old"}""").at("ids", "0").s())
        a.ask("approve", """{"id":$id}"""); assertEquals("0", a.ask("today").at("outdated").s())
        // The row "Old questions" on the first screen has its own numbers.
        a.ask("answer", """{"id":$id,"chosen":0,"ms":2000,"mode":"session"}"""); assertEquals("0", a.ask("today").at("old", "due").s())
        now = now.plusSeconds(90 * 86400L); a.ask("today").let { assertEquals("1", it.at("old", "due").s()); assertEquals("1", it.at("old", "target").s()); assertEquals("0", it.at("old", "done").s()) }
    }

    @Test fun aCheckWhileLearningSendsWrongAnswersBack() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll(); a.approveAll(); asked.clear()
        val good = a.ask("verify", """{"id":${a.id(1)}}"""); assertEquals("true", good.at("same").s()); assertEquals(2, good.at("votes").jsonArray.size); assertEquals("1", a.ask("cards", """{"ids":[${a.id(1)}]}""").at("0", "review").s())
        assertTrue("the AIs are not told the answer", asked.none { it.second.contains("Right answer") || it.second.contains("Correct answer") })
        reply = { m, p -> if (p.startsWith("Answer these")) solve(p, mapOf(sum.q to "ঘ")) else "{}" }
        val bad = a.ask("verify", """{"id":${a.id(2)}}"""); assertEquals("false", bad.at("same").s()); assertEquals("2", bad.at("stored").s()); assertEquals("3", bad.at("votes", "0", "option").s())
        assertEquals("1", a.ask("queue", """{"filter":"differ"}""").at("counts", "differ").s()); assertEquals("it rests until the person decides", 1, a.ask("session", """{"kind":"today"}""").jsonArray.size)
        // Without an answer from any AI nothing changes.
        reply = { _, _ -> null }
        try { a.ask("verify", """{"id":${a.id(1)}}"""); fail() } catch (e: AiTrouble) { }
        a.ask("cards", """{"ids":[${a.id(1)}]}""").at("0").let { assertEquals("1", it.at("review").s()); assertEquals(2, it.at("votes").jsonArray.size) }
    }

    @Test fun newModelsComeFromAPastedJson() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"secret-key-1"}"""); a.ask("set", """{"name":"model.JUDGE","value":"openrouter|google/gemini-3.8-flash"}""")
        val prompt = a.ask("aiPrompt").s(); assertTrue("OpenRouter" in prompt && "secret-key" !in prompt)
        reply = { m, p -> if (p.startsWith("Copy the text")) (if (m.contains("luna")) "কিছুই না" else "নিচের কোন বানানটি শুদ্ধ") else "OK" }
        offered["openrouter"] = listOf("google/gemini-5-flash-lite", "google/gemini-3.8-flash", "openai/gpt-6-luna")
        val next = java.time.LocalDate.now().toString()
        val json = AiData.BUILT_IN.json().toString().replace("google/gemini-3.5-flash-lite", "google/gemini-5-flash-lite").replace("\"date\":\"${AiData.BUILT_IN.date}\"", "\"date\":\"$next\"")
        val r = a.call("aiOffer", buildJsonObject { put("text", "Here you go:\n```json\n$json\n```"); put("sample", "নিচের কোন বানানটি শুদ্ধ?"); put("picture", b64) })
        val read = r.at("jobs", "0"); assertEquals("google/gemini-3.5-flash-lite", read.at("now", "model").s()); assertEquals("google/gemini-5-flash-lite", read.at("next", "model").s()); assertEquals("ok", read.at("state").s())
        assertEquals("the price comes from OpenRouter itself", 0.4, read.at("next", "input").s().toDouble(), 1e-9)
        assertEquals("it copied the test picture", "4", read.at("reads").s())
        assertEquals("a model nobody offers is left out", listOf("anthropic/claude-haiku-5.5"), r.at("removed").jsonArray.map { it.at("model").s() })
        assertEquals("one that cannot copy Bangla does not read, but it may still solve", listOf("gpt-6-luna"), r.at("weak").jsonArray.map { it.at("model").s() })
        assertEquals("google/gemini-3.8-flash", r.at("jobs", "1", "next", "model").s()); assertEquals("openai/gpt-6-luna", r.at("jobs", "3", "next", "model").s())
        assertEquals("nothing changes before the person agrees", "google/gemini-3.5-flash-lite", a.ask("settings").at("ai", "jobs", "0", "now", "model").s())
        a.ask("aiUse").at("ai").let { assertEquals("google/gemini-5-flash-lite", it.at("jobs", "0", "now", "model").s()); assertEquals("true", it.at("back").s()); assertEquals("false", it.at("jobs", "4", "own").s()) }
        assertEquals("google/gemini-5-flash-lite", phone().also { it.ask("setKey", """{"provider":"openrouter","key":"k"}""") }.ask("settings").at("ai", "jobs", "0", "now", "model").s())
        assertEquals("google/gemini-3.5-flash-lite", a.ask("aiBack").at("ai", "jobs", "0", "now", "model").s())
        assertEquals("the models in use can be checked without an AI", "gone", a.ask("aiCheck").at("jobs", "0", "state").s())
        assertTrue(a.answer("aiOffer", """{"text":"no idea"}""").contains("No JSON"))
        // When nobody copies the picture well, the reader in use stays, and the person is told.
        val was = reply; reply = { m, p -> if (p.startsWith("Copy the text")) (if ("gemini-3.8" in m) "নিচের কিছুই না" else "কিছুই না") else was(m, p) }; offered["openrouter"] = offered["openrouter"]!! + "google/gemini-3.5-flash-lite"
        fun offer() = a.call("aiOffer", buildJsonObject { put("text", json); put("sample", "নিচের কোন বানানটি শুদ্ধ?"); put("picture", b64) }).at("jobs").jsonArray
        offer().let { assertEquals("google/gemini-3.5-flash-lite", it[0].at("next", "model").s()); assertEquals("google/gemini-3.8-flash", it[1].at("next", "model").s()); assertEquals("weak", it[1].at("state").s()); assertEquals("1", it[1].at("reads").s()) }
        reply = { m, p -> if (p.startsWith("Copy the text")) "কিছুই না" else was(m, p) }
        offer().let { assertEquals("google/gemini-3.5-flash-lite", it[0].at("next", "model").s()); assertEquals("weak", it[0].at("state").s()); assertTrue(it.all { j -> j.at("next") is JsonObject }) }
        // When the new reader is bad and the old one is good, the old one stays.
        reply = { m, p -> if (p.startsWith("Copy the text")) (if ("3.5" in m) "নিচের কোন বানানটি শুদ্ধ" else "কিছুই না") else was(m, p) }
        offer().let { assertEquals("google/gemini-3.5-flash-lite", it[0].at("next", "model").s()); assertEquals("ok", it[0].at("state").s()); assertEquals("true", it[0].at("same").s()) }
    }
}
