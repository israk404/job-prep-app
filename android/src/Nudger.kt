package com.israk.jobprep

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.media.AudioManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.RemoteViews
import com.israk.jobprep.core.DayMark
import com.israk.jobprep.core.Nudge
import com.israk.jobprep.core.Nudges
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

/** Sets the next alarm and speaks up when it rings. All decisions about when and what are made in [Nudges]. */
object Nudger {
    const val RING = "com.israk.jobprep.RING"
    private const val CHANNEL = "remind"

    private fun ring(app: App, kind: String): PendingIntent =
        PendingIntent.getBroadcast(app, if (kind == "TEST") 8 else 7, Intent(app, NudgeReceiver::class.java).setAction(RING).putExtra("kind", kind), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun alarm(app: App, at: Long, kind: String) = (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring(app, kind))

    fun plan(app: App, soonAgain: Boolean = false) {
        val next = Nudges.next(LocalDateTime.now(), app.api.nudgeState(), Random.Default, soonAgain)
        val manager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        if (next == null) manager.cancel(ring(app, "STUDY")) else alarm(app, next.first.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), next.second.name)
    }

    fun test(app: App) = alarm(app, System.currentTimeMillis() + 9_000, "TEST")

    /** Runs on a background thread. */
    fun rang(app: App, kind: String) {
        if (kind == "TEST") return notice(app, "Reminders work", "This is how Job Prep reminds you each day.")
        val s = app.api.nudgeState()
        var again = false
        when (kind) {
            Nudge.POPUP.name -> if (s.popups > 0 && !s.complete && Settings.canDrawOverlays(app)) { if (free(app)) PopAsk.show(app) { free(app) } else again = true }
            else -> if (!s.kept && !s.paused && Nudges.speaks(s.away)) {
                val p = app.api.study.plan(); val streak = app.api.lastStreak
                val left = p.left + if (p.testNeeded && !p.testDone) app.api.study.goals().test else 0
                val (title, text) = Nudges.text(Nudge.valueOf(kind), streak?.length ?: 0, streak?.spare ?: 0, left, s.away, Math.ceil(left * app.api.study.secondsPerQuestion() / 60).toInt(), p.day)
                notice(app, title, text)
            }
        }
        plan(app, again)
    }

    /** True when a question would not disturb: screen on and unlocked, no call or ringing, held upright, and the app itself not open. */
    private fun free(app: App): Boolean {
        val audio = (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        return (app.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive &&
            !(app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).inKeyguardRestrictedInputMode() &&
            audio == AudioManager.MODE_NORMAL && app.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT && !app.inFront && !app.asking && Over.current == null
    }

    private fun notice(app: App, title: String, text: String) {
        // 3 = normal importance: a sound and an entry in the list.
        val b = Notices.builder(app, CHANNEL, "Daily reminders", 3)
        (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(2, b.setSmallIcon(R.drawable.ic_notice).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open(app, "today", 21)).build())
    }

    fun quiet(app: App) = (app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).let { it.cancel(2); it.cancel(3) }

    fun open(app: Context, to: String, code: Int): PendingIntent =
        PendingIntent.getActivity(app, code, Intent(app, MainActivity::class.java).setAction("open.$to").putExtra("open", to).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** After anything that may change the day: the widget, the next alarm and the rules. */
    fun refresh(app: App) = app.tryEach({ Guard.refresh(app) }, { plan(app) }, { DayWidget.draw(app) })
}

class NudgeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        val done = goAsync()
        Thread {
            try {
                // After a restart of the phone, open work goes on as well.
                if (intent.action == WorkAlarm.LOOK) { app.diary.add("alarm: " + if (app.resume()) "the work goes on" else "nothing to do yet"); return@Thread }
                // The rules come first, and nothing that fails before or after them may stop them.
                app.tryEach({ Guard.refresh(app) })
                if (intent.action == Guard.LOOK) return@Thread
                app.tryEach({ if (intent.action == Nudger.RING) Nudger.rang(app, intent.getStringExtra("kind") ?: "STUDY") else Nudger.plan(app) }, { if (intent.action != Nudger.RING) app.resume() }, { DayWidget.draw(app) })
            } catch (e: Exception) { app.note(e) } finally { done.finish() }
        }.start()
    }
}

/** The home screen widget: the streak, what is left today, the days to the exam, and one missed question with its answer. */
class DayWidget : AppWidgetProvider() {
    private fun later(context: Context, work: (App) -> Unit) {
        val app = context.applicationContext as App
        val done = goAsync()
        Thread { try { work(app) } catch (e: Exception) { app.note(e) } finally { done.finish() } }.start()
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = later(context) { draw(it) }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = later(context) { draw(it) }
    override fun onReceive(context: Context, intent: Intent) { if (intent.action == NEXT) later(context) { it.api.study.glance(next = true); draw(it) } else super.onReceive(context, intent) }

    companion object {
        const val NEXT = "com.israk.jobprep.NEXT"
        /** Below this height, in dp, there is no room for the question. */
        private const val TALL = 140

        fun draw(app: App) {
            val manager = AppWidgetManager.getInstance(app) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(app, DayWidget::class.java))
            if (ids.isEmpty()) return
            val study = app.api.study
            val p = study.plan(); val s = study.streak(); val g = study.goals()
            val left = p.left + if (p.testNeeded && !p.testDone) g.test else 0
            val minutes = Math.ceil(left * study.secondsPerQuestion() / 60).toInt()
            val days = g.exam?.let { it.toEpochDay() - LocalDate.now().toEpochDay() }?.takeIf { it >= 0 }
            val q = study.glance()
            for (id in ids) {
                val v = RemoteViews(app.packageName, R.layout.widget)
                v.setTextViewText(R.id.streak, s.length.toString())
                v.setTextViewText(R.id.streak_word, if (s.length == 1) "day in a row" else "days in a row")
                v.setTextViewText(R.id.line, when {
                    p.complete -> "Today’s sheet is full"
                    p.away >= 3 -> "Five questions, two minutes. Nothing to catch up."
                    p.work >= 5 -> "Today is kept. $left left for the goal"
                    left > 0 -> "$left questions left today, about $minutes min"
                    app.api.desk.waiting() > 0 -> "${app.api.desk.waiting()} wait in Review"
                    else -> "Nothing is due today"
                })
                v.setTextViewText(R.id.exam, days?.let { val name = g.examName?.ifBlank { null } ?: "your exam"; if (it == 0L) "$name is today" else "$it ${if (it == 1L) "day" else "days"} to $name" }.orEmpty())
                v.setViewVisibility(R.id.exam, if (days == null) View.GONE else View.VISIBLE)
                v.setImageViewBitmap(R.id.week, circles(app, (p.day - 6..p.day).map { s.marks[it] ?: DayMark.NONE }))
                // In portrait the largest height is the real one. 0 means the home screen does not tell.
                val height = manager.getAppWidgetOptions(id)?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
                val room = q != null && (height == 0 || height >= TALL)
                v.setViewVisibility(R.id.quiz, if (room) View.VISIBLE else View.GONE)
                if (q != null && room) {
                    v.setTextViewText(R.id.ask, q.text)
                    v.setTextViewText(R.id.right, "✓ " + q.answer?.let { q.options.getOrNull(it) }.orEmpty())
                    v.setOnClickPendingIntent(R.id.next, PendingIntent.getBroadcast(app, 23, Intent(app, DayWidget::class.java).setAction(NEXT), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    v.setOnClickPendingIntent(R.id.quiz, Nudger.open(app, "learn/mistakes", 24))
                }
                v.setOnClickPendingIntent(R.id.widget, Nudger.open(app, if (p.left > 0) "learn/today" else "today", 22))
                manager.updateAppWidget(id, v)
            }
        }

        private fun circles(app: App, marks: List<DayMark>): Bitmap {
            val u = app.resources.displayMetrics.density; val size = 26 * u; val step = 32 * u
            val b = Bitmap.createBitmap((step * marks.size).toInt(), size.toInt(), Bitmap.Config.ARGB_8888); val c = Canvas(b)
            val ink = app.getColor(R.color.ink); val rule = app.getColor(R.color.rule); val accent = app.getColor(R.color.accent)
            marks.forEachIndexed { i, m ->
                val x = step * i + size / 2; val y = size / 2; val r = 9 * u
                val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f * u; color = rule }
                when (m) {
                    DayMark.KEPT, DayMark.COMPLETE -> c.drawCircle(x, y, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink })
                    DayMark.SPARE, DayMark.PAUSE -> { line.color = accent; line.pathEffect = DashPathEffect(floatArrayOf(3 * u, 2.5f * u), 0f); c.drawCircle(x, y, r, line) }
                    DayMark.TODAY -> { line.color = accent; c.drawCircle(x, y, r, line) }
                    else -> c.drawCircle(x, y, r, line)
                }
                if (m == DayMark.COMPLETE) { line.color = accent; line.pathEffect = null; c.drawCircle(x, y, r + 2.8f * u, line) }
            }
            return b
        }
    }
}
