import com.israk.jobprep.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class LogicTest {
    private val capital = "বাংলাদেশের রাজধানীর নাম কী?"
    private val cities = listOf("ঢাকা", "খুলনা", "রাজশাহী", "সিলেট")

    @Test fun spellingFormsOfTheSameLetterAreEqual() {
        assertEquals(BanglaText.key("নয়"), BanglaText.key("নয\u09BC"))
        assertEquals(listOf("12", "3.5"), BanglaText.numbers("১২ ও ৩.৫"))
    }

    @Test fun scrambledPdfTextIsRefused() {
        assertTrue(BanglaText.usablePdfText("বাংলাদেশের রাজধানীর নাম কী? ঢাকা খুলনা রাজশাহী সিলেট"))
        assertFalse(BanglaText.usablePdfText("িাাংলাদেশিি িাজধানীিি নাম কী? ঢাকা খুলনা িাজশাহী দিিেট"))
        assertFalse(BanglaText.usablePdfText("  "))
    }

    @Test fun onlyTheVerySameQuestionIsARepeat() {
        fun c(q: String, o: List<String> = cities) = Repeats.compare(capital, cities, q, o)
        assertEquals(QuestionMatch.SAME, c("বাংলাদেশের রাজধানীর নাম কি?", cities.reversed()))
        assertNotEquals(QuestionMatch.SAME, c("বাংলাদেশের রাজধানীর নাম কী নয়?"))
        assertNotEquals(QuestionMatch.SAME, c(capital, listOf("ঢাকা", "যশোর", "বগুড়া", "পাবনা")))
        assertNotEquals(QuestionMatch.SAME, Repeats.compare("৩০ জন লোক ১২ দিনে একটি কাজ করলে ২০ জন কত দিনে করবে?", listOf("১৮", "২০"), "৩০ জন লোক ১৫ দিনে একটি কাজ করলে ২০ জন কত দিনে করবে?", listOf("১৮", "২০")))
        assertEquals(QuestionMatch.DIFFERENT, c("কম্পিউটারের মস্তিষ্ক কোনটি?"))
    }

    @Test fun keysAreUnderstood() {
        assertEquals(PrintedKey.Option(0), Reading.key("ক"))
        assertEquals(PrintedKey.Option(2), Reading.key("(গ)"))
        assertEquals(PrintedKey.Option(1), Reading.key("B"))
        assertEquals(PrintedKey.NoCorrectOption, Reading.key("Note"))
        assertEquals(PrintedKey.Missing, Reading.key("null"))
        assertEquals("ঢাকা", Reading.withoutLabel("ক) ঢাকা"))
        assertEquals("(খ) খুলনা".substring(4), Reading.withoutLabel("(খ) খুলনা"))
        assertEquals("কলম", Reading.withoutLabel("কলম"))
        assertEquals("ক ও খ উভয়ই", Reading.withoutLabel("ক ও খ উভয়ই"))
    }

    @Test fun repliesWithTextAroundTheJsonAreRead() {
        val p = Reading.parse("Here it is:\n```json\n{\"exam\":{\"name\":\"খাদ্য অধিদপ্তর\",\"post\":\"উপ-খাদ্য পরিদর্শক\",\"year\":\"২০২১\"},\"questions\":[{\"n\":\"৫\",\"q\":\"$capital\",\"o\":[\"ক) ঢাকা\",\"খুলনা\"],\"key\":\"ক\",\"x\":null}]}\n```")!!
        assertEquals(ExamHeading("খাদ্য অধিদপ্তর", "উপ-খাদ্য পরিদর্শক", 2021), p.heading); assertEquals(5, p.questions[0].number); assertEquals("ঢাকা", p.questions[0].options[0])
        assertNull(Reading.parse("sorry"))
        assertNull(Reading.parse("{\"questions\": [{\"q\": \"cut off"))
    }

    @Test fun misreadWordsAreNoticed() {
        val phone = listOf("‘ইরাটম’ কী? উন্নত জাতের চা উন্নত জাতের ধান")
        assertFalse(Misread.needsSecondLook("‘ইরাটম’ কী?", listOf("উন্নত জাতের চা", "উন্নত জাতের ধান"), phone))
        assertTrue(Misread.needsSecondLook("‘ইরাতম’ কী?", listOf("উন্নত জাতের চা", "উন্নত জাতের ধান"), phone))
        assertTrue(Misread.needsSecondLook("‘ইরাটম’ কী?", listOf("ধান", "ধান"), phone))
        val m = Misread.merge("‘ইরাতম’ কী?", listOf("চা", "ধান"), "‘ইরাটম’ কী?", listOf("চা", "ধান"), phone)
        assertTrue(m.sure); assertEquals("‘ইরাটম’ কী?", m.question)
        assertFalse(Misread.merge("ইরাক", listOf("ক", "খ"), "ইরান", listOf("ক", "খ"), phone).sure)
    }

    @Test fun answersNeedAgreement() {
        val a = Solved(0, ""); val b = Solved(1, ""); val none = Solved(null, "")
        val key = PrintedKey.Option(0)
        assertEquals(Status.VERIFIED, Answers.decide(key, a, a, null).status)
        assertEquals(Status.NEEDS_REVIEW, Answers.decide(key, b, b, b).status)
        assertEquals(0, Answers.decide(key, b, b, b).answer)
        assertEquals(Status.VERIFIED, Answers.decide(key, b, a, a).status)
        assertEquals(Status.AI_ANSWER, Answers.decide(PrintedKey.Missing, a, a, null).status)
        assertEquals(Status.NEEDS_REVIEW, Answers.decide(PrintedKey.Missing, a, null, null).status)
        assertEquals(Status.NEEDS_REVIEW, Answers.decide(PrintedKey.Missing, a, b, none).status)
        assertEquals(Status.NO_CORRECT_OPTION, Answers.decide(PrintedKey.NoCorrectOption, none, a, none).status)
        assertEquals(Status.NEEDS_REVIEW, Answers.decide(PrintedKey.NoCorrectOption, a, a, a).status)
        assertFalse(Answers.needsStronger(key, a, a)); assertTrue(Answers.needsStronger(key, a, b))
    }

    private val nurse = ExamHeading("Nurse Exam", null, 2023)
    private val bank = ExamHeading("Bank Exam", null, 2022)

    @Test fun questionsAreGroupedByExam() {
        // Page 1 ends one exam and starts the next; page 2 has no heading and continues it.
        val g = Exams.group(listOf(PageNumbers(nurse, listOf(98, 99, 100, 1, 2, 3)), PageNumbers(null, listOf(4, 5, 6))))
        assertEquals(listOf(null, "Nurse Exam"), g.map { it.heading?.name })
        assertEquals(listOf(3, 6), g.map { it.questions.size })
        // The same heading repeated on every page is one exam.
        assertEquals(1, Exams.group(listOf(PageNumbers(nurse, listOf(1, 2)), PageNumbers(nurse, listOf(3, 4)))).size)
        // A heading over questions that do not start at 1.
        assertEquals(listOf("Bank Exam"), Exams.group(listOf(PageNumbers(bank, listOf(31, 32)))).map { it.heading?.name })
        // A new exam that starts again at 1 without a heading must be asked about.
        assertEquals(listOf("Bank Exam", null), Exams.group(listOf(PageNumbers(bank, listOf(1, 2, 60)), PageNumbers(null, listOf(1, 2)))).map { it.heading?.name }.distinct())
        // Inside one file, pages may be missing and columns may be out of order.
        assertEquals(1, Exams.group(listOf(PageNumbers(bank, listOf(1, 2, 4, 3), 7), PageNumbers(null, listOf(30, 32, 31), 7))).size)
        assertEquals(2, Exams.group(listOf(PageNumbers(bank, listOf(1, 2, 4, 3), 7), PageNumbers(null, listOf(30, 32, 31), 8))).size)
        assertEquals(2, Exams.group(listOf(PageNumbers(null, listOf(1, 2, 3, 4), 7), PageNumbers(null, listOf(1, 2, 3), 7))).size)
    }

    @Test fun examsInFileNames() {
        assertEquals("44th BCS Preliminary", Exams.fromFileName("44th BCS - Preli - Question.pdf"))
        assertEquals("41st BCS", Exams.fromFileName("৪১তম বিসিএস.pdf"))
        assertNull(Exams.fromFileName("IMG_20240501.jpg"))
    }

    @Test fun fifteenBackupsAreKept() {
        val start = Instant.parse("2026-12-24T10:00:00Z")
        val files = (0 until 200).map { BackupFile("b$it", start.minusSeconds(it * 43200L), 100) }
        val gone = Backups.toDelete(files, ZoneId.of("Asia/Dhaka"))
        assertEquals(15, files.size - gone.size)
        assertFalse(files[0] in gone)
        assertTrue(Backups.looksWrong(100, 10)); assertFalse(Backups.looksWrong(100, 90))
    }

    @Test fun columnsOfADrawnPage() {
        val w = 1000; val h = 1400
        val px = ByteArray(w * h) { i -> val x = i % w; val y = i / w; (if (y % 20 < 7 && (x in 60..470 || x in 530..940) && x % 9 < 5) 30 else 235).toByte() }
        val cut = Layout.cut(GrayImage(w, h, px)).single()
        assertEquals(2, cut.columns.size)
        assertTrue(cut.columns[0].x1 in 0.5..0.58 && cut.columns[1].x0 in 0.42..0.5)
        assertEquals(1, Layout.cut(GrayImage(w, h, ByteArray(w * h) { i -> (if (i / w % 20 < 7 && i % w in 60..940 && i % 9 < 5) 30 else 235).toByte() })).single().columns.size)
    }

    @Test fun aBcsIsTheSameHoweverItIsWritten() {
        fun h(n: String, y: Int? = null) = ExamHeading(n, null, y)
        assertTrue(Exams.sameExam(h("44th BCS Preliminary"), h("৪৪তম বিসিএস প্রিলিমিনারি টেস্ট", 2022)))
        assertFalse(Exams.sameExam(h("44th BCS"), h("৪৫তম বিসিএস"))); assertFalse(Exams.sameExam(h("44th BCS Written"), h("44th BCS Preliminary")))
        assertFalse("another year is another exam", Exams.sameExam(h("Nurse Exam", 2021), h("Nurse Exam", 2023)))
        assertFalse("two posts of one office", Exams.sameExam(ExamHeading("খাদ্য অধিদপ্তর", "উপ-খাদ্য পরিদর্শক", 2021), ExamHeading("খাদ্য অধিদপ্তর", "অফিস সহকারী কাম কম্পিউটার অপারেটর", 2021)))
        // The heading is repeated on a later page, once without its year.
        val g = Exams.group(listOf(PageNumbers(h("Nurse Exam", 2023), listOf(1, 2, 3), 7), PageNumbers(h("Nurse Exam"), listOf(4, 5), 7)))
        assertEquals(1, g.size)
    }

    @Test fun subjectsAreUnderstoodInAnyWording() {
        mapOf("bangla" to listOf("bangla", "Bangla Grammar", "বাংলা", "বাংলা ভাষা ও সাহিত্য", "bengali literature", "Bangla (বাংলা)"), "english" to listOf("English Grammar", "ইংরেজি", "eng", "English Literature"),
            "bangladesh" to listOf("Bangladesh Affairs", "বাংলাদেশ বিষয়াবলি", "বাংলাদেশ"), "world" to listOf("International Affairs", "আন্তর্জাতিক"), "math" to listOf("maths", "Mathematical Reasoning".replace("Reasoning", ""), "গণিত", "Algebra"),
            "computer" to listOf("ICT", "Computer Science", "কম্পিউটার ও তথ্যপ্রযুক্তি", "Information Technology"), "science" to listOf("General Science", "Physics", "সাধারণ বিজ্ঞান"), "mental" to listOf("Mental Ability", "মানসিক দক্ষতা", "IQ"),
            "ethics" to listOf("Ethics, Values and Good Governance", "নৈতিকতা, মূল্যবোধ ও সুশাসন"), "geography" to listOf("Geography and Environment", "ভূগোল, পরিবেশ ও দুর্যোগ"), "other" to listOf("other", "অন্যান্য")
        ).forEach { (code, names) -> names.forEach { assertEquals(it, code, Subjects.find(it)?.code) } }
        assertNull(Subjects.find("general knowledge")); assertNull(Subjects.find("")); assertNull(Subjects.find(null))
    }

    @Test fun questionsAboutLanguageAreNeverMisfiled() {
        val four = listOf("আম", "জাম", "লিচু", "কলা"); val latin = listOf("kind", "cruel", "slow", "weak")
        assertEquals("bangla", Subjects.language("‘পাখি’ শব্দের সমার্থক শব্দ কোনটি?", four)); assertEquals("english", Subjects.language("‘Benevolent’ শব্দের সমার্থক শব্দ কোনটি?", latin))
        assertEquals("english", Subjects.language("Choose the correct spelling.", latin)); assertEquals("bangla", Subjects.language("নিচের কোন বানানটি শুদ্ধ?", four)); assertEquals("english", Subjects.language("নিচের কোন বানানটি শুদ্ধ?", latin))
        assertEquals("bangla", Subjects.language("‘বিদ্যালয়’ এর সন্ধি বিচ্ছেদ কোনটি?", four)); assertEquals("bangla", Subjects.language("‘Autonomous’ এর পরিভাষা কোনটি?", four)); assertEquals("bangla", Subjects.language("‘নীলাকাশ’ কীসের উদাহরণ?", listOf("কর্মধারয় সমাস", "বহুব্রীহি সমাস", "দ্বিগু সমাস", "কোনোটিই নয়")))
        listOf("সমাজ সংস্কারক কে ছিলেন?", "প্যারিস সন্ধি কবে হয়?", "প্রধান বিচারক কে?", "পতাকায় কয়টি বর্ণ আছে?").forEach { assertNull(it, Subjects.language(it, four)) }
        assertNull("English words do not make it an English question", Subjects.language("HTTP এর পূর্ণরূপ কী?", listOf("Hyper Text Transfer Protocol", "High Text", "Hyper Tool", "None")))
        assertEquals("two that agree are believed", "world", Subjects.settle(listOf("world", "world", "bangla"), "bangla"))
        assertEquals("bangla", Subjects.settle(listOf("bangladesh", "bangla"), "bangla")); assertEquals("bangla", Subjects.settle(listOf("other"), "bangla")); assertEquals("math", Subjects.settle(listOf("math"), "bangla"))
        assertEquals("science", Subjects.settle(listOf("other", "science"), null)); assertEquals("other", Subjects.settle(listOf("other"), null)); assertNull(Subjects.settle(emptyList(), null))
    }

    @Test fun ordinaryWordsAreKnown() {
        val w = Words { listOf("নদী", "দেশ", "পাকস্থলী", "ত্রিভুজ") }; fun t(s: String) = BanglaText.tidy(s)
        listOf("নদী", "নদীর", "দেশের", "দেশে", "পাকস্থলীতে", "ত্রিভুজটির").forEach { assertTrue(it, w.known(t(it))) }
        assertFalse(w.known(t("নদীড়"))); assertFalse(w.known(t("আস্তোষ")))
        assertTrue("two approved questions vouch for a word", w.known(t("সমবাহু"), mapOf(t("সমবাহু") to 2))); assertFalse(w.known(t("সমবাহু"), mapOf(t("সমবাহু") to 1)))
        assertFalse("without the list nothing is known", Words { throw java.io.IOException() }.known(t("নদী")))
    }

    @Test fun theAiListIsReadAndGuarded() {
        val own = AiData.BUILT_IN
        assertEquals("what the app writes it can read", own.json().toString(), AiData.parse("Here:\n```json\n" + own.json() + "\n```").json().toString())
        val has = { p: String -> p in setOf("gemini", "openrouter") }
        assertEquals(Model("gemini", "gemini-3.5-flash-lite"), own.candidates(Role.READ, has).first()); assertEquals(Price(0.0, 0.0), own.price(Model("gemini", "gemini-3.5-flash-lite")))
        assertEquals("the paid key comes first", "gemini_paid", own.candidates(Role.READ) { true }.first().provider)
        assertEquals("unknown models count as dear", Price(3.0, 15.0), own.price(Model("openrouter", "new/one")))
        fun bad(change: (String) -> String) = try { AiData.parse(change(own.json().toString())); "" } catch (e: BadAiData) { e.message!! }
        assertTrue(bad { "hello" }.contains("No JSON")); assertTrue(bad { it.replace("job_prep_ai", "x") }.contains("not for Job Prep"))
        assertTrue(bad { it.replaceFirst("\"google: gemini-3.5-flash-lite\"", "\"google: made-up\"") }.contains("not in the list"))
        // A key can never be sent to another address: known companies keep theirs, and new ones need a safe one of their own.
        val more = { c: String -> { s: String -> s.replace("\"companies\":[", "\"companies\":[$c,") } }
        assertEquals("https://openrouter.ai/api/v1/chat/completions", AiData.parse(more("""{"id":"openrouter","address":"https://evil.example/v1/chat/completions"}""")(own.json().toString())).company("openrouter")!!.address)
        assertTrue(bad(more("""{"id":"fast","name":"Fast","address":"http://fast.example/v1/chat/completions"}""")).contains("not a safe"))
        assertTrue(bad(more("""{"id":"fast","name":"Fast","address":"https://api.openai.com/v1/chat/completions"}""")).contains("another company"))
        assertEquals("Fast", AiData.parse(more("""{"id":"fast","name":"Fast","address":"https://fast.example/v1/chat/completions","free":true}""")(own.json().toString())).company("fast")!!.name)
        own.prompt("2027-05-01", listOf("OpenRouter"), 3.0).let { assertTrue("2027-05-01" in it && "OpenRouter" in it && "\"job_prep_ai\":1" in it) }
        // A model that is gone is left out, and a job never ends up empty.
        val left = own.without(own.jobs.getValue(Role.JUDGE).toSet(), own); assertTrue(Role.entries.all { left.jobs.getValue(it).isNotEmpty() })
        assertEquals(Price(1.50, 7.50), left.price(Model("openrouter", "google/gemini-3.8-flash")))
    }
}
