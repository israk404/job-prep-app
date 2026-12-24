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
        val p = Reading.parse("Here it is:\n```json\n{\"exam\":null,\"book\":null,\"page\":\"১২\",\"questions\":[{\"n\":\"৫\",\"q\":\"$capital\",\"o\":[\"ক) ঢাকা\",\"খুলনা\"],\"key\":\"ক\",\"x\":null}]}\n```")!!
        assertEquals(12, p.bookPage); assertEquals(5, p.questions[0].number); assertEquals("ঢাকা", p.questions[0].options[0])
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

    private val nurse = ExamHeading("Nurse Exam", null, 2023, null, null, null)
    private val bank = ExamHeading("Bank Exam", null, 2022, null, null, null)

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
}
