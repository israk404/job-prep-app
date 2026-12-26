package com.israk.jobprep

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.app.NotificationManager
import android.os.Build
import android.os.SystemClock
import com.israk.jobprep.core.Ai
import com.israk.jobprep.core.Api
import com.israk.jobprep.core.Diary
import com.israk.jobprep.core.Keeper
import com.israk.jobprep.core.Round
import com.israk.jobprep.core.Schema
import com.israk.jobprep.core.Store
import com.israk.jobprep.core.WorkNotice
import com.israk.jobprep.core.Words
import com.israk.jobprep.core.count
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors

class App : Application() {
    val pictures by lazy { PhoneFolder(File(filesDir, "pictures")) }
    val papers by lazy { PhoneFolder(File(filesDir, "papers")) }
    val inbox by lazy { PhoneFolder(File(cacheDir, "inbox")) }
    val settings by lazy { getSharedPreferences("app", Context.MODE_PRIVATE) }
    private val crash by lazy { File(filesDir, "crash.txt") }
    /** What happened in the background, for the report in Settings. */
    val diary by lazy { Diary(File(filesDir, "diary.txt")) }
    /** True while the app itself is on the screen. */
    @Volatile var inFront = false
    /** The gate or the alarm while it asks something. */
    @Volatile private var askers = emptySet<Any>()
    val asking get() = askers.isNotEmpty()
    @Synchronized fun asks(who: Any, on: Boolean) { askers = if (on) askers + who else askers - who }
    /** The questions at the gate that are not finished yet. */
    @Volatile var round: Round? = null
    /** The app closed by itself several times, so for some hours it closes nothing. */
    val excused get() = settings.getLong("open.until", 0) > System.currentTimeMillis()

    /** The folder the person chose for copies of the backups. Without one they go to Download, Job Prep. */
    var folder: Uri?
        get() = settings.getString("folder", null)?.let(Uri::parse)
        set(value) = settings.edit().putString("folder", value?.toString()).apply()

    /** Damage deep inside a file shows only when it is read. The second start then looks closely, puts that file aside and brings back the backup. */
    val api: Api by lazy { (try { start() } catch (e: SQLiteDatabaseCorruptException) { start() }).also { live = it } }
    /** The same, but null until it is ready, for places that must not wait. */
    @Volatile var live: Api? = null; private set

    private val worker = Executors.newSingleThreadExecutor()
    /** Runs something that has no screen. */
    fun background(work: () -> Unit) = worker.execute { try { work() } catch (e: Exception) { note(e) } }

    /** Several things that do not need each other: when one fails, the others are still done. */
    fun tryEach(vararg work: () -> Unit) = work.forEach { try { it() } catch (e: Exception) { note(e) } }

    private fun start(): Api {
        val db = PhoneDb(this)
        try {
            db.keepOld(db.count("PRAGMA main.user_version") in 1 until Schema.VERSION)
            Schema.prepare(db)
            val now = { Instant.now() }
            val store = Store(db, now)
            val keys = LockedKeys(this)
            val keeper = Keeper(store, PhoneFolder(File(filesDir, "backups")), { folder?.let { ChosenFolder(this, it) } ?: if (Build.VERSION.SDK_INT >= 29) DownloadShelf(this) else null }, PhoneFolder(File(filesDir, "cloud")))
            keeper.rescue(db.lost)?.let { store.set("notice", it) }
            return Api(store, Ai(db, keys, now), keys, pictures, papers, keeper, Words { assets.open("words.txt").bufferedReader().useLines { it.toList() } }, busy = ::working).also { it.gate.locked = Strong.last(this) }
        } catch (e: SQLiteException) { db.close(); throw e }
    }

    /** Keeps a problem from the background, so it can be shown when the app is opened next. */
    fun note(e: Throwable) { diary.add("problem: $e"); try { val w = StringWriter(); e.printStackTrace(PrintWriter(w)); crash.writeText("In the background: " + w.toString().take(6000)) } catch (x: Throwable) { } }

    override fun onCreate() {
        super.onCreate()
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { val w = StringWriter(); e.printStackTrace(PrintWriter(w)); crash.writeText(w.toString().take(6000)) } catch (x: Throwable) { }
            diary.add("closed by a mistake: $e"); try { fell() } catch (x: Throwable) { }
            usual?.uncaughtException(t, e)
        }
        background { diary.add("app started" + ending()) }
    }

    /** Three times within ten minutes: a mistake of this app must not keep anything closed. */
    private fun fell() {
        val now = System.currentTimeMillis(); val all = settings.getString("falls", null).orEmpty().split(",").mapNotNull { it.toLongOrNull() }.filter { now - it in 0..600_000 } + now
        settings.edit().putString("falls", all.joinToString(",")).apply { if (all.size >= 3) putLong("open.until", now + 12 * 3_600_000L) }.commit()
        if (all.size >= 3) Strong.broken(this)
    }

    /** Why the app was ended the last time. Android tells this from version 11 on, also for the helpers that draw web pages, which do not count here. */
    private fun ending(): String = try {
        val number = Int::class.javaPrimitiveType
        fun Any.of(what: String) = javaClass.getMethod(what).invoke(this)
        val all = if (Build.VERSION.SDK_INT < 30) emptyList<Any>() else ActivityManager::class.java.getMethod("getHistoricalProcessExitReasons", String::class.java, number, number).invoke(getSystemService(Context.ACTIVITY_SERVICE), null, 0, 0) as List<*>
        all.filterNotNull().firstOrNull { it.of("getProcessName") == packageName }?.let { ", ended before at ${Instant.ofEpochMilli(it.of("getTimestamp") as Long).atZone(ZoneId.systemDefault()).toLocalDateTime().withNano(0)}, reason ${it.of("getReason")}, ${it.of("getDescription")}" }.orEmpty()
    } catch (e: Exception) { "" }

    /** What went wrong the last time the app closed by itself, shown once. */
    fun lastCrash(): String? = if (crash.exists()) crash.readText().also { crash.delete() } else null

    // ---- work in the background ----

    private val watch by lazy { Watch(this) }
    /** True from the moment the work is announced until it is over. */
    @Volatile var atWork = false; private set

    /** Called when the work begins and when it is over. Everything Android has to know about it is told here. */
    private fun working(on: Boolean) {
        atWork = on
        if (!on) { live?.job?.progress?.let { diary.add("work ends: ${it.stage}, ${it.trouble ?: "no trouble"}, ${it.added} new, ${live?.prep?.left} pages left for the phone") }; watch.end(); ended(); WorkAlarm.plan(this); return }
        diary.add("work begins"); watch.begin()
        try { Context::class.java.getMethod("startForegroundService", Intent::class.java).invoke(this, Intent(this, WorkService::class.java)) } catch (e: Exception) { diary.add("service not allowed now: ${e.cause ?: e}") /* The work still runs as long as the app lives. */ }
        WorkAlarm.plan(this)
    }

    /** Tells the person that something is ready, unless they are looking at the app or it was a matter of seconds. */
    private fun ended() {
        val a = live ?: return
        val l = WorkNotice.ended(a.job.progress, a.store.setting("work.at")?.toLongOrNull()) ?: return
        if (inFront || (a.job.progress.trouble == null && SystemClock.elapsedRealtime() - watch.since < 45_000L)) return
        try {
            // 3 = normal importance: a sound and an entry in the list.
            val b = Notices.builder(this, "ready", "When the work is ready", 3).setSmallIcon(R.drawable.ic_notice).setContentTitle(l.title).setContentText(l.text).setStyle(android.app.Notification.BigTextStyle().bigText(l.text)).setAutoCancel(true).setContentIntent(Nudger.open(this, l.open, 34))
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(3, b.build())
        } catch (e: Exception) { note(e) }
    }

    /** Goes on with work that was cut off or that waited for a new day. True when it runs. */
    fun resume(): Boolean = api.resume().also { WorkAlarm.plan(this) }
}
