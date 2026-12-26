package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import com.israk.jobprep.core.Reading.yes
import kotlinx.serialization.json.*

/** READ copies pages, LOOK reads doubtful questions again, FIRST and SECOND solve, JUDGE settles disagreements and writes notes, new questions and model answers. */
enum class Role { READ, LOOK, FIRST, SECOND, JUDGE }

/** An AI as the app calls it. [provider] also names the key that is used. */
data class Model(val provider: String, val name: String) {
    override fun toString() = "$provider|$name"
    /** The same AI offered by two companies has the same base name. */
    val base get() = name.substringAfterLast('/').lowercase().replace('.', '-')
    companion object { fun of(s: String?): Model? = s?.split("|", limit = 2)?.takeIf { it.size == 2 && it[1].isNotBlank() }?.let { Model(it[0], it[1].trim()) } }
}

/** A company whose AIs can be used. All except Google are spoken to in the way OpenAI made common. [wait]: seconds for each request on average, so that no more than 60 / [wait] go out in a minute. */
data class Company(val id: String, val name: String, val address: String, val free: Boolean = false, val wait: Double = 0.0, val keys: String? = null) {
    val google get() = id == "gemini" || id == "gemini_paid"
}

data class Offer(val company: String, val name: String, val price: Price, val pictures: Boolean, val fields: JsonObject? = null)

class BadAiData(message: String) : Exception(message)

/**
 * Everything about AI that changes over the years: which models exist, what they cost and which one does which job.
 * The person can replace it with a JSON that another AI has written. In that JSON Google is one company, "google".
 */
class AiData(val date: String, val companies: List<Company>, val offers: List<Offer>, val jobs: Map<Role, List<Model>>) {
    companion object {
        private const val GOOGLE = "https://generativelanguage.googleapis.com/v1beta/models/"
        val KNOWN = listOf(
            Company("gemini", "Gemini (free key)", GOOGLE, true, 7.0, "aistudio.google.com/apikey"),
            Company("gemini_paid", "Gemini (paid key)", GOOGLE, false, 0.0, "aistudio.google.com/apikey"),
            Company("openrouter", "OpenRouter", "https://openrouter.ai/api/v1/chat/completions", false, 0.0, "openrouter.ai/keys"),
            Company("openai", "OpenAI", "https://api.openai.com/v1/chat/completions", false, 0.0, "platform.openai.com/api-keys"),
            Company("anthropic", "Anthropic", "https://api.anthropic.com/v1/chat/completions", false, 0.0, "platform.claude.com/settings/keys")
        )
        private const val DATE = "2026-12-25"
        private const val LITE = "gemini-3.5-flash-lite"
        private const val FLASH = "gemini-3.8-flash"

        /** What this version of the app was made with. */
        val BUILT_IN = AiData(
            DATE, KNOWN,
            listOf(
                Offer("google", LITE, Price(0.30, 2.50), true), Offer("google", FLASH, Price(1.50, 7.50), true),
                Offer("openrouter", "google/$LITE", Price(0.30, 2.50), true), Offer("openrouter", "google/$FLASH", Price(1.50, 7.50), true),
                Offer("openrouter", "openai/gpt-6-luna", Price(0.10, 0.50), true), Offer("openrouter", "anthropic/claude-haiku-5.5", Price(0.10, 0.50), true),
                Offer("openai", "gpt-6-luna", Price(0.10, 0.50), true), Offer("anthropic", "claude-haiku-5-5", Price(0.10, 0.50), true)
            ),
            run {
                val lite = listOf(Model("google", LITE), Model("openrouter", "google/$LITE")); val flash = listOf(Model("google", FLASH), Model("openrouter", "google/$FLASH"))
                val luna = listOf(Model("openrouter", "openai/gpt-6-luna"), Model("openai", "gpt-6-luna")); val haiku = listOf(Model("openrouter", "anthropic/claude-haiku-5.5"), Model("anthropic", "claude-haiku-5-5"))
                val main = lite + luna + haiku; val other = luna + haiku + flash
                mapOf(Role.READ to main, Role.LOOK to other, Role.FIRST to main, Role.SECOND to other, Role.JUDGE to flash + haiku + luna)
            }
        )

        private val ID = Regex("[a-z0-9_]{2,24}")
        private fun host(address: String) = Regex("^https://([a-z0-9.-]+)(?::443)?/", RegexOption.IGNORE_CASE).find(address)?.groupValues?.get(1)?.lowercase()

        /** Reads such a JSON, from the app itself or pasted by the person. Says in plain words what is wrong with it. */
        fun parse(text: String): AiData {
            val o = Reading.jsonIn(text) ?: throw BadAiData("No JSON was found in this text. Copy the whole answer, from the first { to the last }.")
            if (o["job_prep_ai"].int() == null) throw BadAiData("This JSON is not for Job Prep. Give the app’s prompt to Claude and paste its answer.")
            val date = o["date"].text()?.takeIf { Regex("20\\d\\d-\\d\\d-\\d\\d").matches(it) } ?: throw BadAiData("The JSON has no date.")
            val companies = KNOWN.toMutableList()
            for (e in (o["companies"] as? JsonArray).orEmpty()) {
                val c = e as? JsonObject ?: continue
                val id = c["id"].text()?.trim()?.lowercase() ?: continue
                val wait = c["wait"].text()?.toDoubleOrNull()?.coerceIn(0.0, 120.0)
                if (id == "google") { if (wait != null) companies.replaceAll { if (it.id == "gemini") it.copy(wait = wait) else it }; continue }
                val had = companies.indexOfFirst { it.id == id }
                // The address of a known company is fixed, so a wrong JSON can never send a key somewhere else.
                if (had >= 0) { if (wait != null) companies[had] = companies[had].copy(wait = wait); continue }
                val address = c["address"].text()?.trim() ?: throw BadAiData("The new company “$id” has no address.")
                if (!ID.matches(id) || host(address) == null) throw BadAiData("The address of “$id” is not a safe https address.")
                if (companies.any { host(it.address) == host(address) }) throw BadAiData("“$id” uses the address of another company.")
                companies += Company(id, c["name"].text()?.trim()?.take(40)?.ifEmpty { null } ?: id, address, c["free"].yes(), wait ?: 0.0, c["keys"].text()?.trim()?.take(120))
            }
            val ids = companies.map { it.id }.toSet() + "google"
            val offers = (o["models"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { m ->
                val company = m["company"].text()?.trim()?.lowercase().orEmpty(); val name = m["model"].text()?.trim().orEmpty()
                if (company !in ids) throw BadAiData("The company “$company” is not known.")
                if (name.isEmpty() || name.length > 120 || name.any { it.isWhitespace() || it in "?#|\\\"" }) throw BadAiData("A model of $company has no proper name.")
                val price = listOf("input", "output").map { k -> m[k].text()?.toDoubleOrNull()?.takeIf { it in 0.0..1000.0 } ?: throw BadAiData("The price of $name is missing.") }
                Offer(company, name, Price(price[0], price[1]), m["pictures"].text() == null || m["pictures"].yes(), (m["fields"] as? JsonObject)?.takeIf { it.isNotEmpty() })
            }
            if (offers.isEmpty()) throw BadAiData("The JSON lists no models.")
            val list = o["jobs"] as? JsonObject ?: throw BadAiData("The JSON does not say which model does which job.")
            val jobs = Role.entries.associateWith { r ->
                (list[r.name] as? JsonArray).orEmpty().mapNotNull { it.text() }.map { s ->
                    val m = Model(s.substringBefore(':').trim().lowercase(), s.substringAfter(':').trim())
                    val offer = offers.firstOrNull { it.company == m.provider && it.name == m.name } ?: throw BadAiData("The job ${r.name} names “$s”, which is not in the list of models.")
                    if ((r == Role.READ || r == Role.LOOK) && !offer.pictures) throw BadAiData("$s cannot see pictures, so it cannot do the job ${r.name}.")
                    m
                }.distinct().ifEmpty { throw BadAiData("The job ${r.name} has no model.") }
            }
            return AiData(date, companies, offers, jobs)
        }
    }

    fun company(id: String): Company? = companies.firstOrNull { it.id == id }

    /** False only when the list says that a model cannot see pictures. */
    fun sees(m: Model): Boolean = offer(m)?.pictures ?: true

    private fun offer(m: Model): Offer? {
        val from = if (m.provider.startsWith("gemini")) "google" else m.provider
        return offers.firstOrNull { it.company == from && it.name == m.name } ?: offers.firstOrNull { Model(it.company, it.name).base == m.base }
    }

    /** Unknown models are counted at a high price, so the monthly limit still protects. */
    fun price(m: Model): Price = if (company(m.provider)?.free == true) Price(0.0, 0.0) else offer(m)?.price ?: Price(3.0, 15.0)

    fun fields(m: Model): JsonObject? = offers.firstOrNull { it.name == m.name && it.company == if (m.provider.startsWith("gemini")) "google" else m.provider }?.fields

    /** The models for a job in order of choice, each with the key it would use. */
    fun candidates(role: Role, has: (String) -> Boolean): List<Model> = jobs[role].orEmpty().mapNotNull { m ->
        if (m.provider == "google") (if (has("gemini_paid")) "gemini_paid" else if (has("gemini")) "gemini" else null)?.let { Model(it, m.name) } else m.takeIf { has(it.provider) }
    }

    private fun has(m: Model) = offers.any { it.company == m.provider && it.name == m.name }

    /**
     * Without the models [gone]. A job that has none left keeps those it has in [before], and so do companies added earlier.
     * [weak]: AIs that copied the test badly, with the number of words they got right. They read pages only when no other can,
     * and before that happens the readers used so far get their chance. For solving questions they stay as they are.
     */
    fun without(gone: Set<Model>, before: AiData, weak: Map<String, Int> = emptyMap()): AiData {
        val left = jobs.mapValues { (r, l) ->
            val had = before.jobs.getValue(r)
            if ((r == Role.READ || r == Role.LOOK) && l.any { it.base in weak }) {
                val all = (l + had).distinct().filter { it !in gone }
                val (last, first) = all.partition { it.base in weak }
                first + last.sortedWith { x, y -> weak.getValue(y.base).compareTo(weak.getValue(x.base)).let { c -> if (c != 0) c else place(had, x).compareTo(place(had, y)) } }
            } else l.filter { it !in gone }.ifEmpty { had }
        }
        val own = AiData(date, companies + before.companies.filter { b -> companies.none { it.id == b.id } }, offers.filter { Model(it.company, it.name) !in gone }, left)
        val borrowed = left.values.flatten().toSet().filter { !own.has(it) }.mapNotNull { m -> before.offers.firstOrNull { it.company == m.provider && it.name == m.name } }
        return AiData(own.date, own.companies, own.offers + borrowed, left)
    }

    private fun place(list: List<Model>, m: Model) = list.indexOf(m).let { if (it < 0) Int.MAX_VALUE else it }

    fun priced(change: (Offer) -> Price?): AiData = AiData(date, companies, offers.map { o -> change(o)?.let { o.copy(price = it) } ?: o }, jobs)

    fun json(): JsonObject = buildJsonObject {
        put("job_prep_ai", 1); put("date", date)
        putJsonArray("companies") {
            addJsonObject { put("id", "google"); put("wait", company("gemini")!!.wait) }
            companies.drop(KNOWN.size).forEach { c -> addJsonObject { put("id", c.id); put("name", c.name); put("address", c.address); put("free", c.free); put("wait", c.wait); c.keys?.let { put("keys", it) } } }
        }
        putJsonArray("models") { offers.forEach { o -> addJsonObject { put("company", o.company); put("model", o.name); put("input", o.price.input); put("output", o.price.output); put("pictures", o.pictures); o.fields?.let { put("fields", it) } } } }
        putJsonObject("jobs") { jobs.forEach { (r, l) -> putJsonArray(r.name) { l.forEach { add("${it.provider}: ${it.name}") } } } }
    }

    /** The text the person gives to Claude or another AI. It holds no keys, only the names of the companies there are keys for. */
    fun prompt(today: String, keys: List<String>, limit: Double): String = """
I use a personal Android app, Job Prep, to prepare for Bangladesh government job exams. It reads photos and PDF pages of question papers in Bangla and English, copies the questions, solves them and checks the answers. It calls AI models with my own API keys. Its list of models may be out of date. Please bring it up to date.

Today is $today. Search the web first and use only the official pages of Google (ai.google.dev), OpenRouter (openrouter.ai), OpenAI and Anthropic. Do not rely on memory for model names or prices.

THE JOBS
READ: copies whole pages from pictures, letter by letter. Needs picture input and very good reading of printed Bangla. It uses the most tokens, so it should be cheap.
LOOK: copies doubtful questions again as a second opinion. Needs picture input and good Bangla, and should come from another maker than READ.
FIRST: solves about 20 MCQs per request: Bangla and English grammar and literature, math, science, Bangladesh and world affairs. Cheap.
SECOND: solves the same questions as a second opinion. Another maker than FIRST.
JUDGE: is asked when FIRST and SECOND disagree, and it writes short notes and new questions from texts and pages the person adds, and model answers for written exams, with calculations and translations. A stronger model with very good Bangla and picture input; it may cost more.

MY SITUATION
Keys I have: ${keys.joinToString(", ").ifEmpty { "none yet" }}.
Spending limit: $${"%.2f".format(java.util.Locale.ENGLISH, limit)} a month. 1,000 questions should cost less than 3 dollars in all.
With a free Gemini key only models with a free tier can be used, so the first Google model of READ and FIRST must have a free tier.

RULES
1. Use only models that can be called today and have no announced shutdown in the next 3 months. Copy the API names exactly.
2. Prices are US dollars for 1 million tokens, standard price without discounts, for input and for output. For Google give the price of the paid tier; the app counts a free key as free by itself.
3. Each job is a list, best choice first. The app takes the first model I have a key for. For LOOK, SECOND and JUDGE it skips a model that already does the job before. Give at least one Google model and one OpenRouter model for every job.
4. If a present choice is still a good one, keep it. Change only what is better, cheaper or gone.
5. "wait" is 60 divided by the number of requests a free Google key allows in a minute, rounded up, so this limit is kept.
6. "fields" is optional: extra fields for the request body when a model needs them, for example to keep its thinking short. null removes a field. The app sends "max_tokens" (OpenAI: "max_completion_tokens") and, for Google, "generation_config".
7. "companies" may also hold a new company if it speaks the OpenAI chat completions format: {"id":"","name":"","address":"https://…/chat/completions","free":true,"wait":2,"keys":"page where the key is made"}.

THE LIST MY APP HAS NOW
${json()}

Answer with one JSON block in exactly this format, with today's date in "date", and nothing else.
""".trim()
}
