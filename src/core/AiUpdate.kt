package com.israk.jobprep.core

import kotlinx.serialization.json.*
import java.time.ZoneId

/** Brings the list of AI models up to date with a JSON that Claude or another AI has written, after checking it with the companies themselves. */
class AiUpdate(private val store: Store, private val ai: Ai) {
    private var offered: AiData? = null

    private fun today() = store.now().atZone(ZoneId.systemDefault()).toLocalDate().toString()

    fun prompt(): String = ai.data.prompt(today(), ai.data.companies.filter { ai.has(it.id) }.map { it.name }, ai.monthlyLimit())

    private fun show(m: Model?, from: AiData): JsonElement = if (m == null) JsonNull else buildJsonObject {
        val price = from.price(m)
        put("model", m.name); put("company", from.company(m.provider)?.name ?: m.provider); put("input", price.input); put("output", price.output); put("free", from.company(m.provider)?.free == true)
    }

    /** Which AI does which job now. */
    fun now(): JsonElement = buildJsonArray { Role.entries.forEach { r -> addJsonObject { put("role", r.name); put("now", show(ai.model(r), ai.data)); put("own", ai.setting("model.$r") != null) } } }

    /** Offers a company does not have any more, and those with a new price. A company that cannot be asked is left out. */
    private class Found(val gone: Set<Model>, val prices: Map<Model, Price>, val asked: Set<String>)

    private fun compare(d: AiData): Found {
        val gone = HashSet<Model>(); val prices = HashMap<Model, Price>(); val asked = HashSet<String>()
        for ((company, offers) in d.offers.groupBy { it.company }) {
            if (company != "google" && ai.data.company(company) == null) continue
            val list = ai.catalog(company) ?: continue
            asked += company
            for (o in offers) { val m = Model(company, o.name); val l = list[o.name]; if (l == null) gone += m else l.price?.let { if (it != o.price) prices[m] = it } }
        }
        return Found(gone, prices, asked)
    }

    /** Asks the companies whether the models in use still exist, and takes over new OpenRouter prices. Costs nothing. */
    fun check(): JsonElement {
        val f = compare(ai.data)
        if (f.prices.isNotEmpty()) { store.set("ai.data", ai.data.priced { f.prices[Model(it.company, it.name)] }.json().toString()); ai.reload() }
        return buildJsonObject {
            put("jobs", buildJsonArray { Role.entries.forEach { r -> addJsonObject { val m = ai.model(r); put("role", r.name); put("now", show(m, ai.data)); put("state", state(m, f)) } } })
            put("prices", f.prices.size); putJsonArray("gone") { f.gone.forEach { add(it.name) } }
        }
    }

    private fun listed(m: Model) = Model(if (m.provider.startsWith("gemini")) "google" else m.provider, m.name)
    private fun state(m: Model?, f: Found): String? = m?.let { val l = listed(it); if (l in f.gone) "gone" else if (l.provider in f.asked) "ok" else "unknown" }

    private companion object {
        const val COPY = "Copy the text in this picture exactly as printed, letter by letter, line by line. Do not correct anything and do not translate. Return only the text."
        /** A reader that misses more of a clean picture than this is of no use for photos of books. */
        const val READS = 0.85
    }

    /** A picture with known Bangla text, to see how well a new model reads. */
    class Sample(val text: String, val picture: ByteArray)

    /**
     * Reads the pasted answer and checks every model with its company. The ones that would be used are tried once: those that read pages
     * have to copy the [sample], the others answer a tiny question. One that copies badly reads pages only when no other does better.
     * Shows what would change, and changes nothing yet.
     */
    fun offer(text: String, sample: Sample?): JsonElement {
        offered = null
        var d = AiData.parse(text)
        if (d.date < AiData.BUILT_IN.date) throw BadAiData("This list is from ${d.date} and is older than the one your app came with (${AiData.BUILT_IN.date}).")
        if (d.date > today()) d = AiData(today(), d.companies, d.offers, d.jobs)
        val f = compare(d)
        val removed = LinkedHashMap<String, String>()
        f.gone.forEach { removed[it.name] = "${it.provider} does not offer it" }
        d = d.without(f.gone, ai.data).priced { f.prices[Model(it.company, it.name)] }
        // A model can be on the list and still refuse the request, so the ones that would be used are tried once.
        val tried = HashMap<Model, String?>(); val reads = HashMap<String, Int>(); val gone = HashSet(f.gone)
        val words = sample?.let { BanglaText.words(it.text).toSet() }.orEmpty()
        fun weak() = reads.filterValues { it < words.size * READS }
        for (round in 1..6) {
            val eyes = if (words.isEmpty()) emptySet() else listOf(Role.READ, Role.LOOK).mapNotNull { ai.planned(it, d) }.filter { it.base !in reads }.toSet()
            val open = Role.entries.mapNotNull { ai.planned(it, d) }.distinct().filter { (it !in tried || it in eyes && tried[it] == null) && ai.data.company(it.provider) != null }
            if (open.isEmpty()) break
            for (m in open) try {
                if (m in eyes) {
                    val copied = BanglaText.words(ai.ask(m, "test", COPY, listOf(sample!!.picture), single = true, from = d)).toSet()
                    reads[m.base] = words.count { it in copied }
                } else ai.ask(m, "test", "Reply with the word OK.", single = true, from = d)
                tried[m] = null
            } catch (e: AiTrouble) {
                tried[m] = e.message
                if (e.kind == Trouble.NO_MODEL || (e.kind == Trouble.OTHER && "refused" in e.message.orEmpty())) { gone += listed(m); removed[m.name] = e.message.orEmpty() }
            }
            d = d.without(gone, ai.data, weak())
        }
        val readers = listOf(Role.READ, Role.LOOK).mapNotNull { ai.planned(it, d)?.base }
        offered = d
        return buildJsonObject {
            put("date", d.date)
            putJsonArray("jobs") {
                Role.entries.forEach { r ->
                    val now = ai.model(r); val next = ai.planned(r, d)
                    addJsonObject { put("role", r.name); put("now", show(now, ai.data)); put("next", show(next, d)); put("same", now == next); val n = if (r == Role.READ || r == Role.LOOK) next?.let { reads[it.base] } else null
                        n?.let { put("reads", it); put("words", words.size) }
                        put("state", if (next !in tried || tried[next] != null) state(next, f) else if (n != null && n < words.size * READS) "weak" else "ok"); tried[next]?.let { put("why", it) }
                    }
                }
            }
            putJsonArray("removed") { removed.forEach { (m, why) -> addJsonObject { put("model", m); put("why", why) } } }
            putJsonArray("weak") { weak().filterKeys { it !in readers }.forEach { (m, n) -> addJsonObject { put("model", m); put("reads", n); put("words", words.size) } } }
            putJsonArray("companies") { d.companies.filter { ai.data.company(it.id) == null }.forEach { addJsonObject { put("name", it.name); put("address", it.address); put("keys", it.keys) } } }
        }
    }

    fun use() {
        val d = offered ?: throw Refused("Paste the JSON first.")
        store.db.together {
            store.set("ai.before", ai.data.json().toString())
            store.set("ai.data", d.json().toString())
            // A model chosen by hand would hide the new list.
            Role.entries.forEach { store.set("model.$it", null) }
        }
        offered = null
        ai.reload()
    }

    fun canGoBack() = store.setting("ai.before") != null

    fun back() {
        val old = store.setting("ai.before") ?: throw Refused("There is no earlier list.")
        store.db.together { store.set("ai.data", old); store.set("ai.before", null) }
        ai.reload()
    }
}
