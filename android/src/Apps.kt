package com.israk.jobprep

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Process
import android.provider.MediaStore
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Base64
import com.israk.jobprep.core.ScreenTime
import com.israk.jobprep.core.dayOffset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayOutputStream
import java.time.Instant

/** The apps on this phone: which can stand behind the gate, and how long each one was open. */
object Apps {
    /** Money must always be within reach, and so must help. */
    private val MONEY = Regex("bkash|nagad|konasl|dbbl|upay|cellfin|nexuspay|bank|wallet|emergency", RegexOption.IGNORE_CASE)

    /** The person has allowed this app to see which app is open. */
    fun mayLook(c: Context): Boolean = (c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED

    private fun homes(c: Context) = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).map { it.activityInfo.packageName }

    /** Calls, messages, the camera, the settings, the home screen and this app itself are never closed. */
    private fun never(c: Context): Set<String> = (homes(c) + listOf(c.packageName, Strong.APP, "com.android.settings", "com.android.phone", "com.android.server.telecom",
        (c.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager)?.defaultDialerPackage, Telephony.Sms.getDefaultSmsPackage(c)) +
        listOf(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA, MediaStore.ACTION_IMAGE_CAPTURE).flatMap { i -> c.packageManager.queryIntentActivities(Intent(i), 0).map { it.activityInfo.packageName } }.filter { "camera" in it.lowercase() }).filterNotNull().toSet()

    /** Everything that can be chosen, what is used most first: name, picture, whether it is a game, and minutes a day in the last week. */
    fun list(app: App): JsonArray {
        val pm = app.packageManager; val never = never(app); val week = if (mayLook(app)) times(app) else emptyMap()
        val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }.filter { it.packageName !in never }
        return JsonArray(all.map { it to it.loadLabel(pm).toString() }.filter { (i, name) -> !MONEY.containsMatchIn(name) && !MONEY.containsMatchIn(i.packageName) }
            .map { (i, name) -> Triple(i, name, week.values.sumOf { d -> d[i.packageName] ?: 0L } / 7 / 60_000) }.sortedWith(compareByDescending<Triple<ApplicationInfo, String, Long>> { it.third }.thenBy { it.second.lowercase() })
            .map { (i, name, minutes) -> buildJsonObject { put("p", JsonPrimitive(i.packageName)); put("n", JsonPrimitive(name)); put("g", JsonPrimitive(game(i))); put("min", JsonPrimitive(minutes)); picture(app, i)?.let { put("i", JsonPrimitive(it)) } } })
    }

    @Suppress("DEPRECATION")
    private fun game(i: ApplicationInfo) = i.flags and ApplicationInfo.FLAG_IS_GAME != 0 || try { ApplicationInfo::class.java.getField("category").getInt(i) == 0 } catch (e: Exception) { false }

    private fun picture(app: App, i: ApplicationInfo): String? = try {
        val size = 96; val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        i.loadIcon(app.packageManager).apply { setBounds(0, 0, size, size) }.draw(Canvas(b))
        val out = ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.WEBP, 70, out); b.recycle()
        "data:image/webp;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    } catch (e: Exception) { null }

    /** For each of the last seven days, how many milliseconds each app was in front. Android keeps this for about a week. */
    private fun times(app: App): Map<Long, Map<String, Long>> {
        val offset = dayOffset(Instant.now()); fun day(t: Long) = (t + offset).floorDiv(86_400_000L)
        val now = System.currentTimeMillis(); val today = day(now); val sum = ScreenTime(::day); val e = UsageEvents.Event()
        val all = (app.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents((today - 6) * 86_400_000L - offset, now)
        while (all.getNextEvent(e)) sum.event(e.timeStamp, e.eventType, e.packageName.orEmpty())
        // The app that is open now has not left yet.
        sum.event(now, 16, "")
        return (today - 6..today).associateWith(sum::of)
    }

    /** Seconds for the apps in [ids], day by day. Null when the app may not see it. */
    fun week(app: App, ids: Set<String>): JsonObject? = if (!mayLook(app)) null else JsonObject(times(app).entries.associate { (d, all) -> d.toString() to JsonObject(all.filterKeys { it in ids }.mapValues { JsonPrimitive(it.value / 1000) }) })
}
