package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** What happens when an app is opened. [why]: null when it may open, else ask, night, sheet or milestone. [seconds]: free time that is left, or null when none is counted. [text]: what the person reads, or for the report why it is open. [to]: the screen that helps to open it. */
class Door(val why: String?, val price: Int = 0, val minutes: Int = 0, val seconds: Int? = null, val text: String = "", val to: String = "today") { val open get() = why == null }

/** Adds up how long each app was open, from what Android noted. [day] tells to which day a moment belongs. */
class ScreenTime(private val day: (Long) -> Long) {
    private val sums = HashMap<Long, HashMap<String, Long>>()
    private var app: String? = null
    private var since = 0L

    /** [type]: 1 an app came to the front, 2 it left; 16, 17 and 26: the screen went dark, was locked, or the phone was switched off. */
    fun event(time: Long, type: Int, name: String) {
        if (type == 1 && name == app || type !in listOf(1, 2, 16, 17, 26) || type == 2 && name != app) return
        app?.let { a -> sums.getOrPut(day(since)) { HashMap() }.merge(a, (time - since).coerceAtLeast(0), Long::plus) }
        app = name.takeIf { type == 1 }; since = time
    }

    /** Milliseconds for every app on one day. */
    fun of(day: Long): Map<String, Long> = sums[day].orEmpty()
}

/** Questions that must all be answered right. A wrong one shows its answer and comes back at the end, with its options mixed anew. */
class Round(private val study: Study, wanted: Int, private val mode: String, val made: Long) {
    private val queue = study.short(wanted).toMutableList()
    private val met = HashSet<Long>()
    val need = queue.size
    val right get() = need - queue.size
    val now: Shown? get() = queue.firstOrNull()

    /** [option]: the place on the screen. Returns whether it was right. */
    fun answer(option: Int, ms: Long): Boolean {
        val s = queue.removeAt(0); val id = s.question.id; val chosen = s.order[option]; val good = chosen == s.question.answer
        study.answer(id, chosen, null, ms, if (met.add(id)) mode else "again")
        if (!good) queue += study.show(s.question)
        return good
    }

    companion object {
        /** Nobody reads a question faster than this. A tap before it is not taken. */
        fun least(s: Shown): Long = (900L + 14L * (s.question.text.length + s.question.options.sumOf { it.length })).coerceAtMost(3500L)
    }
}

/**
 * Decides which app may open. Right answers buy minutes, and minutes run only while such an app is open.
 * With the strong lock on, a change that makes something easier starts after a day.
 */
class Gate(private val store: Store, private val study: Study, private val topics: Topics) {
    private val db = store.db
    /** True while the strong lock is on. The phone tells this. */
    @Volatile var locked = false

    companion object {
        const val WAIT = 24 * 3_600_000L
        /** A day has two emergencies of five minutes. */
        const val SOS = 2
        const val SOS_MS = 5 * 60_000L
        /** No price is higher than this. */
        const val MOST = 10
        const val GIFT = 30 * 60
        /** Settings outside [Rules] that can also make things easier. */
        val OUTSIDE = listOf("goal.new", "goal.test", "goal.cap", "goal.desk", "pop.on")
        /** What a backup must not bring back over the rules of this phone. */
        val KEPT = listOf("rules", "rules.later", "gate.now", "gate.days")
        fun clock(s: String) = LocalTime.parse(s).let { "%d:%02d %s".format((it.hour + 11) % 12 + 1, it.minute, if (it.hour < 12) "am" else "pm") }
    }

    private val now get() = store.now().toEpochMilli()
    private fun saved(name: String) = store.setting(name)?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }

    // ---- the rules, and changes that wait ----

    private class Later(val at: Long, val change: JsonObject)
    private fun later() = (saved("rules.later") as? JsonArray).orEmpty().map { it.jsonObject }.map { Later(it["at"].text()!!.toLong(), it["c"]!!.jsonObject) }
    private fun keep(l: List<Later>) = store.set("rules.later", if (l.isEmpty()) null else buildJsonArray { l.sortedBy { it.at }.forEach { x -> addJsonObject { put("at", x.at); put("c", x.change) } } }.toString())
    private fun save(r: Rules) = store.set("rules", r.json().toString())
    private fun field(c: JsonObject) = c["f"].text().orEmpty()

    /** What a change is about. A new wish about the same thing takes the place of the old one. */
    private fun about(c: JsonObject) = when (val f = field(c)) { "app" -> "app " + c["p"].text(); "mile" -> "mile " + (c["v"] as? JsonObject)?.get("id").int(); "mileDrop" -> "mile " + c["v"].int(); else -> f }

    /** The rules of this moment. Changes whose day is over are put in place first. */
    @Synchronized fun rules(): Rules {
        var r = Rules.of(store.setting("rules")); val all = later(); val due = all.filter { it.at <= now || !locked }
        if (due.isEmpty()) return r
        for (d in due) try { if (field(d.change) in OUTSIDE) outside(d.change) else r = r.with(d.change, now) } catch (e: Refused) { }
        save(r); keep(all - due.toSet())
        return r
    }

    private fun outside(c: JsonObject) = store.set(field(c), c["v"].text()?.ifEmpty { null })

    /** True when a change makes something easier. */
    private fun looser(r: Rules, c: JsonObject): Boolean = when (val f = field(c)) {
        "pop.on" -> store.setting(f) == "1" && c["v"].text() != "1"
        in OUTSIDE -> study.goals().let { g -> (c["v"].int() ?: 0) < when (f) { "goal.new" -> g.fresh; "goal.test" -> g.test; "goal.cap" -> g.cap; else -> g.desk } }
        else -> r.looser(c)
    }

    /** Makes a change at once, or after a day when the strong lock is on and the change makes something easier. Returns when it starts, or null when it is in place. */
    @Synchronized fun change(c: JsonObject): Long? {
        val r = rules(); val others = later().filter { about(it.change) != about(c) }; val other = field(c) in OUTSIDE
        val next = if (other) r else r.with(c, now)
        if (locked && looser(r, c)) return (now + WAIT).also { keep(others + Later(it, c)) }
        if (other) outside(c) else save(next)
        keep(others)
        return null
    }

    /** Takes back a change that still waits. */
    @Synchronized fun forget(i: Int) = keep(later().filterIndexed { k, _ -> k != i })

    // ---- today ----

    private class Day(val day: Long, var left: Int = 0, var bought: Int = 0, var no: Int = 0, var sos: Int = 0, var until: Long = 0, val reached: MutableSet<Int> = mutableSetOf())

    @Synchronized private fun day(): Day {
        val o = saved("gate.now") as? JsonObject; val t = study.today()
        if (o == null) return Day(t)
        val d = Day(o["day"].text()!!.toLong(), o["left"].int() ?: 0, o["bought"].int() ?: 0, o["no"].int() ?: 0, o["sos"].int() ?: 0, o["until"].text()?.toLongOrNull() ?: 0L, (o["reached"] as? JsonArray).orEmpty().mapNotNull { it.int() }.toMutableSet())
        if (d.day == t) return d
        // The numbers of the last weeks stay for the report.
        store.set("gate.days", JsonObject((days() + (d.day.toString() to buildJsonObject { put("b", d.bought); put("n", d.no); put("s", d.sos) })).filterKeys { it.toLong() > d.day - 30 }).toString())
        return Day(t).also(::save)
    }

    private fun save(d: Day) = store.set("gate.now", buildJsonObject { put("day", d.day); put("left", d.left); put("bought", d.bought); put("no", d.no); put("sos", d.sos); put("until", d.until); putJsonArray("reached") { d.reached.forEach { add(it) } } }.toString())
    private fun days(): Map<String, JsonElement> = (saved("gate.days") as? JsonObject).orEmpty()

    /** Without a question that fits the gate nothing can be asked, so everything stays open. */
    private fun empty() = db.one("SELECT 1 FROM question q WHERE ${Study.SHORT} LIMIT 1") { it.int(0) } == null

    /** One milestone and how far it is today. [counts]: today is one of its days. */
    class Aim(val of: Milestone, val have: Int, val need: Int, val counts: Boolean) { val reached get() = of.done != null || have >= need }

    private fun aim(m: Milestone, p: Study.Plan): Aim {
        val t = p.day; val once = m.turn == "once"; val since = if (once) "a.time >= ${m.time}" else "a.day = $t"
        val (have, need) = when {
            m.done != null -> m.n to m.n
            m.kind == "right" -> db.count("SELECT COUNT(*) FROM answer a JOIN question q ON q.id = a.question_id WHERE a.correct = 1 AND a.mode <> 'again' AND $since" + (if (m.subject != null) " AND q.subject = ?" else "") + (if (m.topic != null) " AND q.topic = ?" else ""), *listOfNotNull(m.subject, m.topic).toTypedArray()) to m.n
            // When nothing new is left there is nothing to wait for.
            m.kind == "new" -> db.count("SELECT COUNT(*) FROM answer a WHERE a.before IS NULL AND a.mode <> 'again' AND (a.mode NOT IN ('model', 'test') OR a.grade = 1) AND $since").let { it to if (p.unseen == 0) minOf(it, m.n) else m.n }
            m.kind == "sheet" -> (if (p.complete) 1 else 0) to 1
            m.kind == "topic" -> topics.states(m.subject, m.topic).firstOrNull().let { (it?.met ?: 0) to (it?.all ?: 0) }
            m.kind == "test" -> db.count("SELECT COUNT(*) FROM test a WHERE a.kind = 'model' AND a.finished IS NOT NULL AND " + if (once) "a.finished >= ${m.time}" else "a.day = $t") to m.n
            else -> db.count("SELECT COUNT(DISTINCT a.question_id) FROM answer a JOIN question q ON q.id = a.question_id WHERE q.kind = 'written' AND a.mode <> 'again' AND $since") to if (db.one("SELECT 1 FROM question q WHERE ${Written.WHERE} LIMIT 1") { it.int(0) } == null) 0 else m.n
        }
        return Aim(m, have, need, m.turn != "days" || LocalDate.ofEpochDay(t).dayOfWeek.value in m.days)
    }

    fun aims(r: Rules = rules(), p: Study.Plan = study.plan()) = r.milestones.map { aim(it, p) }

    /** Notes which milestones were reached just now, and hands out what they give. Returns their names. */
    @Synchronized fun settle(p: Study.Plan = study.plan()): List<String> {
        val r = rules(); if (r.milestones.isEmpty()) return emptyList()
        val d = day(); val new = aims(r, p).filter { it.counts && it.reached && it.need > 0 && it.of.done == null && it.of.id !in d.reached }
        if (new.isEmpty()) return emptyList()
        for (a in new) { d.reached += a.of.id; if (a.of.gives == "free") d.left += GIFT }
        save(d)
        if (new.any { it.of.turn == "once" }) save(r.copy(milestones = r.milestones.map { m -> if (m.turn == "once" && new.any { it.of.id == m.id }) m.copy(done = now) else m }))
        return new.map { it.of.title }
    }

    // ---- opening an app ----

    /** How many right answers the next minutes cost. A full sheet or a milestone makes it one. */
    private fun price(r: Rules, d: Day, p: Study.Plan) = if (p.complete || r.milestones.any { it.gives == "cheap" && it.id in d.reached }) 1 else minOf(MOST, r.ask + if (r.rise) d.bought else 0)

    fun look(id: String): Door {
        val a = rules().apps.firstOrNull { it.id == id } ?: return Door(null)
        if (day().until > now) return Door(null, seconds = ((day().until - now) / 1000).toInt(), text = "emergency")
        // A pause for illness or travel opens everything, but not as a way round the strong lock.
        if (!locked && study.pausedUntil() != null) return Door(null, text = "a pause")
        val p = study.plan(); settle(p); val r = rules(); val d = day()
        if (r.dark(store.now().atZone(ZoneId.systemDefault()).toLocalTime())) return Door("night", text = "It opens again at ${clock(r.to)}.")
        if (empty()) return Door(null, text = "no question to ask")
        if (a.game && r.games && !p.complete) return Door("sheet", text = rest(p))
        aims(r, p).firstOrNull { it.counts && !it.reached && (it.of.closes == "all" || it.of.closes == "games" && a.game) }?.let { return Door("milestone", text = "${it.of.title}: ${it.have} of ${it.need} done.", to = it.of.page(p.left > 0)) }
        return if (!r.gate) Door(null) else if (d.left > 0) Door(null, seconds = d.left) else Door("ask", price(r, d, p), r.minutes)
    }

    /** What today's sheet still needs. */
    private fun rest(p: Study.Plan): String {
        val l = listOfNotNull(amount(p.left, "question").takeIf { p.left > 0 }, "the daily test".takeIf { p.testNeeded && !p.testDone }, "${p.deskTarget - p.deskDone} in Review".takeIf { p.deskTarget > p.deskDone })
        return "Today’s sheet still needs ${if (l.isEmpty()) amount((Streak.LEAST - p.work).coerceAtLeast(1), "answer") else l.joinToString(", ")}."
    }

    /** The questions were answered: here are the minutes. */
    @Synchronized fun buy() { val d = day(); d.left += rules().minutes * 60; d.bought++; save(d) }
    /** Counts the time such an app was open. An emergency costs none of it. */
    @Synchronized fun spend(seconds: Int) { val d = day(); if (seconds <= 0 || d.left == 0 || d.until > now) return; d.left = (d.left - seconds).coerceAtLeast(0); save(d) }
    /** The person closed the app again instead of answering. */
    @Synchronized fun no() { val d = day(); d.no++; save(d) }
    fun sosLeft() = SOS - day().sos
    @Synchronized fun sos(): Boolean { val d = day(); if (d.sos >= SOS) return false; d.sos++; d.until = now + SOS_MS; save(d); return true }

    /** One line for the notice that stands there while the rules are kept. */
    fun line(): String {
        val r = rules(); val d = day()
        return when {
            d.until > now -> "Emergency: everything is open for a moment"
            r.gate && empty() -> "No approved question yet, so your apps are open"
            r.gate && d.left > 0 -> "${amount((d.left + 59) / 60, "minute")} free"
            r.gate -> price(r, d, study.plan()).let { "${amount(it, "question")} for ${amount(r.minutes, "minute")}" }
            else -> "Your rules are on"
        }
    }

    // ---- for the screens ----

    fun state(): JsonObject {
        val p = study.plan(); settle(p); val r = rules(); val d = day()
        return buildJsonObject {
            put("rules", r.json()); put("on", r.watches); put("empty", empty()); put("locked", locked); put("seconds", d.left); put("price", price(r, d, p)); put("sos", SOS - d.sos)
            putJsonArray("aims") { aims(r, p).forEach { a -> add(JsonObject(a.of.json() + mapOf("title" to JsonPrimitive(a.of.title), "have" to JsonPrimitive(minOf(a.have, a.need)), "need" to JsonPrimitive(a.need), "counts" to JsonPrimitive(a.counts), "reached" to JsonPrimitive(a.reached), "to" to JsonPrimitive(a.of.page(p.left > 0))))) } }
            putJsonArray("later") { later().forEach { l -> addJsonObject { put("at", l.at); put("text", tell(r, l.change)) } } }
        }
    }

    /** A change that waits, in words. */
    private fun tell(r: Rules, c: JsonObject): String {
        val v = c["v"]; fun name(id: String?) = r.apps.firstOrNull { it.id == id }?.name ?: c["n"].text().orEmpty()
        return when (val f = field(c)) {
            "gate" -> "No questions before an app opens"; "rise" -> "The price does not rise"; "games" -> "Games open before the sheet is full"; "night" -> "No night rule"; "strict" -> "Pop-ups may be closed"; "room" -> "No exam room"; "alarm" -> "No study alarm"; "pop.on" -> "No pop-up questions"
            "ask" -> "${amount(v.int() ?: 0, "question")} instead of ${r.ask}"; "minutes" -> "${amount(v.int() ?: 0, "minute")} instead of ${r.minutes}"
            "from" -> "The night begins at ${clock(v.text()!!)}"; "to" -> "The night ends at ${clock(v.text()!!)}"; "wake" -> "The alarm rings at ${clock(v.text()!!)}"; "days" -> "The alarm rings on fewer days"
            "app" -> name(c["p"].text()) + if (c["on"].text() == "true") " is no longer a game" else " opens without questions"
            "mile" -> "Milestone: " + Milestone.of(v!!.jsonObject).title; "mileDrop" -> "Remove the milestone “${r.milestones.firstOrNull { it.id == v.int() }?.title.orEmpty()}”"
            else -> "Daily goal: " + (v.int() ?: 0).let { n -> when (f) { "goal.new" -> amount(n, "new question"); "goal.test" -> "a test of $n"; "goal.cap" -> "at most ${amount(n, "old question")}"; else -> "$n in Review" } }
        }
    }

    /** The last seven days: time with questions, answers, and what happened at the gate. */
    fun report() = buildJsonObject {
        val t = study.today(); val d = day(); val old = days(); put("today", t)
        val rows = db.query("SELECT day, SUM(ms), COUNT(*), SUM(correct), SUM(mode = 'gate'), SUM(mode = 'gate' AND correct = 1) FROM answer WHERE day > ${t - 7} AND mode <> 'again' GROUP BY day") { r -> r.long(0) to LongArray(5) { r.long(it + 1) } }.toMap()
        putJsonArray("days") { for (x in t - 6..t) addJsonObject {
            val a = rows[x] ?: LongArray(5); val g = old[x.toString()] as? JsonObject
            put("day", x); put("study", a[0] / 1000); put("answers", a[1]); put("right", a[2]); put("gate", a[3]); put("gateRight", a[4])
            put("bought", if (x == t) d.bought else g?.get("b").int() ?: 0); put("no", if (x == t) d.no else g?.get("n").int() ?: 0); put("sos", if (x == t) d.sos else g?.get("s").int() ?: 0)
        } }
    }
}
