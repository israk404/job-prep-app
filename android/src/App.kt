package com.israk.jobprep

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabaseCorruptException
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.israk.jobprep.core.Ai
import com.israk.jobprep.core.Api
import com.israk.jobprep.core.Keeper
import com.israk.jobprep.core.Schema
import com.israk.jobprep.core.Store
import com.israk.jobprep.core.Words
import com.israk.jobprep.core.count
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant

class App : Application() {
    val pictures by lazy { PhoneFolder(File(filesDir, "pictures")) }
    val papers by lazy { PhoneFolder(File(filesDir, "papers")) }
    val inbox by lazy { PhoneFolder(File(cacheDir, "inbox")) }
    val settings by lazy { getSharedPreferences("app", Context.MODE_PRIVATE) }
    private val crash by lazy { File(filesDir, "crash.txt") }
    /** True while the app itself is on the screen. */
    @Volatile var inFront = false

    /** The folder the person chose for copies of the backups. Without one they go to Download, Job Prep. */
    var folder: Uri?
        get() = settings.getString("folder", null)?.let(Uri::parse)
        set(value) = settings.edit().putString("folder", value?.toString()).apply()

    /** Damage deep inside a file shows only when it is read. The second start then looks closely, puts that file aside and brings back the backup. */
    val api: Api by lazy { try { start() } catch (e: SQLiteDatabaseCorruptException) { start() } }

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
            return Api(store, Ai(db, keys, now), keys, pictures, papers, keeper, Words { assets.open("words.txt").bufferedReader().useLines { it.toList() } }, ::working)
        } catch (e: SQLiteException) { db.close(); throw e }
    }

    /** Keeps a problem from the background, so it can be shown when the app is opened next. */
    fun note(e: Throwable) { try { val w = StringWriter(); e.printStackTrace(PrintWriter(w)); crash.writeText("In the background: " + w.toString().take(6000)) } catch (x: Throwable) { } }

    override fun onCreate() {
        super.onCreate()
        val usual = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { val w = StringWriter(); e.printStackTrace(PrintWriter(w)); crash.writeText(w.toString().take(6000)) } catch (x: Throwable) { }
            usual?.uncaughtException(t, e)
        }
    }

    /** What went wrong the last time the app closed by itself, shown once. */
    fun lastCrash(): String? = if (crash.exists()) crash.readText().also { crash.delete() } else null

    /** Keeps Android from stopping the app while an import is running. */
    private fun working(on: Boolean) {
        val i = Intent(this, WorkService::class.java)
        try {
            // Android closes an app that stops this service before it has shown its notice, so it always stops itself.
            if (!on) WorkService.current?.stopSelf() else Context::class.java.getMethod("startForegroundService", Intent::class.java).invoke(this, i)
        } catch (e: Exception) { /* The import still runs while the app is open. */ }
    }
}

class WorkService : Service() {
    companion object { @Volatile var current: WorkService? = null }

    private var awake: PowerManager.WakeLock? = null

    override fun onCreate() { super.onCreate(); current = this }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // 2 = low importance: visible, without sound.
        NotificationManager::class.java.getMethod("createNotificationChannel", NotificationChannel::class.java).invoke(manager, NotificationChannel("work", "Reading and checking", 2))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder::class.java.getConstructor(Context::class.java, String::class.java).newInstance(this, "work") as Notification.Builder
        startForeground(1, b.setSmallIcon(R.drawable.ic_notice).setContentTitle("Reading your questions").setContentText("You can use other apps while this runs.").setContentIntent(open).setOngoing(true).build())
        if (awake == null) awake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jobprep:work").apply { setReferenceCounted(false); acquire(3 * 3_600_000L) }
        if (!(application as App).api.job.progress.running) stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() { current = null; awake?.let { if (it.isHeld) it.release() }; awake = null; super.onDestroy() }
}
