package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.ZoneId

/**
 * Current affairs. The AIs this app pays for do not know the newest facts, so another AI that can search the web collects them:
 * the app writes the request, the person gives it to ChatGPT and pastes the answer. Each fact names its source and waits in Review.
 */
class News(private val store: Store) {
    private val db = store.db

    companion object {
        /** Marks an explanation that comes from the web. */
        const val WEB = "web"
        private val TOPIC = mapOf("bangladesh" to "সাম্প্রতিক বাংলাদেশ", "world" to "সাম্প্রতিক বিশ্ব")
        private val LINK = Regex("https?://[^\\s\"<>\\[\\]]+")
        /** What ChatGPT hangs on every address. */
        private val TAG = Regex("[?&]utm_source=[^&#]*")
        /** The address a fact came from. */
        fun link(note: String?): String? = note?.let { LINK.find(it)?.value }?.trimEnd('.', ',', ';')?.let { if ('(' in it) it else it.trimEnd(')') }?.replace(TAG, "")
        /** Marks of a source that some AIs write into the middle of a sentence. */
        private val MARK = Regex("【[^】]*】|:contentReference\\[[^\\]]*\\]\\{[^}]*\\}|\\s*\\[\\d{1,2}\\](?=\\s|[।.,]|$)")
        private fun clean(s: String?) = s?.replace(MARK, "")?.trim().orEmpty()

        /** Where the bracket at [from] is closed again, or null when the text ends before. */
        private fun closing(s: String, from: Int): Int? {
            var depth = 0; var quoted = false; var i = from
            while (i < s.length) {
                val c = s[i]
                if (quoted) { if (c == '\\') i++ else if (c == '"') quoted = false }
                else when (c) { '"' -> quoted = true; '{' -> depth++; '}' -> if (--depth == 0) return i }
                i++
            }
            return null
        }

        /** Every complete question in a pasted text, also when the answer was cut off in the middle or came in several parts. */
        fun items(text: String): List<JsonObject> {
            val out = mutableListOf<JsonObject>(); var i = 0
            while (true) {
                i = text.indexOf('{', i); if (i < 0) return out
                val end = closing(text, i); val o = end?.let { Reading.jsonIn(text.substring(i, it + 1)) }; val list = o?.get("items") as? JsonArray
                when { list != null -> { list.forEach { if (it is JsonObject) out += it }; i = end + 1 }; o != null && "q" in o -> { out += o; i = end + 1 }; else -> i++ }
            }
        }

        fun prompt(from: LocalDate, to: LocalDate, count: Int): String = """
I prepare for government job exams in Bangladesh, such as BCS, bank and primary school. Search the web and collect the current affairs from $from to $to that such exams are likely to ask about.

- Use only facts that you find on the web now, on reliable pages: Prothom Alo, The Daily Star, BSS, Bangladesh government pages, BBC, Reuters, UN pages. Do not use your memory. If you cannot search the web, say so and stop.
- About $count facts, the most likely ones for an exam first, about half on Bangladesh and half on the world: who took which office, elections, new laws, budget and economy, big projects, awards and prizes, sports, summits and where they were held, ranks and indexes, treaties, science and space, deaths of famous people, special days and their themes.
- Write one multiple-choice question for each fact, in Bangla, short, in the way these exams ask: four options of the same kind, exactly one of them right, no "all of these". Put the date or year into the question where the answer can change later. Change the place of the right answer from question to question.
- "x" is one Bangla sentence with the fact and its date. "date" is the day it happened. "url" is the page where you read it. Put no other source marks into the texts.

Answer with one code block that holds only a JSON in exactly this form:
{"job_prep_news":1,"items":[{"q":"","o":["","","",""],"a":"ক","x":"","s":"bangladesh","date":"$to","url":"https://"}]}
"s" is bangladesh, world, science, computer or other.
""".trim()
    }

    private fun today(): LocalDate = store.now().atZone(ZoneId.systemDefault()).toLocalDate()

    /** The first day that was not asked for yet, at most half a year back. */
    fun since(): LocalDate = (store.setting("news.until")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.plusDays(1) ?: today().minusMonths(1)).coerceIn(today().minusMonths(6), today())

    /** The text for ChatGPT, for the last [months] months or since the last time. */
    fun ask(months: Int?, count: Int): String {
        val to = today(); val from = if (months == null) since() else to.minusMonths(months.toLong().coerceIn(1, 12))
        store.set("news.asked", to.toString())
        return prompt(minOf(from, to.minusDays(1)), to, count.coerceIn(5, 60))
    }

    class Taken(val added: Int, val had: Int, val bad: Int)

    /** Reads the pasted answer. What has no clear answer or no source is not taken. */
    fun take(text: String): Taken {
        if ('{' !in text) throw Refused("No JSON was found in this text. Copy the whole answer, from the first { to the last }.")
        // On some phones the quotation marks are changed while copying.
        val items = items(text).ifEmpty { items(text.replace('“', '"').replace('”', '"')) }
        if ("job_prep_news" !in text || items.isEmpty()) throw Refused("This is not the answer to the app’s request. Give the copied text to ChatGPT and paste its whole answer.")
        var added = 0; var had = 0; var bad = 0
        val time = store.now().toEpochMilli(); val name = "Current affairs, " + java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", java.util.Locale.ENGLISH).format(today())
        db.together {
            val batch = db.insert("INSERT INTO batch(created, grouped, makes, way) VALUES(?, 1, 'mcq', 'none')", time)
            val file = db.insert("INSERT INTO file(sha, name, kind, pages, created) VALUES(?, ?, 'text', 1, ?)", "news-$time", name, time)
            val page = db.insert("INSERT INTO page(batch_id, file_id, no, part, mode, text, whole, images, state, created) VALUES(?, ?, 1, 0, 'typed', '', 1, 0, 'done', ?)", batch, file, time)
            for (r in items) {
                val q = clean(r["q"].text()); val options = (r["o"] as? JsonArray).orEmpty().map { Reading.withoutLabel(clean(it.text())) }
                val right = (Reading.key(r["a"].text()) as? PrintedKey.Option)?.index; val url = link(r["url"].text())
                if (!Answers.isComplete(q, options) || right == null || right >= options.size || url == null || Misread.identicalOptions(options)) { bad++; continue }
                if (store.finder.find(q, options)?.second == QuestionMatch.SAME) { had++; continue }
                val subject = Subjects.find(r["s"].text())?.code ?: Subjects.OTHER; val day = r["date"].text()?.trim()?.take(20).orEmpty()
                store.fromWeb(q, options, right, clean(r["x"].text()).ifEmpty { options[right] }, listOf(url, day).filter { it.isNotEmpty() }.joinToString(" "), subject, TOPIC[subject], page)
                added++
            }
            if (added == 0) { db.run("DELETE FROM page WHERE id = ?", page); db.run("DELETE FROM file WHERE id = ?", file); db.run("DELETE FROM batch WHERE id = ?", batch) }
            if (added + had > 0) store.setting("news.asked")?.let { store.set("news.until", it) }
        }
        return Taken(added, had, bad)
    }

    /** True when the person has collected news before, but not for a month. */
    fun due(): Boolean = store.setting("news.until")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { it <= today().minusDays(30) } == true

    fun state(): JsonElement = buildJsonObject {
        put("until", store.setting("news.until")); put("since", since().toString()); put("today", today().toString())
        put("all", db.count("SELECT COUNT(*) FROM question WHERE source = '$WEB' AND review = 1")); put("waiting", db.count("SELECT COUNT(*) FROM question WHERE source = '$WEB' AND review = 0"))
    }
}
