package com.israk.jobprep

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * Brings questions before whatever is open. A page of its own is best, because the app behind it rests then. Some phones hold such a page back
 * without a word. There the same questions come as a window, from the second time on without waiting.
 */
object Front {
    /** A page that is not there after this time does not come. */
    private const val WAIT = 1500L
    private const val HELD = "front.held"
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var came = 0L

    /** Every version finds it out again, because the phone may have changed, too. */
    private fun version(app: App) = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "1"
    fun held(app: App) = app.settings.getString(HELD, null) == version(app)

    /** [full]: the whole screen. [stays]: also when another app is opened. [wanted]: whether the questions are needed at this moment. */
    fun show(app: App, name: String, page: Intent, full: Boolean, stays: Boolean, wanted: () -> Boolean, make: (Context, Place) -> Sheet) { main.post {
        val began = SystemClock.elapsedRealtime()
        fun window() = Over.open(app, full, stays, make).also { app.diary.add("$name: " + if (it) "shown as a window" else "no window either") }
        if (held(app) && wanted() && window()) return@post
        try { app.startActivity(page) } catch (e: Exception) { app.diary.add("$name: $e") }
        main.postDelayed({
            if (came >= began) app.diary.add("$name: shown after ${came - began} ms")
            else if (wanted()) { app.diary.add("$name: the phone held the page back"); app.settings.edit().putString(HELD, version(app)).apply(); window() }
        }, WAIT)
    } }

    /** A page is on the screen, so no window may stand before it. [proof]: it came from the background without help. */
    fun came(app: App, proof: Boolean) {
        came = SystemClock.elapsedRealtime(); if (proof && held(app)) app.settings.edit().remove(HELD).apply()
        Over.current?.end()
    }
}

/** A window over whatever is open. Used on the main thread only. */
class Over private constructor(private val app: App, c: Context, stays: Boolean) : FrameLayout(c), Place {
    companion object {
        /** The kind for windows over other apps, from Android 8 on. */
        private const val KIND = 2038
        private val main = Handler(Looper.getMainLooper())
        @Volatile var current: Over? = null; private set

        fun open(app: App, full: Boolean, stays: Boolean, make: (Context, Place) -> Sheet): Boolean {
            current?.end()
            val night = app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            val c = ContextThemeWrapper(app, if (night) android.R.style.Theme_DeviceDefault_NoActionBar else android.R.style.Theme_DeviceDefault_Light_NoActionBar); val o = Over(app, c, stays)
            o.sheet = make(c, o); o.addView(o.sheet.view, FrameLayout.LayoutParams(MATCH_PARENT, if (full) MATCH_PARENT else WRAP_CONTENT))
            // It takes the keys as well, for the back button, and stands before a keyboard that is open.
            val p = WindowManager.LayoutParams(if (full) MATCH_PARENT else (app.resources.displayMetrics.widthPixels * 0.94).toInt(), if (full) MATCH_PARENT else WRAP_CONTENT, KIND,
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or if (full) 0 else WindowManager.LayoutParams.FLAG_DIM_BEHIND, if (full) PixelFormat.OPAQUE else PixelFormat.TRANSLUCENT)
            p.gravity = Gravity.CENTER; p.dimAmount = .5f; p.title = "Job Prep"
            try { o.manager.addView(o, p) } catch (e: Exception) { app.diary.add("no window over other apps: $e"); o.sheet.gone(); return false }
            current = o; if (full) app.asks(o, true)
            // The app behind goes on, so at least it shall be silent.
            try { @Suppress("DEPRECATION") o.audio.requestAudioFocus(o.quiet, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) } catch (e: Exception) { }
            main.postDelayed(o.watch, 400)
            return true
        }

        /** From any thread: the person went on to another app. */
        fun close() { main.post { current?.let { if (!it.stays) it.end() } } }
    }

    lateinit var sheet: Sheet; private set
    /** The alarm stays when another app is opened, until the person goes on from here. */
    var stays = stays; private set
    private val manager = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val quiet = AudioManager.OnAudioFocusChangeListener { }

    /** Looks often whether it may still stand here. A call must never be hidden, and without the guard nobody would take the questions away when another app is opened. */
    private val watch = object : Runnable { override fun run() { if (audio.mode != AudioManager.MODE_NORMAL || sheet is GateAsk && GuardService.current?.watching != true) end() else main.postDelayed(this, 400) } }

    override fun onScreenStateChanged(state: Int) { super.onScreenStateChanged(state); if (state == SCREEN_STATE_OFF && !stays) end() }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) sheet.back()
        return true
    }

    override fun end() {
        if (current !== this) return
        current = null; app.asks(this, false)
        main.removeCallbacks(watch)
        try { manager.removeView(this) } catch (e: Exception) { app.diary.add("window: $e") }
        try { @Suppress("DEPRECATION") audio.abandonAudioFocus(quiet) } catch (e: Exception) { }
        sheet.gone()
    }

    /** The guard takes the window away as soon as the other app is there. */
    override fun leave(i: Intent) {
        stays = false
        try { app.startActivity(i) } catch (e: Exception) { app.diary.add("the phone does not open it: $e") }
        main.postDelayed({ if (current === this) sheet.stuck() }, 2000)
    }
}
