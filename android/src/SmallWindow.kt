package com.israk.jobprep

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/** The look of the app's two small windows over other apps. */
abstract class SmallWindow : Page() {
    protected lateinit var page: LinearLayout

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setFinishOnTouchOutside(false)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(18)); background = GradientDrawable().apply { setColor(getColor(R.color.paper)); setCornerRadius(dp(20).toFloat()) } }
        setContentView(ScrollView(this).apply { addView(page) })
        window.setLayout((resources.displayMetrics.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    protected fun add(v: View, top: Int) = add(v, top, page)
}
