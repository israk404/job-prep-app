package com.israk.jobprep.core

import com.israk.jobprep.core.Reading.int
import com.israk.jobprep.core.Reading.text
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Base64

enum class Trouble { NO_KEY, BAD_KEY, DAILY_LIMIT, BUSY, NO_MODEL, NO_CREDIT, NETWORK, BUDGET, STOPPED, PHONE, OTHER }

class AiTrouble(val kind: Trouble, message: String) : Exception(message)

/** Keys live outside the database, so they never reach a backup. */
interface KeyBox {
    fun get(provider: String): String?
    fun set(provider: String, key: String?)
}

/** One model as its company lists it today. */
class Listed(val price: Price?)

/** [hosts], [patient] and [minute] are only changed in tests, which talk to a pretend AI. */
class Ai(private val db: Db, private val keys: KeyBox, private val now: () -> Instant, private val hosts: Map<String, String> = emptyMap(), private val patient: Boolean = true, private val minute: Long = 60_000L) {
    @Volatile var stop = false
    /** When each company was asked during the last minute. */
    private val calls = HashMap<String, MutableList<Long>>()

    companion object { const val DEFAULT_LIMIT = 3.0 }

    fun setting(name: String): String? = db.one("SELECT value FROM setting WHERE name = ?", name) { it.text(0) }

    /** The newest list of models: the app's own, or the one the person added later. */
    @Volatile var data: AiData = AiData.BUILT_IN
        private set

    fun reload() {
        val own = setting("ai.data")?.let { runCatching { AiData.parse(it) }.getOrNull() }
        data = if (own != null && own.date >= AiData.BUILT_IN.date) own else AiData.BUILT_IN
    }

    init { reload() }

    private fun company(id: String): Company = data.company(id) ?: throw AiTrouble(Trouble.OTHER, "The company $id is not known.")
    private fun address(id: String) = hosts[id] ?: company(id).address

    fun price(m: Model): Price = data.price(m)
    fun free(m: Model): Boolean = data.company(m.provider)?.free == true

    fun has(provider: String): Boolean = data.company(provider) != null && !keys.get(provider).isNullOrBlank()

    fun model(role: Role): Model? = Model.of(setting("model.$role"))?.takeIf { has(it.provider) } ?: usual(role)

    /** The first choice there is a key for. Whoever gives a second opinion must be another AI. */
    private fun usual(role: Role, from: AiData = data): Model? {
        val all = from.candidates(role, ::has)
        val busy = when (role) { Role.READ, Role.FIRST -> emptyList(); Role.LOOK -> listOf(Role.READ); Role.SECOND -> listOf(Role.FIRST); Role.JUDGE -> listOf(Role.FIRST, Role.SECOND) }.mapNotNull { if (from === data) model(it) else usual(it, from) }.map { it.base }
        return all.firstOrNull { it.base !in busy }
    }

    /** Who writes notes, new questions and answers: the best one first, then those that step in when it has no free requests left. */
    fun makers(): List<Model> = listOfNotNull(model(Role.JUDGE) ?: model(Role.SECOND), model(Role.FIRST), model(Role.SECOND), model(Role.READ)).distinct()

    /** Which AI would do a job if [other] were the list in use. */
    fun planned(role: Role, other: AiData): Model? = usual(role, other)

    fun spentThisMonth(): Double {
        val zone = ZoneId.systemDefault()
        val start = YearMonth.from(now().atZone(zone)).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return db.one("SELECT COALESCE(SUM(cost), 0) FROM usage WHERE time >= $start") { it.real(0) } ?: 0.0
    }

    fun monthlyLimit(): Double = setting("limit")?.toDoubleOrNull() ?: DEFAULT_LIMIT

    /**
     * Sends one request and records what it cost. Waits and tries again when the service is busy.
     * [single]: the person waits for this single answer, so pausing the import does not stop it. [from]: the list of models to go by.
     * [care]: how long the AI thinks before it writes. 0 for copying and sorting, 1 for solving, 2 for a closer look at a few questions.
     */
    fun ask(model: Model, purpose: String, prompt: String, images: List<ByteArray> = emptyList(), fine: Boolean = true, single: Boolean = false, from: AiData = data, care: Int = 0): String {
        val key = keys.get(model.provider)?.trim()?.ifEmpty { null } ?: throw AiTrouble(Trouble.NO_KEY, "No key for ${model.provider}.")
        val price = from.price(model)
        val likely = price.cost(prompt.length / 2L + images.size * 1200L, 3000L + 3000L * care)
        if (likely > 0 && !Budget.allowed(spentThisMonth(), likely, monthlyLimit()))
            throw AiTrouble(Trouble.BUDGET, "This month's limit of $${"%.2f".format(monthlyLimit())} is reached.")
        val google = company(model.provider).google
        val base = address(model.provider)
        val url = if (google) base + model.name + ":generateContent" else base
        fun body(think: JsonObject?) = extended((if (google) googleBody(prompt, images, fine) else openBody(model, prompt, images)).let { if (think == null) it else extended(it, think) }, from.fields(model)).toString()
        var think = thinking(model, care); var body = body(think)
        var wait = 5000L
        val tries = if (single) 2 else 4
        for (attempt in 1..tries) {
            keepPace(model.provider, single)
            val (code, answer) = try { post(url, body, if (google) "x-goog-api-key" to key else "Authorization" to "Bearer $key") } catch (e: IOException) { 0 to (e.message ?: "") }
            if (code == 200) return read(model, purpose, answer, price)
            val message = errorText(answer)
            // A model that does not know this setting is asked without it from now on.
            if (code == 400 && think != null && Regex("think|reason", RegexOption.IGNORE_CASE).containsMatchIn(message)) { thoughtless += model.base; think = null; body = body(null); continue }
            when {
                code == 429 && Regex("per ?day", RegexOption.IGNORE_CASE).containsMatchIn(answer) -> throw AiTrouble(Trouble.DAILY_LIMIT, "The free limit for ${model.name} is used up for today.")
                code == 401 || code == 403 || (code == 400 && answer.contains("API key", true)) -> throw AiTrouble(Trouble.BAD_KEY, "${model.provider} refused the key: $message")
                code == 402 -> throw AiTrouble(Trouble.NO_CREDIT, "No credit left at ${model.provider}.")
                code == 404 -> throw AiTrouble(Trouble.NO_MODEL, "${model.name} is no longer offered. Update the AI models in Settings. ($message)")
                code == 400 && Regex("model", RegexOption.IGNORE_CASE).containsMatchIn(message) -> throw AiTrouble(Trouble.NO_MODEL, "${model.name} does not accept this request. Update the AI models in Settings. ($message)")
                code in 400..499 && code != 429 && code != 408 -> throw AiTrouble(Trouble.OTHER, "${model.name} refused the request ($code): $message")
                attempt == tries -> throw if (code == 0) AiTrouble(Trouble.NETWORK, "No connection to ${model.provider}.") else AiTrouble(Trouble.BUSY, "${model.name} is too busy now ($code).")
            }
            val asked = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)").find(answer)?.groupValues?.get(1)?.toLongOrNull()?.times(1000)
            rest(minOf(asked ?: wait, if (single) 9_000L else 65_000L), single)
            wait *= 3
        }
        throw AiTrouble(Trouble.BUSY, "${model.name} did not answer.")
    }

    private val thoughtless = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The small Gemini models answer at once unless they are told to think first, and then many answers are guessed. The others think by themselves. */
    private fun thinking(m: Model, care: Int): JsonObject? {
        val version = Regex("gemini-(\\d+)").find(m.base)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (care == 0 || version < 3 || m.base in thoughtless || !(care > 1 || "lite" in m.base)) return null
        // With a free key thinking costs nothing.
        val level = if (care > 1) "high" else if (free(m)) "medium" else "low"
        return when {
            company(m.provider).google -> buildJsonObject { putJsonObject("generation_config") { putJsonObject("thinking_config") { put("thinking_level", level.uppercase()) } } }
            m.provider == "openrouter" -> buildJsonObject { putJsonObject("reasoning") { put("effort", level) }; put("max_tokens", 32000) }
            else -> null
        }
    }

    /** A free key allows only so many requests in a minute. A few may follow each other at once, so small work is quick; the next one waits until a minute has passed since the first. */
    private fun keepPace(provider: String, single: Boolean) {
        val gap = company(provider).wait
        if (gap > 0) while (true) {
            val pause = synchronized(calls) { calls.getOrPut(provider) { mutableListOf() }.let { c -> val now = System.currentTimeMillis(); c.removeAll { now - it > minute || it > now }; if (c.size < maxOf(1, (60 / gap).toInt())) 0L else minute - (now - c.first()) + 1 } }
            if (pause <= 0) break
            // Where the person waits for one answer, a request more does less harm than a minute of waiting.
            rest(if (single) minOf(pause, (gap * 1000).toLong()) else pause, single)
            if (single || !patient) break
        }
        if (stop && !single) throw AiTrouble(Trouble.STOPPED, "Paused.")
        if (gap > 0) synchronized(calls) { calls.getOrPut(provider) { mutableListOf() } += System.currentTimeMillis() }
    }

    private fun rest(ms: Long, single: Boolean) {
        val end = System.currentTimeMillis() + if (patient) ms else minOf(ms, 20)
        while (System.currentTimeMillis() < end) {
            if (stop && !single) throw AiTrouble(Trouble.STOPPED, "Paused.")
            Thread.sleep(minOf(200L, maxOf(1L, end - System.currentTimeMillis())))
        }
    }

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

    /** Adds the extra fields a model needs. null takes a field away, objects are joined. */
    private fun extended(body: JsonObject, more: JsonObject?): JsonObject {
        if (more == null) return body
        val out = LinkedHashMap<String, JsonElement>(body)
        for ((k, v) in more) {
            val name = if (k == "generationConfig") "generation_config" else k
            val had = out[name]
            if (v is JsonNull) out.remove(name) else out[name] = if (v is JsonObject && had is JsonObject) extended(had, v) else v
        }
        return JsonObject(out)
    }

    private fun googleBody(prompt: String, images: List<ByteArray>, fine: Boolean): JsonObject = buildJsonObject {
        putJsonArray("contents") { addJsonObject { putJsonArray("parts") {
            images.forEach { i -> addJsonObject { putJsonObject("inline_data") { put("mime_type", "image/jpeg"); put("data", b64(i)) } } }
            addJsonObject { put("text", prompt) }
        } } }
        if (images.isNotEmpty()) putJsonObject("generation_config") { put("media_resolution", if (fine) "MEDIA_RESOLUTION_HIGH" else "MEDIA_RESOLUTION_MEDIUM") }
    }

    private fun openBody(model: Model, prompt: String, images: List<ByteArray>): JsonObject = buildJsonObject {
        put("model", model.name)
        put(if (model.provider == "openai") "max_completion_tokens" else "max_tokens", 16000)
        if (model.provider == "openrouter") putJsonObject("usage") { put("include", true) }
        putJsonArray("messages") { addJsonObject { put("role", "user"); putJsonArray("content") {
            images.forEach { i -> addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:image/jpeg;base64," + b64(i)) } } }
            addJsonObject { put("type", "text"); put("text", prompt) }
        } } }
    }

    private fun post(url: String, body: String, auth: Pair<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20_000; c.readTimeout = 240_000
            c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty(auth.first, auth.second)
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val stream = if (code < 400) c.inputStream else c.errorStream
            return code to (stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
        } finally { c.disconnect() }
    }

    private fun get(url: String, headers: Map<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000; c.readTimeout = 40_000
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            return code to ((if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
        } finally { c.disconnect() }
    }

    /**
     * Every model a company offers today. Asking for the list costs nothing.
     * null when it cannot be asked: there is no key, no connection, or the company has no such list.
     */
    fun catalog(of: String): Map<String, Listed>? {
        val id = if (of == "google") (if (has("gemini_paid")) "gemini_paid" else "gemini") else of
        val key = keys.get(id)?.trim()?.ifEmpty { null }
        if (key == null && id != "openrouter") return null
        val base = address(id)
        val (url, headers) = when {
            company(id).google -> base.trimEnd('/') + "?pageSize=1000" to mapOf("x-goog-api-key" to key!!)
            id == "anthropic" -> base.replace("/chat/completions", "") + "/models?limit=1000" to mapOf("x-api-key" to key!!, "anthropic-version" to "2023-06-01")
            else -> base.replace("/chat/completions", "") + "/models" to if (key == null) emptyMap() else mapOf("Authorization" to "Bearer $key")
        }
        val (code, answer) = try { get(url, headers) } catch (e: IOException) { return null }
        val r = if (code == 200) runCatching { Json.parseToJsonElement(answer).jsonObject }.getOrNull() else null
        val list = r?.get(if (company(id).google) "models" else "data") as? JsonArray ?: return null
        return list.mapNotNull { it as? JsonObject }.mapNotNull { m ->
            val name = (if (company(id).google) m["name"].text()?.removePrefix("models/") else m["id"].text()) ?: return@mapNotNull null
            val p = m["pricing"] as? JsonObject
            val input = p?.get("prompt").text()?.toDoubleOrNull(); val output = p?.get("completion").text()?.toDoubleOrNull()
            name to Listed(if (id == "openrouter" && input != null && output != null && input >= 0) Price(input * 1e6, output * 1e6) else null)
        }.toMap().ifEmpty { null }
    }

    private fun read(model: Model, purpose: String, answer: String, price: Price): String {
        val r = runCatching { Json.parseToJsonElement(answer).jsonObject }.getOrNull() ?: throw AiTrouble(Trouble.OTHER, "${model.name} sent an unreadable reply.")
        val google = company(model.provider).google
        val u = r[if (google) "usageMetadata" else "usage"] as? JsonObject
        val input = u?.get(if (google) "promptTokenCount" else "prompt_tokens").int() ?: 0
        val output = if (google) (u?.get("candidatesTokenCount").int() ?: 0) + (u?.get("thoughtsTokenCount").int() ?: 0) else u?.get("completion_tokens").int() ?: 0
        val cost = u?.get("cost").text()?.toDoubleOrNull()?.takeIf { model.provider == "openrouter" } ?: price.cost(input.toLong(), output.toLong())
        db.run("INSERT INTO usage(time, provider, model, purpose, input, output, cost) VALUES(?,?,?,?,?,?,?)", now().toEpochMilli(), model.provider, model.name, purpose, input, output, cost)
        val text = if (google) (((r["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("content") as? JsonObject)?.get("parts")?.let { it as? JsonArray }?.joinToString("") { (it as? JsonObject)?.get("text").text().orEmpty() }
        else (((r["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject)?.get("content").text()
        if (text.isNullOrBlank()) throw AiTrouble(Trouble.OTHER, "${model.name} sent an empty reply.")
        return text
    }

    private fun errorText(answer: String): String {
        val e = runCatching { Json.parseToJsonElement(answer).let { if (it is JsonArray) it.first() else it }.jsonObject["error"] }.getOrNull()
        return ((e as? JsonObject)?.get("message").text() ?: e.text() ?: answer).replace(Regex("(key[=: ]+)[A-Za-z0-9_\\-]{12,}", RegexOption.IGNORE_CASE), "$1…").take(200)
    }
}
