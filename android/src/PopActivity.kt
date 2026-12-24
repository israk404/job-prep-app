package com.israk.jobprep

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.israk.jobprep.core.Reading
import com.israk.jobprep.core.Shown
import java.util.concurrent.Executors

/** One short question over whatever is open, the day after a missed goal. It can always be closed and then comes back later. */
class PopActivity : Activity() {
    private val app get() = application as App
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var page: LinearLayout
    private var asked = 0L

    companion object {
        fun open(context: Context) = context.startActivity(Intent(context, PopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setFinishOnTouchOutside(false)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(18)); background = GradientDrawable().apply { setColor(getColor(R.color.paper)); setCornerRadius(dp(20).toFloat()) } }
        setContentView(ScrollView(this).apply { addView(page) })
        window.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        next()
    }

    override fun onStop() { super.onStop(); if (!isFinishing) finish() }
    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    private fun dp(n: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n.toFloat(), resources.displayMetrics).toInt()

    private fun next() = worker.execute {
        val q = try { if (app.api.study.popupsLeft() > 0) app.api.study.popup() else null } catch (e: Exception) { app.note(e); null }
        val left = try { app.api.study.popupsLeft() } catch (e: Exception) { 0 }
        runOnUiThread { if (q == null) finish() else show(q, left) }
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply { text = s; textSize = size; setTextColor(getColor(color)); if (bold) typeface = Typeface.DEFAULT_BOLD; setLineSpacing(0f, 1.15f) }

    private fun box(fill: Int, line: Int) = GradientDrawable().apply { setColor(fill); setStroke(dp(1) + 1, line); setCornerRadius(dp(12).toFloat()) }

    private fun button(label: String, main: Boolean, run: () -> Unit) = text(label, 16f, if (main) R.color.paper else R.color.accent, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(10), dp(14), dp(10))
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), box(if (main) this@PopActivity.getColor(R.color.accent) else Color.TRANSPARENT, this@PopActivity.getColor(if (main) R.color.accent else R.color.rule)), null)
        setOnClickListener { run() }
    }

    private fun add(v: View, top: Int, group: LinearLayout = page, weight: Float = 0f) = group.addView(v, LinearLayout.LayoutParams(if (weight > 0) 0 else ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { topMargin = dp(top); if (weight > 0 && group.childCount > 0) leftMargin = dp(10) })

    private fun show(q: Shown, left: Int) {
        page.removeAllViews()
        asked = SystemClock.elapsedRealtime()
        add(text(if (left == 1) "The last one from yesterday" else "One from yesterday, $left left", 13f, R.color.soft), 4)
        add(text(q.question.text, 19f, R.color.ink, true), 6)
        val rows = mutableListOf<TextView>()
        val after = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        q.order.forEachIndexed { k, original ->
            val row = text("${Reading.LETTERS[k]}   ${q.question.options[original]}", 17f, R.color.ink).apply {
                minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10))
                background = RippleDrawable(ColorStateList.valueOf(0x33888888), box(Color.TRANSPARENT, this@PopActivity.getColor(R.color.rule)), null)
            }
            row.setOnClickListener { rows.forEach { it.isClickable = false }; answered(q, original, rows, after) }
            rows += row; add(row, if (k == 0) 14 else 8)
        }
        add(button("Later", false) { finish() }, 14, after)
        page.addView(after)
    }

    private fun answered(q: Shown, original: Int, rows: List<TextView>, after: LinearLayout) {
        val ms = SystemClock.elapsedRealtime() - asked; val right = original == q.question.answer
        val good = Color.parseColor("#1D7347"); val bad = Color.parseColor("#B3261E")
        rows[q.order.indexOf(q.question.answer)].apply { background = box(good, good); setTextColor(Color.WHITE) }
        if (!right) rows[q.order.indexOf(original)].background = box(Color.TRANSPARENT, bad)
        worker.execute {
            try { app.api.study.answer(q.question.id, original, null, ms, "popup"); app.api.store.set("pop.open", null); app.api.study.markDay(); Nudger.refresh(app) } catch (e: Exception) { app.note(e) }
            val left = try { app.api.study.popupsLeft() } catch (e: Exception) { 0 }
            runOnUiThread {
                after.removeAllViews()
                add(text(if (right) "Right" else "Not this one", 17f, R.color.ink, true), 14, after)
                q.question.explanation?.let { add(text(it, 15f, R.color.ink), 4, after) }
                val row = LinearLayout(this)
                if (left > 0) add(button("One more", false) { next() }, 0, row, 1f)
                add(button("Done", true) { finish() }, 0, row, 1f)
                add(row, 14, after)
            }
        }
    }
}
