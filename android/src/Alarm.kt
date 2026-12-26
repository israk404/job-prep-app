package com.israk.jobprep

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Vibrator
import android.provider.Settings
import android.view.WindowManager
import com.israk.jobprep.core.Round
import com.israk.jobprep.core.Rules
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The study alarm: it rings on the chosen days and stops after three right answers. */
object StudyAlarm {
    const val RING = "com.israk.jobprep.ALARM"
    const val NEED = 3
    /** "Five more minutes" can be asked for twice. If nobody comes, it rings again twice. */
    const val SNOOZES = 2; const val TRIES = 2
    const val PAUSE = 5 * 60_000L

    /** 72 is the regular time, 73 the one after "five more minutes". */
    private fun ring(app: Context, code: Int) = PendingIntent.getBroadcast(app, code, Intent(app, AlarmReceiver::class.java).setAction(RING).putExtra("first", code == 72), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    private fun set(app: App, at: Long, code: Int) = (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).let { m ->
        // The phone shows an alarm clock in its status line for this kind, and rings exactly.
        try { m.setAlarmClock(AlarmManager.AlarmClockInfo(at, Nudger.open(app, "rules", 71)), ring(app, code)) } catch (e: SecurityException) { app.diary.add("exact alarm refused"); m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring(app, code)) }
    }

    /** The next regular time. */
    fun plan(app: App, r: Rules) {
        fun after(t: LocalDateTime) = r.nextWake(t)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        val now = LocalDateTime.now(); val at = after(now); val was = app.settings.getLong("alarm.at", 0)
        // It is due at this moment and has not rung yet. A new plan would take it away.
        if (was in 1..System.currentTimeMillis() && after(now.minusMinutes(10)) == was) return
        if (at == null) (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(ring(app, 72)) else set(app, at, 72)
        app.settings.edit().putLong("alarm.at", at ?: 0).apply()
    }

    /** Rings once more, apart from the regular times. */
    fun soon(app: App, ms: Long) = set(app, System.currentTimeMillis() + ms, 73)
    fun forget(app: App) = (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(ring(app, 73))
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        if (intent.getBooleanExtra("first", false)) app.settings.edit().remove("alarm.snoozes").remove("alarm.tries").remove("alarm.at").apply()
        try { Context::class.java.getMethod("startForegroundService", Intent::class.java).invoke(app, Intent(app, AlarmService::class.java)) } catch (e: Exception) { app.diary.add("alarm not allowed: ${e.cause ?: e}") }
        app.background { StudyAlarm.plan(app, app.api.gate.rules()) }
    }
}

/** Makes the noise. It grows slowly, and is low while a question is being answered. */
class AlarmService : Service() {
    companion object {
        @Volatile var current: AlarmService? = null; private set
        private const val NOTICE = 7
        /** Nobody is there: it stops after this time and tries again later. */
        private const val LONGEST = 8 * 60_000L
    }

    private val app get() = application as App
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var volume = .2f
    private val awake by lazy { (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jobprep:alarm").apply { setReferenceCounted(false) } }
    private val shake by lazy { getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator }
    private val louder = object : Runnable { override fun run() { if (busy()) return call(); volume = (volume + .08f).coerceAtMost(1f); try { player?.setVolume(volume, volume) } catch (e: Exception) { }; main.postDelayed(this, 2500) } }
    private val nobody = Runnable {
        val n = app.settings.getInt("alarm.tries", 0); app.diary.add("alarm: nobody came"); app.settings.edit().putInt("alarm.tries", if (n < StudyAlarm.TRIES) n + 1 else 0).apply()
        if (n < StudyAlarm.TRIES) StudyAlarm.soon(app, StudyAlarm.PAUSE)
        end(); AlarmAsk.current?.close()
    }
    private fun busy() = (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode != AudioManager.MODE_NORMAL
    /** Somebody calls while it rings: it comes again a little later. */
    private fun call() { app.diary.add("alarm: a call comes first"); StudyAlarm.soon(app, StudyAlarm.PAUSE); end(); AlarmAsk.current?.close() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val open = PendingIntent.getActivity(this, 74, AlarmActivity.intent(this), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // 4 = high importance: over the lock screen, the page opens by itself.
        val b = Notices.builder(this, "alarm", "Study alarm", 4, silent = true).setSmallIcon(R.drawable.ic_notice).setContentTitle("Study alarm").setContentText("${StudyAlarm.NEED} right answers stop it").setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true).setContentIntent(open).setFullScreenIntent(open, true).build()
        try { startForeground(NOTICE, b) } catch (e: Exception) { app.diary.add("alarm refused: $e"); stopSelf(); return START_NOT_STICKY }
        if (current === this) return START_NOT_STICKY
        // Nobody wants an alarm in the ear during a call. It comes a little later.
        if (busy()) { StudyAlarm.soon(app, StudyAlarm.PAUSE); stopForeground(true); stopSelf(); return START_NOT_STICKY }
        current = this; app.diary.add("alarm rings"); awake.acquire(LONGEST + 60_000)
        begin(); main.postDelayed(nobody, LONGEST)
        // Over the lock screen only the notice brings the page. Otherwise it is shown like the gate.
        if (Settings.canDrawOverlays(this)) (Over.current?.sheet as? AlarmAsk)?.again() ?: Front.show(app, "alarm", AlarmActivity.intent(this), full = true, stays = true, wanted = { current === this && !app.asking && lit() }) { c, p -> AlarmAsk(app, c, p) }
        return START_NOT_STICKY
    }

    /** The screen is on and not locked. */
    private fun lit() = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive && !(getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).inKeyguardRestrictedInputMode()

    private fun begin() {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager; val most = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        // An alarm that cannot be heard is none.
        try { if (audio.getStreamVolume(AudioManager.STREAM_ALARM) < most / 2) audio.setStreamVolume(AudioManager.STREAM_ALARM, most / 2, 0) } catch (e: SecurityException) { }
        for (uri in listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION).mapNotNull { RingtoneManager.getActualDefaultRingtoneUri(this, it) ?: RingtoneManager.getDefaultUri(it) }) {
            val p = MediaPlayer()
            try {
                p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                p.setDataSource(this, uri); p.isLooping = true; p.setVolume(volume, volume); p.prepare(); p.start(); player = p; break
            } catch (e: Exception) { p.release() }
        }
        main.postDelayed(louder, 2500)
        @Suppress("DEPRECATION") try { shake?.vibrate(longArrayOf(0, 500, 900), 0, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()) } catch (e: Exception) { }
    }

    /** Low for a while, because somebody is reading. */
    fun hush() { main.removeCallbacks(louder); main.removeCallbacks(nobody); volume = .06f; try { player?.setVolume(volume, volume) } catch (e: Exception) { }; shake?.cancel(); main.postDelayed(louder, 25_000); main.postDelayed(nobody, LONGEST) }

    fun end() {
        current = null; main.removeCallbacksAndMessages(null); shake?.cancel(); player?.let { try { it.stop() } catch (e: Exception) { }; it.release() }; player = null
        if (awake.isHeld) awake.release(); stopForeground(true); stopSelf()
    }

    override fun onDestroy() { if (current === this) end(); super.onDestroy() }
}

/** Three questions with the time above them. */
class AlarmAsk(app: App, c: Context, place: Place) : Quiz(app, c, place) {
    override var round: Round? = null; private set

    companion object {
        /** On the screen now. When nobody comes, the service closes it, so the screen can go dark again. */
        var current: AlarmAsk? = null; private set
    }

    init { current = this; load() }

    override fun gone() { if (current === this) current = null; super.gone() }
    fun close() = place.end()
    /** It rings again while the page is still there from the last time. */
    fun again() = if (round?.now != null) next() else load()

    private fun load() {
        view.keepScreenOn = true
        worker.execute {
            val r = try { Round(app.api.study, StudyAlarm.NEED, "gate", System.currentTimeMillis()) } catch (e: Exception) { app.note(e); null }
            then { round = r; if (r == null || r.need == 0) plain() else next() }
        }
    }

    /** The way back does not help while it rings. */
    override fun back() { if (AlarmService.current == null) place.end() }
    override fun touched() { AlarmService.current?.hush() }

    private fun clock() = LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))

    override fun top() {
        add(text(clock(), 40f, R.color.ink, true), 6); add(text(LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)), 16f, R.color.soft), 0)
        add(text("${round?.need} right ${if (round?.need == 1) "answer stops" else "answers stop"} the alarm.", 16f, R.color.ink), 10)
    }

    override fun bottom() {
        val left = StudyAlarm.SNOOZES - app.settings.getInt("alarm.snoozes", 0)
        if (left > 0) add(button("Five more minutes ($left left)", false) { app.settings.edit().putInt("alarm.snoozes", StudyAlarm.SNOOZES - left + 1).apply(); AlarmService.current?.end(); StudyAlarm.soon(app, StudyAlarm.PAUSE); place.end() }, 0)
    }

    private fun off() { AlarmService.current?.end(); StudyAlarm.forget(app); app.settings.edit().remove("alarm.snoozes").remove("alarm.tries").apply() }

    /** Without any question the alarm is an ordinary one. */
    private fun plain() { page.removeAllViews(); add(text(clock(), 40f, R.color.ink, true), 6); space(); add(button("Stop", true) { off(); place.end() }, 0) }

    override fun passed() {
        off(); round = null; view.keepScreenOn = false; app.background { Nudger.refresh(app) }
        page.removeAllViews()
        add(text("Good. The alarm is off.", 24f, R.color.ink, true), 40); add(text("These answers count for today’s sheet.", 17f, R.color.soft), 8); space()
        add(button("Go on with today’s sheet", true) { place.leave(Intent(app, MainActivity::class.java).setAction("open.learn/today").putExtra("open", "learn/today").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, 0); add(button("Close", false) { place.end() }, 10)
    }

    /** The study page did not come by itself. */
    override fun stuck() = place.end()
}

class AlarmActivity : QuizPage() {
    companion object {
        fun intent(c: Context): Intent = Intent(c, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }

    override fun make() = AlarmAsk(app, this, this)
    override fun onCreate(state: Bundle?) {
        @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        super.onCreate(state)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); (sheet as AlarmAsk).again() }
}
