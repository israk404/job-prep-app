package com.israk.jobprep

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import com.israk.jobprep.core.Diary
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val app get() = application as App
    private val workers = Executors.newFixedThreadPool(4)
    private lateinit var web: WebView
    private var chosen: ValueCallback<Array<Uri>>? = null
    private var photo: Uri? = null
    private var waiting: Int? = null          // the screen request that waits for a system window
    private var ready = false
    private var away = false
    private var goingTo: String? = null       // the screen a reminder or the widget asked for
    private val trouble = StringBuilder()
    /** The exam room: during a model test the phone shows only this app and calls. */
    private var room = false
    private val main = Handler(Looper.getMainLooper())

    private companion object {
        const val PICK = 1; const val SHOOT = 2; const val FOLDER = 3; const val COPY = 4; const val SENT = 5
        const val DRIVE = "com.google.android.apps.docs"
        val APPS = mapOf("chatgpt" to "com.openai.chatgpt", "claude" to "com.anthropic.claude", "gemini" to "com.google.android.apps.bard")
        /** Where the same AI is found in the browser. Gemini takes no text from a link, so there it has to be pasted. */
        val PAGES = mapOf("chatgpt" to "https://chatgpt.com/?q=%s", "claude" to "https://claude.ai/new?q=%s", "gemini" to "https://gemini.google.com/app")
    }

    override fun onCreate(state: Bundle?) {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        setTheme(if (night) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        super.onCreate(state)
        val ground = Color.parseColor(if (night) "#171219" else "#fbf6f9")
        window.statusBarColor = ground
        window.navigationBarColor = Color.parseColor(if (night) "#221b25" else "#ffffff")
        // 0x10 = dark buttons on a light navigation bar (Android 8).
        window.decorView.systemUiVisibility = if (night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or 0x10
        web = WebView(this)
        web.setBackgroundColor(ground)
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            textZoom = (100 * resources.configuration.fontScale).toInt().coerceIn(85, 150)
        }
        web.addJavascriptInterface(Bridge(), "Phone")
        web.setWebViewClient(AppPages(app, ::gone))
        web.setWebChromeClient(Chrome())
        web.loadUrl(HOME + "index.html")
        app.lastCrash()?.let { report(if (it.startsWith("In the background")) "Something in the background failed" else "Job Prep closed by itself last time", it) }
        web.postDelayed({ if (!ready && !isFinishing) report("The screens did not open", "Android System WebView: ${webViewVersion()}\n$trouble") }, 15_000)
        receive(intent); follow(intent)
        // If the phone closed the app during a test, the exam room must not stay shut.
        room(false)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent); follow(intent) }

    private fun follow(intent: Intent?) {
        goingTo = intent?.getStringExtra("open") ?: return
        intent.removeExtra("open")
        go()
    }

    private fun go() {
        val to = goingTo ?: return
        if (!ready) return
        goingTo = null
        web.evaluateJavascript("window.phoneOpen && phoneOpen('$to')", null)
    }

    override fun onStart() {
        super.onStart()
        app.inFront = true; app.diary.add("app on the screen")
        Nudger.quiet(app)
        // A window with questions belongs before other apps, not before this one.
        Over.close()
        workers.execute { app.tryEach({ Guard.refresh(app) }, { app.resume() }) }
        if (away && ready && goingTo == null) web.evaluateJavascript("window.phoneBackAgain && phoneBackAgain()", null)
        away = false
    }

    override fun onStop() {
        super.onStop()
        app.inFront = false; away = true; app.diary.add("app left")
        workers.execute { Nudger.refresh(app) }
    }

    override fun onDestroy() { room(false); web.destroy(); workers.shutdown(); super.onDestroy() }

    // ---- the exam room ----

    private fun room(on: Boolean) {
        main.removeCallbacks(calls); room = on
        try { if (on) startLockTask() else if ((getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) stopLockTask() } catch (e: Exception) { app.diary.add("exam room: $e") }
        if (on) main.postDelayed(calls, 1000)
    }

    /** A call is more important than any test: the room opens as long as the phone rings or somebody speaks. */
    private val calls = object : Runnable {
        private var open = false
        override fun run() {
            if (!room) return
            val busy = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode != AudioManager.MODE_NORMAL
            if (busy != open) { open = busy; try { if (busy) stopLockTask() else if (app.inFront) startLockTask() else open = true } catch (e: Exception) { app.diary.add("exam room: $e") } }
            main.postDelayed(this, 1000)
        }
    }

    // ---- the rules ----

    /** What the rules need from the phone, and what the strong lock says. Not for the main thread. */
    private fun guard(): JsonObject = lock(Strong.state(app), buildJsonObject {
        put("usage", JsonPrimitive(Apps.mayLook(this@MainActivity))); put("overlay", JsonPrimitive(Settings.canDrawOverlays(this@MainActivity))); put("notices", JsonPrimitive(mayNotify()))
        put("battery", JsonPrimitive((getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)))
        put("excused", if (app.excused) JsonPrimitive(app.settings.getLong("open.until", 0)) else JsonNull); put("sdk", JsonPrimitive(Build.VERSION.SDK_INT)); put("guard", Guard.state(app))
    })

    private fun lock(l: Strong.State, more: JsonObject = JsonObject(emptyMap())) = JsonObject(more + ("lock" to buildJsonObject { put("there", JsonPrimitive(l.there)); put("owner", JsonPrimitive(l.owner)); put("on", JsonPrimitive(l.on)); put("until", JsonPrimitive(l.end)); put("exit", JsonPrimitive(l.exit)); put("tried", JsonPrimitive(l.tried)) }))

    /** Answers a screen from a background thread. */
    private fun later(id: Int, work: () -> JsonElement) = workers.execute { try { ok(id, work()) } catch (e: Exception) { failed(id, e.message ?: "This did not work.") } }

    @Deprecated("Still the way back works on Android 14 for this kind of app")
    override fun onBackPressed() = web.evaluateJavascript("window.phoneBack ? phoneBack() : false") { if (it != "true") finish() }

    private fun webViewVersion(): String = listOf("com.google.android.webview", "com.android.chrome", "com.android.webview").firstNotNullOfOrNull { p ->
        try { packageManager.getPackageInfo(p, 0).versionName } catch (e: PackageManager.NameNotFoundException) { null }
    } ?: "unknown"

    /** What the phone allows and what the app did lately, for whoever looks after the app. No questions and no keys. */
    private fun state(): String {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        return listOf("Job Prep ${packageManager.getPackageInfo(packageName, 0).versionName}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}, WebView ${webViewVersion()}",
            "Notices: ${mayNotify()}. No battery limit: ${power.isIgnoringBatteryOptimizations(packageName)}. Power saving: ${power.isPowerSaveMode}. Over other apps: ${Settings.canDrawOverlays(this)}. Which app is open: ${Apps.mayLook(this)}. Over the lock screen: ${fullScreen()}. Guard: ${Guard.state(app)}. Strong lock: ${Strong.state(app).let { "there ${it.there}, owner ${it.owner}, on ${it.on}" }}.",
            Diary.clean(app.api.answer("status", "{}")), Diary.clean(app.api.answer("rules", "{}")), app.diary.last(120)).joinToString("\n\n")
    }

    private fun report(title: String, text: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(text)
            .setPositiveButton("Copy") { _, _ -> copy("$title\n$text") }
            .setNegativeButton("Close", null).show()
    }

    // ---- other apps ----

    private val clipboard get() = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private fun copy(text: String) { clipboard.primaryClip = ClipData.newPlainText("Job Prep", text) }

    /** What another app gets: some text, or a file it may read once. */
    private fun parcel(type: String, text: String?, file: Uri?, title: String): Intent = Intent(Intent.ACTION_SEND).setType(type).apply {
        if (text != null) putExtra(Intent.EXTRA_TEXT, text)
        if (file != null) { putExtra(Intent.EXTRA_STREAM, file); putExtra(Intent.EXTRA_SUBJECT, title); putExtra(Intent.EXTRA_TITLE, title); clipData = ClipData.newUri(contentResolver, title, file); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun opens(intent: Intent): Boolean = try { startActivity(intent); true } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }

    /** Hands a question to another AI app. The text is copied as well, because not every app takes over what it is sent. */
    private fun askAi(app: String, text: String, picture: ByteArray?): String {
        copy(text)
        val words = parcel("text/plain", text, null, "Question")
        val all = picture?.let { parcel("image/jpeg", text, ShareFile.offer(this, "question.jpg", it), "Question") }
        APPS[app]?.let { p ->
            if (all != null && opens(Intent(all).setPackage(p))) return "app"
            if (opens(Intent(words).setPackage(p))) return "app"
            if (opens(Intent(Intent.ACTION_VIEW, Uri.parse(PAGES.getValue(app).replace("%s", Uri.encode(text)))))) return "web"
        }
        startActivity(Intent.createChooser(all ?: words, "Ask with"))
        return "other"
    }

    /** Opens Google Drive's own save screen with a fresh backup. No account and no permission of this app is involved. */
    private fun sendBackup(id: Int, name: String, bytes: ByteArray) {
        val send = parcel("application/zip", null, ShareFile.offer(this, name, bytes), name)
        waiting?.let { ok(it, JsonNull) }
        waiting = id
        try { startActivityForResult(Intent(send).setPackage(DRIVE), SENT) } catch (e: ActivityNotFoundException) {
            waiting = null
            startActivity(Intent.createChooser(send, "Save the backup"))
            ok(id, JsonPrimitive("other"))
        }
    }

    /** True or false when the phone tells whether its backup to the Google account is on, else null. */
    private fun phoneBackup(): Boolean? = try { Settings.Secure.getInt(contentResolver, "backup_enabled") == 1 } catch (e: Exception) { null }

    // ---- talking with the screens ----

    /** One value out of what a screen sent along. */
    private fun word(args: String, name: String): String? = Json.parseToJsonElement(args).jsonObject[name]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    private fun answer(id: Int, json: String) = runOnUiThread { if (!isDestroyed) web.evaluateJavascript("phoneAnswer($id,$json)", null) }
    private fun ok(id: Int, value: JsonElement) = answer(id, buildJsonObject { put("ok", value) }.toString())
    private fun failed(id: Int, why: String) = answer(id, buildJsonObject { put("error", JsonPrimitive(why)) }.toString())

    private inner class Bridge {
        @JavascriptInterface fun call(id: Int, name: String, args: String) {
            if (name == "start") runOnUiThread { askForNotices() }
            workers.execute { answer(id, app.api.answer(name, args)) }
        }

        @JavascriptInterface fun device(id: Int, name: String, args: String) = runOnUiThread {
            try {
                when (name) {
                    "version" -> { ready = true; ok(id, JsonPrimitive(packageManager.getPackageInfo(packageName, 0).versionName)) }
                    "awake" -> { if (args.contains("true")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); ok(id, JsonNull) }
                    "folder" -> ok(id, JsonPrimitive(app.folder?.let(ChosenFolder::title)))
                    "inbox" -> { ready = true; go(); ok(id, JsonArray(app.inbox.list().sorted().map { JsonPrimitive(it) })) }
                    "inboxClear" -> { app.inbox.list().forEach(app.inbox::delete); ok(id, JsonNull) }
                    "guard" -> later(id) { guard() }
                    "ruled" -> later(id) { Guard.refresh(app); JsonNull }
                    "apps" -> later(id) { Apps.list(app) }
                    "usage" -> later(id) { Apps.week(app, app.api.gate.rules().apps.map { it.id }.toSet()) ?: JsonNull }
                    "askUsage" -> { page(Settings.ACTION_USAGE_ACCESS_SETTINGS); ok(id, JsonNull) }
                    "askRun" -> { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))); ok(id, JsonNull) }
                    "settled" -> { Guard.settled(app, args.contains("run")); ok(id, JsonNull) }
                    "tryGate" -> later(id) {
                        // The guard works before the app opens, just as in daily life.
                        Guard.refresh(app)
                        val a = app.api.gate.rules().apps.firstOrNull { packageManager.getLaunchIntentForPackage(it.id) != null } ?: throw IllegalStateException("Open one of your chosen apps yourself.")
                        runOnUiThread { try { startActivity(packageManager.getLaunchIntentForPackage(a.id)) } catch (e: Exception) { app.diary.add("try the gate: $e") } }; JsonPrimitive(a.name)
                    }
                    "tryAlarm" -> { askForNotices(); StudyAlarm.soon(app, 8_000); ok(id, JsonNull) }
                    "excuseEnds" -> { app.settings.edit().remove("open.until").remove("falls").apply(); ok(id, JsonNull) }
                    "lock" -> later(id) { val l = Strong.ask(app, word(args, "do").orEmpty(), word(args, "days")?.toIntOrNull() ?: 1); Guard.refresh(app); lock(l) }
                    "room" -> if (!args.contains("true")) { room(false); ok(id, JsonNull) } else later(id) { val may = Strong.room(app); if (may) runOnUiThread { room(true) }; JsonPrimitive(may) }
                    "refresh" -> { workers.execute { Nudger.refresh(app) }; ok(id, JsonNull) }
                    "tick" -> { web.performHapticFeedback(if (args.contains("true")) HapticFeedbackConstants.VIRTUAL_KEY else HapticFeedbackConstants.LONG_PRESS); ok(id, JsonNull) }
                    "helpers" -> ok(id, buildJsonObject { put("notices", JsonPrimitive(mayNotify())); put("battery", JsonPrimitive((getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName))); put("overlay", JsonPrimitive(Settings.canDrawOverlays(this@MainActivity))); put("pin", JsonPrimitive(canPin())) })
                    "askNotices" -> { allowNotices(); ok(id, JsonNull) }
                    "askBattery" -> { page("android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"); ok(id, JsonNull) }
                    "askOverlay" -> { page(Settings.ACTION_MANAGE_OVERLAY_PERMISSION); ok(id, JsonNull) }
                    "testNotice" -> { Nudger.test(app); ok(id, JsonNull) }
                    "pinWidget" -> { AppWidgetManager::class.java.getMethod("requestPinAppWidget", ComponentName::class.java, Bundle::class.java, PendingIntent::class.java).invoke(AppWidgetManager.getInstance(this@MainActivity), ComponentName(this@MainActivity, DayWidget::class.java), null, null); ok(id, JsonNull) }
                    "askAi" -> ok(id, JsonPrimitive(askAi(word(args, "app").orEmpty(), word(args, "text").orEmpty(), word(args, "image")?.let { Base64.decode(it, Base64.DEFAULT) })))
                    "copy" -> { copy(word(args, "text").orEmpty()); ok(id, JsonNull) }
                    "report" -> workers.execute { try { val t = state(); runOnUiThread { copy(t) }; ok(id, JsonNull) } catch (e: Exception) { failed(id, e.message ?: "The report could not be made.") } }
                    "open" -> { val url = Uri.parse(word(args, "url").orEmpty()); if (url.scheme !in setOf("https", "http")) failed(id, "This is no web address.") else if (opens(Intent(Intent.ACTION_VIEW, url))) ok(id, JsonNull) else failed(id, "This phone has no browser.") }
                    "listen" -> { askForNotices(); ListenService.start(this@MainActivity, playlist(Json.parseToJsonElement(args).jsonObject)); ok(id, JsonNull) }
                    "listenDo" -> { val s = ListenService.current; if (word(args, "do") == "change") s?.change(word(args, "rate")?.toFloatOrNull() ?: 1f, word(args, "gap")?.toLongOrNull() ?: 3000L) else s?.act(word(args, "do").orEmpty()); ok(id, JsonNull) }
                    "listenState" -> ok(id, ListenService.current?.let { s -> s.list?.let { l -> buildJsonObject { put("title", JsonPrimitive(l.title)); put("from", JsonPrimitive(l.from)); put("at", JsonPrimitive(l.at)); put("of", JsonPrimitive(l.items.size)); put("playing", JsonPrimitive(s.playing)); put("answered", JsonPrimitive(s.answered)); put("problem", JsonPrimitive(s.problem)); l.items.getOrNull(l.at)?.let { put("show", JsonPrimitive(it.show)); put("answer", JsonPrimitive(it.answer)) } } } } ?: JsonNull)
                    "voices" -> { if (!opens(Intent("com.android.settings.TTS_SETTINGS"))) opens(Intent(Settings.ACTION_SETTINGS)); ok(id, JsonNull) }
                    "paste" -> ok(id, JsonPrimitive(clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()))
                    "backupState" -> ok(id, buildJsonObject { put("google", JsonPrimitive(phoneBackup())); put("folder", JsonPrimitive(app.folder?.let { "your folder “" + ChosenFolder.title(it) + "”" } ?: "Download, Job Prep")) })
                    "sendBackup" -> workers.execute {
                        try { val (name, bytes) = app.api.keeper.fresh(); runOnUiThread { try { sendBackup(id, name, bytes) } catch (e: Exception) { waiting = null; failed(id, e.message ?: "The backup could not be handed over.") } } }
                        catch (e: Exception) { failed(id, e.message ?: "The backup could not be made.") }
                    }
                    "pickFolder" -> window(id, FOLDER, Intent(Intent.ACTION_OPEN_DOCUMENT_TREE))
                    "saveCopy" -> workers.execute {
                        try {
                            if (app.api.store.setting("lastBackup") == null || app.api.keeper.newest() == null) app.api.keeper.save()
                            val title = app.api.keeper.newest()!!.first
                            runOnUiThread { window(id, COPY, Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE, title)) }
                        } catch (e: Exception) { failed(id, e.message ?: "The copy could not be made.") }
                    }
                    else -> failed(id, "Unknown request: $name")
                }
            } catch (e: Exception) { failed(id, e.message ?: "This did not work.") }
        }
    }

    /** What the screen wants to hear: {"title": "", "from": "", "at": 0, "rate": 1.0, "gap": 3000, "items": [{"show": "", "answer": "", "ask": [{"t": "", "e": false}], "reply": []}]}. */
    private fun playlist(a: JsonObject): Playlist {
        fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty()
        fun JsonObject.said(k: String) = (this[k] as? JsonArray).orEmpty().map { it.jsonObject }.map { Speech(it.text("t"), it.text("e") == "true") }
        return Playlist(a.text("title"), a.text("from"), (a["items"] as? JsonArray).orEmpty().map { it.jsonObject }.map { Spoken(it.text("show"), it.text("answer"), it.said("ask"), it.said("reply")) }, a.text("at").toIntOrNull() ?: 0, a.text("rate").toFloatOrNull() ?: 1f, a.text("gap").toLongOrNull() ?: 3000L)
    }

    private fun window(id: Int, code: Int, intent: Intent) {
        waiting?.let { ok(it, JsonNull) }
        waiting = id
        try { startActivityForResult(intent, code) } catch (e: ActivityNotFoundException) { waiting = null; failed(id, "This phone has no app for that.") }
    }

    private fun mayNotify(): Boolean = NotificationManager::class.java.getMethod("areNotificationsEnabled").invoke(getSystemService(Context.NOTIFICATION_SERVICE)) as Boolean

    /** Whether the study alarm may come over the lock screen by itself. Android asks this from version 14 on. */
    private fun fullScreen(): Boolean = Build.VERSION.SDK_INT < 34 || try { NotificationManager::class.java.getMethod("canUseFullScreenIntent").invoke(getSystemService(Context.NOTIFICATION_SERVICE)) as Boolean } catch (e: Exception) { false }

    private fun canPin(): Boolean = try { AppWidgetManager::class.java.getMethod("isRequestPinAppWidgetSupported").invoke(AppWidgetManager.getInstance(this)) as Boolean } catch (e: Exception) { false }

    /** Opens the system page where this app is allowed something. */
    private fun page(action: String) = try { startActivity(Intent(action, Uri.parse("package:$packageName"))) } catch (e: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }

    private fun allowNotices() {
        if (mayNotify()) return
        val may = "android.permission.POST_NOTIFICATIONS"
        // Android asks only twice. After that its own settings page is the only way.
        if (Build.VERSION.SDK_INT >= 33 && (!app.settings.getBoolean("askedNotices", false) || shouldShowRequestPermissionRationale(may))) {
            app.settings.edit().putBoolean("askedNotices", true).apply(); requestPermissions(arrayOf(may), 9)
        } else startActivity(Intent("android.settings.APP_NOTIFICATION_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", packageName))
    }

    private fun askForNotices() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED && !app.settings.getBoolean("askedNotices", false)) {
            app.settings.edit().putBoolean("askedNotices", true).apply()
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 9)
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        val good = result == RESULT_OK
        when (code) {
            PICK -> {
                val many = data?.clipData
                val uris = if (!good) null else if (many != null) Array(many.itemCount) { many.getItemAt(it).uri } else data?.data?.let { arrayOf(it) }
                chosen?.onReceiveValue(uris); chosen = null
            }
            SHOOT -> {
                val p = photo; photo = null
                if (!good && p != null) try { contentResolver.delete(p, null, null) } catch (e: Exception) { }
                chosen?.onReceiveValue(if (good && p != null) arrayOf(p) else null); chosen = null
            }
            SENT -> { val id = waiting ?: return; waiting = null; ok(id, JsonPrimitive("drive")) }
            FOLDER, COPY -> {
                val id = waiting ?: return
                waiting = null
                val uri = data?.data
                if (!good || uri == null) return ok(id, JsonNull)
                workers.execute {
                    try {
                        if (code == FOLDER) {
                            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                            app.folder = uri
                            if (app.api.store.setting("lastBackup") != null) app.api.keeper.save()?.let { return@execute failed(id, it) }
                        } else {
                            val bytes = app.api.keeper.newest()!!.second
                            (contentResolver.rewrite(uri) ?: throw IllegalStateException("The place you chose does not accept files.")).use { it.write(bytes) }
                        }
                        ok(id, JsonPrimitive(true))
                    } catch (e: Exception) { failed(id, e.message ?: "This did not work.") }
                }
            }
        }
    }

    // ---- files shared from other apps ----

    private fun receive(intent: Intent?) {
        val uris: List<Uri> = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> return
        }
        intent.action = Intent.ACTION_MAIN    // so the same files are not taken twice
        workers.execute {
            uris.forEachIndexed { i, u ->
                try {
                    val bytes = contentResolver.openInputStream(u)?.use { it.readBytes() } ?: return@forEachIndexed
                    val pdf = contentResolver.getType(u) == "application/pdf"
                    app.inbox.write("%02d ".format(i + 1) + name(u).ifEmpty { if (pdf) "shared.pdf" else "shared.jpg" }, bytes)
                } catch (e: Exception) { trouble.append("Shared file: ").append(e.message).append('\n') }
            }
            runOnUiThread { if (ready) web.evaluateJavascript("window.phoneShared && phoneShared()", null) }
        }
    }

    private fun name(u: Uri): String {
        val c = try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null) } catch (e: Exception) { null } ?: return ""
        return try { if (c.moveToFirst()) c.getString(0).orEmpty().replace(Regex("[/\\\\:*?\"<>|]"), " ") else "" } finally { c.close() }
    }

    // ---- the web view ----

    /** The screens ran out of memory. */
    private fun gone() {
        chosen = null
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this).setTitle("The screens stopped").setMessage("The phone may have run out of memory. Your questions are safe, and the work goes on.")
            .setPositiveButton("Open again") { _, _ -> recreate() }.setCancelable(false).show()
    }

    private inner class Chrome : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR && trouble.length < 3000) trouble.append(m.message()).append(" (").append(m.sourceId()).append(':').append(m.lineNumber()).append(")\n")
            return false
        }

        override fun onShowFileChooser(view: WebView, done: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            chosen?.onReceiveValue(null)
            chosen = done
            val intent: Intent; val code: Int
            if (params.isCaptureEnabled && Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues()
                v.put(MediaStore.Images.Media.DISPLAY_NAME, "JobPrep_${System.currentTimeMillis()}.jpg"); v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg"); v.put("relative_path", "Pictures/Job Prep")
                photo = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)
                intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, photo).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION); code = SHOOT
            } else {
                val wanted = params.acceptTypes.flatMap { it.split(",") }.map { it.trim() }.filter { it.contains('/') }
                intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                // JSON and backup files are often stored without a proper type, so any file may be picked for those.
                val pictures = wanted.any { it.startsWith("image/") }
                intent.type = if (pictures && wanted.size == 1) wanted[0] else "*/*"
                if (pictures && wanted.size > 1) intent.putExtra(Intent.EXTRA_MIME_TYPES, wanted.toTypedArray())
                code = PICK
            }
            return try { startActivityForResult(intent, code); true } catch (e: ActivityNotFoundException) { chosen = null; done.onReceiveValue(null); true }
        }
    }
}
