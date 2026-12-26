package com.israk.jobprep

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import com.israk.jobprep.core.Nudge
import com.israk.jobprep.core.Rules

/** Keeps the rules while other apps are open. All decisions are made in the core's Gate. */
object Guard {
    /** Both are needed: to see which app is open, and to come before it. */
    fun may(c: Context) = Apps.mayLook(c) && Settings.canDrawOverlays(c)

    /** Whether somebody has to look on all the time. */
    private fun needed(app: App, r: Rules) = r.watches && may(app) || r.fact || r.strict && app.api.study.popupsLeft() > 0 && Settings.canDrawOverlays(app)

    /** After a change of the rules, at every start, and after a restart of the phone. Not for the main thread. */
    fun refresh(app: App) {
        val r = app.api.gate.rules(); val s = GuardService.current
        StudyAlarm.plan(app, r); Strong.beat(app, r, may(app))
        if (!r.fact) Fact.end(app)
        if (!needed(app, r)) s?.finish()
        else if (s != null) s.changed(r)
        else try { Context::class.java.getMethod("startForegroundService", Intent::class.java).invoke(app, Intent(app, GuardService::class.java)) } catch (e: Exception) { app.diary.add("guard not allowed now: ${e.cause ?: e}") }
    }
}

/** Looks which app is in front while the screen is on, counts the bought minutes, and opens the gate. */
class GuardService : Service() {
    companion object {
        @Volatile var current: GuardService? = null; private set
        private const val NOTICE = 6
        /** How often it looks. */
        private const val STEP = 700L
        private const val BEAT = 60_000L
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
    private var front: String? = null
    private var read = 0L
    /** When the last look was, when the gate is asked again, and when the lock hears from this app again. */
    private var last = 0L; private var again = 0L; private var beat = 0L
    /** Milliseconds of bought time that are not written down yet, and whether they are running. */
    private var used = 0L; private var running = false
    private var told = false; private var over = false
    private var tries = 0
    private var popAt = 0L
    private var shown = ""

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { val on = i.action != Intent.ACTION_SCREEN_OFF; hand.post { if (on) wake() else sleep() } }
    }

    private val look = object : Runnable {
        override fun run() {
            if (!awake) return
            // Something is wrong: not so often then.
            val wait = try { step(); if (rules.watches) STEP else 5 * STEP } catch (e: Exception) { app.note(e); 20 * STEP }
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
        current = this
        // It ends itself again when Android started it although no rule needs it.
        hand.post { try { rules = app.api.gate.rules(); if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) wake(); Guard.refresh(app) } catch (e: Exception) { app.note(e) } }
        return START_STICKY
    }

    /** The rules are different now. */
    fun changed(r: Rules) { hand.post { rules = r; again = 0; tell(); if (r.fact && !Fact.there) Fact.show(app) } }

    /** A strict pop-up was closed without an answer. */
    fun popSoon() { hand.post { popAt = SystemClock.elapsedRealtime() + 60_000 } }

    private fun wake() { if (awake) return; awake = true; front = null; read = System.currentTimeMillis() - 3000; last = SystemClock.elapsedRealtime(); again = 0; beat = 0; hand.removeCallbacks(look); hand.post(look) }
    private fun sleep() { awake = false; hand.removeCallbacks(look); write(); front = null; if (rules.fact) Fact.show(app) }

    private fun step() {
        val t = SystemClock.elapsedRealtime(); val was = front
        if (t >= beat) { beat = t + BEAT; Strong.beat(app, rules, Guard.may(app) || !rules.watches) }
        if (popAt in 1..t) { popAt = 0; Nudger.rang(app, Nudge.POPUP.name) }
        if (!rules.watches || app.excused) return
        see()
        if (running) used += t - last
        last = t
        val a = rules.apps.firstOrNull { it.id == front }
        if (front != was) { write(); running = false; told = false; over = false; tries = 0; again = 0 } else if (used >= 15_000) write()
        if (a == null || t < again) return
        // Nobody is sent away from a call.
        if (audio.mode != AudioManager.MODE_NORMAL) { again = t + 3000; return }
        write()
        val d = app.api.gate.look(a.id); val left = d.seconds
        if (d.open) {
            running = left != null; tries = 0; again = t + if (left == null) 20_000L else minOf(20_000L, left * 1000L)
            if (left != null) { over = true; if (left > 70) told = false else if (!told && left > 5) { told = true; main.post { Toast.makeText(app, if (left > 50) "One minute left" else "$left seconds left", Toast.LENGTH_LONG).show() } } }
            tell()
        } else {
            running = false; again = t + 2500
            if (++tries > 4) { if (tries == 5) app.diary.add("the gate does not come up"); again = t + 20_000 } else GateActivity.open(app, a.id, a.name, over, d)
        }
    }

    /** Which app came to the front last. The time before is read again, because Android notes things with a small delay. */
    private fun see() {
        val now = System.currentTimeMillis(); val all = stats.queryEvents(read - 2000, now + 1000) ?: return; val e = UsageEvents.Event()
        while (all.getNextEvent(e)) if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) front = e.packageName
        read = now
    }

    private fun write() { val s = (used / 1000).toInt(); if (s > 0) { used -= s * 1000L; app.api.gate.spend(s) } }

    /** The notice says what the next opening costs, or how many minutes are left. */
    private fun tell() {
        val s = app.api.gate.line(); if (s == shown) return
        shown = s; (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTICE, notice(s))
    }

    /** 2 = low importance: visible, without sound. */
    private fun notice(s: String): Notification = Notices.builder(this, "rules", "Your rules", 2).setSmallIcon(R.drawable.ic_notice).setContentTitle(s).setContentIntent(Nudger.open(this, "rules", 61)).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).build()

    fun finish() { if (current === this) current = null; stopForeground(true); stopSelf() }

    override fun onDestroy() {
        app.diary.add("guard off"); if (current === this) current = null
        try { unregisterReceiver(power) } catch (e: Exception) { }
        hand.post { awake = false; try { write() } catch (e: Exception) { }; thread.quitSafely() }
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
