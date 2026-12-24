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
    private val b64 = "/9j/4AAQ"

    @Before fun open() {
        dir = Disk.createTempDirectory("jobprep").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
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
        putJsonArray("answers") { Regex("(?m)^(\\d+)\\. (.+)$").findAll(prompt).forEach { m -> answers[m.groupValues[2]]?.let { a -> addJsonObject { put("id", m.groupValues[1].toInt()); put("a", a); put("why", "কারণ"); put("s", "math"); put("t", 1) } } } }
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
        val q = a.ask("question", """{"id":1}""")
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
        assertEquals(river.q, a.ask("question", """{"id":1}""").at("text").s())
        // Two readings that the phone's own reading cannot tell apart are left to the person.
        val x = sum.copy(n = 1, q = "রহিমের বয়স কত বছর ছিল সেদিন?"); val y = x.copy(q = "করিমের বয়স কত বছর ছিল সেদিন?")
        reply = { m, p -> if (p.startsWith("These images")) page(listOf(if (m.contains("gemini")) x else y)) else if (p.startsWith("Answer these")) solve(p, right + (x.q to "গ")) else normal(m, p, "") }
        a.importPage(listOf(color), "b.jpg"); a.readAll()
        assertEquals(y.q, a.ask("question", """{"id":2}""").at("other", "text").s()); assertEquals("1", a.ask("queue", """{"filter":"differ"}""").at("counts", "differ").s())
        a.ask("approve", """{"id":2,"text":"${y.q}","answer":0}"""); assertEquals(y.q, a.ask("question", """{"id":2}""").at("text").s())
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
        a.approveAll(); a.ask("answer", """{"id":1,"chosen":0,"ms":4000}"""); Thread.sleep(1100); a.ask("backupNow")
        val (name, bytes) = a.keeper.newest()!!
        assertTrue(name.endsWith("-2q.zip"))
        java.util.zip.ZipInputStream(ByteArrayInputStream(bytes)).use { z -> while (z.nextEntry != null) assertFalse(z.readBytes().toString(Charsets.UTF_8).contains("secret-key")) }
        val b = phone("b"); b.keeper.offer(bytes); b.ask("restore", """{"merge":false}""")
        assertEquals(a.ask("list").toString(), b.ask("list").toString())
        assertEquals(a.ask("question", """{"id":1}""").toString(), b.ask("question", """{"id":1}""").toString())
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
        a.ask("reject", """{"ids":[1]}"""); a.approveAll()
        assertEquals("1", a.ask("list").at("total").s()); assertEquals("1", a.ask("queue").at("counts", "rejected").s())
        a.importPage(listOf(river, sum), "again.jpg"); a.readAll()
        assertEquals("0", a.ask("home").at("review").s()); assertEquals("1", a.ask("list").at("total").s())
        a.ask("reopen", """{"ids":[1]}"""); assertEquals("1", a.ask("home").at("review").s())
    }

    @Test fun chosenQuestionsAreCheckedAgain() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll(); asked.clear()
        // The second reading of the cut-out picture finds another word.
        val seen = river.q.replace("দীর্ঘতম", "বৃহত্তম")
        reply = { m, p -> if (p.startsWith("Each of these")) buildJsonObject { putJsonArray("questions") { addJsonObject { put("n", 1); put("q", seen); putJsonArray("o") { river.o.forEach { add(it) } } } } }.toString() else normal(m, p, "") }
        a.ask("crop", """{"id":1,"data":"$b64"}"""); a.ask("recheck", """{"ids":[1],"answers":true,"reading":true}"""); a.run()
        assertEquals(1, asked.count { it.second.startsWith("Each of these") }); assertEquals(2, asked.count { it.second.startsWith("Answer these") })
        a.ask("cards", """{"ids":[1]}""").at("0").let { assertEquals(seen, it.at("other", "text").s()); assertEquals("VERIFIED", it.at("status").s()) }
        assertFalse(File(dir, "a/pictures/q1.jpg").exists())
    }

    @Test fun aLongerExplanationIsAskedForOnce() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> if (p.startsWith("A student")) "সহজ ব্যাখ্যা" else normal(m, p, page(listOf(river), "Test Officer Exam")) }
        a.importPage(listOf(river)); a.readAll(); val before = asked.size
        repeat(2) { assertEquals("সহজ ব্যাখ্যা", a.ask("more", """{"id":1}""").s()) }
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
}
