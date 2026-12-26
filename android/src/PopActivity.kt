package com.israk.jobprep

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.israk.jobprep.core.Reading
import com.israk.jobprep.core.Shown

/** One short question over whatever is open, the day after a missed goal. It can always be closed and then comes back later. */
class PopAsk(app: App, c: Context, place: Place) : Sheet(app, c, place) {
    private var asked = 0L
    /** After a missed day a strict pop-up comes back until it is answered. */
    private var strict = false
    private var open = false
    private val page = paper()
    override val view = ScrollView(c).apply { addView(page) }

    companion object {
        /** [wanted]: whether it would not disturb. */
        fun show(app: App, wanted: () -> Boolean) = Front.show(app, "pop-up", Intent(app, PopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION), full = false, stays = false, wanted = wanted) { c, p -> PopAsk(app, c, p) }
    }

    init { next() }

    override fun gone() { super.gone(); if (open && strict) { open = false; GuardService.current?.popSoon() ?: app.background { Nudger.plan(app, soonAgain = true) } } }

    private fun add(v: android.view.View, top: Int) = add(v, top, page)

    private fun next() = worker.execute {
        val q = try { if (app.api.study.popupsLeft() > 0) app.api.study.popup() else null } catch (e: Exception) { app.note(e); null }
        val left = try { strict = app.api.gate.rules().strict; app.api.study.popupsLeft() } catch (e: Exception) { 0 }
        then { if (q == null) place.end() else show(q, left) }
    }

    private fun show(q: Shown, left: Int) {
        page.removeAllViews()
        asked = SystemClock.elapsedRealtime(); open = true
        add(text(if (left == 1) "The last one from yesterday" else "One from yesterday, $left left", 13f, R.color.soft), 4)
        add(text(q.question.text, 19f, R.color.ink, true), 6)
        val rows = mutableListOf<TextView>()
        val after = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        q.order.forEachIndexed { k, original ->
            val row = text("${Reading.LETTERS[k]}   ${q.question.options[original]}", 17f, R.color.ink).apply {
                minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10))
                background = RippleDrawable(ColorStateList.valueOf(0x33888888), box(Color.TRANSPARENT, c.getColor(R.color.rule)), null)
            }
            row.setOnClickListener { rows.forEach { it.isClickable = false }; answered(q, original, rows, after) }
            rows += row; add(row, if (k == 0) 14 else 8)
        }
        add(button(if (strict) "In a minute" else "Later", false) { place.end() }, 14, after)
        page.addView(after)
    }

    private fun answered(q: Shown, original: Int, rows: List<TextView>, after: LinearLayout) {
        val ms = SystemClock.elapsedRealtime() - asked; val right = original == q.question.answer; open = false
        val good = Color.parseColor("#1D7347"); val bad = Color.parseColor("#B3261E")
        rows[q.order.indexOf(q.question.answer)].apply { background = box(good, good); setTextColor(Color.WHITE) }
        if (!right) rows[q.order.indexOf(original)].background = box(Color.TRANSPARENT, bad)
        worker.execute {
            try { app.api.study.answer(q.question.id, original, null, ms, "popup"); app.api.store.set("pop.open", null); app.api.study.markDay(); Nudger.refresh(app) } catch (e: Exception) { app.note(e) }
            val left = try { app.api.study.popupsLeft() } catch (e: Exception) { 0 }
            then {
                after.removeAllViews()
                add(text(if (right) "Right" else "Not this one", 17f, R.color.ink, true), 14, after)
                q.question.explanation?.let { add(text(it, 15f, R.color.ink), 4, after) }
                val row = LinearLayout(c)
                if (left > 0) add(button("One more", false) { next() }, 0, row, 1f)
                add(button("Done", true) { place.end() }, 0, row, 1f)
                add(row, 14, after)
            }
        }
    }
}

class PopActivity : SmallWindow(), Place {
    private lateinit var sheet: Sheet
    override fun onCreate(state: Bundle?) { super.onCreate(state); sheet = PopAsk(app, this, this); show(sheet.view) }
    override fun onStart() { super.onStart(); Front.came(app, proof = true) }
    override fun onStop() { super.onStop(); if (!isFinishing) finish() }
    override fun onDestroy() { sheet.gone(); super.onDestroy() }
    override fun end() = finish()
    override fun leave(i: Intent) { startActivity(i); finish() }
}
