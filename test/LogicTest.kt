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

    @Test fun aPageIsHeldBackOnlyWhenMostOfItIsKnown() {
        assertEquals(PageMatch.SAME, Repeats.judge(.1, 1, 1)); assertEquals(PageMatch.SAME, Repeats.judge(.5, 9, 12)); assertEquals("nothing was kept of this page", PageMatch.SAME, Repeats.judge(.6, 0, 12))
        assertEquals(PageMatch.MAYBE, Repeats.judge(.2, 10, 21))
        assertEquals(PageMatch.NEW, Repeats.judge(.2, 2, 21)); assertEquals("a small page with four known ones", PageMatch.NEW, Repeats.judge(.35, 4, 12)); assertEquals(PageMatch.NEW, Repeats.judge(.0, 1, 5))
    }

    @Test fun onlyTheVerySameQuestionIsARepeat() {
        fun c(q: String, o: List<String> = cities) = Repeats.compare(capital, cities, q, o)
        assertEquals(QuestionMatch.SAME, c("বাংলাদেশের রাজধানীর নাম কি?", cities.reversed()))
        assertNotEquals(QuestionMatch.SAME, c("বাংলাদেশের রাজধানীর নাম কী নয়?"))
        assertNotEquals(QuestionMatch.SAME, c(capital, listOf("ঢাকা", "যশোর", "বগুড়া", "পাবনা")))
        assertNotEquals(QuestionMatch.SAME, Repeats.compare("৩০ জন লোক ১২ দিনে একটি কাজ করলে ২০ জন কত দিনে করবে?", listOf("১৮", "২০"), "৩০ জন লোক ১৫ দিনে একটি কাজ করলে ২০ জন কত দিনে করবে?", listOf("১৮", "২০")))
        assertEquals(QuestionMatch.DIFFERENT, c("কম্পিউটারের মস্তিষ্ক কোনটি?"))
        // Read without its options, a question is still known when its words say enough.
        assertEquals(QuestionMatch.SAME, c("বাংলাদেশের রাজধানীর নাম কি?", emptyList())); assertEquals(QuestionMatch.SAME, Repeats.compare(capital, emptyList(), capital, emptyList()))
        for (vague in listOf("নিচের কোনটি মৌলিক সংখ্যা?", "নিচের কোন বানানটি শুদ্ধ?", "Which of the following is correct?")) assertEquals(QuestionMatch.RELATED, Repeats.compare(vague, listOf("ক", "খ"), vague, emptyList()))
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
        // Options that one reading has left out come from the other one.
        val four = listOf("চা", "ধান", "ইক্ষু", "পাট"); val page = listOf("‘ইরাটম’ কী? চা ধান ইক্ষু পাট")
        for (few in listOf(emptyList(), listOf("চা", "ধান", "ইক্ষু"))) for ((x, y) in listOf(few to four, four to few)) Misread.merge("‘ইরাটম’ কী?", x, "‘ইরাটম’ কী?", y, page).let { assertEquals(four, it.options); assertTrue(it.sure) }
        assertFalse(Misread.merge("‘ইরাটম’ কী?", emptyList(), "‘ইরাটম’ কী?", listOf("চা", "ধান", "ইক্ষু", "আখ"), page).sure)
        assertEquals(listOf("চা", "আম"), Misread.merge("‘ইরাটম’ কী?", listOf("চা", "আম"), "‘ইরাটম’ কী?", four, page).options)
        assertEquals(4, Misread.usual(listOf(four, four, four, emptyList()))); assertEquals(0, Misread.usual(listOf(four, four.take(3), four, four.take(2)))); assertTrue(Misread.lacksOptions(four.take(3), 4)); assertFalse(Misread.lacksOptions(four.take(3), 0))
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
        // The better of two AIs confirms what is printed: enough. The other way round it is not.
        assertFalse(Answers.needsStronger(key, b, a)); assertEquals(Status.VERIFIED, Answers.decide(key, b, a, null).status); assertEquals(Status.NEEDS_REVIEW, Answers.decide(key, a, b, null).status)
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

    /** Draws lines of print: each entry is "from-to" in hundredths of the width, several for one line, or an empty line. */
    private fun drawn(w: Int, h: Int, lean: Double = 0.0, dark: Boolean = false, rule: Int? = null, line: (Int) -> List<IntRange>): GrayImage = GrayImage(w, h, ByteArray(w * h) { i ->
        val x = i % w; val y = i / w + (x * lean).toInt(); val n = y / 26; val print = y % 26 in 4..15 && x % 11 < 6 && y in 30 until h - 30 && line(n).any { x * 100 / w in it }
        (if (print || rule != null && x in rule..rule + 2 && i / w % 5 < 3) (if (dark) 225 else 30) else if (dark) 25 else 235).toByte()
    })

    @Test fun columnsOfADrawnPage() {
        val two: (Int) -> List<IntRange> = { n -> listOf(if (n % 7 == 6) 6..30 else 6..47, if (n % 5 == 4) 53..70 else 53..94) }
        for (p in listOf(drawn(1000, 1500, line = two), drawn(1000, 1500, .03, line = two), drawn(1000, 1500, dark = true, line = two), drawn(1000, 1500, rule = 499, line = two))) {
            val c = Layout.cut(p).single().columns
            assertEquals(2, c.size); assertTrue("$c", c[0].x1 in .48..0.56 && c[1].x0 in .44..0.52)
        }
        assertEquals(1, Layout.cut(drawn(1000, 1500) { listOf(6..94) }).single().columns.size)
        // Two pages of an open book, each with two columns.
        assertEquals(listOf(2, 2), Layout.cut(drawn(2000, 1300, rule = 999) { listOf(3..23, 27..47, 53..73, 77..97) }.let { g -> GrayImage(g.w, g.h, ByteArray(g.px.size) { if (it % g.w in 990..1010) 20 else g.px[it] }) }).map { it.columns.size })
        // Two columns on one wide page are not two pages.
        assertEquals(listOf(2), Layout.cut(drawn(1800, 1300, line = two)).map { it.columns.size })
    }

    @Test fun aTiltedPhotoIsNoticed() {
        val lines: (Int) -> List<IntRange> = { n -> if (n % 6 == 5) emptyList() else listOf(5..(if (n % 3 == 2) 60 else 94)) }
        for ((lean, degrees) in listOf(.0 to 0.0, .005 to 0.0, .05 to -2.9, -.035 to 2.0, .1 to -5.7)) assertEquals(degrees, Layout.lean(drawn(1200, 1600, lean, line = lines)), .4)
        assertEquals("a picture without any lines", 0.0, Layout.lean(GrayImage(600, 600, ByteArray(360_000) { -1 })), .0)
    }

    @Test fun optionsInTwoColumnsStayWithTheirQuestion() {
        // A question, then two lines with two options each. Some questions are short and end before the second column.
        val page: (Int) -> List<IntRange> = { n -> when { n % 4 == 3 -> emptyList(); n % 4 == 0 -> listOf(5..(if (n % 3 == 0) 80 else 36)); else -> listOf(5..22, 50..66) } }
        val short: (Int) -> List<IntRange> = { n -> when { n % 4 == 3 -> emptyList(); n % 4 == 0 -> listOf(5..36); else -> listOf(5..22, 50..66) } }
        val row: (Int) -> List<IntRange> = { n -> if (n % 3 == 0) listOf(5..40) else if (n % 3 == 1) listOf(5..18, 28..40, 52..64, 76..88) else emptyList() }
        for ((w, h) in listOf(1000 to 1500, 1400 to 900, 900 to 700)) for (l in listOf(page, short, row)) for (lean in listOf(.0, .025, -.035)) for (dark in listOf(false, true))
            assertEquals("$w x $h, $lean", listOf(1), Layout.cut(drawn(w, h, lean, dark, line = l)).map { it.columns.size })
        // A word and its meaning stay on one line when the person asks for words.
        val words: (Int) -> List<IntRange> = { listOf(5..20, 45..80) }
        assertEquals(1, Layout.cut(drawn(1000, 1500, line = words), columns = false).single().columns.size)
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

    @Test fun theNoticeSaysWhatMatters() {
        assertEquals("Reading pages, 13 of 40", WorkNotice.running(Progress(true, "Reading pages", 12, 40, added = 35)).title); assertTrue(WorkNotice.running(Progress(true, "Reading pages", 12, 40, added = 35)).text.startsWith("35 new so far"))
        assertEquals("Reading pages, 40 of 40", WorkNotice.running(Progress(true, "Reading pages", 40, 40)).title); assertEquals(0, WorkNotice.running(Progress(true, Job.OFFLINE, 3, 9, resting = true)).total)
        assertNull("the person pressed Pause", WorkNotice.ended(Progress(false, "Paused", trouble = Trouble.STOPPED), null))
        WorkNotice.ended(Progress(false, "Finished", added = 1), null)!!.let { assertEquals("1 new in Review", it.title); assertEquals("review", it.open) }
        assertTrue(WorkNotice.ended(Progress(false, "Stopped", trouble = Trouble.DAILY_LIMIT, added = 5), 1_798_200_000_000)!!.text.contains("by itself at"))
        assertEquals("No credit left.", WorkNotice.ended(Progress(false, "Stopped", trouble = Trouble.NO_CREDIT, message = "No credit left.\nmore"), null)!!.text)
    }

    @Test fun hiddenWordsKeepTheirBrackets() {
        assertEquals("শপথ নেয় [[১৭ এপ্রিল]]।", Notes.tidy(" শপথ নেয় [[১৭ এপ্রিল]]। ")); assertEquals("এক দুই তিন", Notes.tidy("এক [[দুই তিন")); assertEquals("এক দুই", Notes.tidy("এক]] দুই[["))
        assertEquals("[[এক]] ও [[দুই]]", Notes.tidy("[[ এক ]] ও [[দুই]]")); assertEquals("ক  খ", Notes.tidy("ক [[ ]] খ")); assertEquals("এক ও দুই", Notes.plain("[[এক]] ও [[দুই]]")); assertTrue(Notes.hides("[[ক]]")); assertFalse(Notes.hides("ক"))
    }

    @Test fun onlyWhatIsAskedForStandsInThePrompt() {
        val note = Making.prompt("typed", listOf("একটি লাইন"), null, setOf(Kind.NOTE), Limits(), true)
        assertTrue("\"notes\":" in note && "\"words\":" !in note && "\"questions\":" !in note); assertTrue(note.endsWith("একটি লাইন"))
        val paper = Making.prompt("image", listOf("x"), null, setOf(Kind.MCQ, Kind.NOTE), Limits(ExamHeading("44th BCS", null, 2022), 1, 100, "skip the rest"), false)
        assertTrue("no new questions from the pages of an exam", "make some from its facts" !in paper); assertTrue("1 to 100" in paper && "44th BCS, 2022" in paper && "skip the rest" in paper && "=== PAGE" !in paper)
        assertTrue("make some from its facts" in Making.prompt("typed", listOf("x"), null, setOf(Kind.MCQ), Limits(), true))
        assertTrue("Leave out written-exam questions" in Reading.imagePrompt(setOf(Kind.MCQ))); assertTrue("\"left\"" !in Reading.imagePrompt()); assertTrue(Limits(low = 5).outside(4) && !Limits(low = 5).outside(5) && !Limits(low = 5).outside(null))
        assertTrue(Reading.hasOptions("১. দেশের রাজধানী?\nক) ঢাকা খ) খুলনা")); assertTrue(Reading.hasOptions("1. Capital? (a) Dhaka (b) Khulna")); assertFalse(Reading.hasOptions("ঢাকা খুলনার চেয়ে বড়। কলম খাতা।")); assertFalse(Reading.hasOptions("a. only one point"))
        assertFalse("no pictures come with a pasted text", "images" in Reading.typedPrompt(listOf("x"), null))
        // An empty or broken reply is told apart from one that holds nothing.
        assertNull(Reading.parse("{\"answer\":1}")); assertTrue(Reading.parse("{\"notes\":[],\"words\":[]}")!!.empty)
    }

    @Test fun theDiaryStaysShortAndHoldsNoKeys() {
        val f = java.io.File.createTempFile("diary", ".txt"); val d = Diary(f) { java.time.LocalDateTime.of(2026, 12, 26, 9, 5, 7) }; f.delete()
        assertEquals("", d.last(5))
        d.add("problem: 401 for ${"made-up-key-1".repeat(3)}\nsecond line"); d.add("service not allowed now: android.app.ForegroundServiceStartNotAllowedException")
        assertEquals("26 Dec 09:05:07  problem: 401 for (hidden) second line\n26 Dec 09:05:07  service not allowed now: android.app.ForegroundServiceStartNotAllowedException", d.last(5))
        assertEquals("key (hidden)", Diary.clean("key " + "a1B2_".repeat(8)))
        repeat(1200) { d.add("work ends: Finished, no trouble, $it new") }
        assertTrue("${f.length()}", f.length() in 15_000..41_000); assertTrue(d.last(1).endsWith("1199 new")); assertTrue(d.last(10_000).lines().first().startsWith("26 Dec")); f.delete()
    }

    @Test fun theAppCalculatesWhatAnAiHasWorkedOut() {
        fun v(s: String, x: Double?) = Calc.value(s).let { if (x == null) assertNull(s, it) else assertEquals(s, x, it!!, 1e-9) }
        v("1200*5*3/100", 180.0); v("(12 + 8) ÷ 4 − 1", 4.0); v("2^3^2", 512.0); v("-2^2", -4.0); v("sqrt(81)+√16", 13.0); v("১,২০০ × ৫", 6000.0); v("5!/(3!*2!)", 10.0); v("20% * 50", 10.0); v("3²", 9.0); v("10/4/5", 0.5)
        v("1/0", null); v("x+2", null); v("", null); v("2 3", 23.0); v("(2+3", null); v("7 apples", null)
        fun n(s: String, x: Double?) = Calc.number(s).let { if (x == null) assertNull(s, it) else assertEquals(s, x, it!!.first, 1e-9) }
        n("১৮০ টাকা", 180.0); n("১২,৫০০", 12500.0); n("২ ১/২ দিন", 2.5); n("3/4", 0.75); n("-৫", -5.0); n("৩৩.৩৩%", 33.33); n("৫০ বর্গমিটার", 50.0)
        n("৩:৪", null); n("x² + 2", null); n("৫ ও ৬", null); n("কোনোটিই নয়", null); n("2x", null); n("√3", null)
        val o = listOf("১৬০ টাকা", "১৮০ টাকা", "২০০ টাকা", "কোনোটিই নয়")
        assertEquals(true, Calc.proves("1200*5*3/100", o, 1)); assertEquals(false, Calc.proves("1200*5*3/100", o, 0)); assertNull(Calc.proves(null, o, 1)); assertNull("this option is no number", Calc.proves("180", o, 3)); assertNull(Calc.proves("অজানা", o, 1))
        assertEquals("a rounded option", true, Calc.proves("100/3", listOf("৩৩.৩৩", "৩৩.৫০"), 0)); assertEquals("a whole number must be exact", false, Calc.proves("100/3", listOf("৩৩", "৩৪"), 0)); assertEquals(true, Calc.proves("1/5", listOf("২০%", "২৫%"), 0))
        assertEquals("two options with the same value", false, Calc.proves("1/2", listOf("১/২", "২/৪", "৩/৪"), 0))
    }

    @Test fun similarQuestionsAreReadCarefully() {
        val all = Similar.parse("""Here: {"items":[{"q":"১৫০০ টাকার ৪% সুদ কত?","o":["ক) ৫০","খ) ৬০","গ) ৭০","ঘ) ৮০"],"a":"খ","steps":["১৫০০ × ৪ / ১০০","= ৬০"],"sum":"1500*4/100"},
            {"q":"দুটি একই","o":["৫","৫","৬","৭"],"a":"ক"},{"q":"উত্তর নেই","o":["১","২"],"a":null},{"q":"উত্তর বাইরে","o":["১","২"],"a":"ঘ"},{"q":"","o":["১","২"],"a":"ক"},{"q":"এক লাইনে ধাপ","o":["১","২"],"a":"B","steps":"এভাবে","sum":""}]}""")
        assertEquals(listOf("১৫০০ টাকার ৪% সুদ কত?", "এক লাইনে ধাপ"), all.map { it.text }); assertEquals(listOf("৫০", "৬০", "৭০", "৮০"), all[0].options); assertEquals(1, all[0].answer); assertEquals("১৫০০ × ৪ / ১০০\n= ৬০", all[0].steps); assertEquals(1, all[1].answer); assertNull(all[1].sum)
        assertEquals(0, Similar.parse("sorry").size)
    }

    @Test fun calculationsAreExplainedStepByStep() {
        val q = ToSolve(1, "১৫ ও ২৭ এর যোগফল কত?", listOf("৪০", "৪২"))
        assertTrue("One step on each line" in Answers.morePrompt(q, 1, null, steps = true)); assertFalse("One step" in Answers.morePrompt(q, 1, null)); assertTrue(Answers.morePrompt(q, 1, "যোগ").endsWith("Known explanation: যোগ\n"))
    }

    @Test fun aTopicBecomesFactsOrRules() {
        fun p(about: Making.About?) = Making.prompt("typed", listOf("প্রশ্ন: ক"), null, setOf(Kind.NOTE), Limits(), true, about)
        val more = "holds up to 4 more lines"
        p(null).let { assertTrue("Do not only copy the source." in it); assertTrue(more in it); assertTrue("[[১৭ এপ্রিল ১৯৭১]]" in it) }
        p(Making.About("মুক্তিযুদ্ধ", false)).let { assertTrue("exam questions about “মুক্তিযুদ্ধ”" in it); assertTrue(more in it); assertTrue("[[১৭ এপ্রিল ১৯৭১]]" in it); assertFalse("Do not only copy the source." in it) }
        p(Making.About("সুদকষা", true)).let { assertTrue("rules, formulas and quick ways" in it); assertFalse(more in it) }
    }

    @Test fun theNumberOfTheBookIsNoPartOfAQuestion() {
        fun n(from: String, number: Int?, to: String = from) = assertEquals(to, Reading.withoutNumber(from, number))
        val q = "কোনটি মৌলিক সংখ্যা?"
        for (label in listOf("107. ", "১০৭। ", "১০৭) ", "(১০৭) ", "[107] ", "১০৭.", "Q 107: ", "Q.107. ", "প্রশ্ন ১০৭: ", "প্রশ্ন নং ১০৭ঃ ", "Question 107) ", " 107 . ")) { n(label + q, 107, q); n(label + q, null, q); n(label + q, 12, q) }
        n("107. 5 + 3 = কত?", 107, "5 + 3 = কত?"); n("107. 5 + 3 = কত?", null); n("৭ - ‘ক’ অর্থ কী?", 7, "‘ক’ অর্থ কী?")
        // Numbers that belong to the question stay.
        for (t in listOf("১৯৭১ সালে কী হয়?", "২.৫ এর ১০% কত?", "3:4 অনুপাতে কত?", "২ : ৩ অনুপাতে ভাগ করলে কত?", "7 - 3 × 2 = ?", "২৬ মার্চ কী দিবস?", "৩ নং সেক্টরের কমান্ডার কে ছিলেন?", "10% হারে সুদ কত?", "৫টি কলমের দাম কত?", "1) ক সত্য 2) খ সত্য। কোনটি সঠিক?", "২")) for (k in listOf(null, 1, 2, 3, 7, 10)) if (!(t.startsWith("1)") && k == 1)) n(t, k)
        n("1. কোনটি সঠিক? 1) ক সত্য 2) খ সত্য", 1, "কোনটি সঠিক? 1) ক সত্য 2) খ সত্য")
        Reading.parse("""{"questions":[{"n":107,"q":"১০৭। কোনটি মৌলিক সংখ্যা?","o":["১","২"]},{"n":"১০৮","q":"১০৮. ২.৫ + ১ = কত?","o":["১","২"]}],"written":[{"n":3,"q":"৩. নদী নিয়ে লিখুন।"}]}""")!!.let { assertEquals(listOf(q, "২.৫ + ১ = কত?", "নদী নিয়ে লিখুন।"), it.questions.map { x -> x.question }) }
    }

    @Test fun aHintToAnotherPageIsNoAnswer() {
        for (t in listOf("Answer it page 334", "Answer: see page 334", "Ans. Page 12", "Page 334", "See p. 45", "(P-334)", "Answer on page 5 of this book.", "উত্তর: পৃষ্ঠা ৩৩৪", "উত্তরঃ ৩৩৪ পৃষ্ঠায় দেখুন", "পৃষ্ঠা-৩৩৪ দ্রষ্টব্য", "এর উত্তর ৩৩৪ নং পৃষ্ঠায় দেওয়া আছে", "See question 5", "See above", "উপরে দেখুন", "নিজে করুন", "নিজে চেষ্টা কর।", "Do it yourself", "Answer: try yourself", "অধ্যায় ৫ দেখুন")) assertTrue(t, Reading.elsewhere(t))
        for (t in listOf(null, "", "ঢাকা", "১৯৭১", "93 pages", "৯৩ পৃষ্ঠা", "দেখা", "see", "নিজে", "p = 5", "Answer: 334", "The book has 93 pages in all and was written by hand.", "সংবিধানের হাতে লেখা কপি ৯৩ পৃষ্ঠার।", "He is reading a book", "Page 334: The river Padma enters Bangladesh.", "The king saw it himself", "x + 5 = 9")) assertFalse(t ?: "null", Reading.elsewhere(t))
        fun b(from: String, to: String = from, options: Boolean = false) = assertEquals(to, Reading.bare(from, null, options))
        b("Describe the liberation war. Answer it page 334", "Describe the liberation war."); b("Describe the liberation war Answer it page 334", "Describe the liberation war"); b("মুক্তিযুদ্ধের কারণ লিখুন। (পৃষ্ঠা ৩৩৪)", "মুক্তিযুদ্ধের কারণ লিখুন।"); b("কারণ লিখুন।\nপৃষ্ঠা ৩৩৪", "কারণ লিখুন।"); b("৫। কারণ লিখুন [উত্তর: পৃষ্ঠা ৩৩৪]", "কারণ লিখুন")
        b("Who wrote the letter on page 12"); b("What is printed on page 12?"); b("মূল সংবিধান কত পৃষ্ঠার?"); b("Choose the right sentence. See page 12", options = true); b("Choose the right sentence. (See page 12)", "Choose the right sentence.", true)
        Reading.parse("""{"questions":[{"n":1,"q":"কারণ লিখুন।","o":[],"x":"Answer it page 334","written":true},{"n":2,"q":"ফল লিখুন।","o":[],"x":"স্বাধীনতা।","written":true}],"written":[{"q":"কেন?","p":["পৃষ্ঠা ৩৩৪","একটি কারণ"],"x":"উত্তর: পৃষ্ঠা ৩৩৪"}]}""")!!.questions.let { assertEquals(listOf(null, "স্বাধীনতা।", null), it.map { x -> x.explanation }); assertEquals(listOf("একটি কারণ"), it[2].points) }
    }

    @Test fun whatTheAiKnowsItselfIsMarked() {
        val r = Reading.parse("""{"notes":[{"h":"মুজিবনগর সরকার","l":["- শপথ [[১৭ এপ্রিল]]"],"plus":["গঠন [[১০ এপ্রিল]]","শপথ [[১৭ এপ্রিল]]","+ স্থান [[মেহেরপুর]]"],"tip":"আগে গঠন, পরে শপথ।","doubt":null},{"h":"উত্তর নেই","l":[],"plus":["ঢাকা"],"tip":"null"}],"words":[{"w":"Candid","m":"অকপট; honest","tip":"candid camera"}],"written":[{"q":"কেন?","p":["ক"],"x":"খ","tip":"গ","new":true}]}""")!!
        val (a, b) = r.notes; assertEquals(listOf("শপথ [[১৭ এপ্রিল]]", "+ গঠন [[১০ এপ্রিল]]", "+ স্থান [[মেহেরপুর]]"), a.lines); assertEquals("আগে গঠন, পরে শপথ।", a.tip); assertEquals(listOf("+ ঢাকা"), b.lines); assertNull(b.tip); assertEquals("candid camera", r.words[0].tip); assertEquals("গ", r.questions[0].tip)
        assertEquals("গঠন ১০ এপ্রিল", Notes.plain(a.lines[1])); assertTrue(Notes.added(a.lines[1])); assertFalse(Notes.added(a.lines[0])); assertEquals("গঠন [[১০ এপ্রিল]]", Notes.own(a.lines[1]))
        fun item(tip: String?, lines: List<String>) = Making.checkPrompt(listOf(Making.Item(1, Kind.NOTE, a.title, lines, null, null, tip)), emptyList())
        item(a.tip, a.lines).let { assertTrue(it, "- শপথ ১৭ এপ্রিল\n+1 গঠন ১০ এপ্রিল\n+2 স্থান মেহেরপুর\nTip: আগে গঠন, পরে শপথ।" in it && "\"drop\":[]" in it) }; assertFalse("drop" in item(null, a.lines.take(1)))
        assertEquals(setOf(2, 0), Making.parseChecks("""{"checks":[{"id":1,"ok":true,"problem":"null","drop":["+2","tip"]}]}""").getValue(1).let { assertNull(it.problem); it.drop })
        assertEquals(listOf(a.lines[0], a.lines[1]) to listOf(a.lines[2]), Making.without(a.lines, setOf(2, 0))); assertEquals(a.lines to emptyList<String>(), Making.without(a.lines, emptySet()))
    }

    @Test fun writtenQuestionsAreRepeatsOnlyWhenTheirEndAgreesToo() {
        val head = "নিচের বাক্যগুলোর ভুল সংশোধন করে আবার লিখুন এবং কেন ভুল তা এক বাক্যে বলুন। "
        assertEquals(QuestionMatch.SAME, Repeats.sameWritten("মুজিবনগর সরকারের গঠন ও গুরুত্ব আলোচনা করুন।", "মুজিবনগর সরকারের গঠন ও গুরুত্ব আলোচনা করুন"))
        assertNotEquals("two parts of one question", QuestionMatch.SAME, Repeats.sameWritten(head + "(ক) সে আরোগ্য হয়েছে।", head + "(খ) আমার কথাই প্রমাণ হলো।"))
        assertNotEquals(QuestionMatch.SAME, Repeats.sameWritten("একটি সংখ্যার ২৫% কত হলে সংখ্যাটি ৮০ হবে?", "একটি সংখ্যার ২০% কত হলে সংখ্যাটি ৮০ হবে?"))
        val f = Finder(); f.put(Stored(1, "মুজিবনগর সরকারের গঠন ও গুরুত্ব আলোচনা করুন।", emptyList(), true))
        assertEquals(QuestionMatch.SAME, f.find("মুজিবনগর সরকারের গঠন ও গুরুত্ব আলোচনা করুন।", listOf("একটি নতুন তথ্য"), true)!!.second); assertEquals("asked with options it is another question", QuestionMatch.RELATED, f.find("মুজিবনগর সরকারের গঠন ও গুরুত্ব আলোচনা করুন।", listOf("ক", "খ"))!!.second)
    }

    @Test fun writtenAnswersComeInPortions() {
        fun q(form: String?, marks: Int? = null) = Question(1, Kind.WRITTEN, "q", emptyList(), null, PrintedKey.Missing, Status.NEEDS_REVIEW, null, null, null, null, null, null, false, null, true, null, null, 0, null, null, null, null, false, false, form, marks)
        assertEquals(8, Written.together(List(12) { q("short") }).size); assertEquals(2, Written.together(List(5) { q("long") }).size); assertEquals(listOf("translate", "translate", "sum", "short"), Written.together(listOf(q("translate"), q("translate"), q("sum"), q(null), q("sum"))).map { it.form ?: "short" })
        assertEquals(5, Written.marks(q(null))); assertEquals(12, Written.minutes(q("long", 10))); assertEquals(2, Written.minutes(q("short", 1))); assertEquals(25, Written.minutes(q("long")))
        assertTrue(Written.known(60)); assertTrue(Written.known(1)); assertFalse(Written.known(59)); assertFalse(Written.known(null)); assertFalse(Written.known(0))
        Written.prompt(listOf(q("long", 20), q("sum"))).let { assertTrue(it, "1. [long, 20 marks] q" in it && "2. [sum] q" in it); assertFalse("wrong" in it) }
        // What the source prints is the base. An answer the person does not like is shown to the AI.
        val given = q("short").copy(explanation = "ছাপা উত্তর", source = "printed", options = listOf("একটি তথ্য")); assertEquals("ছাপা উত্তর\nএকটি তথ্য", Written.printed(given)); assertTrue("Printed answer: ছাপা উত্তর\nএকটি তথ্য" in Written.prompt(listOf(given))); assertTrue("\"wrong\":null" in Written.prompt(listOf(given)))
        val old = q("short").copy(id = 4, explanation = "আগের উত্তর", source = "ai", old = "ছাপা উত্তর"); Written.prompt(listOf(old), setOf(4L)).let { assertTrue("Printed answer: ছাপা উত্তর" in it && "wants a better one, easier to understand and to remember: আগের উত্তর" in it) }; assertFalse("wants a better one" in Written.prompt(listOf(old)))
        Written.parse("""{"answers":[{"id":1,"p":["এক"," "],"x":"উত্তর"},{"id":2,"p":[],"x":["১) ধাপ","২) ফল"]},{"id":3,"p":["x"],"x":""}]}""").let { assertEquals(setOf(1, 2), it.keys); assertEquals(listOf("এক"), it[1]!!.points); assertEquals("১) ধাপ\n২) ফল", it[2]!!.text) }
        Reading.parse("""{"questions":[{"n":3,"q":"অনুবাদ করুন: The sun rises.","o":[],"key":null,"x":null,"written":true,"form":"translate","m":"১০"},{"n":4,"q":"রচনা লিখুন","o":[],"written":true,"form":"poem","m":0}]}""")!!.questions.let { assertEquals("translate", it[0].form); assertEquals(10, it[0].marks); assertNull(it[1].form); assertNull(it[1].marks) }
        assertTrue("\"form\": \"sum\"" in Reading.imagePrompt()); assertFalse("\"form\"" in Reading.imagePrompt(setOf(Kind.MCQ))); assertTrue("each part is a question of its own" in Reading.typedPrompt(listOf("x"), null, setOf(Kind.WRITTEN)))
    }

    @Test fun whatIsReadAloudChangesTheVoiceWithTheScript() {
        fun s(t: String) = Listening.split(t).map { (if (it.english) "en:" else "bn:") + it.text }
        assertEquals(listOf("bn:মুজিবনগর সরকার শপথ নেয় ১৭ এপ্রিল ১৯৭১।"), s("মুজিবনগর সরকার শপথ নেয় [[১৭ এপ্রিল ১৯৭১]]।"))
        assertEquals(listOf("en:Abandon", "bn:শব্দের অর্থ কী?"), s("‘Abandon’ শব্দের অর্থ কী?")); assertEquals(listOf("bn:পরিত্যাগ করা", "en:to leave completely"), s("পরিত্যাগ করা, to leave completely"))
        assertEquals(listOf("en:He is good blank mathematics."), s("He is good ___ mathematics.")); assertEquals(listOf("bn:ঢাকা খালি ঘর রাজধানী"), s("ঢাকা ____ রাজধানী")); assertEquals(emptyList<String>(), s(" … ")); assertEquals(listOf("bn:১৯৭১"), s("১৯৭১"))
        fun q(kind: String, text: String, options: List<String>, answer: Int? = null, subject: String = "english", why: String? = null) = Question(7, kind, text, options, answer, PrintedKey.Missing, Status.VERIFIED, null, why, null, null, subject, null, false, null, true, null, null, 1, null, null, null, null, false, false)
        Listening.item(q("mcq", "রাজধানী কোনটি?", listOf("ঢাকা", "খুলনা"), 0))!!.let { assertEquals("ঢাকা", it.answer); assertEquals("ঢাকা", it.reply.single().text) }
        Listening.item(q("mcq", "নিচের কোনটি পদ্মার শাখা নদী?", listOf("কুমার", "তিস্তা", "সুরমা"), 0))!!.let { assertEquals(listOf("নিচের কোনটি পদ্মার শাখা নদী?", "কুমার।", "তিস্তা।", "সুরমা।"), it.ask.map { p -> p.text }); assertEquals("কুমার", it.reply.single().text); assertTrue("\n– তিস্তা" in it.show) }
        for (t in listOf("কোনটি মৌলিক পদার্থ নয়?", "কোন বাক্যটি ঠিক?" to "উপরের সবগুলো", "Which of the following is a noun?", "Choose the correct sentence.", "কোনটি সঠিক?")) { val (text, answer) = if (t is Pair<*, *>) t.first.toString() to t.second.toString() else t.toString() to "x y"; assertEquals(text, 3, Listening.item(q("mcq", text, listOf(answer, "b c"), 0))!!.ask.size) }
        for (t in listOf("বাংলাদেশের জাতীয় ফুল কোনটি?", "Who wrote Hamlet?")) assertEquals(t, 1, Listening.item(q("mcq", t, listOf("ab", "cd"), 0))!!.ask.size)
        for (t in listOf("কোন বানানটি শুদ্ধ?", "Choose the correct spelling :", "Which word is correctly spelt?")) assertNull(t, Listening.item(q("mcq", t, listOf("ab", "cd"), 0)))
        assertNull("a calculation is not for the ears", Listening.item(q("mcq", "২ + ২ কত?", listOf("৪", "৫"), 0, "math"))); assertNull(Listening.item(q("mcq", "নেই", listOf("ক", "খ"), null)))
        assertEquals(listOf("পরিত্যাগ করা", "to leave", "He had to abandon it."), Listening.item(q("word", "Abandon", listOf("পরিত্যাগ করা; to leave", "desert", "", "He had to abandon it.")))!!.reply.map { it.text })
        assertEquals(2, Listening.item(q("note", "শপথ", listOf("এক [[দুই]]", "তিন")))!!.reply.size); assertEquals("উত্তর", Listening.item(q("written", "কেন?", emptyList(), why = "উত্তর"))!!.answer); assertNull(Listening.item(q("written", "কেন?", emptyList())))
    }
}
