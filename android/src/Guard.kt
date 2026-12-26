package com.israk.jobprep

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import com.israk.jobprep.core.GateApp
import com.israk.jobprep.core.Nudge
import com.israk.jobprep.core.Rules
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId

/** Keeps the rules while other apps are open. All decisions are made in the core's Gate. */
object Guard {
    const val LOOK = "com.israk.jobprep.GUARD"

    /** Both are needed: to see which app is open, and to come before it. */
    fun may(c: Context) = Apps.mayLook(c) && Settings.canDrawOverlays(c)

    /** Whether somebody has to look on all the time. */
    private fun needed(app: App, r: Rules) = r.watches && may(app) || r.fact || r.strict && app.api.study.popupsLeft() > 0 && Settings.canDrawOverlays(app)

    /** After a change of the rules, at every start, and after a restart of the phone. Not for the main thread. */
    fun refresh(app: App) {
        val r = app.api.gate.rules(); val s = GuardService.current; val need = needed(app, r); note(app, r)
        // First the guard itself: what comes after it may fail without harm.
        if (!need) s?.finish()
        else if (s != null) s.changed(r)
        else try { Context::class.java.getMethod("startForegroundService", Intent::class.java).invoke(app, Intent(app, GuardService::class.java)) } catch (e: Exception) { app.diary.add("guard not allowed now: ${e.cause ?: e}") }
        again(app, need)
        StudyAlarm.plan(app, r); Strong.beat(app, r, may(app))
        if (!r.fact) Fact.end(app)
    }

    /** For the report: which rules were on, and when that changed. */
    private fun note(app: App, r: Rules) {
        val s = "rules: " + listOfNotNull("${r.apps.size} apps, ${r.apps.count { it.game }} as games", "${r.ask} for ${r.minutes} min".takeIf { r.gate }, "games after the sheet".takeIf { r.games }, "night ${r.from} to ${r.to}".takeIf { r.night }, "alarm ${r.wake}".takeIf { r.alarm }, "strict".takeIf { r.strict }, "fact".takeIf { r.fact }, "${r.milestones.count { it.done == null }} milestones".takeIf { r.milestones.isNotEmpty() }).joinToString(", ")
        if (s != app.settings.getString("rules.said", null)) { app.diary.add(s); app.settings.edit().putString("rules.said", s).apply() }
    }

    /** Looks after some minutes whether the guard is still there. It does not wake a phone that sleeps, but rings as soon as somebody takes it up. */
    fun again(app: App, on: Boolean, wait: Long = 10 * 60_000L) {
        val m = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val ring = PendingIntent.getBroadcast(app, 35, Intent(app, NudgeReceiver::class.java).setAction(LOOK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (on) m.set(AlarmManager.RTC, System.currentTimeMillis() + wait, ring) else m.cancel(ring)
    }

    // ---- what the screens tell about it ----

    /** An app was opened while the phone had stopped or frozen this app. The person has to allow it to run in the background. */
    fun late(app: App, name: String, at: Long) = app.settings.edit().putString("guard.late", "$at $name").remove("guard.kept").apply()
    /** The questions did not come, whatever was tried. */
    fun stuck(app: App, name: String) = app.settings.edit().putString("gate.stuck", "${System.currentTimeMillis()} $name").apply()
    /** The person has read about it. [run]: and has allowed this app to run in the background, which no app can look up by itself. */
    fun settled(app: App, run: Boolean) = app.settings.edit().remove("gate.stuck").apply { if (run) putBoolean("guard.kept", true).remove("guard.late") }.apply()

    fun state(app: App) = buildJsonObject {
        fun seen(k: String) = put(k.substringAfter('.'), app.settings.getString(k, null)?.let { v -> buildJsonObject { put("at", v.substringBefore(' ').toLong()); put("n", v.substringAfter(' ')) } } ?: JsonNull)
        put("running", GuardService.current != null); put("maker", Build.MANUFACTURER.orEmpty()); put("kept", app.settings.getBoolean("guard.kept", false)); put("window", Front.held(app))
        seen("guard.late"); seen("gate.stuck"); seen("gate.last")
    }
}

/** Looks which app is in front while the screen is on, and brings the questions when no bought time runs. */
class GuardService : Service() {
    companion object {
        @Volatile var current: GuardService? = null; private set
        private const val NOTICE = 6
        /** How often it looks, and how often while a window stands before another app. */
        private const val STEP = 700L
        private const val QUICK = 250L
        private const val BEAT = 60_000L
        /** An opening is noticed this late only when the phone has stopped or frozen this app. */
        private const val LATE = 10_000L
        /** After a start it looks back this far, to see what is open now. */
        private const val BACK = 3 * 3_600_000L
    }

    private val app get() = application as App
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("guard")
    private lateinit var hand: Handler
    private val stats by lazy { getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager }
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    // Only used on the guard's own thread.
    private var rules = Rules()
    private var awake = false
    @Volatile private var front: String? = null
    /** Until when Android's notes about opened apps were read, and the time of the newest one. */
    private var read = 0L
    private var seen = 0L
    @Volatile private var looked = 0L
    /** It has looked at the open app within the last seconds. */
    val watching get() = SystemClock.elapsedRealtime() - looked < 5000
    /** When the gate is asked again, and when the lock hears from this app again. */
    private var again = 0L; private var beat = 0L
    /** This app was opened just now; its time ran out while it was open; the end was announced. */
    private var fresh = false; private var over = false; private var told = false
    /** How often the questions were sent for in vain, and before which app. */
    private var tries = 0; private var asked: String? = null
    private var popAt = 0L
    /** What the notice says, and when that is no longer true. */
    private var shown = ""; private var stale = 0L

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { val on = i.action != Intent.ACTION_SCREEN_OFF; hand.post { if (on) wake() else sleep() } }
    }

    private val look = object : Runnable {
        override fun run() {
            if (!awake) return
            // Something is wrong: not so often then.
            val wait = try { step(); if (Over.current != null) QUICK else if (rules.watches) STEP else 5 * STEP } catch (e: Exception) { app.note(e); 10 * STEP }
            hand.postDelayed(this, wait)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate(); thread.start(); hand = Handler(thread.looper)
        registerReceiver(power, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try { startForeground(NOTICE, notice("Your rules are on")) } catch (e: Exception) { app.diary.add("guard refused: $e"); stopSelf(); return START_NOT_STICKY }
        if (current !== this) app.diary.add("guard on" + if (intent == null) ", started by Android" else "")
        if (current !== this) { current = this; hand.post { seen = app.settings.getLong("guard.seen", 0).takeIf { it > 0 } ?: System.currentTimeMillis() } }
        // It ends itself again when Android started it although no rule needs it.
        hand.post { try { rules = app.api.gate.rules(); if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) wake(); Guard.refresh(app) } catch (e: Exception) { app.note(e) } }
        return START_STICKY
    }

    /** The rules are different now. */
    fun changed(r: Rules) { hand.post { rules = r; again = 0; tell(); if (r.fact && !Fact.there) Fact.show(app) } }

    /** The gate has just opened something. */
    fun soon() { hand.post { again = 0; fresh = true } }

    /** A strict pop-up was closed without an answer. */
    fun popSoon() { hand.post { popAt = SystemClock.elapsedRealtime() + 60_000 } }

    private fun wake() { if (awake) return; awake = true; front = null; read = 0; again = 0; beat = 0; hand.removeCallbacks(look); hand.post(look) }
    private fun sleep() { if (awake && rules.watches) keep(System.currentTimeMillis()); awake = false; hand.removeCallbacks(look); front = null; Over.close(); if (rules.fact) Fact.show(app) }
    /** Everything until this time was seen. After a restart the guard knows by it what it has missed. */
    private fun keep(until: Long) = app.settings.edit().putLong("guard.seen", until).apply()

    private fun step() {
        val t = SystemClock.elapsedRealtime(); val was = front
        if (t >= beat) { beat = t + BEAT; Strong.beat(app, rules, Guard.may(app) || !rules.watches); if (rules.watches && read > 0) keep(maxOf(seen, read - 3000)); if (stale in 1..System.currentTimeMillis()) tell() }
        if (popAt in 1..t) { popAt = 0; Nudger.rang(app, Nudge.POPUP.name) }
        if (!rules.watches || app.excused) { read = 0; seen = System.currentTimeMillis(); front = null; if (Over.current?.sheet is GateAsk) Over.close(); return }
        see()
        val a = rules.apps.firstOrNull { it.id == front }
        if (front != was) {
            told = false; over = false; fresh = true; again = 0
            // The questions themselves come to the front as this app.
            if (front != null && front != packageName && front != asked) tries = 0
            Over.close()
        }
        if (a == null || t < again) return
        // Nobody is sent away from a call.
        if (audio.mode != AudioManager.MODE_NORMAL) { again = t + 3000; return }
        // The questions are there already.
        if (app.asking) { again = t + 500; return }
        val d = app.api.gate.look(a.id); val left = d.seconds
        if (fresh || over && !d.open && tries == 0) app.diary.add("${a.name}: " + if (d.open) "open" + (left?.let { ", $it s left" } ?: "") + (if (d.text.isEmpty()) "" else ", ${d.text}") else d.why + if (d.price > 0) " ${d.price}" else "")
        if (d.open) {
            tries = 0; again = t + if (left == null) 20_000L else minOf(20_000L, left * 1000L)
            if (left != null) {
                over = true
                if (left > 70) { told = false; if (fresh) say("Open ${d.text}") } else if (!told && left > 5) { told = true; say(if (left > 50) "One minute left" else "$left seconds left") }
            }
            fresh = false; tell()
        } else {
            fresh = false; again = t + 3500; asked = a.id
            if (++tries > 4) { if (tries == 5) { app.diary.add("${a.name}: the questions do not come"); Guard.stuck(app, a.name) }; again = t + 20_000; return }
            val more = over
            Front.show(app, a.name, GateActivity.intent(app, a.id, a.name, more, d), full = true, stays = false, wanted = { front == a.id && !app.asking }) { c, p -> GateAsk(app, c, p).apply { read(a.id, a.name, more, d) } }
        }
    }

    /**
     * Which app came to the front last. The last seconds are read again every time, because Android notes such things with a delay,
     * and its own clock for them may be two seconds away from the phone's clock.
     */
    private fun see() {
        val now = System.currentTimeMillis(); val e = UsageEvents.Event(); var top = front
        val all = stats.queryEvents(if (read == 0L) minOf(now - BACK, seen).coerceAtLeast(now - 8 * BACK) else read - 15_000, now + 10_000) ?: return
        while (all.getNextEvent(e)) when (e.eventType) {
            UsageEvents.Event.MOVE_TO_FOREGROUND -> { top = e.packageName; if (e.timeStamp > seen) { seen = e.timeStamp; rules.apps.firstOrNull { it.id == e.packageName }?.let { opened(it, seen, now - seen) } } }
            // The screen went dark, or the phone was switched off. After that an app comes to the front again.
            16, 26 -> top = null
        }
        front = top; read = now; looked = SystemClock.elapsedRealtime()
    }

    /** One of the chosen apps came to the front. [ago]: so many milliseconds before it was noticed here. */
    private fun opened(a: GateApp, at: Long, ago: Long) {
        keep(at)
        // After it was switched on the phone needs some minutes to start everything.
        if (ago < LATE || at < System.currentTimeMillis() - SystemClock.elapsedRealtime() + 180_000 || !rules.guards(a, Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalTime())) return
        app.diary.add("${a.name}: opened ${ago / 1000} s ago while the phone held this app back"); Guard.late(app, a.name, at)
    }

    private fun say(s: String) { main.post { Toast.makeText(app, s, Toast.LENGTH_LONG).show() } }

    /** The notice says what the next opening costs, or until when the apps are open. */
    private fun tell() {
        val s = app.api.gate.line(); stale = app.api.gate.ends; if (s == shown) return
        shown = s; (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTICE, notice(s))
    }

    /** 2 = low importance: visible, without sound. */
    private fun notice(s: String): Notification = Notices.builder(this, "rules", "Your rules", 2).setSmallIcon(R.drawable.ic_notice).setContentTitle(s).setContentIntent(Nudger.open(this, "rules", 61)).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).build()

    /** No rule needs it now. */
    fun finish() { if (current === this) current = null; app.settings.edit().remove("guard.seen").apply(); if (Over.current?.sheet is GateAsk) Over.close(); stopForeground(true); stopSelf() }

    /** The person closed Job Prep in the list of recent apps. Some phones stop the guard with it, so it is started again a moment later. */
    override fun onTaskRemoved(i: Intent?) { app.diary.add("closed in the list of recent apps"); Guard.again(app, true, 3000) }

    override fun onDestroy() {
        app.diary.add("guard off"); if (current === this) current = null
        try { unregisterReceiver(power) } catch (e: Exception) { }
        hand.post { awake = false; thread.quitSafely() }
        super.onDestroy()
    }
}

/** One missed question with its answer on the lock screen, a new one each time the screen goes dark. */
object Fact {
    private const val NOTICE = 5
    private var now: Long? = null
    val there get() = now != null

    fun show(app: App) {
        val q = app.api.study.missed(now) ?: return end(app)
        now = q.id; val answer = "✓ " + q.answer?.let(q.options::getOrNull).orEmpty()
        val b = Notices.builder(app, "fact", "A mistake on the lock screen", 3, silent = true).setSmallIcon(R.drawable.ic_notice).setContentTitle(q.text).setContentText(answer).setStyle(Notification.BigTextStyle().bigText(q.text + "\n" + answer)).setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(true).setShowWhen(false).setContentIntent(Nudger.open(app, "learn/mistakes", 51)).build()
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTICE, b)
    }

    fun end(app: App) { now = null; (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTICE) }
}
