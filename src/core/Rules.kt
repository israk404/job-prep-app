package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.LocalTime

/** "1 question", "3 questions". */
internal fun amount(n: Int, one: String) = "$n $one${if (n == 1) "" else "s"}"

/** An app that stands behind the gate. [id] is its name for Android. */
data class GateApp(val id: String, val name: String, val game: Boolean)

/**
 * An own goal. [kind]: right, new, sheet, topic, test or written. [turn]: once, daily or days (only on [days], 1 is Monday).
 * [closes]: which apps stay closed until it is reached (none, games, all). [gives]: nothing, cheap (one question opens an app) or free (30 minutes).
 */
data class Milestone(val id: Int, val kind: String, val n: Int, val subject: String?, val topic: String?, val turn: String, val days: List<Int>, val closes: String, val gives: String, val time: Long, val done: Long? = null) {
    companion object {
        val KINDS = listOf("right", "new", "sheet", "topic", "test", "written"); val TURNS = listOf("once", "daily", "days")
        val CLOSES = listOf("none", "games", "all"); val GIVES = listOf("none", "cheap", "free")

        fun of(o: JsonObject): Milestone {
            fun one(k: String, all: List<String>) = o[k].text()?.takeIf { it in all } ?: all[0]
            val kind = one("kind", KINDS); val subject = o["subject"].text()?.ifBlank { null }; val topic = o["topic"].text()?.ifBlank { null }
            if (kind == "topic" && (subject == null || topic == null)) throw Refused("Choose a topic.")
            // A topic is learned once, and the daily sheet is there every day.
            val turn = when (kind) { "topic" -> "once"; "sheet" -> one("turn", TURNS).let { if (it == "once") "daily" else it }; else -> one("turn", TURNS) }
            val days = (o["days"] as? JsonArray).orEmpty().mapNotNull { it.int() }.filter { it in 1..7 }.distinct().sorted()
            if (turn == "days" && days.isEmpty()) throw Refused("Choose at least one day.")
            val n = if (kind == "sheet" || kind == "topic") 1 else o["n"].int()?.takeIf { it in 1..1000 } ?: throw Refused("Write a number.")
            return Milestone(o["id"].int() ?: 0, kind, n, subject.takeIf { kind in listOf("right", "topic") }, topic.takeIf { subject != null && kind in listOf("right", "topic") }, turn, if (turn == "days") days else emptyList(), one("closes", CLOSES), one("gives", GIVES), o["time"].text()?.toLongOrNull() ?: 0L, o["done"].text()?.toLongOrNull())
        }
    }

    fun json() = buildJsonObject {
        put("id", id); put("kind", kind); put("n", n); put("subject", subject); put("topic", topic); put("turn", turn); putJsonArray("days") { days.forEach { add(it) } }; put("closes", closes); put("gives", gives); put("time", time); put("done", done)
    }

    val title: String get() = when (kind) {
        "right" -> amount(n, "right answer") + (topic ?: Subjects.find(subject)?.name)?.let { " in $it" }.orEmpty()
        "new" -> amount(n, "new question"); "sheet" -> "Today’s sheet"; "topic" -> "Learn all of $topic"; "test" -> amount(n, "model test"); else -> amount(n, "written answer")
    }
    /** The screen where this is worked on. [open]: today's sheet still has questions. */
    fun page(open: Boolean): String {
        fun word(s: String?) = URLEncoder.encode(s.orEmpty(), "UTF-8").replace("+", "%20")
        return when { topic != null -> "topic/${word(subject)}/${word(topic)}"; subject != null -> "subject/${word(subject)}"; kind == "test" -> "tests"; kind == "written" -> "written"; kind == "sheet" -> "today"; else -> if (open) "learn/today" else "learn/more" }
    }
    private fun rank() = CLOSES.indexOf(closes)
    /** True when this would be easier than [old]. */
    fun looserThan(old: Milestone) = rank() < old.rank() || (old.rank() > 0 && (kind != old.kind || subject != old.subject || topic != old.topic || n < old.n || TURNS.indexOf(turn) != TURNS.indexOf(old.turn) || !days.containsAll(old.days))) || (gives != "none" && gives != old.gives)
    val binds get() = closes != "none"
}

/** What stands between the person and the apps that take their time. Everything is off until it is switched on. */
data class Rules(
    val gate: Boolean = false, val ask: Int = 3, val minutes: Int = 15, val rise: Boolean = true,
    val games: Boolean = false, val night: Boolean = false, val from: String = "23:00", val to: String = "06:00",
    val strict: Boolean = false, val room: Boolean = false,
    val alarm: Boolean = false, val wake: String = "06:00", val days: List<Int> = (1..7).toList(),
    val fact: Boolean = false, val apps: List<GateApp> = emptyList(), val milestones: List<Milestone> = emptyList()
) {
    companion object {
        /** Fields that are either on or off. */
        val SWITCHES = listOf("gate", "rise", "games", "night", "strict", "room", "alarm", "fact")

        fun of(s: String?): Rules {
            val o = s?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return Rules(); val r = Rules()
            fun yes(k: String, usual: Boolean) = if (k in o) o[k].yes() else usual
            return Rules(yes("gate", r.gate), o["ask"].int() ?: r.ask, o["minutes"].int() ?: r.minutes, yes("rise", r.rise), yes("games", r.games), yes("night", r.night), o["from"].text() ?: r.from, o["to"].text() ?: r.to, yes("strict", r.strict), yes("room", r.room),
                yes("alarm", r.alarm), o["wake"].text() ?: r.wake, (o["days"] as? JsonArray)?.mapNotNull { it.int() } ?: r.days, yes("fact", r.fact),
                (o["apps"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { GateApp(it["p"].text().orEmpty(), it["n"].text().orEmpty(), it["g"].yes()) }, (o["milestones"] as? JsonArray).orEmpty().mapNotNull { m -> (m as? JsonObject)?.let { runCatching { Milestone.of(it) }.getOrNull() } })
        }
    }

    fun json() = buildJsonObject {
        put("gate", gate); put("ask", ask); put("minutes", minutes); put("rise", rise); put("games", games); put("night", night); put("from", from); put("to", to); put("strict", strict); put("room", room)
        put("alarm", alarm); put("wake", wake); putJsonArray("days") { days.forEach { add(it) } }; put("fact", fact)
        putJsonArray("apps") { apps.forEach { a -> addJsonObject { put("p", a.id); put("n", a.name); put("g", a.game) } } }; putJsonArray("milestones") { milestones.forEach { add(it.json()) } }
    }

    fun has(field: String) = when (field) { "gate" -> gate; "rise" -> rise; "games" -> games; "night" -> night; "strict" -> strict; "room" -> room; "alarm" -> alarm; else -> fact }

    /** True while an app can be closed for some reason, so somebody has to look which app is open. */
    val watches get() = apps.isNotEmpty() && (gate || games || night || milestones.any { it.binds && it.done == null })

    /** True when some rule may keep this app closed at that time. */
    fun guards(a: GateApp, at: LocalTime) = gate || games && a.game || dark(at) || milestones.any { it.done == null && (it.closes == "all" || it.closes == "games" && a.game) }

    /** This many minutes after noon. In this order the evening comes before the night. */
    private fun late(s: String) = (minute(s) - 720 + 1440) % 1440
    fun dark(now: LocalTime): Boolean { val t = late(now.toString().take(5)); val a = late(from); val b = late(to); return night && if (a <= b) t in a until b else t >= a || t < b }

    /** When the study alarm rings next. */
    fun nextWake(now: LocalDateTime): LocalDateTime? = if (!alarm) null else (0L..7L).map { now.toLocalDate().plusDays(it).atTime(LocalTime.parse(wake)) }.firstOrNull { it.isAfter(now) && it.dayOfWeek.value in days }

    /** True when [c] would make a rule that is on easier. */
    fun looser(c: JsonObject): Boolean {
        val v = c["v"]; val f = c["f"].text()
        return when (f) {
            "fact" -> false
            "rise" -> gate && rise && !v.yes()
            in SWITCHES -> has(f!!) && !v.yes()
            "ask" -> gate && (v.int() ?: 0) < ask
            "minutes" -> gate && (v.int() ?: 0) > minutes
            "from" -> night && late(v.text().orEmpty()) > late(from)
            "to" -> night && late(v.text().orEmpty()) < late(to)
            "wake" -> alarm && minute(v.text().orEmpty()) > minute(wake)
            "days" -> alarm && !(v as? JsonArray).orEmpty().mapNotNull { it.int() }.containsAll(days)
            "app" -> apps.firstOrNull { it.id == c["p"].text() }.let { had -> had != null && (!c["on"].yes() || had.game && !c["g"].yes()) }
            "mile" -> Milestone.of(v!!.jsonObject).let { m -> val old = milestones.firstOrNull { it.id == m.id }; if (old == null || old.done != null) m.gives != "none" else m.looserThan(old) }
            "mileDrop" -> milestones.firstOrNull { it.id == v.int() }.let { it != null && it.done == null && it.binds }
            else -> false
        }
    }

    /** The rules after one change. */
    fun with(c: JsonObject, now: Long): Rules {
        val v = c["v"]
        fun number(most: Int) = v.int()?.takeIf { it in 1..most } ?: throw Refused("Write a number from 1 to $most.")
        fun time() = v.text()?.takeIf { runCatching { LocalTime.parse(it) }.isSuccess } ?: throw Refused("Choose a time.")
        return when (c["f"].text()) {
            "gate" -> copy(gate = v.yes()); "rise" -> copy(rise = v.yes()); "games" -> copy(games = v.yes()); "night" -> copy(night = v.yes()); "strict" -> copy(strict = v.yes()); "room" -> copy(room = v.yes()); "alarm" -> copy(alarm = v.yes()); "fact" -> copy(fact = v.yes())
            "ask" -> copy(ask = number(10)); "minutes" -> copy(minutes = number(60)); "from" -> copy(from = time()); "to" -> copy(to = time()); "wake" -> copy(wake = time())
            "days" -> copy(days = (v as? JsonArray).orEmpty().mapNotNull { it.int() }.filter { it in 1..7 }.distinct().sorted().ifEmpty { throw Refused("Choose at least one day.") })
            "app" -> c["p"].text().orEmpty().let { p -> val rest = apps.filter { it.id != p }; copy(apps = if (!c["on"].yes() || p.isEmpty()) rest else (rest + GateApp(p, c["n"].text().orEmpty().ifEmpty { p }, c["g"].yes())).sortedBy { it.name.lowercase() }) }
            "mile" -> Milestone.of(v!!.jsonObject).let { m -> val id = m.id.takeIf { i -> milestones.any { it.id == i } } ?: ((milestones.maxOfOrNull { it.id } ?: 0) + 1); if (milestones.size >= 20 && milestones.none { it.id == id }) throw Refused("Twenty milestones are enough. Remove one first."); copy(milestones = milestones.filter { it.id != id } + m.copy(id = id, time = now, done = null)) }
            "mileDrop" -> copy(milestones = milestones.filter { it.id != v.int() })
            else -> throw Refused("Unknown rule.")
        }
    }
}

/** 07:30 as minutes since midnight. */
fun minute(s: String): Int = runCatching { LocalTime.parse(s).let { it.hour * 60 + it.minute } }.getOrDefault(0)
