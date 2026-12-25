package com.israk.jobprep.core

class Subject(val code: String, val name: String, vararg val topics: String)

/** The folders questions are filed into. */
object Subjects {
    const val OTHER = "other"
    /** Topics whose questions are about single words, so they become word cards and not notes. */
    val WORDS = setOf("Vocabulary", "Idioms and Phrases", "বাগধারা ও প্রবাদ", "সমার্থক ও বিপরীত শব্দ", "এক কথায় প্রকাশ", "পারিভাষিক শব্দ ও অনুবাদ")

    val all = listOf(
        Subject("bangla", "বাংলা", "সাহিত্যিক ও সাহিত্যকর্ম", "প্রাচীন ও মধ্যযুগের সাহিত্য", "ধ্বনি ও বর্ণ", "সন্ধি", "সমাস", "কারক ও বিভক্তি", "শব্দ ও পদ", "প্রত্যয় ও উপসর্গ", "বানান ও বাক্য শুদ্ধি", "বাগধারা ও প্রবাদ", "সমার্থক ও বিপরীত শব্দ", "এক কথায় প্রকাশ", "পারিভাষিক শব্দ ও অনুবাদ", "রচনা ও ভাবসম্প্রসারণ", "সারাংশ, পত্র ও প্রতিবেদন"),
        Subject("english", "English", "Parts of Speech", "Tense and Verb", "Preposition", "Voice and Narration", "Sentence and Clause", "Correction", "Vocabulary", "Idioms and Phrases", "Spelling", "Literature", "Translation", "Essay and Paragraph", "Letter, Summary and Comprehension"),
        Subject("bangladesh", "বাংলাদেশ বিষয়াবলি", "প্রাচীন ও ব্রিটিশ আমল", "ভাষা আন্দোলন থেকে ১৯৭০", "মুক্তিযুদ্ধ", "সংবিধান ও সরকার", "অর্থনীতি ও বাণিজ্য", "কৃষি ও সম্পদ", "জনসংখ্যা ও নৃগোষ্ঠী", "সংস্কৃতি, খেলা ও পুরস্কার", "প্রতিষ্ঠান ও স্থাপনা", "সাম্প্রতিক বাংলাদেশ"),
        Subject("world", "আন্তর্জাতিক বিষয়াবলি", "সংস্থা ও জোট", "ইতিহাস ও যুদ্ধ", "চুক্তি ও সনদ", "দেশ, রাজধানী ও মুদ্রা", "ভূ-রাজনীতি", "পুরস্কার ও খেলা", "সাম্প্রতিক বিশ্ব"),
        Subject("geography", "ভূগোল, পরিবেশ ও দুর্যোগ", "বাংলাদেশের ভূগোল", "বিশ্ব ভূগোল", "জলবায়ু ও পরিবেশ", "দুর্যোগ ব্যবস্থাপনা"),
        Subject("science", "সাধারণ বিজ্ঞান", "পদার্থবিজ্ঞান", "রসায়ন", "জীববিজ্ঞান", "স্বাস্থ্য ও পুষ্টি", "মহাকাশ ও আধুনিক বিজ্ঞান"),
        Subject("computer", "কম্পিউটার ও তথ্যপ্রযুক্তি", "হার্ডওয়্যার", "সফটওয়্যার ও অপারেটিং সিস্টেম", "সংখ্যা পদ্ধতি ও লজিক", "নেটওয়ার্ক ও ইন্টারনেট", "ডেটাবেজ ও প্রোগ্রামিং", "নিরাপত্তা ও নতুন প্রযুক্তি"),
        Subject("math", "গণিত", "সংখ্যা, ল.সা.গু ও গ.সা.গু", "শতকরা", "লাভ-ক্ষতি", "সুদকষা", "অনুপাত ও মিশ্রণ", "গড় ও বয়স", "কাজ, সময় ও গতিবেগ", "বীজগণিত", "সূচক, লগারিদম ও ধারা", "জ্যামিতি ও পরিমিতি", "ত্রিকোণমিতি", "সেট, বিন্যাস ও সম্ভাবনা"),
        Subject("mental", "মানসিক দক্ষতা", "ধারা ও সম্পর্ক", "যুক্তি ও সমস্যা সমাধান", "চিত্র ও স্থানিক", "ভাষাগত দক্ষতা", "ঘড়ি, দিক ও ক্যালেন্ডার"),
        Subject("ethics", "নৈতিকতা, মূল্যবোধ ও সুশাসন", "মূল্যবোধ ও নৈতিকতা", "সুশাসন"),
        Subject("technical", "পেশাগত ও কারিগরি", "নার্সিং ও চিকিৎসা", "প্রকৌশল", "কৃষি", "শিক্ষা", "আইন", "ব্যাংকিং ও হিসাব", "অন্যান্য"),
        Subject(OTHER, "অন্যান্য")
    )

    private val byCode = all.associateBy { it.code }

    /** Other words the AIs use for a subject. The first group that has a word of the reply wins, so clear words come first. */
    private val words: List<Pair<String, Set<String>>> = listOf(
        "computer" to "computer ict it cs programming technology কম্পিউটার তথ্যপ্রযুক্তি আইসিটি প্রযুক্তি",
        "mental" to "mental iq reasoning aptitude logic logical analytical puzzle মানসিক দক্ষতা যুক্তি",
        "math" to "math maths mathematics mathematical arithmetic algebra geometry trigonometry numerical quantitative গণিত পাটিগণিত বীজগণিত জ্যামিতি ত্রিকোণমিতি",
        "ethics" to "ethics ethical moral morality values governance নৈতিকতা মূল্যবোধ সুশাসন",
        "geography" to "geography geographical environment environmental climate disaster ভূগোল পরিবেশ দুর্যোগ জলবায়ু",
        "english" to "english eng ইংরেজি ইংরেজী ইংলিশ",
        "bangla" to "bangla bengali ben বাংলা",
        "bangladesh" to "bangladesh bangladeshi bd national constitution liberation বাংলাদেশ মুক্তিযুদ্ধ সংবিধান",
        "world" to "world international global foreign আন্তর্জাতিক বিশ্ব বৈশ্বিক",
        "science" to "science scientific physics chemistry biology health বিজ্ঞান পদার্থবিজ্ঞান রসায়ন জীববিজ্ঞান স্বাস্থ্য",
        "technical" to "technical professional vocational nursing nurse medical engineering law legal accounting banking finance agriculture teaching education পেশাগত কারিগরি নার্সিং প্রকৌশল আইন হিসাববিজ্ঞান ব্যাংকিং",
        OTHER to "other others miscellaneous misc অন্যান্য"
    ).map { (code, w) -> code to w.split(' ').map { key(it) }.toSet() }

    private fun key(s: String) = BanglaText.tidy(s).lowercase()
    private val between = Regex("[^\\p{L}\\p{M}]+")

    /** The subject meant by [name]: its code, its name, or any common word for it, in English or Bangla. */
    fun find(name: String?): Subject? {
        val t = name?.let { key(it.trim()) }?.ifEmpty { null } ?: return null
        byCode[t]?.let { return it }
        all.firstOrNull { key(it.name) == t }?.let { return it }
        val said = t.split(between).filter { it.isNotEmpty() }
        return words.firstOrNull { (_, w) -> said.any { it in w } }?.let { byCode[it.first] }
    }

    // ---- telling the two languages apart without an AI ----

    /** Matches where a word begins with one of these, whatever ending it has. */
    private fun starts(vararg w: String) = Regex("(?<![\u0980-\u09FF])(" + w.joinToString("|") { BanglaText.tidy(it) } + ")")

    /** Words that only stand in questions about a language. Some words, such as সন্ধি, also mean other things, so they need company. */
    private val language = starts("সমার্থক", "প্রতিশব্দ", "বিপরীত শব্দ", "বিপরীতার্থ", "শুদ্ধ বানান", "বানানটি শুদ্ধ", "বানান শুদ্ধ", "বানানটি সঠিক", "সঠিক বানান", "কোন বানান", "শুদ্ধ বাক্য", "বাক্যটি শুদ্ধ")
    private val bangla = starts("সন্ধি বিচ্ছেদ", "সন্ধিবিচ্ছেদ", "স্বরসন্ধি", "ব্যঞ্জনসন্ধি", "বিসর্গসন্ধি", "বিসর্গ সন্ধি", "সমাস", "ব্যাসবাক্য", "কারক", "বিভক্তি", "প্রকৃতি-প্রত্যয়", "প্রকৃতি প্রত্যয়", "প্রকৃতি ও প্রত্যয়", "কৃৎ প্রত্যয়", "তদ্ধিত", "উপসর্গ", "অনুসর্গ", "তৎসম", "তদ্ভব", "বাগধারা", "এক কথায়", "এককথায়", "ধ্বনি পরিবর্তন", "ধ্বনিতত্ত্ব", "রূপতত্ত্ব", "স্বরধ্বনি", "ব্যঞ্জনধ্বনি", "যুক্তবর্ণ", "যুক্তাক্ষর", "ণত্ব", "ষত্ব", "কাব্যগ্রন্থ", "উপন্যাস", "ঔপন্যাসিক", "ছোটগল্প", "ছদ্মনাম", "চর্যাপদ", "মঙ্গলকাব্য", "বাংলা ব্যাকরণ", "বাংলা সাহিত্য", "বাংলা ভাষা", "যতি চিহ্ন", "পরিভাষা", "পারিভাষিক")
    /** Names of grammar terms, as they stand among the options. */
    private val terms = starts("তৎপুরুষ", "কর্মধারয়", "বহুব্রীহি", "দ্বিগু", "অব্যয়ীভাব", "কর্তৃকারক", "কর্মকারক", "করণ কারক", "অপাদান", "অধিকরণ", "স্বরসঙ্গতি", "স্বরসংগতি", "সমীভবন", "অপিনিহিতি", "অভিশ্রুতি", "ধ্বনি বিপর্যয়", "বিপ্রকর্ষ", "তৎসম", "তদ্ভব", "অর্ধ-তৎসম", "অর্ধতৎসম")
    private val english = Regex("\\b(synonyms?|antonyms?|correctly spelt|correct spelling|spelt|prepositions?|active voice|passive voice|narration|indirect speech|direct speech|nouns?|pronouns?|verbs?|adverbs?|adjectives?|conjunctions?|gerund|participle|infinitive|clause|idioms?|phrases?|correct sentence|parts? of speech|singular|plural|suffix|prefix|tense)\\b", RegexOption.IGNORE_CASE)
    private val latin = Regex("[A-Za-z]{2,}")
    private val quoted = Regex("[‘’'\"“”`]\\s*[A-Za-z][A-Za-z ,.-]{2,}[‘’'\"“”`]")

    /** Only for clear cases: a question about words or grammar is Bangla or English, whatever else was said about it. */
    fun language(question: String, options: List<String>): String? {
        val q = BanglaText.tidy(question); val o = options.joinToString(" ")
        val letters = question + o
        val latinOptions = options.count { latin.containsMatchIn(it) } * 2 > options.size
        val asksInLatin = letters.count { it in 'a'..'z' || it in 'A'..'Z' } > 3 * letters.count { it in '\u0980'..'\u09FF' }
        return when {
            language.containsMatchIn(q) -> if (latinOptions || quoted.containsMatchIn(question)) "english" else "bangla"
            english.containsMatchIn(question) && (asksInLatin || latinOptions) -> "english"
            bangla.containsMatchIn(q) && !latinOptions || options.count { terms.containsMatchIn(BanglaText.tidy(it)) } >= 2 -> "bangla"
            else -> null
        }
    }

    private val sums = setOf("math", "computer", "science")

    /** One subject out of what the AIs said. Two that agree are believed; clear words about a language settle a doubt. */
    fun settle(said: List<String>, clear: String?): String? {
        val known = said.filter { it != OTHER }
        known.groupingBy { it }.eachCount().entries.firstOrNull { it.value >= 2 }?.let { return it.key }
        if (clear != null && (clear in known || known.none { it in sums })) return clear
        return known.firstOrNull() ?: said.firstOrNull()
    }

    val forPrompt: String = all.joinToString("\n", postfix = "\n") { s ->
        s.code + " (" + s.name + ")" + if (s.topics.isEmpty()) "" else ": " + s.topics.withIndex().joinToString("; ") { "${it.index + 1} ${it.value}" }
    }

    /** How to choose, said the same way in every request. */
    const val RULES = "\"s\" is the subject code and \"t\" the topic number from the list below; use 0 when no topic fits. Choose the subject by what the question tests, not by the language it is written in: " +
        "words, grammar, spelling, writers and books of Bangla are always bangla; words, grammar, spelling, writers and books of English are always english, even when asked in Bangla; a calculation is math, a puzzle or series is mental. " +
        "Use other only when no subject fits at all.\n"
}
