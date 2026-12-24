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

enum class Trouble { NO_KEY, BAD_KEY, DAILY_LIMIT, BUSY, NO_MODEL, NO_CREDIT, NETWORK, BUDGET, STOPPED, OTHER }

class AiTrouble(val kind: Trouble, message: String) : Exception(message)

data class Model(val provider: String, val name: String) {
    override fun toString() = "$provider|$name"
    companion object { fun of(s: String?): Model? = s?.split("|", limit = 2)?.takeIf { it.size == 2 && it[1].isNotBlank() }?.let { Model(it[0], it[1].trim()) } }
}

/** READ copies pages, LOOK reads doubtful questions again, FIRST and SECOND solve, JUDGE settles disagreements. */
enum class Role { READ, LOOK, FIRST, SECOND, JUDGE }

/** Keys live outside the database, so they never reach a backup. */
interface KeyBox {
    fun get(provider: String): String?
    fun set(provider: String, key: String?)
}

class Ai(private val db: Db, private val keys: KeyBox, private val now: () -> Instant, private val hosts: Map<String, String> = HOSTS, private val pace: Map<String, Long> = PACE) {
    @Volatile var stop = false
    private val lastCall = HashMap<String, Long>()

    companion object {
        val PROVIDERS = listOf("gemini", "gemini_paid", "openrouter", "openai", "anthropic")
        val HOSTS = mapOf(
            "gemini" to "https://generativelanguage.googleapis.com/v1beta/models/",
            "gemini_paid" to "https://generativelanguage.googleapis.com/v1beta/models/",
            "openrouter" to "https://openrouter.ai/api/v1/chat/completions",
            "openai" to "https://api.openai.com/v1/chat/completions",
            "anthropic" to "https://api.anthropic.com/v1/chat/completions"
        )
        /** Least time between two requests, to stay inside per-minute limits. */
        val PACE = mapOf("gemini" to 7000L)
        const val LITE = "gemini-3.5-flash-lite"
        const val FLASH = "gemini-3.8-flash"
        private val PRICES = mapOf(
            LITE to Price(0.30, 2.50), FLASH to Price(1.50, 7.50),
            "gpt-6-luna" to Price(0.10, 0.50), "claude-haiku-5.5" to Price(0.10, 0.50), "claude-haiku-5-5" to Price(0.10, 0.50)
        )
        /** Unknown models are counted at a high price, so the monthly limit still protects. */
        fun price(m: Model): Price = if (m.provider == "gemini") Price(0.0, 0.0) else PRICES[m.name.substringAfter('/')] ?: Price(3.0, 15.0)
        const val DEFAULT_LIMIT = 3.0
    }

    fun setting(name: String): String? = db.one("SELECT value FROM setting WHERE name = ?", name) { it.text(0) }

    fun has(provider: String): Boolean = !keys.get(provider).isNullOrBlank()

    fun model(role: Role): Model? = Model.of(setting("model.$role"))?.takeIf { has(it.provider) } ?: usual(role)

    private fun usual(role: Role): Model? {
        val google = when { has("gemini_paid") -> "gemini_paid"; has("gemini") -> "gemini"; else -> null }
        val lite = google?.let { Model(it, LITE) } ?: if (has("openrouter")) Model("openrouter", "google/$LITE") else null
        val flash = google?.let { Model(it, FLASH) } ?: if (has("openrouter")) Model("openrouter", "google/$FLASH") else null
        val luna = if (has("openrouter")) Model("openrouter", "openai/gpt-6-luna") else if (has("openai")) Model("openai", "gpt-6-luna") else null
        val haiku = if (has("openrouter")) Model("openrouter", "anthropic/claude-haiku-5.5") else if (has("anthropic")) Model("anthropic", "claude-haiku-5-5") else null
        val order = listOfNotNull(lite, luna, haiku, flash)
        val first = order.firstOrNull() ?: return null
        val second = order.drop(1).firstOrNull()
        return when (role) {
            Role.READ, Role.FIRST -> first
            Role.LOOK, Role.SECOND -> second
            Role.JUDGE -> (listOfNotNull(flash) + order.drop(2)).firstOrNull { it != first && it != second }
        }
    }

    fun spentThisMonth(): Double {
        val zone = ZoneId.systemDefault()
        val start = YearMonth.from(now().atZone(zone)).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return db.one("SELECT COALESCE(SUM(cost), 0) FROM usage WHERE time >= $start") { it.real(0) } ?: 0.0
    }

    fun monthlyLimit(): Double = setting("limit")?.toDoubleOrNull() ?: DEFAULT_LIMIT

    /** Sends one request and records what it cost. Waits and tries again when the service is busy. */
    fun ask(model: Model, purpose: String, prompt: String, images: List<ByteArray> = emptyList(), fine: Boolean = true): String {
        val key = keys.get(model.provider)?.trim()?.ifEmpty { null } ?: throw AiTrouble(Trouble.NO_KEY, "No key for ${model.provider}.")
        val price = price(model)
        val likely = price.cost(prompt.length / 2L + images.size * 1200L, 3000)
        if (likely > 0 && !Budget.allowed(spentThisMonth(), likely, monthlyLimit()))
            throw AiTrouble(Trouble.BUDGET, "This month's limit of $${"%.2f".format(monthlyLimit())} is reached.")
        val google = model.provider.startsWith("gemini")
        val base = hosts.getValue(model.provider)
        val url = if (google) base + model.name + ":generateContent" else base
        val body = if (google) googleBody(prompt, images, fine) else openBody(model, prompt, images)
        var wait = 5000L
        for (attempt in 1..4) {
            keepPace(model.provider)
            val (code, answer) = try { post(url, body, if (google) "x-goog-api-key" to key else "Authorization" to "Bearer $key") } catch (e: IOException) { 0 to (e.message ?: "") }
            if (code == 200) return read(model, purpose, answer, price)
            val message = errorText(answer)
            when {
                code == 429 && Regex("per ?day", RegexOption.IGNORE_CASE).containsMatchIn(answer) -> throw AiTrouble(Trouble.DAILY_LIMIT, "The free limit for ${model.name} is used up for today.")
                code == 401 || code == 403 || (code == 400 && answer.contains("API key", true)) -> throw AiTrouble(Trouble.BAD_KEY, "${model.provider} refused the key: $message")
                code == 402 -> throw AiTrouble(Trouble.NO_CREDIT, "No credit left at ${model.provider}.")
                code == 404 || (code == 400 && Regex("model", RegexOption.IGNORE_CASE).containsMatchIn(message)) -> throw AiTrouble(Trouble.NO_MODEL, "${model.name} is not available with this key: $message")
                code in 400..499 && code != 429 && code != 408 -> throw AiTrouble(Trouble.OTHER, "${model.name} refused the request ($code): $message")
                attempt == 4 -> throw if (code == 0) AiTrouble(Trouble.NETWORK, "No connection to ${model.provider}.") else AiTrouble(Trouble.BUSY, "${model.name} is too busy now ($code).")
            }
            val asked = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)").find(answer)?.groupValues?.get(1)?.toLongOrNull()?.times(1000)
            rest(minOf(asked ?: wait, 65_000L))
            wait *= 3
        }
        throw AiTrouble(Trouble.BUSY, "${model.name} did not answer.")
    }

    private fun keepPace(provider: String) {
        val gap = pace[provider] ?: 0L
        val since = System.currentTimeMillis() - (synchronized(lastCall) { lastCall[provider] } ?: 0L)
        if (since < gap) rest(gap - since)
        if (stop) throw AiTrouble(Trouble.STOPPED, "Paused.")
        synchronized(lastCall) { lastCall[provider] = System.currentTimeMillis() }
    }

    private fun rest(ms: Long) {
        val end = System.currentTimeMillis() + if (pace.isEmpty()) minOf(ms, 20) else ms
        while (System.currentTimeMillis() < end) {
            if (stop) throw AiTrouble(Trouble.STOPPED, "Paused.")
            Thread.sleep(minOf(200L, maxOf(1L, end - System.currentTimeMillis())))
        }
    }

    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)

    private fun googleBody(prompt: String, images: List<ByteArray>, fine: Boolean): String = buildJsonObject {
        putJsonArray("contents") { addJsonObject { putJsonArray("parts") {
            images.forEach { i -> addJsonObject { putJsonObject("inline_data") { put("mime_type", "image/jpeg"); put("data", b64(i)) } } }
            addJsonObject { put("text", prompt) }
        } } }
        if (images.isNotEmpty()) putJsonObject("generation_config") { put("media_resolution", if (fine) "MEDIA_RESOLUTION_HIGH" else "MEDIA_RESOLUTION_MEDIUM") }
    }.toString()

    private fun openBody(model: Model, prompt: String, images: List<ByteArray>): String = buildJsonObject {
        put("model", model.name)
        put(if (model.provider == "openai") "max_completion_tokens" else "max_tokens", 16000)
        if (model.provider == "openrouter") putJsonObject("usage") { put("include", true) }
        putJsonArray("messages") { addJsonObject { put("role", "user"); putJsonArray("content") {
            images.forEach { i -> addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", "data:image/jpeg;base64," + b64(i)) } } }
            addJsonObject { put("type", "text"); put("text", prompt) }
        } } }
    }.toString()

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

    private fun read(model: Model, purpose: String, answer: String, price: Price): String {
        val r = runCatching { Json.parseToJsonElement(answer).jsonObject }.getOrNull() ?: throw AiTrouble(Trouble.OTHER, "${model.name} sent an unreadable reply.")
        val google = model.provider.startsWith("gemini")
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
