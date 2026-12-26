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
    /** The request bodies, without pictures. */
    private val bodies = mutableListOf<JsonObject>()
    /** What a request is refused with, or null. */
    private var refuse: (JsonObject) -> String? = { null }
    /** model name and prompt in, reply text out; null means "daily limit used up". */
    private var reply: (String, String) -> String? = { _, _ -> "{}" }
    /** What each pretend company says it offers. */
    private val offered = HashMap<String, List<String>>()
    private val b64 = "/9j/4AAQ"
    /** The pretend AI hangs up without an answer, as when the internet is gone. */
    private val GONE = "gone"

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
            synchronized(asked) { asked += model to prompt; bodies += body }
            refuse(body)?.let { why -> val b = """{"error":{"code":400,"message":"$why"}}""".toByteArray(); x.sendResponseHeaders(400, b.size.toLong()); x.responseBody.use { it.write(b) }; return@createContext }
            val r = reply(model, prompt)
            if (r == GONE) { x.close(); return@createContext }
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

    private val CLOSER = "These multiple-choice questions"
    private val right = mapOf(river.q to "ক", sum.q to "গ", color.q to "খ")
    private fun normal(m: String, p: String, pages: String): String = when {
        p.startsWith("Answer these") || p.startsWith(CLOSER) -> solve(p, right)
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
        assertEquals(2, asked.count { it.second.startsWith("Answer these") }); assertTrue(asked.single { it.second.startsWith(CLOSER) }.second.contains("Answers given: ক, গ\n"))
        val queue = a.ask("queue", """{"filter":"look"}"""); assertEquals("1", queue.at("counts", "look").s()); assertEquals("1", queue.at("held", "differ").s())
        val id = queue.at("ids", "0").s(); val item = a.ask("cards", """{"ids":[$id]}""").at("0")
        assertEquals("The source says ক, but the AI check says গ.", item.at("note").s()); assertEquals(3, item.at("votes").jsonArray.size)
        val done = a.ask("approve", """{"id":$id,"answer":2}""")
        assertEquals("0", done.at("left").s()); a.ask("question", """{"id":$id}""").let { assertEquals("2", it.at("answer").s()); assertEquals("VERIFIED", it.at("status").s()) }
        // Undo brings it back to the desk just as it was.
        a.ask("undo", """{"token":${done.at("undo").s()}}"""); a.ask("question", """{"id":$id}""").let { assertEquals("0", it.at("answer").s()); assertEquals("NEEDS_REVIEW", it.at("status").s()); assertEquals("0", it.at("review").s()) }
    }

    @Test fun aWeakAnswerIsSettledByTheBetterAi() {
        val a = phone(); a.ask("setKey", """{"provider":"gemini","key":"k"}""")
        // The quick AI is wrong about two of three printed answers. The better one confirms the first and doubts the second.
        val printed = listOf(river, sum.copy(key = "ঘ"), color.copy(key = "খ"))
        reply = { m, p -> if (p.startsWith("Answer these")) solve(p, if ("lite" in m) mapOf(river.q to "খ", sum.q to "গ", color.q to "খ") else mapOf(river.q to "ক", sum.q to "গ", color.q to "খ")) else normal(m, p, page(printed, "Test Officer Exam")) }
        a.importPage(printed); a.readAll()
        fun q(x: Q) = a.store.questions("WHERE q.text = ?", x.q).single()
        assertEquals(Status.VERIFIED, q(river).status); assertEquals(0, q(river).answer); assertEquals("One AI said খ. A closer check confirmed the printed answer.", q(river).note)
        assertEquals(Status.NEEDS_REVIEW, q(sum).status); assertEquals(3, q(sum).answer); assertEquals(Status.VERIFIED, q(color).status)
        // The better AI was asked only about those two, and nobody a third time.
        val second = asked.filter { it.second.startsWith("Answer these") }[1]; assertFalse("lite" in second.first); assertFalse(second.second.contains(color.q)); assertEquals(0, asked.count { it.second.startsWith(CLOSER) })
        // The quick AI thinks before it solves, but not while it copies.
        fun thinks(b: JsonObject) = (b["generation_config"] as? JsonObject)?.get("thinking_config")?.at("thinking_level")?.s()
        assertEquals(listOf(null, "MEDIUM"), asked.zip(bodies).filter { "lite" in it.first.first }.take(2).map { thinks(it.second) }); assertTrue(asked[1].second.startsWith("Answer these")); assertNull(thinks(bodies[asked.indexOf(second)]))
    }

    @Test fun theSameAiLooksAgainWhenNoOtherCanBeAsked() {
        val a = phone(); a.ask("setKey", """{"provider":"gemini","key":"k"}""")
        // The better AI has no free requests left today, and the quick one does not know the setting for thinking.
        refuse = { b -> if ((b["generation_config"] as? JsonObject)?.containsKey("thinking_config") == true) "Thinking level is not supported" else null }
        reply = { m, p -> if ("lite" !in m) null else if (p.startsWith("Answer these")) solve(p, mapOf(river.q to "ঘ", sum.q to "ক")) else if (p.startsWith(CLOSER)) solve(p, mapOf(river.q to "ক", sum.q to "ক")) else normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); a.readAll()
        fun q(x: Q) = a.store.questions("WHERE q.text = ?", x.q).single()
        assertEquals(Status.VERIFIED, q(river).status); assertEquals(Status.NEEDS_REVIEW, q(sum).status); assertEquals(2, q(sum).answer)
        val closer = asked.last { it.second.startsWith(CLOSER) }.second; assertTrue(closer.contains("Answers given: ক, ঘ\n") && closer.contains("Answers given: ক, গ\n"))
        // Refused once, and never tried with this setting again.
        assertEquals(1, bodies.count { refuse(it) != null })
        // A single check follows the same rule: a slow second thought counts more than the quick first one.
        a.approveAll(); val v = a.job.verify(q(river).id); assertTrue(v.same); assertEquals(1L, a.store.db.one("SELECT review FROM question WHERE id = ?", q(river).id) { it.long(0) })
    }

    @Test fun optionsThatWereLeftOutAreLookedFor() {
        val bare = sum.copy(o = emptyList()); val three = color.copy(o = color.o.take(3)); val more = listOf(river, Q(4, "কোন মাসে বছরের প্রথম দিন থাকে?", listOf("জানুয়ারি", "মার্চ", "জুন", "মে"), "ক"), Q(5, "সপ্তাহে মোট কত দিন থাকে?", listOf("পাঁচ", "ছয়", "সাত", "আট"), "গ"))
        val whole = listOf(river, sum, color) + more.drop(1); val first = listOf(river, bare, three) + more.drop(1)
        for ((name, keys) in listOf("two" to "openrouter", "one" to "gemini")) {
            val a = phone(name); a.ask("setKey", """{"provider":"$keys","key":"k"}"""); asked.clear()
            // With one free key the better AI is out of requests, so the same AI is asked for the options it has missed.
            reply = { m, p -> if (keys == "gemini" && "lite" !in m) null else if ("listed below" in p) page(whole.map { q -> q.copy(key = null) }) else if (p.startsWith("Answer these")) solve(p, right + (more[1].q to "ক") + (more[2].q to "গ")) else normal(m, p, page(first, "Test Officer Exam")) }
            a.importPage(whole); a.readAll()
            fun q(x: Q) = a.store.questions("WHERE q.text = ?", x.q).single()
            assertEquals(name, sum.o, q(sum).options); assertEquals(color.o, q(color).options); assertNull(q(sum).doubt); assertEquals(Status.VERIFIED, q(sum).status); assertEquals(5, a.store.db.count("SELECT COUNT(*) FROM question"))
            val again = asked.last { "listed below" in it.second }.second; assertEquals(2, Regex("Some of its options were missed").findAll(again).count())
        }
        // The page really ends in the middle of a question: it waits for the person, and is not checked by an AI.
        val a = phone("cut"); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { m, p -> if ("listed below" in p) page(listOf(bare)) else normal(m, p, page(listOf(river, bare), "Test Officer Exam")) }
        a.importPage(listOf(river, bare)); a.readAll()
        assertEquals("1", a.ask("queue", """{"filter":"look"}""").at("held", "missing").s())
        // The same photo is added once more, and this time everything is read. The question moves to the new page, and the old picture is not shown any more.
        val b = phone("twice"); b.ask("setKey", """{"provider":"openrouter","key":"k"}"""); b.importPage(listOf(river, bare)); b.readAll(); val old = b.store.questions("WHERE q.text = ?", sum.q).single(); assertEquals(Status.INCOMPLETE, old.status)
        reply = { m, p -> normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }; b.importPage(listOf(river, sum)); b.readAll()
        b.store.question(old.id)!!.let { assertEquals(Status.VERIFIED, it.status); assertEquals(sum.o, it.options); assertEquals(2, it.answer); assertNotEquals(old.pageId, it.pageId) }; assertEquals("2", b.ask("home").at("questions").s())
        // Its picture is read once more, and now everything is there.
        val id = a.store.questions("WHERE q.text = ?", sum.q).single().id; reply = { m, p -> if (p.startsWith("Each of these")) page(listOf(sum.copy(n = 1, key = null))) else normal(m, p, "") }
        a.ask("crop", """{"id":$id,"data":"$b64"}"""); a.ask("recheck", """{"ids":[$id],"answers":true,"reading":true}"""); a.run()
        a.store.question(id)!!.let { assertEquals(sum.o, it.options); assertEquals(Status.VERIFIED, it.status) }
    }

    @Test fun aPrintedAnswerFollowsItsOptionIntoAnotherOrder() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        var now = listOf(color)
        reply = { m, p -> normal(m, p, page(now, if (now[0].key == null) "First Exam" else "Second Exam")) }
        a.importPage(now, "one"); a.readAll()
        // The same question elsewhere, its options turned round: "দুটি" is now the third.
        now = listOf(color.copy(n = 31, o = color.o.reversed(), key = "গ")); a.importPage(now, "two"); a.readAll()
        val q = a.store.questions("WHERE q.kind = 'mcq'").single()
        assertEquals(color.o, q.options); assertEquals(PrintedKey.Option(1), q.printed); assertEquals(1, q.answer); assertEquals(Status.VERIFIED, q.status)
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
        assertEquals(y.q, a.ask("question", """{"id":${a.id(2)}}""").at("other", "text").s()); assertEquals("1", a.ask("queue", """{"filter":"look"}""").at("held", "differ").s())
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
        assertEquals("nothing of the person among the questions", setOf("exam", "batch", "file", "leaf", "page", "question", "seen", "vote", "todo"), tables(File(d, "app.db")))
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
        val q = a.ask("queue", """{"filter":"ready"}"""); assertEquals("2", q.at("counts", "ready").s()); assertEquals(2, q.at("ids").jsonArray.size)
        val look = a.ask("queue", """{"filter":"look"}"""); assertEquals("2", look.at("counts", "look").s()); assertEquals("1", look.at("held", "word").s()); assertEquals("1", look.at("held", "time").s())
        assertEquals(setOf("word", "time"), a.ask("cards", """{"ids":${look.at("ids")}}""").jsonArray.map { it.at("why").s() }.toSet())
        val r = a.ask("approveMany", """{"ids":${a.ask("queue").at("ids")}}"""); assertEquals("2", r.at("approved").s()); assertEquals("2", r.at("held").s()); assertEquals("2", r.at("left").s())
        assertEquals("one tap does not keep the day", "0", a.ask("today").at("work").s()); assertEquals("2", a.ask("today").at("desk", "done").s())
        a.ask("undo", """{"token":${r.at("undo").s()}}"""); assertEquals("4", a.ask("home").at("review").s()); assertEquals("0", a.ask("today").at("desk", "done").s())
        try { a.ask("approveMany", """{"ids":${look.at("ids")}}"""); fail() } catch (e: Refused) { }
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
        assertEquals("1", a.ask("queue", """{"filter":"look"}""").at("held", "differ").s()); assertEquals("it rests until the person decides", 1, a.ask("session", """{"kind":"today"}""").jsonArray.size)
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

    // ---- the Add page and the work in the background ----

    private fun Api.photo(name: String): Long { val f = ask("file", """{"sha":"$name","name":"$name.jpg","kind":"image","pages":1}""").s().toLong(); ask("pdfPart", """{"id":$f,"at":0,"data":"$b64","last":true}"""); return f }

    /** Plays the web page that nobody sees: takes the next page, "reads" it and hands it over. Returns how many it did. */
    private fun Api.help(who: String, text: (Long, Int) -> String, most: Int = 100): Int {
        var n = 0
        while (n < most) {
            val t = ask("todoNext", """{"who":"$who"}""")
            if (t !is JsonObject || "busy" in t) return n
            call("page", buildJsonObject { listOf("batch", "file", "no").forEach { put(it, t.at(it)) }; put("todo", t.at("id")); put("part", 0); put("mode", "image"); put("whole", true); put("text", text(t.at("file").s().toLong(), t.at("no").s().toInt())); putJsonArray("images") { add(b64) } })
            ask("todoDone", """{"id":${t.at("id").s()}}"""); n++
        }
        return n
    }

    private val many = listOf(
        "লাল বাক্সের ভেতরে মোট কয়টি কলম রাখা ছিল? সাতটি আটটি নয়টি দশটি", "বিড়ালটি কোন গাছের ডালে উঠে বসেছিল? আমগাছ জামগাছ নিমগাছ বটগাছ", "গ্রামের মেলায় প্রথম পুরস্কার পেয়েছিল কে? রহিম করিম সালমা জব্বার", "ট্রেনটি স্টেশন ছাড়ে দুপুরের কত মিনিট আগে? পাঁচ পনেরো কুড়ি চল্লিশ",
        "নৌকার মাঝি কোন ঘাটে যাত্রী নামিয়ে দেয়? উত্তরঘাট দক্ষিণঘাট পূর্বঘাট পশ্চিমঘাট", "বইমেলার তোরণ কী দিয়ে সাজানো হয়েছে? ফুল কাগজ বাঁশ কাপড়", "শিক্ষক ক্লাসে কোন রঙের খড়ি ব্যবহার করেন? সাদা হলুদ সবুজ বেগুনি", "ঝড়ের রাতে বিদ্যুৎ চলে গিয়েছিল কতক্ষণ? একঘণ্টা দুইঘণ্টা সারারাত আধঘণ্টা",
        "দোকানদার চিনির দাম রাখলেন কেজিতে কত? নব্বই একশো একশোদশ একশোবিশ", "পাহাড়ের চূড়ায় পতাকা উড়িয়েছে কোন দল? অভিযাত্রী পর্বতারোহী স্কাউট সেনাদল", "খেলার মাঠে বৃষ্টি শুরু হয় কোন অর্ধে? প্রথমার্ধ দ্বিতীয়ার্ধ বিরতি অতিরিক্ত", "চিঠিটি ডাকঘরে পৌঁছায় সপ্তাহের কোন দিনে? রবিবার মঙ্গলবার বুধবার শুক্রবার"
    ).mapIndexed { i, s -> val (q, o) = s.split("? "); Q(i + 1, "$q?", o.split(" "), "ক") }
    private fun solveMany(p: String) = solve(p, many.associate { it.q to "ক" })

    @Test fun thePhoneAndTheAiWorkSideBySide() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val files = (0..3).map { a.photo("p$it") }
        fun on(f: Long) = many.drop(files.indexOf(f) * 3).take(3)
        reply = { _, p -> if (p.startsWith("Answer these")) solveMany(p) else if (p.startsWith("Each item")) """{"checks":[]}""" else page(on(files.first { f -> f !in done }.also { done += it })) }
        a.ask("add", """{"items":[${files.joinToString(",") { """{"file":$it}""" }}],"makes":["mcq"],"way":"one","exam":{"name":"Food Department SI","year":2023}}""")
        assertEquals("4", a.ask("status").at("phone").s()); assertEquals("nothing is given out before the start", "null", a.ask("todoNext", """{"who":"x"}""").toString())
        a.ask("start"); Thread.sleep(300); assertEquals("the AI waits for the phone", Job.PREPARING, a.job.progress.stage); assertTrue(a.job.progress.running)
        assertEquals(1, a.help("hidden", { f, _ -> phoneText(on(f)) }, 1))
        // The first page is read while the others are still being prepared.
        for (i in 1..50) { if (a.ask("home").at("questions").s() == "3") break; Thread.sleep(100) }
        assertEquals("3", a.ask("home").at("questions").s()); assertEquals("3", a.ask("status").at("phone").s())
        assertEquals("only one helper at a time", "true", a.ask("todoNext", """{"who":"screen"}""").at("busy").s())
        assertEquals(3, a.help("hidden", { f, _ -> phoneText(on(f)) })); a.job.join()
        assertEquals("Finished", a.job.progress.stage); assertNull(a.job.progress.message); assertEquals("12", a.ask("home").at("questions").s()); assertEquals("0", a.ask("home").at("unchecked").s())
        a.ask("folders").at("exams").jsonArray.let { assertEquals(1, it.size); assertEquals("Food Department SI, 2023", it[0].at("title").s()) }
        assertEquals("the photos themselves are not kept", 0, File(dir, "a/papers").list()!!.size)
        assertNull("nothing is left to go on with", a.store.setting("work.on"))
        assertEquals("Food Department SI", a.ask("exams").at("0", "name").s())
        // The same page once more costs nothing: it waits until the person wants it.
        val again = a.photo("again"); asked.clear(); a.ask("add", """{"items":[{"file":$again}],"makes":["mcq","written"],"way":"find"}"""); a.ask("start"); assertEquals(1, a.help("hidden", { _, _ -> phoneText(many.take(3)) })); a.job.join()
        assertEquals(0, asked.size); assertEquals("1", a.ask("status").at("undecided").s()); assertEquals("true", a.ask("plan").at("pages", "0", "match", "same").s())
        // Asked and answered before: "Add again anyway" is not asked a second time. Known questions are not stored twice.
        reply = { _, p -> if (p.startsWith("Answer these")) solveMany(p) else page(many.take(3)) }; val wanted = a.photo("wanted"); a.ask("add", """{"items":[{"file":$wanted,"anyway":true}],"makes":["mcq"],"way":"find"}"""); assertTrue(a.store.wantsAgain(wanted)); a.ask("start"); a.help("hidden", { _, _ -> phoneText(many.take(3)) }); a.job.join()
        assertEquals("1", a.ask("status").at("undecided").s()); assertTrue(asked.any { it.second.startsWith("These images") }); assertEquals("12", a.ask("home").at("questions").s()); assertFalse(a.store.wantsAgain(wanted)); assertNull(a.store.setting("again"))
        // Notes may well be wanted from the same page.
        val third = a.photo("third"); reply = { _, p -> if (p.contains("\"notes\"")) """{"notes":[{"h":"শিরোনাম","l":["একটি [[তথ্য]]"]}]}""" else """{"checks":[{"id":1,"ok":true,"s":"bangla","t":1,"v":false}]}""" }
        a.ask("add", """{"items":[{"file":$third}],"makes":["note"],"way":"none"}"""); a.ask("start"); a.help("hidden", { _, _ -> phoneText(many.take(3)) }); a.job.join(); assertEquals("13", a.ask("home").at("questions").s())
    }
    private val done = HashSet<Long>()

    @Test fun aPageThatStopsThePhoneIsGivenUpAndTheRestGoesOn() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val bad = a.photo("bad"); val good = a.photo("good")
        reply = { _, p -> if (p.startsWith("Answer these")) solveMany(p) else page(many.take(2), "Test Officer Exam") }
        a.ask("add", """{"items":[{"file":$bad},{"file":$good}],"makes":["mcq"]}"""); a.ask("start")
        // Three times the helper takes the page and is never heard of again.
        repeat(3) { val t = a.ask("todoNext", """{"who":"w"}"""); assertEquals(bad.toString(), t.at("file").s()); a.call("page", buildJsonObject { listOf("batch", "file", "no").forEach { put(it, t.at(it)) }; put("todo", t.at("id")); put("part", 0); put("mode", "image"); put("whole", true); put("text", "x"); putJsonArray("images") { add(b64) } }) }
        assertEquals("half cut pages are not read", "0", a.ask("status").at("queued").s())
        assertEquals(1, a.help("w", { _, _ -> phoneText(many.take(2)) })); a.job.join()
        assertEquals("2", a.ask("home").at("questions").s()); assertEquals("1", a.ask("status").at("failed").s()); assertTrue(a.ask("failed").at("0", "problem").s().contains("stopped several times"))
        assertEquals("nothing is left of the tries", 1, a.store.db.count("SELECT COUNT(*) FROM page"))
        a.ask("retry"); assertEquals("1", a.ask("status").at("phone").s()); a.ask("todoDrop", """{"all":true}"""); assertEquals("0", a.ask("status").at("phone").s()); assertFalse(File(dir, "a/papers/$bad.img").exists())
        // A file that is gone is no reason to stop either.
        val lost = a.photo("lost"); File(dir, "a/papers/$lost.img").delete(); a.ask("add", """{"items":[{"file":$lost}],"makes":["mcq"]}"""); a.ask("start"); assertEquals(0, a.help("w", { _, _ -> "" })); a.job.join(); assertEquals("1", a.ask("status").at("failed").s())
    }

    @Test fun onlyTheWantedQuestionsAreTakenAndTheRestCanComeBack() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val f = a.photo("mixed"); val other = many.takeLast(2).mapIndexed { i, q -> q.copy(n = i + 1) }
        reply = { _, p ->
            if (p.startsWith("Answer these")) solveMany(p)
            else if (p.contains("listed below")) "{}"
            else if (p.contains("wants only a part")) page(many.take(8)).dropLast(1) + ""","left":[{"n":"1-2","why":"another exam: 45th BCS"}]}"""
            else page(many.take(8) + other)
        }
        a.ask("add", """{"items":[{"file":$f}],"makes":["mcq"],"way":"one","exam":{"name":"44th BCS","year":2022},"single":true,"high":5,"wish":"just add 1 to 5, skip another year questions"}"""); a.ask("start")
        a.help("w", { _, _ -> phoneText(many.take(8) + other) }); a.job.join()
        val prompt = asked.first { it.second.startsWith("These images") }.second
        assertTrue(prompt, "“44th BCS, 2022”" in prompt && "up to 5" in prompt && "skip another year questions" in prompt && prompt.trimEnd().endsWith("}]}"))
        assertEquals("the app itself keeps to the numbers", "5", a.ask("home").at("questions").s())
        val out = a.ask("omitted"); assertEquals("1", a.ask("status").at("omitted").s()); assertEquals("mixed.jpg", out.at("0", "name").s())
        assertEquals(listOf("1-2" to "another exam: 45th BCS", "6-8" to "outside up to 5"), out.at("0", "what").jsonArray.map { it.at("n").s() to it.at("why").s() })
        // Bringing them back reads the page without limits and adds only what is missing.
        a.ask("bringBack", """{"ids":[${out.at("0", "id").s()}]}"""); a.run()
        assertEquals("10", a.ask("home").at("questions").s()); assertEquals("0", a.ask("status").at("omitted").s())
        val exams = a.ask("folders").at("exams").jsonArray; assertEquals("questions 6 to 8 go on in the same exam, the others are another one", setOf(8, 2), exams.map { it.at("count").s().toInt() }.toSet()); assertEquals(1, exams.count { it.at("named").s() == "false" })
        // Two exams with nearly the same name stay two when the person wrote them.
        val b = a.photo("b"); reply = { _, p -> if (p.startsWith("Answer these")) solveMany(p) else page(listOf(many[8])) }
        a.ask("add", """{"items":[{"file":$b}],"makes":["mcq"],"way":"one","exam":{"name":"Primary Assistant Teacher, phase 1","year":2023}}"""); a.ask("start"); a.help("w", { _, _ -> phoneText(listOf(many[8])) }); a.job.join()
        val c = a.photo("c"); reply = { _, p -> if (p.startsWith("Answer these")) solveMany(p) else page(listOf(many[9])) }
        a.ask("add", """{"items":[{"file":$c}],"makes":["mcq"],"way":"one","exam":{"name":"Primary Assistant Teacher, phase 2","year":2023}}"""); a.ask("start"); a.help("w", { _, _ -> phoneText(listOf(many[9])) }); a.job.join()
        assertEquals(listOf("Primary Assistant Teacher, phase 2", "Primary Assistant Teacher, phase 1"), a.ask("exams").jsonArray.take(2).map { it.at("name").s() })
    }

    @Test fun aTextBecomesNotesWordsAndQuestions() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val text = "মুজিবনগর সরকার শপথ নেয় ১৭ এপ্রিল ১৯৭১ সালে।\nপ্রধানমন্ত্রী ছিলেন তাজউদ্দীন আহমদ।"
        reply = { _, p -> when {
            p.contains("=== CARDS ===") || p.startsWith("Another AI made") -> { assertTrue("the checker sees the person's own text", "ছিলেন তাজউদ্দীন" in p); """{"checks":[{"id":1,"ok":true,"problem":null,"s":"bangladesh","t":3,"v":false},{"id":2,"ok":false,"problem":"The year is wrong.","s":"bangladesh","t":3,"v":false}]}""" }
            p.startsWith("Answer these") -> solve(p, mapOf("মুজিবনগর সরকার কবে শপথ নেয়?" to "খ"))
            else -> { assertTrue(p.endsWith("আহমদ।")); """{"questions":[{"n":null,"q":"মুজিবনগর সরকার কবে শপথ নেয়?","o":["১০ এপ্রিল ১৯৭১","১৭ এপ্রিল ১৯৭১","২৬ মার্চ ১৯৭১","১৬ ডিসেম্বর ১৯৭১"],"key":"খ","x":"শপথ হয় ১৭ এপ্রিল।","new":true}],
                "notes":[{"h":"মুজিবনগর সরকার","l":["শপথ নেয় [[১৭ এপ্রিল ১৯৭১]]","প্রধানমন্ত্রী ছিলেন [[তাজউদ্দীন আহমদ"],"doubt":null},{"h":"আরেকটি","l":["ভুল [[তথ্য]]"]}],"words":[{"w":"বাদ পড়ে","m":"চাওয়া হয়নি"}]}""" }
        } }
        val r = a.call("addText", buildJsonObject { put("text", text); putJsonArray("makes") { add("note"); add("mcq") } }); assertEquals("1", r.at("pages").s()); a.run()
        assertNull(a.job.progress.message); assertEquals("words were not asked for", "3", a.ask("home").at("questions").s())
        val cards = a.ask("queue").at("ids").let { a.ask("cards", """{"ids":$it}""") }.jsonArray; val note = cards.first { it.at("text").s() == "মুজিবনগর সরকার" }; val bad = cards.first { it.at("text").s() == "আরেকটি" }; val mcq = cards.first { it.at("kind").s() == "mcq" }
        assertEquals("a bracket without its partner is taken away", listOf("শপথ নেয় [[১৭ এপ্রিল ১৯৭১]]", "প্রধানমন্ত্রী ছিলেন তাজউদ্দীন আহমদ"), note.at("options").jsonArray.map { it.s() })
        assertEquals("null", note.at("why").toString()); assertEquals("problem", bad.at("why").s()); assertEquals("The year is wrong.", bad.at("note").s()); assertEquals(text, note.at("own").s()); assertEquals("bangladesh", note.at("subject").s())
        assertEquals("true", mcq.at("made").s()); assertEquals("VERIFIED", mcq.at("status").s()); assertEquals("ai", mcq.at("source").s()); assertEquals("All checks agree.", mcq.at("note").s())
        // Clear notes are approved together with clear questions. The other one is corrected by the person.
        val ready = a.ask("queue", """{"filter":"ready"}"""); assertEquals(2, ready.at("ids").jsonArray.size); assertEquals("1", ready.at("counts", "kinds", "mcq").s()); a.ask("approveMany", """{"ids":${ready.at("ids")}}""")
        try { a.call("approve", buildJsonObject { put("id", bad.at("id")); putJsonArray("options") { add("  ") } }); fail() } catch (e: Refused) { }
        a.call("approve", buildJsonObject { put("id", bad.at("id")); put("text", "নতুন শিরোনাম"); putJsonArray("options") { add("ঠিক [[তথ্য]]"); add("") } })
        a.ask("folders").let { assertEquals("2", it.at("note").s()); assertEquals("0", it.at("word").s()); assertEquals(1, it.at("subjects").jsonArray.size) }; assertEquals("2", a.ask("list", """{"kind":"note"}""").at("total").s())
        // Questions an AI wrote are asked in learning, but in a model test only when the person wants them.
        assertEquals("0", a.ask("testChoices").at("all").s()); assertEquals("1", a.ask("testChoices").at("made").s()); try { a.ask("testModel", """{"count":5}"""); fail() } catch (e: Refused) { }
        assertEquals(1, a.ask("testModel", """{"count":5,"made":true}""").at("items").jsonArray.size)
        val s = a.ask("session", """{"kind":"today"}""").jsonArray; assertEquals(3, s.size); val n = s.first { it.at("kind").s() == "note" }; a.ask("answer", """{"id":${n.at("id").s()},"chosen":1,"ms":3000}"""); assertEquals("1", a.ask("progress").at("own", "met").s())
        // The same text for the same purpose is noticed. For another purpose it is new.
        val before = asked.size; assertTrue("had" in a.call("addText", buildJsonObject { put("text", text); putJsonArray("makes") { add("mcq"); add("note") } }).jsonObject); assertEquals(before, asked.size)
        reply = { _, p -> if (p.startsWith("Another AI")) """{"checks":[{"id":1,"ok":true,"s":"english","t":7,"v":false},{"id":2,"ok":true,"s":"english","t":7,"v":false}]}""" else """{"words":[{"w":"Abandon","m":"পরিত্যাগ করা; to leave","s":["desert","forsake"],"a":null,"e":"null"},{"w":"abandon","m":"ত্যাগ","s":null,"a":"keep","e":null},{"w":"","m":"x"}]}""" }
        a.call("addText", buildJsonObject { put("text", text); putJsonArray("makes") { add("word") } }); a.run()
        val w = a.ask("queue", """{"kind":"word"}""").at("ids").jsonArray; assertEquals("the same word only once", 1, w.size); assertEquals(listOf("পরিত্যাগ করা; to leave", "desert, forsake", "keep", ""), a.ask("cards", """{"ids":$w}""").at("0", "options").jsonArray.map { it.s() })
        // "Save as note" under an answered question.
        reply = { _, p -> if (p.startsWith("Another AI")) """{"checks":[{"id":1,"ok":true}]}""" else { assertTrue(p, "উত্তর: ১৭ এপ্রিল ১৯৭১" in p && "ব্যাখ্যা:" in p); """{"notes":[{"h":"শপথ","l":["মুজিবনগর সরকারের শপথ [[১৭ এপ্রিল]]"]}]}""" } }
        a.ask("noteFrom", """{"id":${mcq.at("id").s()}}"""); a.run(); assertEquals("1", a.ask("queue", """{"kind":"note"}""").at("counts", "ready").s()); assertTrue("had" in a.ask("noteFrom", """{"id":${mcq.at("id").s()}}""").jsonObject)
        // Everything comes back from a backup, and joining the two adds nothing twice.
        val bytes = a.keeper.fresh().second; val b = phone("b"); b.keeper.offer(bytes); b.ask("restore"); assertEquals(a.ask("list").toString(), b.ask("list").toString()); assertEquals(a.ask("cards", """{"ids":[${note.at("id").s()}]}""").toString(), b.ask("cards", """{"ids":[${note.at("id").s()}]}""").toString())
        b.keeper.offer(bytes); b.ask("restore", """{"merge":true}"""); assertEquals(a.ask("home").at("questions").s(), b.ask("home").at("questions").s())
    }

    @Test fun aLongTextIsReadInPartsAndPrintedQuestionsAreOnlyCopied() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val parts = mutableListOf<String>(); reply = { _, p -> if (p.startsWith("Answer these")) solveMany(p) else { synchronized(parts) { parts += p.substringAfter("=== PAGE ===\n") }; page(many.filter { it.q in p }) } }
        val filler = "এটি একটি সাধারণ বাক্য যার কোনো প্রশ্ন নেই। ".repeat(12)
        a.call("addText", buildJsonObject { put("text", many.joinToString("\n\n") { phoneText(listOf(it)) + "\n" + filler }); putJsonArray("makes") { add("mcq") } }); a.run()
        assertTrue("the text has no options with letters, so the better AI is asked", asked.any { it.second.startsWith("The reader prepares") })
        // With letters before the options it is clear that they only have to be copied, which costs less.
        asked.clear(); val b = phone("letters"); b.ask("setKey", """{"provider":"openrouter","key":"k"}"""); b.call("addText", buildJsonObject { put("text", many.take(2).joinToString("\n") { q -> "${q.n}. ${q.q}\n" + q.o.mapIndexed { i, o -> "${"কখগঘ"[i]}) $o" }.joinToString(" ") }); putJsonArray("makes") { add("mcq") } }); b.run()
        assertEquals("2", b.ask("home").at("questions").s()); assertTrue(asked.none { it.second.startsWith("The reader prepares") }); assertTrue(asked.first().let { "flash-lite" in it.first && it.second.startsWith("The text at the end") })
        // It looked like questions, but there were none: now some are made.
        reply = { _, p -> if (p.startsWith("The reader prepares")) """{"questions":[{"q":"নতুন প্রশ্নটি কী নিয়ে?","o":["এক","দুই","তিন","চার"],"key":"ক","new":true}]}""" else if (p.startsWith("Answer these")) solve(p, mapOf("নতুন প্রশ্নটি কী নিয়ে?" to "ক")) else """{"questions":[]}""" }
        b.call("addText", buildJsonObject { put("text", "ক) প্রথম কথা\nখ) দ্বিতীয় কথা"); putJsonArray("makes") { add("mcq") } }); b.run(); assertEquals("3", b.ask("home").at("questions").s())
        assertTrue("in ${parts.size} parts", parts.size in 2..3); assertTrue(parts.all { it.length <= 5000 }); assertEquals("12", a.ask("home").at("questions").s())
        a.ask("cards", """{"ids":[${a.id(1)}]}""").at("0").let { assertEquals("false", it.at("made").s()); assertEquals("VERIFIED", it.at("status").s()); assertEquals("not from an exam", "null", it.at("seen", "0", "exam").toString()) }; assertEquals(0, a.ask("unnamed").at("exams").jsonArray.size)
        try { a.call("addText", buildJsonObject { put("text", " \n "); putJsonArray("makes") { add("mcq") } }); fail() } catch (e: Refused) { }
        try { a.call("addText", buildJsonObject { put("text", "abc"); putJsonArray("makes") { } }); fail() } catch (e: Refused) { }
        try { phone("nokey").call("addText", buildJsonObject { put("text", "abc"); putJsonArray("makes") { add("note") } }); fail() } catch (e: AiTrouble) { assertEquals(Trouble.NO_KEY, e.kind) }
    }

    @Test fun theWorkWaitsForTheInternetAndGoesOnAfterAStop() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        var gone = true; reply = { m, p -> if (gone) GONE else normal(m, p, page(listOf(river, sum), "Test Officer Exam")) }
        a.importPage(listOf(river, sum)); val ids = a.ask("plan").at("pages").jsonArray.map { it.at("id").s() }; a.ask("decide", """{"read":$ids}"""); a.ask("start")
        for (i in 1..50) { if (a.job.progress.resting) break; Thread.sleep(50) }
        assertEquals(Job.OFFLINE, a.job.progress.stage); assertTrue(a.job.progress.running && a.job.progress.resting)
        gone = false; a.job.ring(); a.job.join(); assertEquals("Finished", a.job.progress.stage); assertEquals("2", a.ask("home").at("questions").s())
        // Paused while it waits: it ends at once and is not started again by itself.
        gone = true; a.importPage(listOf(color), "c.jpg"); val c = a.ask("plan").at("pages", "0", "id").s(); a.ask("decide", """{"read":[$c]}"""); a.ask("start"); for (i in 1..50) { if (a.job.progress.resting) break; Thread.sleep(50) }
        a.ask("pause"); a.job.join(); assertEquals("Paused", a.job.progress.stage); assertFalse(a.resume()); assertNull(a.workAgain())
        // The phone stops the whole app in the middle of the work. When it opens again, the work goes on.
        a.store.set("work.on", "1"); val b = phone(); assertEquals("1", b.ask("status").at("queued").s()); b.ask("setKey", """{"provider":"openrouter","key":"k"}"""); gone = false; reply = { m, p -> normal(m, p, page(listOf(color), "Another Exam")) }
        assertNotNull(b.workAgain()); assertTrue(b.resume()); b.job.join(); assertEquals("3", b.ask("home").at("questions").s()); assertFalse("done is done", b.resume())
        // After a daily limit it goes on by itself when the new day begins.
        reply = { _, _ -> null }; b.importPage(listOf(sum.copy(q = "নতুন একটি যোগফল কত হবে এখানে?")), "d.jpg"); val d = b.ask("plan").at("pages", "0", "id").s(); b.ask("decide", """{"read":[$d]}"""); b.run()
        assertEquals("DAILY_LIMIT", b.ask("status").at("trouble").s()); val at = b.ask("status").at("again").s().toLong(); assertTrue(at > System.currentTimeMillis()); assertFalse("not before", b.resume()); assertTrue(b.workAgain()!! >= at)
        val later = phone(now = { Instant.ofEpochMilli(at + 1000) }); later.ask("setKey", """{"provider":"openrouter","key":"k"}"""); reply = { m, p -> normal(m, p, page(listOf(sum.copy(q = "নতুন একটি যোগফল কত হবে এখানে?")))) }; assertTrue(later.resume()); later.job.join(); assertEquals("4", later.ask("home").at("questions").s())
    }

    @Test fun moreCanBeAddedWhileTheWorkRuns() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        val gate = java.util.concurrent.CountDownLatch(1); reply = { m, p -> if (p.startsWith("Answer these")) { gate.await(); solveMany(p) } else page(many.filter { it.q in p }) }
        fun text(q: Q) = a.call("addText", buildJsonObject { put("text", phoneText(listOf(q))); putJsonArray("makes") { add("mcq") } })
        text(many[0]); a.ask("start"); for (i in 1..50) { if (asked.any { it.second.startsWith("Answer these") }) break; Thread.sleep(40) }
        text(many[1]); a.ask("start"); a.ask("pause"); a.ask("start"); gate.countDown(); a.job.join()
        assertEquals("Finished", a.job.progress.stage); assertEquals("2", a.ask("home").at("questions").s()); assertEquals("0", a.ask("home").at("unchecked").s()); assertEquals("2", a.ask("status").at("added").s())
    }

    @Test fun questionsAndNotesFromOnePageComeFromTwoRequests() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val f = a.photo("both")
        reply = { _, p -> when { p.startsWith("Answer these") -> solveMany(p); p.startsWith("Another AI") -> """{"checks":[{"id":1,"ok":true}]}"""; p.startsWith("The reader prepares") -> """{"questions":[{"n":null,"q":"এটি এখানে চাওয়া হয়নি?","o":["ক","খ"],"key":"ক","new":true}],"notes":[{"h":"শিরোনাম","l":["একটি [[তথ্য]]"]}]}"""; else -> page(many.take(3)) } }
        a.ask("add", """{"items":[{"file":$f}],"makes":["mcq","note"],"way":"one","exam":{"name":"Food Department SI","year":2023}}"""); a.ask("start"); a.help("w", { _, _ -> phoneText(many.take(3)) }); a.job.join()
        val read = asked.single { it.second.startsWith("These images") }; val made = asked.single { it.second.startsWith("The reader prepares") }
        assertTrue("copying is cheap: $read", "flash-lite" in read.first); assertFalse("writing needs a better one: ${made.first}", "lite" in made.first); assertTrue("\"notes\":" in made.second && "\"questions\":" !in made.second)
        assertEquals("4", a.ask("home").at("questions").s()); assertEquals("3", a.ask("folders").at("exams", "0", "count").s())
        // While the AI is at work, Review shows only what it has checked.
        a.store.db.run("UPDATE question SET checked = 0 WHERE kind = 'mcq'"); a.desk.queue(Json.parseToJsonElement("{}").jsonObject, true).let { assertEquals("3", it.at("counts", "checking").s()); assertEquals("1", it.at("counts", "all").s()) }
        assertEquals("3", a.ask("queue", """{"filter":"look"}""").at("held", "open").s())
        assertTrue(a.ask("estimate", """{"questions":10,"letters":900,"make":true}""").at("cost").s().toDouble() > a.ask("estimate", """{"questions":10,"letters":900}""").at("cost").s().toDouble())
    }

    @Test fun pagesReadTogetherComeBackTogether() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val f = a.ask("pdf", """{"sha":"p9","name":"paper.pdf","pages":8}""").at("id").s().toLong(); a.ask("pdfPart", """{"id":$f,"at":0,"data":"$b64","last":true}""")
        reply = { _, p -> if (p.startsWith("Answer these")) solveMany(p) else if ("wants only a part" in p) page(many.filter { it.q in p && it.n <= 2 }).dropLast(1) + ""","left":[{"n":"3-4","why":"other numbers"}]}""" else page(many.filter { it.q in p }) }
        a.ask("add", """{"items":[{"file":$f,"pages":[1,2,3,4]}],"makes":["mcq"],"way":"one","exam":{"name":"44th BCS","year":2022},"high":2}"""); a.ask("start")
        var n = 0; while (true) { val t = a.ask("todoNext", """{"who":"w"}"""); if (t !is JsonObject) break; val no = t.at("no").s().toInt(); a.call("page", buildJsonObject { listOf("batch", "file", "no").forEach { put(it, t.at(it)) }; put("todo", t.at("id")); put("part", 0); put("mode", "text"); put("whole", true); put("text", phoneText(listOf(many[no - 1]))); putJsonArray("images") { add(b64) } }); if (++n == 4) a.job.let { } ; a.ask("todoDone", """{"id":${t.at("id").s()}}""") }
        a.job.join(); assertEquals("2", a.ask("home").at("questions").s())
        val out = a.ask("omitted").jsonArray; val ids = out.map { it.at("id").s() }; a.ask("bringBack", """{"ids":$ids}"""); a.run()
        assertEquals("4", a.ask("home").at("questions").s()); assertEquals("0", a.ask("status").at("omitted").s()); assertEquals(1, a.ask("folders").at("exams").jsonArray.size)
        assertEquals("44th BCS", a.ask("pdfInfo", """{"id":$f}""").at("last", "exam", "name").s())
    }

    @Test fun aStartDuringTheLastStepGetsARoundOfItsOwn() {
        // The phone is told about the end of one round before it hears of the next one.
        val db = JdbcDb(File(dir, "x.db"), File(dir, "y.db")); Schema.prepare(db); val store = Store(db) { Instant.now() }; val calls = java.util.Collections.synchronizedList(mutableListOf<String>()); val gate = java.util.concurrent.CountDownLatch(1)
        lateinit var job: Job; val files = Folder(File(dir, "f")); val ai = Ai(db, PlainKeys(), { Instant.now() }, emptyMap(), false); job = Job(store, ai, files); val papers = Papers(store, files); job.prep = Prep(store, files, files, papers, Planner(store, ai), { true }, { })
        val end = { calls += "end"; if (calls.size == 2) gate.await() }
        job.start({ calls += "begin" }, end); for (i in 1..100) { if (calls.size == 2) break; Thread.sleep(10) }
        job.start({ calls += "never" }, { calls += "never" }); assertTrue("the screen sees at once that it runs", job.progress.running); gate.countDown(); job.join()
        assertEquals(listOf("begin", "end", "begin", "end"), calls); assertFalse(job.progress.running)
    }

    @Test fun aTopicsQuestionsBecomeNotesOnce() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val db = a.store.db
        fun q(n: Int, subject: String = "bangladesh", topic: String = "মুক্তিযুদ্ধ") = db.run("INSERT INTO question(id, kind, text, options, answer, status, explanation, source, subject, topic, checked, review, reviewed, created) VALUES(?, 'mcq', ?, ?, 0, 'VERIFIED', 'কারণ $n', 'printed', ?, ?, 1, 1, 1, 0)", n, "$n নম্বর সেক্টরের তথ্যটি কোথায় লেখা আছে সেই প্রশ্ন", listOf("উত্তর $n", "খ", "গ", "ঘ").packed(), subject, topic)
        for (n in 1..12) q(n); for (n in 21..24) q(n, "math", "সুদকষা"); fun topic() = a.ask("topic", """{"subject":"bangladesh","topic":"মুক্তিযুদ্ধ"}""")
        assertEquals("12", topic().at("loose").s()); assertEquals("12", topic().at("all").s()); assertEquals(0, topic().at("note").jsonArray.size)
        val seen = mutableListOf<String>(); var no = 0
        reply = { _, p -> seen += p; if (p.startsWith("Another AI")) """{"checks":[{"id":1,"ok":true,"s":"world","t":1,"v":false},{"id":2,"ok":true,"s":"world","t":1,"v":false}]}""" else if ("rules, formulas" in p) """{"notes":[{"h":"সরল সুদ","l":["সুদ = [[আসল × হার × সময় / ১০০]]"]}]}""" else """{"notes":[{"h":"সেক্টর ${++no}","l":["${many[no].q} [[$no]]"]}]}""" }
        assertEquals("12", a.ask("topicNote", """{"subject":"bangladesh","topic":"মুক্তিযুদ্ধ"}""").at("questions").s()); assertEquals("they are taken as soon as it is asked for", "0", topic().at("loose").s()); a.run()
        assertTrue(seen[0], "exam questions about “মুক্তিযুদ্ধ”" in seen[0] && "উত্তর: উত্তর 7" in seen[0] && "ব্যাখ্যা: কারণ 7" in seen[0]); assertTrue("the second AI sees the questions", "=== SOURCE 1 ===" in seen[1])
        val card = a.ask("queue", """{"kind":"note"}""").at("ids").let { a.ask("cards", """{"ids":$it}""") }.jsonArray.single(); assertEquals("the topic stays, whatever an AI says", "মুক্তিযুদ্ধ", card.at("topic").s()); assertEquals("bangladesh", card.at("subject").s()); assertEquals("true", card.at("facts").s()); assertEquals("null", card.at("why").toString())
        assertEquals("1", topic().at("waiting").s()); a.ask("approve", """{"id":${card.at("id").s()}}"""); topic().let { assertEquals("0", it.at("waiting").s()); assertEquals(1, it.at("note").jsonArray.size); assertEquals("13", it.at("all").s()) }
        try { a.ask("topicNote", """{"subject":"bangladesh","topic":"মুক্তিযুদ্ধ"}"""); fail() } catch (e: Refused) { }
        // New questions make a new note, without the old ones. One that is a note already is not taken again.
        assertTrue("had" in a.ask("noteFrom", """{"id":3}""").jsonObject); for (n in 13..17) q(n); a.ask("noteFrom", """{"id":17}"""); assertEquals("4", topic().at("loose").s()); a.ask("topicNote", """{"subject":"bangladesh","topic":"মুক্তিযুদ্ধ"}"""); seen.clear(); a.run()
        assertTrue(seen.none { "13 নম্বর" in it && "\n1 নম্বর" in it }); val two = a.ask("queue", """{"kind":"note"}""").at("ids").jsonArray; assertEquals(2, two.size)
        // A rejected note gives its questions back.
        a.ask("reject", """{"ids":$two}"""); assertEquals("5", topic().at("loose").s())
        // For calculations it is the way that counts, and it is checked without the questions.
        seen.clear(); a.ask("topicNote", """{"subject":"math","topic":"সুদকষা"}"""); a.run(); assertTrue("rules, formulas" in seen[0]); assertFalse("=== SOURCE" in seen[1]); assertEquals("1", a.ask("queue", """{"kind":"note"}""").at("counts", "ready").s())
        val b = phone("b"); b.keeper.offer(a.keeper.fresh().second); b.ask("restore"); assertEquals("a backup remembers which questions were used", topic().toString(), b.ask("topic", """{"subject":"bangladesh","topic":"মুক্তিযুদ্ধ"}""").toString())
    }

    @Test fun sameTypeWithNewNumbers() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val db = a.store.db
        fun q(n: Int, subject: String) = db.run("INSERT INTO question(id, kind, text, options, answer, status, subject, topic, checked, review, reviewed, created) VALUES(?, 'mcq', '১২০০ টাকার ৫% হারে ৩ বছরের সুদ কত?', ?, 1, 'VERIFIED', ?, 'সুদকষা', 1, 1, 1, 0)", n, listOf("১৬০", "১৮০", "২০০", "২২০").packed(), subject)
        q(1, "math"); q(2, "world"); try { a.ask("similar", """{"id":2}"""); fail() } catch (e: Refused) { }
        fun item(q: String, o: String, key: String, sum: String?) = """{"q":"$q","o":[$o],"a":"$key","steps":["ধাপ ১","ধাপ ২"],"sum":${sum?.let { "\"$it\"" }}}"""
        val good = item("২০০০ টাকার ৪% হারে ২ বছরের সুদ কত?", "\"১৪০\",\"১৬০\",\"১৮০\",\"২০০\"", "খ", "2000*4*2/100"); val wrong = item("১০০০ টাকার ৩% হারে ২ বছরের সুদ কত?", "\"৫০\",\"৬০\",\"৭০\",\"৮০\"", "ক", "1000*3*2/100"); val doubted = item("কত দিনে কাজ শেষ হবে?", "\"৪\",\"৫\",\"৬\",\"৭\"", "ক", null)
        var solver: (String) -> String? = { p -> solve(p, mapOf("২০০০ টাকার ৪% হারে ২ বছরের সুদ কত?" to "খ", "কত দিনে কাজ শেষ হবে?" to "গ")) }; var made = "{\"items\":[$good,$wrong,$doubted]}"
        reply = { _, p -> if (p.startsWith("Answer these")) solver(p) else if ("exactly the same type" in p) { assertTrue(p, "Right answer: খ) ১৮০" in p); made } else "{}" }
        val list = a.ask("similar", """{"id":1}""").jsonArray; assertEquals("the wrong sum and the doubted one are left out", listOf("২০০০ টাকার ৪% হারে ২ বছরের সুদ কত?"), list.map { it.at("text").s() }); assertEquals("1", list[0].at("right").s()); assertEquals("ধাপ ১\nধাপ ২", list[0].at("explanation").s())
        assertFalse("the second AI is not told the answer", asked.any { it.second.startsWith("Answer these") && "১০০০" in it.second })
        // Without a second opinion only what the app has calculated itself is shown.
        solver = { null }; assertEquals(1, a.ask("similar", """{"id":1}""").jsonArray.size); made = "{\"items\":[$doubted]}"; try { a.ask("similar", """{"id":1}"""); fail() } catch (e: Refused) { assertTrue(e.message!!, "good question" in e.message!!) }
        // Keeping one puts it into the bank at once, but only once.
        val keep = """{"id":1,"text":"২০০০ টাকার ৪% হারে ২ বছরের সুদ কত?","options":["১৪০","১৬০","১৮০","২০০"],"right":1,"explanation":"ধাপ"}"""; val k = a.ask("keepSimilar", keep); assertEquals("false", k.at("had").s()); assertEquals(k.at("id").s(), a.ask("keepSimilar", keep).let { assertEquals("true", it.at("had").s()); it.at("id").s() })
        a.ask("answer", """{"id":${k.at("id").s()},"chosen":1,"ms":5000}"""); a.ask("cards", """{"ids":[${k.at("id").s()}]}""").at("0").let { assertEquals("true", it.at("made").s()); assertEquals("সুদকষা", it.at("topic").s()); assertEquals("1", it.at("review").s()); assertEquals("1", it.at("card", "reps").s()); assertEquals("ai", it.at("source").s()) }
        assertEquals("0", a.ask("waiting").s()); val b = phone("b"); b.keeper.offer(a.keeper.fresh().second); b.ask("restore"); assertEquals("3", b.ask("home").at("questions").s())
    }

    @Test fun questionsFindTheirTopicAndWordsBecomeCards() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val db = a.store.db
        fun q(n: Int, topic: String?, review: Int = 1) = db.run("INSERT INTO question(id, kind, text, options, answer, status, subject, topic, checked, review, reviewed, created, changes, mine) VALUES(?, 'mcq', ?, ?, 0, 'VERIFIED', 'english', ?, 1, ?, 1, 0, 0, 1)", n, "Question number $n about a word", listOf("yes $n", "b", "c", "d").packed(), topic, review)
        for (n in 1..5) q(n, null); q(6, null, 0); for (n in 11..14) q(n, "Vocabulary")
        reply = { _, p -> if (p.startsWith("These questions from")) { assertTrue(p, "7 Vocabulary" in p && "Question number 5" in p && "Question number 6" !in p); """{"files":[{"id":1,"t":3},{"id":2,"t":7},{"id":3,"t":0},{"id":4,"t":99},{"id":5,"t":7}]}""" }
            else if (p.startsWith("Another AI")) """{"checks":[{"id":1,"ok":true,"s":"bangla","t":1,"v":false}]}""" else { assertTrue(p, "\"words\": words and phrases" in p && "yes 11" in p && "\"notes\"" !in p); """{"words":[{"w":"Abandon","m":"পরিত্যাগ করা; to leave","s":["desert"],"a":["keep"],"e":"They abandon the ship."}]}""" } }
        a.ask("topicSort", """{"subject":"english"}"""); a.job.join(); assertEquals(listOf("Preposition", "Vocabulary", null, null, "Vocabulary"), (1..5).map { a.store.question(it.toLong())!!.topic }); val before = asked.size; a.run(); assertEquals("asked for once", before, asked.size)
        val t = a.ask("topic", """{"subject":"english","topic":"Vocabulary"}"""); assertEquals("word", t.at("makes").s()); assertEquals("6", t.at("loose").s()); a.ask("topicNote", """{"subject":"english","topic":"Vocabulary"}"""); assertEquals("1", a.ask("topic", """{"subject":"english","topic":"Vocabulary"}""").at("making").s()); a.run()
        val w = a.ask("queue", """{"kind":"word"}""").at("ids").let { a.ask("cards", """{"ids":$it}""") }.jsonArray.single(); assertEquals("Vocabulary", w.at("topic").s()); assertEquals("english", w.at("subject").s()); a.ask("approve", """{"id":${w.at("id").s()}}""")
        a.ask("topic", """{"subject":"english","topic":"Vocabulary"}""").let { assertEquals("0", it.at("loose").s()); assertEquals("0", it.at("making").s()); assertEquals("Abandon", it.at("word", "0", "text").s()); assertEquals("7", it.at("all").s()) }
        // Another AI that explains the topic is told what the person got wrong.
        a.ask("answer", """{"id":11,"chosen":2,"ms":1}"""); assertEquals("Question number 11 about a word → yes 11", a.ask("topic", """{"subject":"english","topic":"Vocabulary"}""").at("missed", "0").s())
    }

    @Test fun aWrittenPaperGetsAnswersAndIsPractisedOnPaper() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val head = "নিচের বাক্যটি শুদ্ধ করে আবার লিখুন এবং ভুলের কারণটি এক বাক্যে বলুন। "
        fun w(n: Int, q: String, form: String, m: Int?) = """{"n":$n,"q":"$q","o":[],"key":null,"x":null,"pic":false,"written":true,"form":"$form","m":$m}"""
        val paper = listOf(w(1, "$head(ক) সে আরোগ্য হয়েছে।", "short", 2), w(1, "$head(খ) আমার কথাই প্রমাণ হলো।", "short", 2), w(2, "ইংরেজিতে অনুবাদ করুন: সূর্য পূর্ব দিকে ওঠে।", "translate", 5), w(3, "বাংলাদেশের নদী নিয়ে একটি রচনা লিখুন।", "long", 20), w(4, "এই প্রশ্নের একটি অংশ নেই", "short", null))
        reply = { _, p -> when {
            "listed below" in p -> "{}"
            p.startsWith("File these") -> """{"files":[{"id":1,"s":"bangla","t":0,"v":false}]}"""
            "These are questions of written exams" in p -> { assertTrue(p, "[translate, 5 marks]" in p || "[long, 20 marks]" in p); """{"answers":[{"id":1,"p":["আরোগ্য লাভ করেছে"],"x":"সে আরোগ্য লাভ করেছে।"},{"id":2,"p":["প্রমাণিত হলো"],"x":"আমার কথাই প্রমাণিত হলো।"},{"id":3,"p":["sun = সূর্য","rises = ওঠে"],"x":"The sun rises in the east."}]}""".let { r -> if ("[long, 20 marks]" in p) """{"answers":[{"id":1,"p":["এক","দুই","তিন","চার"],"x":"রচনার নমুনা"}]}""" else r } }
            p.startsWith("Another AI") -> { assertTrue(p, "Answer: " in p); buildJsonObject { putJsonArray("checks") { Regex("(?m)^(\\d+)\\. (.+)$").findAll(p.substringAfter("\"v\":false}]}")).forEach { m -> addJsonObject { put("id", m.groupValues[1].toInt()); put("ok", "প্রমাণ" !in m.groupValues[2]); put("problem", if ("প্রমাণ" in m.groupValues[2]) "কারণটি নেই।" else null); put("s", "bangla"); put("t", 9); put("v", false) } } } }.toString() }
            else -> """{"exam":null,"questions":[${paper.joinToString(",")}]}""" } }
        fun photo(sha: String): Long { val f = a.ask("file", """{"sha":"$sha","name":"w.jpg","kind":"image","pages":1}""").s().toLong(); a.ask("pdfPart", """{"id":$f,"at":0,"data":"$b64","last":true}"""); return f }
        fun add(f: Long, text: String) { a.ask("add", """{"items":[{"file":$f}],"makes":["written"],"way":"one","exam":{"name":"Bank Officer Written","year":2024}}"""); a.ask("start"); while (true) { val t = a.ask("todoNext", """{"who":"w"}"""); if (t !is JsonObject || "busy" in t) break; a.call("page", buildJsonObject { listOf("batch", "file", "no").forEach { put(it, t.at(it)) }; put("todo", t.at("id")); put("part", 0); put("mode", "image"); put("whole", false); put("text", text); putJsonArray("images") { add(b64) } }); a.ask("todoDone", """{"id":${t.at("id").s()}}""") }; a.job.join() }
        add(photo("w1"), "প্রথম ছবি")
        val cards = a.ask("queue", """{"kind":"written"}""").at("ids").let { a.ask("cards", """{"ids":$it}""") }.jsonArray; assertEquals("both parts of question 1 are kept: " + cards.map { it.at("text").s().takeLast(24) }, 5, cards.size)
        fun card(t: String) = cards.first { t in it.at("text").s() }
        card("(ক)").let { assertEquals("সে আরোগ্য লাভ করেছে।", it.at("explanation").s()); assertEquals("ai", it.at("source").s()); assertEquals("VERIFIED", it.at("status").s()); assertEquals("2", it.at("marks").s()); assertEquals("short", it.at("form").s()) }
        assertEquals("problem", card("(খ)").at("why").s()); assertEquals("the AI left it out, so the person decides", "written", card("একটি অংশ নেই").at("why").s()); assertEquals("long", card("রচনা").at("form").s()); assertEquals(4, card("রচনা").at("options").jsonArray.size)
        val before = asked.size; a.run(); assertEquals("nothing is asked for twice", before, asked.size)
        // The same paper photographed again brings nothing new.
        add(photo("w2"), "আরেকটি ছবি"); assertEquals("5", a.ask("home").at("questions").s())
        // Approving with another kind and other marks, and undoing it.
        val long = card("রচনা").at("id").s(); a.ask("approve", """{"id":$long,"form":"translate","marks":25}""").let { u -> a.ask("cards", """{"ids":[$long]}""").at("0").let { assertEquals("translate", it.at("form").s()); assertEquals("25", it.at("printedMarks").s()) }; a.ask("undo", """{"token":${u.at("undo").s()}}""") }; a.ask("cards", """{"ids":[$long]}""").at("0").let { assertEquals("long", it.at("form").s()); assertEquals("20", it.at("printedMarks").s()) }
        cards.forEach { a.ask("approve", """{"id":${it.at("id").s()}}""") }; val o = a.ask("written"); assertEquals("3", o.at("forms", "short").s()); assertEquals("1", o.at("bare").s()); assertEquals("Bank Officer Written, 2024", o.at("papers", "0", "title").s()); assertEquals("5", o.at("papers", "0", "count").s()); assertEquals("34", o.at("papers", "0", "marks").s())
        assertEquals("long answers do not come between the daily questions", 2, a.ask("session", """{"kind":"today"}""").jsonArray.size); assertEquals("0", a.ask("testChoices").at("all").s())
        // Practice: most points there means known. It comes back like everything else.
        assertEquals(long, a.ask("writtenNext", """{"form":"long"}""").s()); a.ask("answer", """{"id":$long,"chosen":75,"ms":900000}"""); a.ask("cards", """{"ids":[$long]}""").at("0").let { assertEquals("75", it.at("percent").s()); assertEquals("0", it.at("card", "lapses").s()) }; assertEquals("null", a.ask("writtenNext", """{"form":"long"}""").toString())
        // The one without an answer goes back to the AI when the person wants that.
        a.ask("writtenAnswers"); a.job.join(); assertEquals("1", a.ask("waiting").s()); assertEquals("0", a.ask("written").at("bare").s())
        // A whole paper with time, marked with the ticked points.
        val t = a.ask("paper", """{"from":"${o.at("papers", "0", "id").s()}"}"""); assertEquals("written", t.at("kind").s()); assertEquals(4, t.at("items").jsonArray.size); assertEquals("34", t.at("minutes").s()); val id = t.at("id").s()
        t.at("items").jsonArray.forEachIndexed { i, x -> if (i != 1) a.ask("testMark", """{"id":$id,"position":${x.at("position").s()},"chosen":50}""") }; assertEquals("50", a.ask("testOpen", """{"id":$id}""").at("items", "0", "chosen").s()); val r = a.ask("testFinish", """{"id":$id}"""); assertEquals("13.5", r.at("score", "marks").s()); assertEquals("29", r.at("score", "full").s()); assertEquals("3", r.at("score", "marked").s())
        a.ask("written").let { assertEquals("13.5", it.at("past", "0", "marks").s()); assertEquals("null", it.at("open").toString()) }; try { a.ask("paper", """{"from":"mixed","forms":{"sum":0}}"""); fail() } catch (e: Refused) { }
        assertEquals("all were done today, but a paper takes them again", "null", a.ask("writtenNext", """{"form":"long"}""").toString()); a.ask("paper", """{"from":"mixed","forms":{"long":3},"minutes":9}""").let { assertEquals(1, it.at("items").jsonArray.size); assertEquals("9", it.at("minutes").s()); a.ask("testDrop", """{"id":${it.at("id").s()}}""") }
        // Long answers are no lines to read through, so neither the list of the last days nor its number has them.
        assertEquals(a.ask("week").at("days").jsonArray.sumOf { it.at("items").jsonArray.size }.toString(), a.ask("today").at("lately").s()); assertEquals("one is in Review again", "4", a.ask("today").at("written").s())
        a.store.db.run("UPDATE question SET subject = 'bangla', topic = 'রচনা ও ভাবসম্প্রসারণ' WHERE id = $long"); a.ask("topic", """{"subject":"bangla","topic":"রচনা ও ভাবসম্প্রসারণ"}""").let { assertEquals(long, it.at("written", "0", "id").s()); assertEquals("long", it.at("written", "0", "form").s()); assertEquals("50", it.at("written", "0", "percent").s()); assertEquals("a long answer is no card to learn", "0", it.at("all").s()) }
        fun cost(more: String) = a.ask("estimate", """{"questions":10,"images":1$more}""").at("cost").s().toDouble()
        assertTrue("model answers cost more than a check", cost(""","write":true""") > cost("") && cost(""","write":true""") < 0.1)
        val b = phone("b"); b.keeper.offer(a.keeper.fresh().second); b.ask("restore"); assertEquals(a.ask("written").toString(), b.ask("written").toString()); b.keeper.offer(a.keeper.fresh().second); b.ask("restore", """{"merge":true}"""); assertEquals(a.ask("home").at("questions").s(), b.ask("home").at("questions").s())
    }

    @Test fun aQuestionAloneBecomesANoteAWordAndAnAnswer() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val q = "মুজিবনগর সরকার সম্পর্কে লিখুন।"
        reply = { _, p -> when {
            p.startsWith("The reader prepares") -> """{"written":[{"n":null,"q":"$q","form":"short","m":null,"p":[],"x":null,"tip":null,"new":false}],"notes":[{"h":"মুজিবনগর সরকার","l":[],"plus":["গঠিত হয় [[১০ এপ্রিল ১৯৭১]]","শপথ নেয় [[১৭ এপ্রিল ১৯৭১]]","রাজধানী ছিল [[ঢাকা]]"],"tip":"১০-এ গঠন, ১৭-তে শপথ।","doubt":null}],"words":[{"w":"শপথ","m":"প্রতিজ্ঞা","s":null,"a":null,"e":null,"tip":"ভুল সূত্র"}]}"""
            p.startsWith("These are questions of written exams") -> { assertTrue(p, "[short] $q" in p); assertFalse("nothing was printed", "Printed answer" in p); """{"answers":[{"id":1,"p":["গঠন: ১০ এপ্রিল ১৯৭১","শপথ: ১৭ এপ্রিল ১৯৭১"],"x":"মুজিবনগর সরকার গঠিত হয় ১০ এপ্রিল ১৯৭১।","tip":"১০ আর ১৭"}]}""" }
            p.startsWith("Another AI made") -> { assertTrue(p, "+3 রাজধানী ছিল ঢাকা" in p && "Tip: ১০-এ গঠন, ১৭-তে শপথ।" in p && "=== SOURCE 1 ===" in p); buildJsonObject { putJsonArray("checks") { Regex("(?m)^(\\d+)\\. (.+)$").findAll(p.substringAfter("=== CARDS ===")).forEach { m -> addJsonObject { put("id", m.groupValues[1].toInt()); put("ok", true); put("problem", JsonNull); putJsonArray("drop") { if (m.groupValues[2] == "মুজিবনগর সরকার") add("+3") else if (m.groupValues[2] == "শপথ") add("tip") }; put("s", "bangladesh"); put("t", 3); put("v", false) } } } }.toString() }
            else -> "{}" } }
        a.call("addText", buildJsonObject { put("text", q); putJsonArray("makes") { add("written"); add("note"); add("word") } }); a.run(); assertNull(a.job.progress.message)
        // The best AI writes, and another one checks.
        for (start in listOf("The reader prepares", "These are questions of written exams")) assertTrue(asked.single { it.second.startsWith(start) }.first.endsWith("gemini-3.8-flash")); assertFalse("gemini-3.8-flash" in asked.single { it.second.startsWith("Another AI made") }.first)
        val ready = a.ask("queue", """{"filter":"ready"}""").at("ids").jsonArray; assertEquals(3, ready.size); fun cards() = a.ask("cards", """{"ids":$ready}""").jsonArray.associateBy { it.at("kind").s() }
        cards().getValue("note").let { n -> assertEquals(listOf("গঠিত হয় [[১০ এপ্রিল ১৯৭১]]", "শপথ নেয় [[১৭ এপ্রিল ১৯৭১]]"), n.at("options").jsonArray.map { it.s() }); assertEquals(listOf("0", "1"), n.at("added").jsonArray.map { it.s() }); assertEquals("১০-এ গঠন, ১৭-তে শপথ।", n.at("tip").s()) }
        assertEquals("null", cards().getValue("word").at("tip").toString()); cards().getValue("written").let { w -> assertEquals("১০ আর ১৭", w.at("tip").s()); assertEquals("মুজিবনগর সরকার গঠিত হয় ১০ এপ্রিল ১৯৭১।", w.at("explanation").s()); assertEquals("null", w.at("old").toString()) }
        // Approved, nothing is marked any more. Taken back, it is.
        val u = a.ask("approveMany", """{"ids":$ready}"""); assertEquals(0, cards().getValue("note").at("added").jsonArray.size); a.ask("undo", """{"token":${u.at("undo").s()}}"""); assertEquals(2, cards().getValue("note").at("added").jsonArray.size)
        val note = cards().getValue("note").at("id").s(); a.ask("approve", """{"id":$note}""").let { assertEquals("approving is no writing", "A second AI found nothing wrong.", cards().getValue("note").at("note").s()) }; assertEquals(0, cards().getValue("note").at("added").jsonArray.size)
        a.ask("approve", """{"id":$note,"tip":"আমার নিজের সূত্র"}"""); a.ask("approveMany", """{"ids":$ready}""")
        a.ask("session", """{"kind":"note"}""").at("0").let { assertEquals("আমার নিজের সূত্র", it.at("tip").s()); assertEquals("গঠিত হয় [[১০ এপ্রিল ১৯৭১]]", it.at("options", "0").s()) }; assertEquals("আমার নিজের সূত্র", a.ask("topic", """{"subject":"bangladesh","topic":"${cards().getValue("note").at("topic").s()}"}""").at("note", "0", "tip").s())
        val b = phone("b"); b.keeper.offer(a.keeper.fresh().second); b.ask("restore"); assertEquals(a.ask("cards", """{"ids":$ready}""").toString(), b.ask("cards", """{"ids":$ready}""").toString())
        // Nothing of it can be confirmed: the person decides.
        reply = { _, p -> if (p.startsWith("Another AI made")) """{"checks":[{"id":1,"ok":true,"problem":null,"drop":["+1"]}]}""" else """{"notes":[{"h":"আরেকটি","l":[],"plus":["একটি তথ্য"],"tip":null}]}""" }
        a.call("addText", buildJsonObject { put("text", "আরেকটি প্রশ্ন কী?"); putJsonArray("makes") { add("note") } }); a.run(); a.ask("cards", """{"ids":${a.ask("queue", """{"kind":"note"}""").at("ids")}}""").at("0").let { assertEquals("problem", it.at("why").s()); assertEquals("একটি তথ্য", it.at("options", "0").s()); assertTrue("could not confirm" in it.at("note").s()) }
    }

    @Test fun whatIsPrintedIsTheBaseOfAWrittenAnswerAndAHintIsNone() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        fun w(n: Int, q: String, x: String) = """{"n":$n,"q":"$q","o":[],"key":null,"x":"$x","pic":false,"written":true,"form":"short","m":5}"""
        val paper = listOf(w(1, "১। প্রথম প্রশ্নটির উত্তর লিখুন। Answer it page 334", "Answer it page 334"), w(2, "দ্বিতীয় প্রশ্নটির উত্তর লিখুন।", "ছাপা উত্তর দুই"), w(3, "তৃতীয় প্রশ্নটির উত্তর লিখুন।", "ছাপা উত্তর তিন"))
        // The second reading of the second question differs, and nobody but the person can tell which one is right. It gets its answer all the same.
        reply = { _, p -> when {
            "listed below" in p -> """{"questions":[${(paper.take(1) + paper[1].replace("প্রশ্নটির", "প্রশ্নটীর") + paper[2]).joinToString(",")}]}"""
            p.startsWith("These are questions of written exams") -> { assertTrue(p, "[short, 5 marks] প্রথম প্রশ্নটির উত্তর লিখুন।\n\n" in p && "Printed answer: ছাপা উত্তর দুই" in p && "334\n" !in p); """{"answers":[{"id":1,"p":["এক"],"x":"নতুন উত্তর এক","tip":null},{"id":2,"p":["দুই"],"x":"নতুন উত্তর দুই","wrong":null},{"id":3,"p":["তিন"],"x":"নতুন উত্তর তিন","wrong":"সালটি ভুল।"}]}""" }
            p.startsWith("Another AI") -> """{"checks":[{"id":1,"ok":true},{"id":2,"ok":true},{"id":3,"ok":true}]}"""
            else -> """{"exam":null,"questions":[${paper.joinToString(",")}]}""" } }
        fun take(sha: String) { val f = a.ask("file", """{"sha":"$sha","name":"w.jpg","kind":"image","pages":1}""").s().toLong(); a.ask("pdfPart", """{"id":$f,"at":0,"data":"$b64","last":true}"""); a.ask("add", """{"items":[{"file":$f}],"makes":["written"],"way":"one","exam":{"name":"Bank Officer Written","year":2024}}"""); a.ask("start"); while (true) { val t = a.ask("todoNext", """{"who":"w"}"""); if (t !is JsonObject || "busy" in t) break; a.call("page", buildJsonObject { listOf("batch", "file", "no").forEach { put(it, t.at(it)) }; put("todo", t.at("id")); put("part", 0); put("mode", "image"); put("whole", false); put("text", sha); putJsonArray("images") { add(b64) } }); a.ask("todoDone", """{"id":${t.at("id").s()}}""") }; a.job.join() }
        take("w1"); fun card(t: String) = a.ask("cards", """{"ids":[${a.store.db.query("SELECT id FROM question WHERE text LIKE '$t%'") { it.long(0) }.single()}]}""").at("0")
        card("প্রথম").let { assertEquals("প্রথম প্রশ্নটির উত্তর লিখুন।", it.at("text").s()); assertEquals("নতুন উত্তর এক", it.at("explanation").s()); assertEquals("null", it.at("old").toString()); assertEquals("null", it.at("why").toString()) }
        card("দ্বিতীয়").let { assertEquals("নতুন উত্তর দুই", it.at("explanation").s()); assertEquals("ছাপা উত্তর দুই", it.at("old").s()); assertEquals("ai", it.at("source").s()); assertEquals("differ", it.at("why").s()); assertEquals("দ্বিতীয় প্রশ্নটীর উত্তর লিখুন।", it.at("other", "text").s()) }; card("তৃতীয়").let { assertEquals("problem", it.at("why").s()); assertEquals("The AI that wrote this doubts the source: সালটি ভুল।", it.at("note").s()) }
        a.ask("approve", """{"id":${card("দ্বিতীয়").at("id").s()}}"""); assertFalse("other" in card("দ্বিতীয়").jsonObject)
        // The same paper once more does not put the printed answer back.
        asked.clear(); take("w2"); assertEquals("নতুন উত্তর দুই", card("দ্বিতীয়").at("explanation").s()); assertTrue(asked.none { it.second.startsWith("These are questions of written") }); assertEquals("3", a.ask("home").at("questions").s())
    }

    @Test fun theAiWritesItBetterWhenThePersonWants() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}""")
        reply = { _, p -> when { p.startsWith("Another AI") -> """{"checks":[{"id":1,"ok":true,"s":"bangladesh","t":1,"v":false},{"id":2,"ok":true,"s":"bangladesh","t":1,"v":false}]}"""; p.startsWith("These are questions") -> """{"answers":[{"id":1,"p":["ক"],"x":"প্রথম উত্তর"}]}"""; else -> """{"written":[{"q":"একটি প্রশ্ন লিখুন।","new":false}],"notes":[{"h":"একটি নোট","l":["শুধু [[নকল]] করা"]}]}""" } }
        a.call("addText", buildJsonObject { put("text", "একটি লেখা"); putJsonArray("makes") { add("written"); add("note") } }); a.run(); val ids = a.ask("queue").at("ids").jsonArray; a.ask("approveMany", """{"ids":$ids}"""); assertEquals("0", a.ask("waiting").s())
        fun card(kind: String) = a.ask("cards", """{"ids":$ids}""").jsonArray.first { it.at("kind").s() == kind }
        val note = card("note").at("id").s(); val paper = card("written").at("id").s(); a.ask("answer", """{"id":$note,"chosen":1,"ms":3000}""")
        // No free requests today: what was there stays, and the work goes on tomorrow.
        reply = { _, _ -> null }; a.ask("improve", """{"ids":[$note,$paper]}"""); a.job.join(); assertEquals("DAILY_LIMIT", a.ask("status").at("trouble").s()); assertEquals("2", a.ask("waiting").s()); assertEquals("শুধু [[নকল]] করা", card("note").at("options", "0").s()); assertEquals("প্রথম উত্তর", card("written").at("explanation").s()); assertEquals("open", card("note").at("why").s())
        reply = { _, p -> when { p.startsWith("Another AI") -> """{"checks":[{"id":1,"ok":true,"s":"bangladesh","t":1,"v":false},{"id":2,"ok":true,"s":"bangladesh","t":1,"v":false}]}"""
            p.startsWith("These are questions") -> { assertTrue(p, "wants a better one, easier to understand and to remember: প্রথম উত্তর" in p); """{"answers":[{"id":1,"p":["খ"],"x":"ভালো উত্তর","tip":"সূত্র"}]}""" }
            else -> { assertTrue(p, "clearly better" in p && p.endsWith("একটি নোট\nশুধু নকল করা")); """{"notes":[{"h":"একটি নোট","l":["সহজ [[কথা]]"],"plus":["আরেকটি [[তথ্য]]"],"tip":"মনে রাখুন"}]}""" } } }
        a.run(); assertNull(a.job.progress.message); card("note").let { n -> assertEquals(listOf("সহজ [[কথা]]", "আরেকটি [[তথ্য]]"), n.at("options").jsonArray.map { it.s() }); assertEquals("মনে রাখুন", n.at("tip").s()); assertEquals("null", n.at("why").toString()); assertEquals("what was learned stays", "1", n.at("card", "reps").s()) }
        card("written").let { assertEquals("ভালো উত্তর", it.at("explanation").s()); assertEquals("সূত্র", it.at("tip").s()); assertEquals("null", it.at("old").toString()) }; val before = asked.size; a.run(); assertEquals(before, asked.size)
        // Approving instead of waiting takes the wish back.
        reply = { _, _ -> null }; a.ask("improve", """{"ids":[$note]}"""); a.job.join(); a.ask("approve", """{"id":$note}"""); reply = { _, p -> if (p.startsWith("Another AI")) """{"checks":[{"id":1,"ok":true,"s":"bangladesh","t":1,"v":false}]}""" else fail(p).let { "" } }; a.run(); assertEquals("সহজ [[কথা]]", card("note").at("options", "0").s())
        try { phone("nokey").ask("improve", """{"ids":[1]}"""); fail() } catch (e: AiTrouble) { assertEquals(Trouble.NO_KEY, e.kind) }
    }

    @Test fun theNumberOfTheBookMakesNoSecondReading() {
        val a = phone(); a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); val x = sum.copy(n = 107, q = "রহিমের বয়স কত বছর ছিল সেদিন?")
        // The phone has read something else, so a second AI looks at it. It copies the number too.
        reply = { m, p -> if (p.startsWith("These images")) page(listOf(if (m.contains("gemini")) x else x.copy(n = 1, q = "১০৭। " + x.q))) else solve(p, right + (x.q to "গ")) }
        a.importPage(listOf(color), "b.jpg"); a.readAll(); a.ask("cards", """{"ids":[${a.id(1)}]}""").at("0").let { assertEquals(x.q, it.at("text").s()); assertFalse("other" in it.jsonObject); assertEquals("null", it.at("why").toString()) }
        // Read again from its own picture, the number is no difference either.
        reply = { _, p -> if (p.startsWith("Each of these")) page(listOf(x.copy(n = 1, q = "107. " + x.q, key = null))) else solve(p, right + (x.q to "গ")) }
        a.ask("crop", """{"id":${a.id(1)},"data":"$b64"}"""); a.ask("recheck", """{"ids":[${a.id(1)}],"answers":false,"reading":true}"""); a.run(); assertEquals("Read again from the picture: the same text.", a.ask("cards", """{"ids":[${a.id(1)}]}""").at("0", "note").s())
    }

    @Test fun questionsFromVersionFiveAreCleanedOnce() {
        val a = phone("five"); val db = a.store.db; fun put(id: Int, kind: String, text: String, options: List<String>, doubt: String?, why: String?, review: Int) { db.run("INSERT INTO question(id, kind, text, options, answer, status, note, explanation, source, doubt, checked, page_id, created, review) VALUES(?,?,?,?,?,?,?,?,?,?,1,1,1,?)", id, kind, text, options.packed(), if (kind == "mcq") 0 else null, "VERIFIED", if (doubt != null) "Two readings of this question differ. Check the wording." else null, why, if (why == null) null else "printed", doubt, review); db.run("INSERT INTO seen(question_id, page_id, number) VALUES(?, 1, ?)", id, 100 + id) }
        fun other(q: String, o: List<String>) = buildJsonObject { put("q", q); put("o", o.packed()) }.toString()
        put(1, "mcq", river.q, river.o, other("101. " + river.q, river.o), null, 0); put(2, "mcq", "১০২। " + sum.q, sum.o, other(sum.q, sum.o.reversed()), "পৃষ্ঠা ৩৩৪ দেখুন", 1); put(3, "written", "১০৩) নদী নিয়ে লিখুন।", emptyList(), null, "Answer it page 334", 1); put(4, "written", "ফল লিখুন।", emptyList(), null, "Answer it page 335", 0); put(5, "mcq", "১৯৭১ সালে কী হয়?", river.o, null, "সবুজ বইয়ে আছে।", 1)
        db.run("ALTER TABLE question DROP COLUMN tip"); db.run("PRAGMA main.user_version = 5"); db.run("PRAGMA me.user_version = 5"); db.run("DELETE FROM setting WHERE name = 'cleaned'")
        val b = phone("five"); fun q(id: Long) = b.store.question(id)!!
        assertEquals(river.q, q(1).text); assertNull(q(1).doubt); assertNull(q(1).note); assertEquals(sum.q, q(2).text); assertTrue("the options still differ", q(2).doubt!!.startsWith("{")); assertNull("no hint as an explanation", q(2).explanation); assertEquals("সবুজ বইয়ে আছে।", q(5).explanation); assertEquals("১৯৭১ সালে কী হয়?", q(5).text)
        assertEquals("নদী নিয়ে লিখুন।", q(3).text); assertNull(q(3).explanation); assertEquals("1", b.ask("written").at("bare").s()); assertEquals("open", b.ask("cards", """{"ids":[4]}""").at("0", "why").s()); assertNull(q(4).tip); assertNotNull(b.store.finder.find(sum.q, sum.o, false))
        // Only once: what the person writes later is never touched.
        b.store.db.run("UPDATE question SET text = '১০৩) নদী নিয়ে লিখুন।' WHERE id = 3"); assertEquals("১০৩) নদী নিয়ে লিখুন।", phone("five").store.question(3)!!.text)
        // An older backup is cleaned too.
        val c = phone("c"); c.keeper.offer(b.keeper.fresh().second); c.ask("restore"); assertEquals("নদী নিয়ে লিখুন।", c.store.question(3)!!.text)
    }

    @Test fun aFewRequestsFollowEachOtherAtOnce() {
        val db = JdbcDb(File(dir, "x.db"), File(dir, "y.db")); Schema.prepare(db); val keys = PlainKeys().also { it.set("gemini", "k") }; reply = { _, _ -> "{}" }
        val ai = Ai(db, keys, { Instant.now() }, mapOf("gemini" to "http://127.0.0.1:${server.address.port}/google/"), true, 1500); val m = ai.model(Role.READ)!!; val began = System.currentTimeMillis()
        repeat(8) { ai.ask(m, "read", "x") }; assertTrue("small work does not wait: ${System.currentTimeMillis() - began}", System.currentTimeMillis() - began < 1400)
        ai.ask(m, "read", "x"); assertTrue("the limit of a minute holds", System.currentTimeMillis() - began >= 1500)
    }

    @Test fun currentAffairsComeWithTheirSource() {
        var now = Instant.parse("2026-12-26T06:00:00Z"); val a = phone(now = { now }); val p = a.ask("newsAsk", """{"count":20}""").s()
        assertTrue(p, "from 2026-11-26 to 2026-12-26" in p && "About 20 facts" in p && "job_prep_news" in p); assertTrue("no key and no request of our own is needed", asked.isEmpty())
        fun item(q: String, key: String = "খ", url: String = "https://www.example.com/news/1", s: String = "bangladesh") = """{"q":"$q","o":["ক) প্রথম","দ্বিতীয়","তৃতীয়","চতুর্থ"],"a":"$key","x":"দ্বিতীয় জন, ১৬ ডিসেম্বর।","s":"$s","date":"2026-12-16","url":"$url"}"""
        for (bad in listOf("hello", "{}", """{"job_prep_news":1,"items":[]}""", """{"items":[${item("x y z")}]}""")) try { a.call("newsTake", buildJsonObject { put("text", bad) }); fail(bad) } catch (e: Refused) { }
        val first = item("২০২৬ সালের বিজয় দিবসে কোন সেতুটি চালু হয়েছে?"); val second = item("সম্মেলনটি কোন শহরে বসেছিল?", s = "world")
        val r = a.call("newsTake", buildJsonObject { put("text", "Here you are:\n{\"job_prep_news\":1,\"items\":[$first,$second,$first,${item("উত্তর নেই কোন প্রশ্নে?", "")},${item("উৎস নেই কোন প্রশ্নে?", url = "none")}]}") }); assertEquals("2", r.at("added").s()); assertEquals("1", r.at("had").s()); assertEquals("2", r.at("bad").s())
        // An answer that was cut off, changed quotation marks, and what ChatGPT writes around its sources.
        val cut = "```json\n{\"job_prep_news\":1,\"items\":[$first,${item("কোন দেশ শান্তিরক্ষা মিশনে নতুন দল পাঠিয়েছে?【4†source】", url = "[https://www.example.com/a](https://www.example.com/a?utm_source=chatgpt.com)")},{\"q\":\"কোন খেলোয়াড়"
        assertEquals(2, News.items(cut).size); assertEquals("https://www.example.com/a", News.link("[https://www.example.com/a](https://www.example.com/a?utm_source=chatgpt.com)")); assertEquals("https://e.org/x?id=2", News.link("https://e.org/x?id=2&utm_source=chatgpt.com 2026-12-01")); assertEquals("https://en.wikipedia.org/wiki/Padma_(bridge)", News.link("https://en.wikipedia.org/wiki/Padma_(bridge)."))
        val c2 = phone("c", now = { now }); assertEquals("2", c2.call("newsTake", buildJsonObject { put("text", cut) }).at("added").s()); val two = c2.ask("queue", """{"filter":"look"}""").at("ids").let { c2.ask("cards", """{"ids":$it}""").jsonArray }.first { "শান্তিরক্ষা" in it.at("text").s() }; assertEquals("কোন দেশ শান্তিরক্ষা মিশনে নতুন দল পাঠিয়েছে?", two.at("text").s()); assertEquals("https://www.example.com/a", two.at("link").s())
        assertEquals("1", phone("d").call("newsTake", buildJsonObject { put("text", "{\"job_prep_news\":1,\"items\":[$first]}".replace("\"", "“")) }).at("added").s())
        val q = a.ask("queue", """{"filter":"look"}"""); assertEquals("2", q.at("held", "news").s()); val c = a.ask("cards", """{"ids":${q.at("ids")}}""").at("0"); assertEquals("https://www.example.com/news/1", c.at("link").s()); assertEquals("সাম্প্রতিক বাংলাদেশ", c.at("topic").s()); assertEquals("Current affairs, December 2026", c.at("seen", "0", "file").s()); assertEquals("null", c.at("own").toString()); assertEquals("প্রথম", c.at("options", "0").s())
        try { a.ask("approveMany", """{"ids":${q.at("ids")}}"""); fail() } catch (e: Refused) { }; a.ask("approve", """{"id":${c.at("id").s()}}"""); assertEquals("https://www.example.com/news/1", a.ask("session", """{"kind":"today"}""").at("0", "link").s())
        // Our own AIs are never asked about it, because they do not know what is new.
        a.ask("setKey", """{"provider":"openrouter","key":"k"}"""); a.run(); assertTrue(asked.isEmpty())
        // The next request begins where this one ended.
        now = now.plusSeconds(20 * 86400); assertEquals("2026-12-27", a.ask("news").at("since").s()); assertTrue("from 2026-12-27 to 2027-01-15" in a.ask("newsAsk").s()); assertTrue("from 2026-10-15 to 2027-01-15" in a.ask("newsAsk", """{"months":3}""").s())
        assertEquals("1", a.call("newsTake", buildJsonObject { put("text", "{\"job_prep_news\":1,\"items\":[$first]}") }).at("had").s())
        assertEquals("false", a.ask("today").at("newsDue").s()); now = now.plusSeconds(31 * 86400); assertEquals("a month later the app reminds of it", "true", a.ask("today").at("newsDue").s()); assertEquals("nobody is reminded who never used it", "false", phone("new").ask("today").at("newsDue").s())
    }

    @Test fun whatIsReadAloud() {
        val a = phone(); val db = a.store.db
        fun q(n: Int, subject: String = "bangladesh") = db.run("INSERT INTO question(id, kind, text, options, answer, status, subject, topic, checked, review, reviewed, created) VALUES(?, 'mcq', ?, ?, 0, 'VERIFIED', ?, 'মুক্তিযুদ্ধ', 1, 1, 1, 0)", n, "প্রশ্ন $n কী?", listOf("উত্তর $n", "খ").packed(), subject)
        for (n in 1..4) q(n); q(5, "math"); for (n in 1..5) a.ask("answer", """{"id":$n,"chosen":${if (n == 3) 1 else 0},"ms":1}""")
        val week = a.ask("listen", """{"kind":"week"}""").jsonArray; assertEquals("the missed one first, the calculation not at all", listOf("3", "4", "2", "1"), week.map { it.at("id").s() }); assertEquals("উত্তর 3", week[0].at("reply", "0", "t").s()); assertEquals("false", week[0].at("ask", "0", "e").s())
        assertEquals(listOf("3"), a.ask("listen", """{"kind":"mistakes"}""").jsonArray.map { it.at("id").s() }); assertEquals(4, a.ask("listen", """{"kind":"topic","subject":"bangladesh","topic":"মুক্তিযুদ্ধ"}""").jsonArray.size); assertEquals(0, a.ask("listen", """{"kind":"note"}""").jsonArray.size); assertEquals(0, a.ask("listen", """{"kind":"today"}""").jsonArray.size)
        q(6); a.ask("hear").let { h -> assertEquals(listOf("0", "4", "1", "0"), listOf("today", "week", "mistakes", "note").map { h.at(it).s() }); h.at("topic").let { t -> assertEquals("মুক্তিযুদ্ধ", t.at("topic").s()); assertEquals("5", t.at("count").s()) } }
    }
}
