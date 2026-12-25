package com.israk.jobprep

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** The look of the app's two small windows over other apps. */
abstract class SmallWindow : Activity() {
    protected val app get() = application as App
    protected val worker: ExecutorService = Executors.newSingleThreadExecutor()
    protected lateinit var page: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setFinishOnTouchOutside(false)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(18)); background = GradientDrawable().apply { setColor(getColor(R.color.paper)); setCornerRadius(dp(20).toFloat()) } }
        setContentView(ScrollView(this).apply { addView(page) })
        window.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    override fun onDestroy() { worker.shutdown(); super.onDestroy() }

    protected fun dp(n: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n.toFloat(), resources.displayMetrics).toInt()

    protected fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply { text = s; textSize = size; setTextColor(getColor(color)); if (bold) typeface = Typeface.DEFAULT_BOLD; setLineSpacing(0f, 1.15f) }

    protected fun box(fill: Int, line: Int) = GradientDrawable().apply { setColor(fill); setStroke(dp(1) + 1, line); setCornerRadius(dp(12).toFloat()) }

    protected fun button(label: String, main: Boolean, run: () -> Unit) = text(label, 16f, if (main) R.color.paper else R.color.accent, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(48); setPadding(dp(14), dp(10), dp(14), dp(10))
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), box(if (main) this@SmallWindow.getColor(R.color.accent) else Color.TRANSPARENT, this@SmallWindow.getColor(if (main) R.color.accent else R.color.rule)), null)
        setOnClickListener { run() }
    }

    protected fun add(v: View, top: Int, group: LinearLayout = page, weight: Float = 0f) = group.addView(v, LinearLayout.LayoutParams(if (weight > 0) 0 else ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply { topMargin = dp(top); if (weight > 0 && group.childCount > 0) leftMargin = dp(10) })
}
