package com.israk.jobprep

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.israk.jobprep.core.Progress
import com.israk.jobprep.core.WorkNotice
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors

const val HOME = "https://jobprep.local/"

/** Everything the app's web pages load comes from the app itself. Nothing is fetched from the internet here. */
open class AppPages(private val app: App, private val gone: () -> Unit) : WebViewClient() {
    private val types = mapOf("html" to "text/html", "js" to "text/javascript", "mjs" to "text/javascript", "css" to "text/css", "wasm" to "application/wasm", "woff2" to "font/woff2", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp", "pdf" to "application/pdf")

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        if (url.scheme == "blob" || url.scheme == "data") return null
        val path = url.path.orEmpty().trimStart('/')
        val body: InputStream? = if (url.host != "jobprep.local") null else try {
            when {
                path.startsWith("pictures/") -> app.pictures.file(path).takeIf(File::isFile)?.inputStream()
                path.startsWith("papers/") -> app.papers.file(path).takeIf(File::isFile)?.inputStream()
                path.startsWith("inbox/") -> app.inbox.file(path).takeIf(File::isFile)?.inputStream()
                path.contains("..") -> null
                else -> app.assets.open("web/$path")
            }
        } catch (e: IOException) { null }
        val type = types[path.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"
        return if (body == null) WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        else WebResourceResponse(type, if (type.startsWith("text/")) "utf-8" else null, 200, "OK", mapOf("Cache-Control" to "no-store"), body)
    }

    @Deprecated("Needed for Android 8 to 14 alike")
    override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = !url.startsWith(HOME)

    /** Called by Android 8 and later when the web view runs out of memory. Without this the whole app would close. */
    @Suppress("unused")
    fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean { gone(); return true }
}

/** A web page that nobody sees. It cuts and reads photos and PDF pages, also while the app is closed. Used on the main thread only. */
class BackPage(private val app: App) {
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(2)
    private var web: WebView? = null
    private var opened = 0L
    private var failures = 0

    /** Asked again and again while pages wait: opens the page, wakes it up, or starts it anew when it hangs. */
    fun begin() {
        val prep = app.live?.prep ?: return
        val age = SystemClock.elapsedRealtime() - opened
        val w = web
        if (w == null) { if (age > 5_000L * failures) open(); return }
        if (prep.alive) failures = 0
        else if (age > 60_000L && prep.silence() > 180_000L) { app.diary.add("hidden page: silent for 3 minutes"); end(); failures++ }
        else w.evaluateJavascript("window.go && go()", null)
    }

    fun end() { if (web == null) return; web?.destroy(); web = null; app.live?.prep?.release("back-") }

    private fun open() {
        opened = SystemClock.elapsedRealtime(); app.diary.add("hidden page: opened" + if (failures > 0) " again" else "")
        try {
            val w = WebView(app)
            web = w
            w.settings.apply { javaScriptEnabled = true; allowFileAccess = false; cacheMode = WebSettings.LOAD_NO_CACHE }
            w.addJavascriptInterface(Bridge(w), "Phone")
            // Out of memory: the page that was too much is counted, and the next look opens a new one.
            w.setWebViewClient(AppPages(app) { if (web === w) { app.diary.add("hidden page: gone, out of memory?"); end(); failures++ } })
            w.setWebChromeClient(object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    // The offline reader also writes its harmless remarks here.
                    if (m.message().startsWith("Uncaught")) app.note(RuntimeException("${m.message()} (${m.sourceId()}:${m.lineNumber()})"))
                    return false
                }
            })
            w.loadUrl(HOME + "work.html")
        } catch (e: Throwable) { web = null; failures++; app.note(e) }
    }

    private inner class Bridge(private val w: WebView) {
        private fun answer(id: Int, json: String) { main.post { if (web === w) w.evaluateJavascript("phoneAnswer($id,$json)", null) } }
        @JavascriptInterface fun call(id: Int, name: String, args: String) { workers.execute { answer(id, app.api.answer(name, args)) } }
        @JavascriptInterface fun device(id: Int, @Suppress("UNUSED_PARAMETER") name: String, @Suppress("UNUSED_PARAMETER") args: String) = answer(id, "{\"ok\":null}")
    }
}

/** Looks after the work while it runs: the hidden page, the phone's processor and the notice. */
class Watch(private val app: App) {
    private val main = Handler(Looper.getMainLooper())
    private val page by lazy { BackPage(app) }
    private var awake: PowerManager.WakeLock? = null
    private var idle = 0
    private var on = false
    /** When this run began. */
    @Volatile var since = 0L; private set

    private val look = object : Runnable {
        override fun run() {
            val job = app.live?.job; val p = job?.progress
            // The run begins a moment after it was announced.
            if (p == null || p.running) idle = 0 else if (++idle > 4) return stop()
            if (p != null && p.running) {
                val pages = app.live!!.prep.left > 0 && !job.paused
                keepAwake(pages || !p.resting)
                if (pages) page.begin() else page.end()
                WorkService.current?.show(p)
            }
            main.postDelayed(this, 1500)
        }
    }

    fun begin() { since = SystemClock.elapsedRealtime(); main.post { if (!on) { on = true; idle = 0; main.post(look) } } }
    fun end() { main.post(::stop) }

    private fun stop() { on = false; main.removeCallbacks(look); page.end(); keepAwake(false); WorkService.current?.finish() }

    private fun keepAwake(want: Boolean) {
        val lock = awake ?: (app.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jobprep:work").apply { setReferenceCounted(false) }.also { awake = it }
        // Renewed with every look, so the phone can always sleep again soon after the app has died.
        if (want) lock.acquire(10 * 60_000L) else if (lock.isHeld) lock.release()
    }
}

/** Tells Android that the app is at work, so it is left alone while other apps are open, and when it is swiped away. */
class WorkService : Service() {
    companion object {
        @Volatile var current: WorkService? = null
        const val PAUSE = "com.israk.jobprep.PAUSE"
        private const val CHANNEL = "work"
    }

    private val app get() = application as App
    private var shown = ""
    private val net by lazy { getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    /** The internet is back: work that waited for it goes on at once. */
    private val back = object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { app.live?.job?.let { if (it.progress.resting) it.ring() } } }

    override fun onCreate() {
        super.onCreate()
        try { net.registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), back) } catch (e: Exception) { }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        shown = ""
        // Android closes an app that does not show its notice right after this start, so nobody may end the service before that.
        try { startForeground(1, notice(app.live?.job?.progress ?: Progress(true, "Starting"))) } catch (e: Exception) { app.diary.add("service refused: $e"); stopSelf(); return START_NOT_STICKY }
        if (current !== this) app.diary.add("service on" + if (intent == null) ", started by Android" else "")
        current = this
        if (intent?.action == PAUSE) app.background { app.api.answer("pause", "{}"); if (!app.atWork) finish() }
        // Without an intent it was Android that started this service again after it had closed the app.
        else if (intent == null) app.background { if (!app.resume()) finish() }
        // The work was over before Android got here.
        else if (!app.atWork) finish()
        return START_STICKY
    }

    override fun onTaskRemoved(root: Intent?) = app.diary.add("app swiped away, the service is still on")

    fun show(p: Progress) {
        val l = WorkNotice.running(p); val now = l.title + l.text
        if (now == shown) return
        shown = now
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(1, notice(p))
    }

    private fun notice(p: Progress): Notification {
        val l = WorkNotice.running(p)
        val pause = PendingIntent.getService(this, 32, Intent(this, WorkService::class.java).setAction(PAUSE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // 2 = low importance: visible, without sound.
        return Notices.builder(this, CHANNEL, "Reading and checking", 2).setSmallIcon(R.drawable.ic_notice).setContentTitle(l.title).setContentText(l.text).setContentIntent(Nudger.open(this, l.open, 33)).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(l.total, l.done, l.total == 0 && !p.resting).addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_notice), "Pause", pause).build()).build()
    }

    fun finish() {
        if (current === this) current = null
        stopForeground(true); (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(1)
        stopSelf()
    }

    override fun onDestroy() { app.diary.add("service off"); if (current === this) current = null; try { net.unregisterNetworkCallback(back) } catch (e: Exception) { }; super.onDestroy() }
}

/** Notices, on every Android from 8 on. */
object Notices {
    /** The classes behind this are newer than what this app is compiled with. [silent]: without a sound of its own, and readable on the lock screen. */
    fun builder(c: Context, channel: String, name: String, importance: Int, silent: Boolean = false): Notification.Builder {
        val manager = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager; val kind = NotificationChannel(channel, name, importance)
        if (silent) { kind.setSound(null, null); kind.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC); kind.setShowBadge(false) }
        NotificationManager::class.java.getMethod("createNotificationChannel", NotificationChannel::class.java).invoke(manager, kind)
        return Notification.Builder::class.java.getConstructor(Context::class.java, String::class.java).newInstance(c, channel) as Notification.Builder
    }
}

/** Rings while work is open: it goes on after Android has stopped the app, after a daily limit, or when the internet was gone for long. */
object WorkAlarm {
    const val LOOK = "com.israk.jobprep.WORK"

    fun plan(app: App) {
        val manager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val ring = PendingIntent.getBroadcast(app, 31, Intent(app, NudgeReceiver::class.java).setAction(LOOK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val at = app.api.workAgain()
        if (at == null) manager.cancel(ring) else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring)
    }
}
