package com.israk.jobprep

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import com.israk.jobprep.core.Rules

/**
 * The way to the strong lock, which is a small app of its own ("Job Prep Lock"). So an update or a mistake of this app can never lock the phone.
 * What it said last is kept here, because it may be slow to answer.
 */
object Strong {
    const val APP = "com.israk.jobprep.lock"
    private val AT = Uri.parse("content://$APP")

    /** [there]: it is installed. [owner]: the phone has accepted it as its guard. [until]: when it ends, or 0. [exit]: when it ends because the person asked for that, or 0. [tried]: a first lock is over, so longer ones are offered. */
    class State(val there: Boolean, val owner: Boolean, val until: Long, val exit: Long, val tried: Boolean) {
        val end get() = if (exit in 1 until until) exit else until
        val on get() = owner && end > System.currentTimeMillis()
    }

    private fun there(app: App) = try { app.packageManager.getPackageInfo(APP, 0); true } catch (e: PackageManager.NameNotFoundException) { false }

    private fun call(app: App, what: String, more: Bundle? = null): Bundle? = try { app.contentResolver.call(AT, what, null, more) } catch (e: Exception) { app.diary.add("strong lock, $what: $e"); null }

    /** What the lock app says, or what it said last when it does not answer. Not for the main thread. */
    private fun took(app: App, b: Bundle?): State {
        val had = app.settings
        if (!there(app)) { had.edit().remove("strong.until").remove("strong.owner").apply(); return State(false, false, 0, 0, false).also { app.live?.gate?.locked = false } }
        if (b != null) had.edit().putLong("strong.until", if (b.getBoolean("owner")) b.getLong("until") else 0).putLong("strong.exit", b.getLong("exit")).putBoolean("strong.owner", b.getBoolean("owner")).putBoolean("strong.tried", b.getBoolean("tried")).apply()
        return kept(app).also { app.live?.gate?.locked = it.on }
    }

    private fun kept(app: App) = app.settings.let { State(true, it.getBoolean("strong.owner", false), it.getLong("strong.until", 0), it.getLong("strong.exit", 0), it.getBoolean("strong.tried", false)) }

    /** Known at once, without asking. */
    fun last(app: App) = kept(app).on

    fun state(app: App) = took(app, if (there(app)) call(app, "state") else null)

    /** Tells the lock that the gate works, and which apps it has to close if the gate should ever stop. */
    fun beat(app: App, rules: Rules, fine: Boolean) = took(app, if (!there(app)) null else call(app, "beat", Bundle().apply { putBoolean("fine", fine); putStringArray("apps", if (rules.watches) rules.apps.map { it.id }.toTypedArray() else emptyArray()) }))

    /** start or longer with [days], exit, stay, or remove. */
    fun ask(app: App, what: String, days: Int): State = took(app, call(app, what, Bundle().apply { putInt("days", days) }))

    /** During a model test the phone shows only this app and calls. */
    fun room(app: App): Boolean = there(app) && call(app, "room")?.getBoolean("ok") == true

    /** This app closed by itself several times, so nothing may stay closed because of it. */
    fun broken(app: Context) = try { app.contentResolver.call(AT, "broken", null, null) } catch (e: Exception) { null }
}
