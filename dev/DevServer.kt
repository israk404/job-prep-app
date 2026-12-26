import com.israk.jobprep.core.*
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.time.Instant
import java.util.concurrent.Executors

/** SQLite on a computer. Query values are bound as text, exactly as Android does it. */
class JdbcDb(questions: File, progress: File) : Db {
    private val c: Connection = DriverManager.getConnection("jdbc:sqlite:${questions.path}")
    private var depth = 0; private var broken = false
    init { c.createStatement().use { it.execute("PRAGMA synchronous = OFF"); it.execute("ATTACH DATABASE '${progress.path}' AS me"); it.execute("PRAGMA me.synchronous = OFF") } }
    // Like Android: the values of a question arrive as text, and none may be missing.
    private fun bind(p: PreparedStatement, a: Array<out Any?>, asText: Boolean) = a.forEachIndexed { i, v ->
        check(v != null || !asText) { "Android cannot ask for a missing value." }
        when { v == null -> p.setObject(i + 1, null); asText -> p.setString(i + 1, v.toString()); v is Double -> p.setDouble(i + 1, v); v is Number -> p.setLong(i + 1, v.toLong()); else -> p.setString(i + 1, v.toString()) }
    }
    @Synchronized override fun run(sql: String, vararg args: Any?) { c.prepareStatement(sql).use { bind(it, args, false); it.execute() } }
    @Synchronized override fun insert(sql: String, vararg args: Any?): Long { run(sql, *args); return c.createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { it.next(); it.getLong(1) } } }
    @Synchronized override fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T> {
        val out = mutableListOf<T>()
        c.prepareStatement(sql).use { p -> bind(p, args, true); p.executeQuery().use { r ->
            val row = object : Row {
                override fun long(i: Int) = r.getLong(i + 1); override fun text(i: Int): String? = r.getString(i + 1); override fun real(i: Int) = r.getDouble(i + 1)
                override fun isNull(i: Int): Boolean { r.getObject(i + 1); return r.wasNull() }
            }
            while (r.next()) out += map(row)
        } }
        return out
    }
    @Synchronized override fun <T> together(block: () -> T): T {
        if (depth++ == 0) { run("BEGIN"); broken = false }
        var ok = false
        try { return block().also { ok = true } } finally {
            if (!ok) broken = true
            if (--depth == 0) { run(if (broken) "ROLLBACK" else "COMMIT"); check(!ok || !broken) { "A part of this change failed, so Android would undo all of it." } }
        }
    }
}

class Folder(private val dir: File) : Files, Shelf {
    init { dir.mkdirs() }
    override fun write(name: String, bytes: ByteArray) = File(dir, name).writeBytes(bytes)
    override fun read(name: String): ByteArray? = File(dir, name).takeIf { it.isFile }?.readBytes()
    override fun delete(name: String) { File(dir, name).delete() }
    override fun list(): List<String> = dir.list().orEmpty().toList()
    override fun size(name: String) = File(dir, name).length()
    override fun append(name: String, at: Long, bytes: ByteArray) = java.io.RandomAccessFile(File(dir, name), "rw").use { it.setLength(at); it.seek(at); it.write(bytes) }
}

class PlainKeys : KeyBox {
    private val m = HashMap<String, String>()
    override fun get(provider: String) = m[provider]
    override fun set(provider: String, key: String?) { if (key == null) m.remove(provider) else m[provider] = key }
}

/** Keeps the made-up keys of the test server when it is started again. */
class FileKeys(private val f: File) : KeyBox {
    private val m = java.util.Properties().also { p -> if (f.isFile) f.inputStream().use(p::load) }
    override fun get(provider: String): String? = m.getProperty(provider)
    override fun set(provider: String, key: String?) { if (key == null) m.remove(provider) else m.setProperty(provider, key); f.outputStream().use { m.store(it, null) } }
}

/** Puts the app together the way the phone does. */
fun app(dir: File, ai: String?, now: () -> Instant = { Instant.now() }, keys: KeyBox = PlainKeys(), outside: Shelf? = null): Api {
    dir.mkdirs()
    val db = JdbcDb(File(dir, "app.db"), File(dir, "progress.db"))
    Schema.prepare(db)
    val store = Store(db, now)
    val hosts = if (ai == null) emptyMap() else AiData.KNOWN.map { it.id }.plus("extra").associateWith { if (it.startsWith("gemini")) "$ai/google/" else "$ai/open/$it" }
    return Api(store, Ai(db, keys, now, hosts, ai == null), keys, Folder(File(dir, "pictures")), Folder(File(dir, "papers")), Keeper(store, Folder(File(dir, "backups")), { outside }, Folder(File(dir, "cloud"))), Words { File("data/bangla-words.txt").readLines() },
        if (ai == null) Job.Patience() else Job.Patience(listOf(300), listOf(300), 6, 150_000))
}

/** Runs the real app in a computer's browser: DevServer <data folder> <web folder> <port> [address of a pretend AI] */
fun main(a: Array<String>) {
    val dir = File(a[0]); val web = File(a[1]); 
    // For trying out weeks of use: clock.txt holds how many days (or fractions) the clock is ahead. While there is a file locked.txt, the strong lock is on.
    val clock = File(dir, "clock.txt")
    val api = app(dir, a.getOrNull(3), { Instant.now().plusSeconds(((clock.takeIf { it.isFile }?.readText()?.trim()?.toDoubleOrNull() ?: 0.0) * 86400).toLong()) }, FileKeys(File(dir.also { it.mkdirs() }, "keys.properties")))
    val s = HttpServer.create(InetSocketAddress("127.0.0.1", a[2].toInt()), 0)
    s.executor = Executors.newFixedThreadPool(8)
    fun HttpExchange.send(code: Int, type: String, b: ByteArray) { responseHeaders.add("Content-Type", type); responseHeaders.add("Cache-Control", "no-store"); sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong()); responseBody.use { it.write(b) } }
    s.createContext("/api/") { x -> api.gate.locked = File(dir, "locked.txt").isFile; x.send(200, "application/json", api.answer(x.requestURI.path.removePrefix("/api/"), x.requestBody.readBytes().toString(Charsets.UTF_8)).toByteArray()) }
    s.createContext("/pictures/") { x -> File(dir, "pictures/" + File(x.requestURI.path).name).let { if (it.isFile) x.send(200, "image/jpeg", it.readBytes()) else x.send(404, "text/plain", ByteArray(0)) } }
    s.createContext("/papers/") { x -> File(dir, "papers/" + File(x.requestURI.path).name).let { if (it.isFile) x.send(200, if (it.extension == "pdf") "application/pdf" else "application/octet-stream", it.readBytes()) else x.send(404, "text/plain", ByteArray(0)) } }
    s.createContext("/") { x ->
        val f = File(web, x.requestURI.path.trimStart('/').ifEmpty { "index.html" })
        val type = when (f.extension) { "html" -> "text/html; charset=utf-8"; "js", "mjs" -> "text/javascript; charset=utf-8"; "css" -> "text/css; charset=utf-8"; "wasm" -> "application/wasm"; "svg" -> "image/svg+xml"; "woff2" -> "font/woff2"; else -> "application/octet-stream" }
        if (f.isFile && f.canonicalPath.startsWith(web.canonicalPath)) x.send(200, type, f.readBytes()) else x.send(404, "text/plain", ByteArray(0))
    }
    s.start()
    api.resume()
    println("ready http://127.0.0.1:${a[2]}/")
}
