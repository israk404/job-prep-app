package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*
import kotlin.math.roundToInt

/** A topic is a chapter of the person's own book: what the bank holds of it, how much of that is known, and which topic is worth the next hour. */
class Topics(private val store: Store, private val study: Study, private val adding: Adding) {
    private val db = store.db

    private companion object {
        /** A topic with fewer things to learn is no work of its own. */
        const val LEAST = 5
        const val WELL = 0.8
        /** After this many days without an answer another topic is proposed. */
        const val PATIENCE = 4
        /** In calculations there are rules to learn, not facts. */
        val NO_FACTS = setOf("mental")
    }

    /** [all]: everything that can be learned. [met]: learned at least once. [known]: how many would likely be remembered now. [last]: the last day with an answer. */
    class State(val subject: String, val topic: String, val all: Int, val met: Int, val known: Double, val last: Long) {
        /** Nothing new is left, and most of it would be remembered. */
        val mastered get() = met >= all && known >= WELL * all
    }

    fun states(subject: String? = null, topic: String? = null): List<State> {
        val where = StringBuilder(Study.LEARN).append(" AND q.subject IS NOT NULL"); val args = mutableListOf<Any?>()
        subject?.let { where.append(" AND q.subject = ?"); args += it }
        topic?.let { where.append(" AND COALESCE(q.topic, '') = ?"); args += it }
        class Met(var n: Int = 0, var known: Double = 0.0, var last: Long = 0)
        val t = study.today(); val met = HashMap<Pair<String, String>, Met>()
        db.query("SELECT q.subject, COALESCE(q.topic, ''), c.stability, c.last FROM card c JOIN question q ON q.id = c.question_id WHERE $where", *args.toTypedArray()) { r ->
            met.getOrPut(r.text(0)!! to r.text(1)!!) { Met() }.let { m -> m.n++; m.known += Fsrs.recall(t - r.long(3), r.real(2)); m.last = maxOf(m.last, r.long(3)) }
        }
        return db.query("SELECT q.subject, COALESCE(q.topic, ''), COUNT(*) FROM question q WHERE $where GROUP BY 1, 2", *args.toTypedArray()) { r ->
            val m = met[r.text(0)!! to r.text(1)!!] ?: Met()
            State(r.text(0)!!, r.text(1)!!, r.int(2), m.n, m.known, m.last)
        }
    }

    /**
     * The topic to work on next: where the most marks can still be won. It stays while the person works on it, and changes when it is mastered or was left alone for some days.
     * [skip]: the person wants another one, so the next best takes its place.
     */
    fun next(skip: Boolean = false): State? {
        val t = study.today()
        val had = store.setting(NOW)?.split("|", limit = 3)?.takeIf { it.size == 3 }
        val now = had?.let { states(it[1], it[2]).firstOrNull() }
        if (!skip && now != null && !now.mastered && t - maxOf(now.last, had[0].toLongOrNull() ?: 0L) < PATIENCE) return now
        val weights = study.mix.weights(); val all = states().filter { it.topic.isNotEmpty() && it.subject != Subjects.OTHER }
        val size = all.groupBy { it.subject }.mapValues { (_, l) -> l.sumOf { it.all } }
        fun worth(s: State) = maxOf(weights[s.subject] ?: 0.0, Mix.LEAST) * s.all / size.getValue(s.subject) * (1 - s.known / s.all)
        val ranked = all.filter { it.all >= LEAST && !it.mastered }.sortedByDescending(::worth)
        fun same(s: State) = had != null && s.subject == had[1] && s.topic == had[2]
        val pick = when {
            ranked.isEmpty() -> null
            skip -> ranked[(ranked.indexOfFirst(::same) + 1) % ranked.size]
            // After one topic another subject comes as a change, unless there is much more to win in the same one.
            else -> ranked.filter { !same(it) }.maxByOrNull { worth(it) * if (it.subject == had?.get(1)) 0.5 else 1.0 } ?: ranked.first()
        }
        store.set(NOW, pick?.let { "$t|${it.subject}|${it.topic}" })
        return pick
    }

    private val NOW = "topic.now"
    private fun isNow(subject: String, topic: String) = store.setting(NOW)?.substringAfter('|') == "$subject|$topic"

    fun json(s: State) = buildJsonObject { put("subject", s.subject); put("name", Subjects.find(s.subject)?.name); put("topic", s.topic); put("all", s.all); put("met", s.met); put("known", s.known.roundToInt()) }

    /** One subject with its topics, in the order of the list of subjects. */
    fun subject(code: String): JsonElement {
        val s = Subjects.find(code) ?: throw Refused("This subject does not exist."); val all = states(s.code)
        return buildJsonObject {
            put("code", s.code); put("name", s.name); put("all", all.sumOf { it.all }); put("met", all.sumOf { it.met }); put("known", all.sumOf { it.known }.roundToInt())
            putJsonArray("topics") { all.sortedBy { x -> s.topics.indexOf(x.topic).let { if (it < 0) if (x.topic.isEmpty()) 1000 else 999 else it } }.forEach { add(json(it)) } }
        }
    }

    /** Everything about one topic. The questions come through the ordinary list. */
    fun page(code: String, topic: String): JsonElement {
        val s = Subjects.find(code) ?: throw Refused("This subject does not exist."); val t = study.today()
        val state = states(s.code, topic).firstOrNull() ?: State(s.code, topic, 0, 0, 0.0, 0)
        return buildJsonObject {
            json(state).forEach { (k, v) -> put(k, v) }
            put("now", isNow(s.code, topic)); put("new", state.all - state.met)
            put("due", db.count("SELECT COUNT(*) FROM card c JOIN question q ON q.id = c.question_id WHERE c.hold = 0 AND c.due <= $t AND c.last < $t AND ${Study.LEARN} AND q.subject = ? AND COALESCE(q.topic, '') = ?", s.code, topic))
            for (kind in listOf(Kind.NOTE, Kind.WORD)) putJsonArray(kind) {
                store.questions("WHERE q.review = 1 AND q.kind = '$kind' AND q.subject = ? AND COALESCE(q.topic, '') = ? ORDER BY COALESCE(q.reviewed, q.created), q.id LIMIT 200", s.code, topic).forEach { q -> addJsonObject { put("id", q.id); put("text", q.text); putJsonArray("options") { q.options.forEach { add(it) } }; put("tip", q.tip) } }
            }
            // Questions to be answered on paper have their own place on the page.
            putJsonArray(Kind.WRITTEN) {
                store.questions("WHERE ${Written.WHERE} AND q.subject = ? AND COALESCE(q.topic, '') = ? ORDER BY COALESCE(q.reviewed, q.created), q.id LIMIT 100", s.code, topic).forEach { q -> addJsonObject { put("id", q.id); put("text", q.text); put("form", Written.form(q)); put("marks", Written.marks(q)); put("answered", q.explanation != null); put("percent", study.lastTime(q.id)) } }
            }
            // Facts that stand in no note yet.
            put("loose", if (topic.isEmpty() || s.code in NO_FACTS || s.code == Subjects.OTHER) 0 else adding.loose(s.code, topic).size)
            put("makes", if (topic in Subjects.WORDS) Kind.WORD else Kind.NOTE)
            // What was missed here, for another AI that explains the topic.
            putJsonArray("missed") { store.questions(", card c WHERE c.question_id = q.id AND c.hold = 0 AND ${Study.MISSED} AND ${Study.USABLE} AND q.subject = ? AND COALESCE(q.topic, '') = ? ORDER BY c.lapses DESC, c.last DESC LIMIT 6", s.code, topic).forEach { add(it.text.take(160) + " → " + it.options[it.answer!!]) } }
            // Notes that are being made right now, and notes that wait for the person.
            put("making", db.query("SELECT heading FROM page WHERE mode = 'typed' AND state = 'queue' AND heading IS NOT NULL") { it.text(0)!! }.mapNotNull(Reading::jsonIn).count { it["subject"].text() == s.code && it["topic"].text().orEmpty() == topic })
            put("waiting", db.count("SELECT COUNT(*) FROM question WHERE review = 0 AND kind IN ('note', 'word') AND subject = ? AND COALESCE(topic, '') = ?", s.code, topic))
        }
    }
}
