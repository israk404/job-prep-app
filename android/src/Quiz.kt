package com.israk.jobprep

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.israk.jobprep.core.Door
import com.israk.jobprep.core.Reading
import com.israk.jobprep.core.Round
import com.israk.jobprep.core.Shown

/** A whole screen with one question at a time, until enough answers were right. The gate and the study alarm use it. */
abstract class Quiz(app: App, c: Context, place: Place) : Sheet(app, c, place) {
    protected val page = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(20)) }
    override val view = ScrollView(c).apply { setBackgroundColor(c.getColor(R.color.ground)); isFillViewport = true; addView(page) }
    private var asked = 0L

    protected abstract val round: Round?
    /** What stands above the question, and below it. */
    protected abstract fun top()
    protected abstract fun bottom()
    /** All answers were right. The first is called at once and not on the main thread, the second when the page may change. */
    protected open fun earned() { }
    protected abstract fun passed()
    /** The person is at work on a question. */
    protected open fun touched() { }

    protected fun add(v: View, top: Int) = add(v, top, page)
    /** Pushes what comes after it to the lower end of the screen. */
    protected fun space() = page.addView(View(c), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(20), 1f))

    /** Answer circles that fill up. */
    private fun circles(full: Int, all: Int) = LinearLayout(c).apply {
        setGravity(Gravity.CENTER_VERTICAL)
        repeat(all) { i -> addView(View(context), LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(7) }); getChildAt(i).background = GradientDrawable().apply { setShape(GradientDrawable.OVAL); setStroke(dp(1) + 1, c.getColor(R.color.accent)); if (i < full) setColor(c.getColor(R.color.accent)) } }
        addView(text("$full of $all", 14f, R.color.soft), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(3) })
    }

    /** Shows the next question, or ends when none is left. */
    protected fun next() {
        if (over) return
        val r = round ?: return; val s = r.now ?: return passed()
        page.removeAllViews(); asked = SystemClock.elapsedRealtime(); view.scrollTo(0, 0)
        top(); add(circles(r.right, r.need), 20); add(text(s.question.text, 20f, R.color.ink, true), 14)
        val rows = mutableListOf<LinearLayout>(); val hint = text("", 15f, R.color.soft).apply { visibility = View.GONE }; val after = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        s.order.forEachIndexed { k, original -> rows += option(Reading.LETTERS[k].toString(), s.question.options[original]).also { add(it, if (k == 0) 16 else 10); it.setOnClickListener { tap(r, s, k, rows, hint, after) } } }
        add(hint, 12); page.addView(after); space(); bottom()
    }

    private fun option(letter: String, words: String) = LinearLayout(c).apply {
        setGravity(Gravity.CENTER_VERTICAL); minimumHeight = dp(54); setPadding(dp(14), dp(9), dp(14), dp(9))
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), box(c.getColor(R.color.paper), c.getColor(R.color.rule)), null)
        addView(text(letter, 16f, R.color.accent).apply { gravity = Gravity.CENTER; background = circle(Color.TRANSPARENT, c.getColor(R.color.accent)) }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(12) })
        addView(text(words, 17f, R.color.ink), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    private fun circle(fill: Int, line: Int) = GradientDrawable().apply { setShape(GradientDrawable.OVAL); setColor(fill); setStroke(dp(1) + 1, line) }

    private fun mark(row: LinearLayout, color: Int) {
        val ink = c.getColor(color); row.background = box(c.getColor(R.color.paper), ink)
        (row.getChildAt(0) as TextView).apply { background = circle(ink, ink); setTextColor(c.getColor(R.color.paper)) }
    }

    private fun tap(r: Round, s: Shown, k: Int, rows: List<LinearLayout>, hint: TextView, after: LinearLayout) {
        touched()
        val ms = SystemClock.elapsedRealtime() - asked; val right = s.order.indexOf(s.question.answer)
        if (ms < Round.least(s)) { hint.text = "That was too fast. Read the question first."; hint.visibility = View.VISIBLE; return }
        rows.forEach { it.isClickable = false }
        mark(rows[right], R.color.good); if (k != right) mark(rows[k], R.color.bad)
        hint.text = if (k == right) "Right" else "Not this one. It comes back at the end."; hint.setTextColor(c.getColor(if (k == right) R.color.good else R.color.bad)); hint.visibility = View.VISIBLE
        worker.execute {
            val saved = try { r.answer(k, ms); if (r.now == null) earned(); app.api.gate.settle(app.api.study.markDay()); true } catch (e: Exception) { app.note(e); false }
            then {
                if (!saved) place.end()
                else if (k == right) main.postDelayed(::next, 750)
                else { s.question.explanation?.let { add(text(it, 15f, R.color.ink), 6, after) }; add(button("Next", true) { touched(); next() }, 14, after); after.post { view.smoothScrollTo(0, after.top) } }
            }
        }
    }
}

/** Comes before an app the person has chosen: some questions, or the reason why it is closed. */
class GateAsk(app: App, c: Context, place: Place) : Quiz(app, c, place) {
    var id = ""; private set
    private var name = ""; private var again = false; private var leaving = false
    private var hint = "Now go to your home screen."
    private var door: Door? = null; private var sos = 0
    override var round: Round? = null; private set

    companion object {
        /** Answers that were already right count for this long, also when the phone rang in between. */
        private const val KEEP = 10 * 60_000L
    }

    /** [again]: the bought time is over. [known]: what the guard has just found out, so nothing is asked twice while the person waits. */
    fun read(id: String, name: String, again: Boolean, known: Door?) {
        this.id = id; this.name = name; this.again = again
        worker.execute {
            try {
                val d = known ?: app.api.gate.look(id); val now = System.currentTimeMillis(); val left = app.api.gate.sosLeft()
                val r = if (d.why != "ask") null else app.round?.takeIf { now - it.made < KEEP && it.now != null && it.need <= d.price } ?: Round(app.api.study, d.price, "gate", now).also { app.round = it }
                then {
                    sos = left; door = d; round = r
                    if (d.open || r?.need == 0) place.end() else { app.settings.edit().putString("gate.last", "$now $name").apply(); if (r != null) next() else closed(d) }
                }
            } catch (e: Exception) { app.note(e); then { place.end() } }
        }
    }

    private fun title(words: String) = LinearLayout(c).apply {
        setGravity(Gravity.CENTER_VERTICAL)
        try { addView(ImageView(c).apply { setImageDrawable(c.packageManager.getApplicationIcon(this@GateAsk.id)) }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(14) }) } catch (e: Exception) { }
        addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; addView(text(name, 20f, R.color.ink, true)); addView(text(words, 16f, R.color.soft)) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    override fun top() {
        val d = door ?: return; val n = round?.need ?: d.price
        add(title((if (again) "Your time is over. " else "") + (if (n == 1) "1 question opens it" else "$n questions open it") + " for ${d.minutes} ${if (again) "more " else ""}minutes."), 0)
    }

    override fun bottom() { add(button("I do not need it now", false) { back() }, 0); help() }

    /** Two short emergencies a day, whatever the rules say. */
    private fun help() = add(text(if (sos > 0) "Emergency: open for 5 minutes, $sos left today" else "No emergency left today", 15f, R.color.soft).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(0, dp(12), 0, 0)
        if (sos > 0) setOnClickListener { isClickable = false; worker.execute { val ok = try { app.api.gate.sos() } catch (e: Exception) { app.note(e); true }; main.post { if (ok) free() } } }
    }, 4)

    private fun closed(d: Door) {
        page.removeAllViews()
        add(title("It is closed now."), 0)
        add(text(when (d.why) { "night" -> "Good night. ${d.text}"; "sheet" -> "Games open when today’s sheet is full. ${d.text}"; else -> "It opens when your milestone is reached. ${d.text}" }, 18f, R.color.ink), 28)
        space()
        if (d.why != "night") add(button("Study now", true) { hint = "Now open Job Prep yourself."; place.leave(Intent(app, MainActivity::class.java).setAction("open.${d.to}").putExtra("open", d.to).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, 0)
        add(button("Close", false) { back() }, 10); help()
    }

    override fun earned() { app.round = null; app.api.gate.buy() }
    override fun passed() { Toast.makeText(app, "Open for ${door?.minutes} minutes", Toast.LENGTH_SHORT).show(); free(); app.background { Nudger.refresh(app) } }

    /** The app may be used now. */
    private fun free() { place.end(); GuardService.current?.soon() }

    /** The person can do without it. */
    override fun back() {
        if (leaving) return
        leaving = true; app.background { app.api.gate.no() }
        place.leave(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun stuck() { page.removeAllViews(); add(title(hint), 0) }
}

/** A page that holds a quiz. */
abstract class QuizPage : Activity(), Place {
    protected val app get() = application as App
    protected lateinit var sheet: Quiz
    protected abstract fun make(): Quiz

    override fun onCreate(state: Bundle?) {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        setTheme(if (night) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar)
        super.onCreate(state)
        val ground = getColor(R.color.ground); window.statusBarColor = ground; window.navigationBarColor = ground
        // 0x10 = dark buttons on a light navigation bar.
        window.decorView.systemUiVisibility = if (night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or 0x10
        sheet = make(); setContentView(sheet.view)
    }

    override fun onStart() { super.onStart(); app.asks(this, true); Front.came(app, proof = this is GateActivity) }
    override fun onStop() { app.asks(this, false); super.onStop() }
    override fun onDestroy() { sheet.gone(); super.onDestroy() }
    @Deprecated("Still the way back works on Android 14 for this kind of app")
    override fun onBackPressed() = sheet.back()
    override fun end() = finish()
    override fun leave(i: Intent) { startActivity(i); finish() }
}

class GateActivity : QuizPage() {
    companion object {
        /** What the guard has just found out. */
        @Volatile private var known: Pair<String, Door>? = null
        fun intent(c: Context, id: String, name: String, again: Boolean, d: Door): Intent { known = id to d; return Intent(c, GateActivity::class.java).putExtra("id", id).putExtra("name", name).putExtra("again", again).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION) }
    }

    override fun make() = GateAsk(app, this, this)
    override fun onCreate(state: Bundle?) { super.onCreate(state); read(intent) }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); if (intent.getStringExtra("id") != (sheet as GateAsk).id || isFinishing) read(intent) }
    override fun onStop() { super.onStop(); if (!isFinishing) finish() }

    private fun read(i: Intent) { val id = i.getStringExtra("id").orEmpty(); (sheet as GateAsk).read(id, i.getStringExtra("name").orEmpty(), i.getBooleanExtra("again", false), known?.takeIf { it.first == id }?.second); known = null }
}
