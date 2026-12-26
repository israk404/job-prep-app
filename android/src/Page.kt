package com.israk.jobprep

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Colours, letters and buttons for everything outside the web view. */
open class Kit(val c: Context) {
    fun dp(n: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n.toFloat(), c.resources.displayMetrics).toInt()

    fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(c).apply { text = s; textSize = size; setTextColor(c.getColor(color)); if (bold) typeface = Typeface.DEFAULT_BOLD; setLineSpacing(0f, 1.15f) }

    fun box(fill: Int, line: Int) = GradientDrawable().apply { setColor(fill); setStroke(dp(1) + 1, line); setCornerRadius(dp(12).toFloat()) }

    fun button(label: String, main: Boolean, run: () -> Unit) = text(label, 16f, if (main) R.color.paper else R.color.accent, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(10), dp(14), dp(10))
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), box(if (main) c.getColor(R.color.accent) else Color.TRANSPARENT, c.getColor(if (main) R.color.accent else R.color.rule)), null)
        setOnClickListener { run() }
    }

    fun add(v: View, top: Int, group: LinearLayout, weight: Float = 0f) = group.addView(v, LinearLayout.LayoutParams(if (weight > 0) 0 else ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { topMargin = dp(top); if (weight > 0 && group.childCount > 0) leftMargin = dp(10) })

    /** The paper of the small windows over other apps. */
    fun paper() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(18)); background = GradientDrawable().apply { setColor(c.getColor(R.color.paper)); setCornerRadius(dp(20).toFloat()) } }
}

/** What the pages outside the web view share. */
abstract class Page : Activity() {
    protected val app get() = application as App
    protected val worker: ExecutorService = Executors.newSingleThreadExecutor()
    protected val kit by lazy { Kit(this) }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    protected fun dp(n: Int) = kit.dp(n)
    protected fun text(s: String, size: Float, color: Int, bold: Boolean = false) = kit.text(s, size, color, bold)
    protected fun box(fill: Int, line: Int) = kit.box(fill, line)
    protected fun button(label: String, main: Boolean, run: () -> Unit) = kit.button(label, main, run)
    protected fun add(v: View, top: Int, group: LinearLayout, weight: Float = 0f) = kit.add(v, top, group, weight)
}

/** Where a [Sheet] stands: on a page of its own, or in a window over another app. */
interface Place {
    /** Takes it away. */
    fun end()
    /** Opens something else instead of it. */
    fun leave(i: Intent)
}

/** Something that asks the person, and can stand on a page of its own or in a window over another app. Used on the main thread only. */
abstract class Sheet(protected val app: App, c: Context, protected val place: Place) : Kit(c) {
    abstract val view: View
    protected val main = Handler(Looper.getMainLooper())
    protected val worker: ExecutorService = Executors.newSingleThreadExecutor()
    /** It is no longer on the screen. */
    protected var over = false; private set

    /** The back button. */
    open fun back() = place.end()
    open fun gone() { over = true; worker.shutdown() }
    /** The phone did not open what comes next, so only the person can go on. */
    open fun stuck() { }

    /** Back on the main thread, if anybody still looks. */
    protected fun then(run: () -> Unit) { main.post { if (!over) run() } }
}
