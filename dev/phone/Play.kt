// Scenes with the app's own code for the phone: the gate, the alarm, the pop-ups and the strong lock. The person, the clock and Android itself are played by the classes beside this file.
// ./build.sh play runs them. A picture of every page is left in out/phone/looks.
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import com.israk.jobprep.*
import com.israk.jobprep.core.*
import com.israk.jobprep.lock.*
import kotlinx.serialization.json.*
import sim.Sim
import java.io.File
import java.time.*
import kotlin.system.exitProcess

const val FB = "com.facebook.katana"; const val IG = "com.instagram.android"; const val LUDO = "com.ludo.star"; const val MIN = 60_000L
var failed = 0
fun ok(what: String, good: Boolean) { if (good) println("  ok   $what") else { failed++; println("  FAIL $what   screen: ${Sim.words().joinToString(" / ").take(300)}  top: ${Sim.top()}") } }
fun <T> same(what: String, want: T, got: T) = ok("$what${if (want == got) "" else ": wanted $want, got $got"}", want == got)
fun at(day: Int, h: Int, m: Int): Long = LocalDateTime.of(2027, 1, day, h, m).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
fun until(t: Long) { Sim.run(t - Sim.now) }

/** What only the memory of the app's process holds. */
fun forget() { for ((c, f, v) in listOf(Triple(GuardService::class.java, "current", null), Triple(Over::class.java, "current", null), Triple(Front::class.java, "came", 0L))) c.getDeclaredField(f).apply { isAccessible = true; set(null, v) }; Sim.window = null }

/** A new phone with Job Prep on it and some approved questions. */
fun phone(name: String, questions: Int = 80, day: Int = 5, h: Int = 15): App {
    Sim.dir = File(System.getProperty("run"), name).also { it.deleteRecursively(); it.mkdirs() }; Sim.prefs.clear(); Sim.stack.clear(); Sim.stack.add("launcher"); Sim.events.clear(); Sim.services.clear(); Sim.receivers.clear(); Sim.alarms.clear(); Sim.toasts.clear(); Sim.log.clear(); Sim.notices.clear(); Sim.suspended.clear(); Sim.restrictions.clear(); Sim.noUninstall.clear(); Sim.noStop.clear(); Sim.owner = false; Sim.lockApp = false; Sim.overlay = true; Sim.usage = true; Sim.screen = true; Sim.unlocked = true; Sim.audio = 0
    Sim.holdPages = false; Sim.holdHome = false; Sim.frozen = false; Sim.silent = false; Sim.slowPage = 0; Sim.slowNotes = 0; Sim.skew = 0; Sim.held = 0; forget()
    Sim.fresh(); Sim.now = at(day, h, 0)
    val a = App(); Sim.app = a; a.onCreate(); File(Sim.dir, "com.israk.jobprep/databases").mkdirs()
    val db = a.api.store.db; val subjects = Mix.BCS.keys.toList()
    db.together { repeat(questions) { i -> db.run("INSERT INTO question(kind, text, options, answer, status, subject, topic, checked, review, reviewed, created, explanation) VALUES('mcq', ?, ?, ?, 'VERIFIED', ?, 't', 1, 1, 0, 0, 'কারণ $i')", "প্রশ্ন নম্বর $i কোনটি?", listOf("ঠিক $i", "ভুল ক $i", "ভুল খ $i", "ভুল গ $i").packed(), 0, subjects[i % subjects.size]) } }
    return a
}
fun App.rule(json: String) = api.call("rule", Json.parseToJsonElement(json).jsonObject)
fun App.choose() { for ((p, n, g) in listOf(Triple(FB, "Facebook", false), Triple(IG, "Instagram", false), Triple(LUDO, "Ludo Star", true))) rule("""{"f":"app","p":"$p","n":"$n","g":$g,"on":true}""") }
fun gate() = Sim.window?.let { (it as Over).sheet is GateAsk } ?: (Sim.top() is GateActivity)
fun window() = Sim.window as Over?
/** Android ended the app's process: only what is written down and the alarms are left. */
fun gone() { GuardService.current?.let(Sim::kill); forget(); Sim.fresh(GuardService::class.java) }
fun kept(a: App, k: String) = Guard.state(a)[k].let { if (it is JsonObject) it["n"]!!.jsonPrimitive.content + " " + LocalDateTime.ofInstant(Instant.ofEpochMilli(it["at"]!!.jsonPrimitive.long), ZoneId.systemDefault()).toLocalTime().withNano(0) else null }
/** Reads for some seconds, then answers. */
fun answer(right: Boolean) { Sim.run(5000); if (!Sim.tap(if (right) "ঠিক" else "ভুল ক")) ok("an answer to tap", false); Sim.run(900) }
fun pay(): Int { var n = 0; while (gate() && n < 30) { answer(true); n++; Sim.run(300) }; Sim.run(1500); return n }

fun theGate() {
    println("\nThe gate"); val a = phone("gate"); a.choose(); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(1000)
    ok("the guard runs, with a notice: ${Sim.notices[6]}", GuardService.current != null && Sim.notices[6] == "3 questions for 15 minutes")
    Sim.open("com.whatsapp"); Sim.run(4000); same("other apps stay open", "com.whatsapp", Sim.top())
    Sim.open(FB); Sim.run(1500); ok("Facebook: the gate is there", gate() && Sim.sees("3 questions open it for 15 minutes.")); ok("with its name, a way back and an emergency", Sim.sees("Facebook") && Sim.sees("I do not need it now") && Sim.sees("Emergency: open for 5 minutes, 2 left today"))
    val q = Sim.words().first { it.startsWith("প্রশ্ন") }; Sim.tap("ঠিক"); Sim.run(200); ok("a tap at once is not taken", Sim.sees("too fast") && Sim.sees(q))
    answer(true); ok("right: the next question comes by itself", !Sim.sees(q)); val q2 = Sim.words().first { it.startsWith("প্রশ্ন") }
    answer(false); ok("wrong: the answer and why", Sim.sees("Not this one. It comes back at the end.") && Sim.sees("কারণ") && Sim.sees("Next")); Sim.run(30_000); ok("it waits for the person", Sim.sees(q2)); Sim.tap("Next"); Sim.run(100); ok("then another question", !Sim.sees(q2))
    answer(true); Sim.run(200); ok("the missed one is back", Sim.sees(q2)); answer(true); Sim.run(1500); same("paid: Facebook is open", FB, Sim.top()); ok("said so: ${Sim.toasts}", Sim.toasts.any { it.matches(Regex("Open until 3:1[56] pm")) }); same("the minutes are written down", 900, a.api.gate.look(FB).seconds!!.let { if (it in 895..900) 900 else it })
    Sim.toasts.clear(); Sim.run(13 * MIN); same("still open after 13 minutes", FB, Sim.top()); ok("the notice says until when: ${Sim.notices[6]}", Sim.notices[6]!!.matches(Regex("Open until 3:1[56] pm"))); Sim.run(1 * MIN + 30_000); ok("a word before the end: ${Sim.toasts}", Sim.toasts.size == 1 && Sim.toasts[0].endsWith("left")); Sim.run(50_000); ok("the time is over, and it costs four now", gate() && Sim.sees("Your time is over. 4 questions open it for 15 more minutes."))
    Sim.tap("I do not need it now"); Sim.run(500); same("back on the home screen", "launcher", Sim.top()); Sim.run(5000); same("nothing follows", "launcher", Sim.top())
    Sim.open(FB); Sim.run(1500); ok("again the gate", gate()); Sim.tap("Emergency"); Sim.run(1500); same("the emergency opens it", FB, Sim.top()); Sim.run(4 * MIN); same("for five minutes", FB, Sim.top()); Sim.run(80_000); ok("then the gate is back, one emergency left", gate() && Sim.sees("1 left today"))
    Sim.home(); Sim.run(2000); ok("leaving by the home button closes the gate", Sim.top() == "launcher" && Sim.stack.none { it is GateActivity })
    Sim.open(FB); Sim.run(1500); answer(true); answer(true); Sim.home(); Sim.run(60_000); Sim.open(FB); Sim.run(1500); same("answers count although the phone was put away: two more", 2, pay()); same("open", FB, Sim.top())
    // Bought time runs by the clock, also when the app is closed or the screen is dark.
    Sim.run(5 * MIN); Sim.home(); Sim.run(8 * MIN); Sim.toasts.clear(); Sim.open(IG); Sim.run(60_000); ok("one minute is left for Instagram, and it says so: ${Sim.toasts}", Sim.top() == IG && Sim.toasts.size == 1 && Sim.toasts[0].contains(Regex("until|left"))); Sim.home(); Sim.run(3 * MIN); same("the notice knows that it is over", "5 questions for 15 minutes", Sim.notices[6]); Sim.open(FB); Sim.run(1500); ok("closed before the end and opened again after it: questions", gate() && Sim.sees("5 questions open it for 15 minutes.") && !Sim.sees("Your time is over")); same("paid", 5, pay())
    Sim.run(2000); Sim.home(); Sim.run(10 * MIN); Sim.open(FB); Sim.run(2000); same("two seconds of Facebook, and back after ten minutes: still open", FB, Sim.top()); Sim.screenOff(); Sim.run(30 * MIN); Sim.screenOn(); Sim.run(1500); ok("half an hour in the pocket: it is over", gate())
    Sim.tap("I do not need"); Sim.run(400); Sim.audio = 2; Sim.open(IG); Sim.run(20_000); same("nobody is disturbed during a call", IG, Sim.top()); Sim.audio = 0; Sim.run(5000); ok("after the call the gate comes", gate())
    (Sim.top() as Activity).onBackPressed(); Sim.run(400); same("the back button leads home", "launcher", Sim.top())
    // The permission is taken away: the guard goes, nothing is closed by half.
    Sim.usage = false; Guard.refresh(a); Sim.run(500); ok("without the permission there is no guard", GuardService.current == null); Sim.usage = true; Guard.refresh(a); Sim.run(1500); Sim.open(FB); Sim.run(1500); ok("and with it the gate works again", gate())
    val report = a.api.call("report", JsonObject(emptyMap())).jsonObject["days"]!!.jsonArray.last().jsonObject; println("       today: $report"); same("three times paid", 4, report["bought"]!!.jsonPrimitive.int + 1)
    ok("no trouble: ${Sim.log}", Sim.log.isEmpty() && a.lastCrash() == null)
}

fun closed() {
    println("\nGames, night, milestones"); val a = phone("closed"); a.choose(); a.rule("""{"f":"games","v":true}"""); a.rule("""{"f":"night","v":true}"""); Guard.refresh(a); Sim.run(500)
    Sim.open(LUDO); Sim.run(1500); ok("the game is closed until the sheet is full", gate() && Sim.sees("Games open when today’s sheet is full.")); Sim.tap("Study now"); Sim.run(500); same("Study now leads to the sheet", listOf("Job Prep opens at today"), Sim.log); Sim.log.clear()
    Sim.open(FB); Sim.run(3000); same("Facebook has no rule now", FB, Sim.top()); until(at(5, 22, 59)); same("still open before eleven", FB, Sim.top()); until(at(5, 23, 0) + 30_000); ok("at eleven it closes by itself", gate() && Sim.sees("Good night. It opens again at 6:00 am.")); Sim.tap("Close"); Sim.run(500); same("home", "launcher", Sim.top())
    until(at(6, 6, 1)); Sim.open(FB); Sim.run(3000); same("in the morning it is open", FB, Sim.top()); Sim.home()
    a.rule("""{"f":"mile","v":{"kind":"right","n":3,"turn":"daily","closes":"all","gives":"free"}}"""); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(500); Sim.open(IG); Sim.run(1500); ok("closed until the milestone", gate() && Sim.sees("It opens when your milestone is reached. 3 right answers: 0 of 3 done.")); Sim.tap("Study now"); Sim.run(500); same("to the questions", "Job Prep opens at learn/today", Sim.log.last())
    a.api.study.session("today").take(3).forEach { a.api.answer("answer", """{"id":${it.question.id},"chosen":0,"ms":4000}""") }; Nudger.refresh(a); Sim.run(800); ok("half an hour is free: ${Sim.notices[6]}", Sim.notices[6] == "30 free minutes for you"); Sim.run(20 * MIN); Sim.open(IG); Sim.run(5000); same("Instagram opens", IG, Sim.top())
    Sim.run(29 * MIN); same("for half an hour", IG, Sim.top()); Sim.run(90_000); ok("then questions", gate() && Sim.sees("open it for"))
}

fun alarm() {
    println("\nThe study alarm"); val a = phone("alarm", h = 22); a.rule("""{"f":"alarm","v":true}"""); a.rule("""{"f":"fact","v":true}"""); Guard.refresh(a); Sim.run(500)
    ok("no mistake yet, so no notice", Sim.notices[5] == null); val s = a.api.study.session("today").first(); a.api.answer("answer", """{"id":${s.question.id},"chosen":1,"ms":4000}"""); Sim.screenOff(); Sim.run(500); ok("on the lock screen: ${Sim.notices[5]}", Sim.notices[5]!!.contains(s.question.text) && Sim.notices[5]!!.contains("✓ ঠিক"))
    until(at(6, 5, 59)); ok("quiet before six", android.media.MediaPlayer.now == null && Sim.top() == "launcher"); until(at(6, 6, 0) + 2000); ok("at six it rings, over the lock screen", android.media.MediaPlayer.now != null && Sim.top() is AlarmActivity && Sim.sees("3 right answers stop the alarm.") && Sim.sees("6:00 AM"))
    ok("the notice opens it by itself, too: ${Sim.notices[7]}", Sim.notices[7]!!.endsWith("opens by itself")); val v = android.media.MediaPlayer.volume; Sim.run(15_000); ok("it grows louder: $v to ${android.media.MediaPlayer.volume}", android.media.MediaPlayer.volume > v); (Sim.top() as Activity).onBackPressed(); Sim.run(300); ok("the back button does not help", Sim.top() is AlarmActivity)
    answer(true); ok("quiet while somebody reads: ${android.media.MediaPlayer.volume}", android.media.MediaPlayer.volume < .1f); Sim.tap("Five more minutes (2 left)"); Sim.run(1000); ok("five more minutes", android.media.MediaPlayer.now == null && Sim.top() !is AlarmActivity); Sim.run(5 * MIN); ok("it rings again", android.media.MediaPlayer.now != null && Sim.top() is AlarmActivity && Sim.sees("(1 left)"))
    answer(true); answer(false); Sim.tap("Next"); Sim.run(100); answer(true); answer(true); Sim.run(500); ok("off after three right answers", android.media.MediaPlayer.now == null && Sim.sees("Good. The alarm is off.")); Sim.tap("Go on with today"); Sim.run(500); same("on to the sheet", "Job Prep opens at learn/today", Sim.log.last())
    until(at(6, 7, 0)); Sim.home(); until(at(7, 6, 0) + 2000); ok("the next morning it rings again, with both pauses", android.media.MediaPlayer.now != null && Sim.sees("(2 left)")); Sim.run(9 * MIN); ok("nobody came: it stops, and the page closes", android.media.MediaPlayer.now == null && Sim.top() !is AlarmActivity); Sim.run(5 * MIN); ok("and tries again", android.media.MediaPlayer.now != null); Sim.run(30 * MIN); ok("but not for ever", android.media.MediaPlayer.now == null); until(at(7, 9, 0)); ok("quiet", android.media.MediaPlayer.now == null)
    val b = phone("plain", questions = 0, h = 5); b.rule("""{"f":"alarm","v":true}"""); Guard.refresh(b); until(at(5, 6, 0) + 2000); ok("without questions it is an ordinary alarm", android.media.MediaPlayer.now != null && Sim.sees("Stop")); Sim.tap("Stop"); Sim.run(500); ok("that stops", android.media.MediaPlayer.now == null)
    Sim.audio = 2; StudyAlarm.soon(b, 8000); Sim.run(9000); ok("no alarm during a call", android.media.MediaPlayer.now == null); Sim.audio = 0; Sim.run(5 * MIN); ok("but after it", android.media.MediaPlayer.now != null); Sim.tap("Stop"); Sim.run(500)
    StudyAlarm.soon(b, 8000); Sim.run(9000); ok("Try it now", android.media.MediaPlayer.now != null); Sim.tap("Stop"); Sim.run(500)
    val c = phone("again", h = 9); StudyAlarm.soon(c, 1000); Sim.run(3000); repeat(3) { answer(true) }; Sim.run(500); ok("off, and the page is still there", Sim.sees("The alarm is off")); StudyAlarm.soon(c, 1000); Sim.run(3000); ok("it rings again and asks again", android.media.MediaPlayer.now != null && Sim.sees("3 right answers stop the alarm.")); repeat(3) { answer(true) }; ok("off again", android.media.MediaPlayer.now == null)
}

fun popups() {
    println("\nStrict pop-ups"); val a = phone("pop", h = 10); a.api.study.session("today").take(3).forEach { a.api.study.answer(it.question.id, 0, null, 4000, "session") }; Sim.now = at(6, 10, 0); a.api.store.set("pop.on", "1"); a.rule("""{"f":"strict","v":true}"""); ok("yesterday’s goal was missed: ${a.api.study.popupsLeft()} owed", a.api.study.popupsLeft() > 5); Nudger.refresh(a); Sim.run(500); ok("the guard waits with it", GuardService.current != null)
    Sim.open("com.android.chrome"); Sim.run(62 * MIN); ok("a question pops up within the hour", Sim.top() is PopActivity); val left = a.api.study.popupsLeft(); Sim.tap("In a minute"); Sim.run(2000); same("closed", "com.android.chrome", Sim.top()); Sim.run(65_000); ok("and back after a minute", Sim.top() is PopActivity); Sim.home(); Sim.run(65_000); ok("also after the home button", Sim.top() is PopActivity)
    Sim.run(5000); Sim.tap("ঠিক"); Sim.run(500); same("answered", left - 1, a.api.study.popupsLeft()); Sim.tap("Done"); Sim.run(2 * MIN); ok("then it is quiet for a while", Sim.top() !is PopActivity)
}

fun strong() {
    println("\nThe strong lock"); val a = phone("strong"); val fall = Thread.getDefaultUncaughtExceptionHandler(); a.choose(); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(500); ok("no lock app: nothing is locked", !Strong.state(a).there && !a.api.gate.locked)
    val lock = object : Context() { init { pack = "com.israk.jobprep.lock" } }; Sim.lock = lock; Sim.lockApp = true; Sim.answers = com.israk.jobprep.lock.Answers().also { it.context = lock; it.onCreate() }
    Strong.state(a).let { ok("installed, but not accepted yet", it.there && !it.owner && !it.on) }; Strong.ask(a, "start", 7).let { ok("it cannot start like this", !it.on) }
    Sim.owner = true; AdminReceiver().onEnabled(lock, Intent()); Sim.bind(KeepService::class.java, lock); Sim.run(500); println("       said to Android: ${Sim.policy}"); ok("ready, but off", Strong.state(a).let { it.owner && !it.on && !it.tried }); ok("nothing is blocked yet", Sim.noUninstall.isEmpty() && Sim.restrictions.isEmpty())
    val t0 = Sim.now; Strong.ask(a, "start", 7).let { ok("the first lock is one day", it.on && it.end == t0 + 24 * 60 * MIN) }; same("no uninstalling", setOf("com.israk.jobprep", "com.israk.jobprep.lock"), Sim.noUninstall.toSet()); same("no stopping", Sim.noUninstall.toSet(), Sim.noStop.toSet()); same("the clock and second users", setOf("no_config_date_time", "no_add_user", "no_add_clone_profile"), Sim.restrictions.toSet())
    Guard.refresh(a); ok("Job Prep knows it", a.api.gate.locked); ok("easier waits a day", a.rule("""{"f":"minutes","v":30}""") != JsonNull); a.rule("""{"f":"ask","v":4}"""); Sim.run(500); Sim.open(FB); Sim.run(1500); ok("harder is at work at once", gate() && Sim.sees("4 questions")); Sim.tap("I do not"); Sim.run(10 * MIN); ok("all is well, nothing is closed by the lock", Sim.suspended.isEmpty())
    // The person takes the permission away.
    Sim.usage = false; Sim.run(4 * MIN + 30_000); same("without the permission the lock closes the apps itself", setOf(FB, IG, LUDO), Sim.suspended.toSet()); Sim.open(FB); same("they do not open", "closed by the lock: $FB", Sim.log.last()); Sim.usage = true; Sim.run(150_000); ok("with it they open again", Sim.suspended.isEmpty())
    // The phone stops Job Prep.
    gone(); Sim.run(3 * MIN); ok("the lock starts the guard again", GuardService.current != null && Sim.suspended.isEmpty()); Sim.open(FB); Sim.run(1500); ok("and the gate works", gate()); Sim.home(); Sim.run(500)
    Sim.screenOff(); Sim.run(60 * MIN); Sim.screenOn(); Sim.run(60_000); ok("after an hour in the pocket nothing is closed", Sim.suspended.isEmpty())
    // Job Prep falls down three times.
    repeat(3) { fall.uncaughtException(Thread.currentThread(), RuntimeException("a mistake")) }; ok("after three mistakes everything is open", a.excused); Sim.usage = false; Sim.run(10 * MIN); Sim.open(FB); Sim.run(3000); same("Facebook opens", FB, Sim.top()); ok("and the lock closes nothing", Sim.suspended.isEmpty()); Sim.usage = true; Sim.home()
    a.settings.edit().remove("open.until").remove("falls").apply(); same("the exam room", true, Strong.room(a)); ok("only Job Prep and calls: ${Sim.room}", "com.israk.jobprep" in Sim.room && "com.google.android.dialer" in Sim.room)
    Strong.ask(a, "exit", 0).let { ok("switched off: it ends with the first day anyway", it.on && it.end == t0 + 24 * 60 * MIN) }; Strong.ask(a, "stay", 0); until(t0 + 24 * 60 * MIN - 60_000); ok("still locked", Strong.state(a).on); Sim.run(2 * MIN); ok("after 24 hours everything is free", !Strong.state(a).on && Sim.noUninstall.isEmpty() && Sim.noStop.isEmpty() && Sim.restrictions.isEmpty() && Sim.suspended.isEmpty() && Sim.room.isEmpty()); Guard.refresh(a); ok("and Job Prep knows it", !a.api.gate.locked); same("the easier rule is in place now", 30, a.api.gate.rules().minutes)
    ok("longer locks are offered now", Strong.state(a).tried); val t1 = Sim.now; Strong.ask(a, "start", 7).let { ok("a week", it.end == t1 + 7 * 24 * 60 * MIN) }; Sim.usage = false; Sim.screenOff(); Sim.run(1000); Sim.screenOn(); Sim.run(5 * MIN); ok("closed again without the permission", Sim.suspended.size == 3)
    Strong.ask(a, "exit", 0); until(t1 + 24 * 60 * MIN - 5 * MIN); ok("a day to wait", Strong.state(a).on); Sim.run(15 * MIN); ok("then free, although Job Prep has no permission", !Strong.state(a).on && Sim.suspended.isEmpty() && Sim.noUninstall.isEmpty())
    Strong.ask(a, "start", 30); Sim.run(1000); ok("a month", Sim.noUninstall.size == 2); FreeReceiver().onReceive(lock, Intent()); ok("the way out with the PC: ${Sim.log.last()}", !Sim.owner && Sim.noUninstall.isEmpty() && Sim.suspended.isEmpty() && Sim.restrictions.isEmpty() && Sim.log.last() == "result free")
    Sim.lockApp = false; Guard.refresh(a); ok("without the lock app the rules are free", !a.api.gate.locked); ok("nothing went wrong: ${Sim.log.filter { "failed" in it }}", Sim.log.none { "failed" in it })
}

fun restart() {
    println("\nAfter a restart of the phone"); val a = phone("restart"); a.choose(); a.rule("""{"f":"gate","v":true}"""); NudgeReceiver().onReceive(a, Intent("android.intent.action.BOOT_COMPLETED")); Sim.run(1000); ok("the guard comes back", GuardService.current != null); Sim.open(FB); Sim.run(1500); ok("and the gate", gate()); val g = Sim.top() as GateActivity; Sim.screenOff(); Sim.run(1000); Sim.screenOn(); Sim.run(2000); ok("the gate after the screen was dark", gate() && Sim.top() !== g)
    a.rule("""{"f":"gate","v":false}"""); Guard.refresh(a); Sim.run(500); ok("the last rule is off: the guard goes", GuardService.current == null); val s = Sim.toasts.size; Sim.home(); Sim.open(FB); Sim.run(5000); same("Facebook is free", FB, Sim.top())
    val b = phone("none", questions = 0); b.choose(); b.rule("""{"f":"gate","v":true}"""); Guard.refresh(b); Sim.run(500); Sim.open(FB); Sim.run(4000); same("without questions nothing is closed", FB, Sim.top())
}

fun apps() {
    println("\nThe list of apps and the lock's own page"); val a = phone("apps", h = 9); a.choose(); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(500); Sim.home(); Sim.run(1000); Sim.open("com.photo.editor"); Sim.run(125 * MIN); Sim.home(); Sim.run(1000)
    val l = Apps.list(a).map { it.jsonObject }.map { it["n"]!!.jsonPrimitive.content to it["g"]!!.jsonPrimitive.boolean }; println("       $l"); same("nothing that must stay open is offered, the most used comes first", listOf("Beauty Camera Photo Editor" to false, "Facebook" to false, "Instagram" to false, "Ludo Star" to true), l)
    Sim.open(FB); Sim.run(1500); pay(); Sim.run(10 * MIN); Sim.home(); Sim.run(1000); val w = Apps.week(a, setOf(FB, IG))!!; println("       $w"); ok("ten minutes of Facebook today", w.values.last().jsonObject[FB]!!.jsonPrimitive.int in 595..640)
    val lock = object : Context() { init { pack = "com.israk.jobprep.lock" } }; Sim.lock = lock; Sim.lockApp = true; Sim.answers = com.israk.jobprep.lock.Answers().also { it.context = lock; it.onCreate() }
    Sim.start(lock, Intent(lock, com.israk.jobprep.lock.MainActivity::class.java)); Sim.run(200); ok("not set up", Sim.sees("not set up on this phone")); Sim.home(); Sim.run(200); Sim.owner = true; Sim.bind(KeepService::class.java, lock); Sim.run(200); Sim.start(lock, Intent(lock, com.israk.jobprep.lock.MainActivity::class.java)); Sim.run(200); ok("off", Sim.sees("The strong lock is off.")); Sim.home(); Sim.run(200)
    Strong.ask(a, "start", 1); Sim.start(lock, Intent(lock, com.israk.jobprep.lock.MainActivity::class.java)); Sim.run(200); ok("on: ${Sim.words()[1]}", Sim.sees("On until") && Sim.sees("Switch off (24 hours to wait)")); Sim.home(); Sim.run(200); Strong.ask(a, "exit", 1); Sim.start(lock, Intent(lock, com.israk.jobprep.lock.MainActivity::class.java)); Sim.run(200); ok("leaving: ${Sim.words()[1]}", Sim.sees("It ends") && Sim.sees("Stay locked")); Sim.tap("Stay locked"); ok("stays", Sim.sees("On until"))
}

/** Some phones hold back every page from the background, without a word. */
fun held() {
    println("\nA phone that holds pages back"); val a = phone("held"); Sim.holdPages = true; a.choose(); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(1000)
    Sim.open(FB); Sim.run(1300); ok("the page does not come", !gate() && Sim.held == 1); Sim.run(1500); ok("so a window with the same questions", gate() && window() != null && Sim.top() == FB && Sim.sees("3 questions open it for 15 minutes.") && Sim.sees("Emergency")); ok("the app behind it is silent", Sim.silent)
    answer(true); answer(false); Sim.tap("Next"); Sim.run(100); answer(true); answer(true); Sim.run(600); ok("paid: the window is gone, ${Sim.toasts}", window() == null && !Sim.silent && Sim.toasts.any { it.startsWith("Open until 3:1") }); Sim.run(5000); ok("and stays away", window() == null && Sim.top() == FB); same("the last time is known", "Facebook 15:00:02", kept(a, "last"))
    Sim.run(15 * MIN); ok("the time is over: now the window comes without waiting", gate() && Sim.sees("Your time is over. 4 questions open it for 15 more minutes.") && Sim.held == 1)
    Sim.home(); Sim.run(500); ok("the home button takes it away", window() == null); Sim.open(FB); Sim.run(1000); ok("and it is back with Facebook", gate()); Sim.tap("I do not need it now"); Sim.run(600); ok("I do not need it now: home, without a window", Sim.top() == "launcher" && window() == null); Sim.run(5000); ok("nothing follows", window() == null)
    Sim.open(FB); Sim.run(1000); Sim.back(); Sim.run(600); ok("the back button leads home, too", Sim.top() == "launcher" && window() == null)
    Sim.open(FB); Sim.run(1000); Sim.audio = 1; Sim.run(500); ok("the phone rings: the window goes at once", window() == null); Sim.run(20_000); ok("and does not come back while it rings", window() == null); Sim.audio = 0; Sim.run(4000); ok("but after the call", gate())
    Sim.screenOff(); Sim.run(100); ok("the screen goes dark: no window", window() == null); Sim.run(5 * MIN); Sim.screenOn(); Sim.run(1000); ok("with the screen it is back", gate()); Sim.tap("Emergency"); Sim.run(900); ok("the emergency opens it", window() == null && a.api.gate.look(FB).open); Sim.run(4 * MIN); ok("for five minutes", window() == null); Sim.run(70_000); ok("then the window", gate())
    Sim.open(IG); Sim.run(1200); ok("another chosen app: its own questions", gate() && Sim.sees("Instagram")); Sim.open("com.whatsapp"); Sim.run(900); ok("a free app: no window", window() == null)
    a.rule("""{"f":"games","v":true}"""); Guard.refresh(a); Sim.open(LUDO); Sim.run(1200); ok("a closed game", gate() && Sim.sees("Games open when today’s sheet is full.")); Sim.tap("Study now"); Sim.run(600); ok("Study now leads into Job Prep, without a window", Sim.log.last() == "Job Prep opens at today" && window() == null)
    // Not even the home screen comes from the background.
    Sim.holdHome = true; Sim.open(FB); Sim.run(1200); Sim.tap("I do not need it now"); Sim.run(1500); ok("the window stays as long as Facebook is there", gate() && Sim.top() == FB); Sim.run(800); ok("and says what to do", Sim.sees("Now go to your home screen.")); Sim.home(); Sim.run(500); ok("then it goes", window() == null)
    // Neither the page nor a window.
    Sim.holdHome = false; Sim.overlay = true; a.settings.edit().remove("front.held").apply(); Sim.open(FB); Sim.run(100); Sim.overlay = false; Sim.run(30_000); same("nothing comes: the Rules page will tell it", "Facebook", kept(a, "stuck")?.substringBefore(' ')); Guard.settled(a, true); same("until it is settled", null, kept(a, "stuck")); Sim.overlay = true
    // The guard is gone, and nobody would take the window away.
    Sim.home(); Sim.run(1000); Sim.open(FB); Sim.run(3000); ok("the window is there", gate()); val g = GuardService.current!!; Sim.fresh(GuardService::class.java); Sim.run(7000); ok("without a guard that looks it goes by itself", window() == null); Sim.kill(g); GuardService::class.java.getDeclaredField("current").apply { isAccessible = true; set(null, null) }; Guard.refresh(a); Sim.run(2000)
    // The rule is switched off while the window is there.
    Sim.home(); Sim.run(1000); Sim.open(FB); Sim.run(3000); ok("again", gate()); a.rule("""{"f":"games","v":false}"""); a.rule("""{"f":"gate","v":false}"""); Guard.refresh(a); Sim.run(500); ok("no rule, no window, no guard", window() == null && GuardService.current == null)
    ok("no trouble: ${Sim.log.filter { !it.startsWith("Job Prep opens") }}", a.lastCrash() == null); println(a.diary.last(200).lines().filter { "Facebook" in it }.take(9).joinToString("\n") { "       $it" })

    println("\nA page that is only slow"); val b = phone("slow"); Sim.slowPage = 2200; b.choose(); b.rule("""{"f":"gate","v":true}"""); Guard.refresh(b); Sim.run(1000); Sim.open(FB); Sim.run(2300); ok("first the window", window() != null && gate()); val q = Sim.words().first { it.startsWith("প্রশ্ন") }; Sim.run(1500); ok("then the page takes its place, with the same question", window() == null && Sim.top() is GateActivity && Sim.sees(q)); ok("and the phone counts as a good one", !Front.held(b)); same("three answers", 3, pay()); same("open", FB, Sim.top())
}

/** The phone freezes or stops the app, or tells late which app was opened. */
fun frozen() {
    println("\nA phone that freezes the app"); val a = phone("frozen"); a.choose(); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(200_000); same("nothing to tell", null, kept(a, "late"))
    Sim.open(FB); Sim.run(1500); ok("it works", gate()); Sim.home(); Sim.run(70_000); Sim.frozen = true; Sim.open(FB); Sim.run(60_000); ok("frozen: nothing can come", !gate()); Sim.frozen = false; Sim.run(1500); ok("let go: now it comes", gate()); same("and it is known", "Facebook 15:04:31", kept(a, "late")); Guard.settled(a, true); same("the person has changed the phone’s settings", null, kept(a, "late")); ok("that is kept", Guard.state(a)["kept"]!!.jsonPrimitive.boolean)
    Sim.home(); Sim.run(2 * MIN); Sim.screenOff(); Sim.run(60 * MIN); Sim.screenOn(); Sim.run(30_000); Sim.open(FB); Sim.run(1500); ok("after an hour in the pocket all is well", gate() && kept(a, "late") == null); Sim.home(); Sim.run(70_000)
    Guard.refresh(a); gone(); Sim.run(60_000); Sim.open(IG); Sim.run(3 * MIN); ok("the app was ended: no questions", !gate()); Sim.run(8 * MIN); ok("its alarm starts it again", GuardService.current != null && gate() && Sim.sees("Instagram")); same("what was missed is known", "Instagram", kept(a, "late")?.substringBefore(' ')); ok("and the advice is back", !Guard.state(a)["kept"]!!.jsonPrimitive.boolean); Guard.settled(a, true)
    Sim.home(); Sim.run(1000); Sim.open(FB); Sim.run(1500); pay(); Sim.run(1000); same("open", FB, Sim.top()); Sim.run(2 * MIN); gone(); Guard.refresh(a); Sim.run(1500); ok("ended and started again while Facebook was open: nothing was missed", kept(a, "late") == null && a.api.gate.look(FB).open); Sim.run(14 * MIN); ok("and its time runs on", gate())
    // Closed in the list of recent apps, and the phone ends everything with it.
    Sim.home(); Sim.run(1000); GuardService.current!!.onTaskRemoved(null); gone(); Sim.run(4000); ok("closed in the list of recent apps: back at once", GuardService.current != null); Sim.open(FB); Sim.run(1500); ok("and the questions come", gate() && kept(a, "late") == null)
    a.rule("""{"f":"gate","v":false}"""); Guard.refresh(a); Sim.run(500); Sim.home(); Sim.run(500); Sim.open(FB); Sim.run(30 * MIN); Sim.home(); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(1000); same("without a rule nothing is missed", null, kept(a, "late"))
    for ((late, off) in listOf(4000L to 0L, 900L to -1900L, 2500L to -1900L, 900L to 1900L)) { val b = phone("notes$late$off"); Sim.slowNotes = late; Sim.skew = off; b.choose(); b.rule("""{"f":"gate","v":true}"""); Guard.refresh(b); Sim.run(200_000); Sim.open(FB); Sim.run(late + 2500); ok("told $late ms late, by a clock that is $off ms off", gate()); same("paid", 3, pay()); Sim.run(8000); ok("and it stays open", !gate() && Sim.top() == FB); same("nothing counts as missed", null, kept(b, "late")) }
    println("\nNothing to ask"); val c = phone("empty", questions = 0); c.choose(); c.rule("""{"f":"gate","v":true}"""); Guard.refresh(c); Sim.run(500); same("the notice says it", "No approved question yet, so your apps are open", Sim.notices[6]); ok("the Rules page, too", c.api.call("rules", JsonObject(emptyMap())).jsonObject["empty"]!!.jsonPrimitive.boolean); Sim.open(FB); Sim.run(2000); ok("and the report: ${c.diary.last(1)}", c.diary.last(1).endsWith("Facebook: open, no question to ask"))
}

/** Pop-ups and the alarm on a phone that holds pages back. */
fun windows() {
    println("\nPop-ups and the alarm as windows"); val a = phone("popwin", h = 10); Sim.holdPages = true; a.api.study.session("today").take(3).forEach { a.api.study.answer(it.question.id, 0, null, 4000, "session") }; Sim.now = at(6, 10, 0); a.api.store.set("pop.on", "1"); a.rule("""{"f":"strict","v":true}"""); Nudger.refresh(a); Sim.run(500)
    fun pop() = window()?.sheet is PopAsk
    Sim.open("com.android.chrome"); Sim.run(62 * MIN); ok("a question pops up within the hour, as a window", pop()); val left = a.api.study.popupsLeft(); Sim.tap("In a minute"); Sim.run(2000); ok("closed", window() == null); Sim.run(65_000); ok("and back after a minute", pop()); Sim.audio = 1; Sim.run(600); ok("a call comes first", window() == null); Sim.run(65_000); ok("no pop-up while somebody speaks", window() == null); Sim.audio = 0; Sim.run(62 * MIN); ok("later again", pop())
    Sim.screenOff(); Sim.run(500); ok("the screen goes dark: gone", window() == null); Sim.screenOn(); Sim.run(65_000); ok("and back", pop()); Sim.run(5000); Sim.tap("ঠিক"); Sim.run(500); same("answered", left - 1, a.api.study.popupsLeft()); Sim.tap("Done"); Sim.run(2 * MIN); ok("then it is quiet for a while", window() == null)
    val b = phone("alarmwin", h = 9); Sim.holdPages = true; StudyAlarm.soon(b, 8000); Sim.run(11_000); ok("Try it now: the alarm as a window", android.media.MediaPlayer.now != null && window()?.sheet is AlarmAsk && Sim.sees("3 right answers stop the alarm.") && window()!!.sheet.view.lit); Sim.back(); Sim.run(300); ok("the back button does not help", window()?.sheet is AlarmAsk); Sim.home(); Sim.open("com.whatsapp"); Sim.run(2000); ok("another app does not, either", window()?.sheet is AlarmAsk)
    repeat(3) { answer(true) }; ok("off after three right answers", android.media.MediaPlayer.now == null && Sim.sees("The alarm is off")); Sim.tap("Go on with today"); Sim.run(2500); ok("on to the sheet, without a window", Sim.log.last() == "Job Prep opens at learn/today" && window() == null)
    StudyAlarm.soon(b, 1000); Sim.run(3500); ok("it rings again, at once as a window", window()?.sheet is AlarmAsk); Sim.audio = 1; Sim.run(3000); ok("a call silences it", android.media.MediaPlayer.now == null && window() == null); Sim.audio = 0; Sim.run(5 * MIN); ok("after the call it rings again", android.media.MediaPlayer.now != null && window()?.sheet is AlarmAsk); repeat(3) { answer(true) }; Sim.tap("Close"); Sim.run(300); ok("off", window() == null && android.media.MediaPlayer.now == null)
    b.rule("""{"f":"alarm","v":true}"""); Guard.refresh(b); Sim.screenOff(); until(at(6, 6, 0) + 2500); ok("over the lock screen Android itself opens the page", Sim.top() is AlarmActivity && window() == null && Front.held(b)); Sim.screenOn(); repeat(3) { answer(true) }; ok("off", android.media.MediaPlayer.now == null); ok("no trouble", a.lastCrash() == null && b.lastCrash() == null)
}

/** Pictures of the pages, by day and by night. */
fun looks() {
    println("\nPictures")
    val real = listOf(Triple("মুজিবনগর সরকার কবে শপথ গ্রহণ করে?", listOf("১৭ এপ্রিল ১৯৭১", "১০ এপ্রিল ১৯৭১", "২৬ মার্চ ১৯৭১", "১৬ ডিসেম্বর ১৯৭১"), "১০ এপ্রিল সরকার গঠিত হয় এবং ১৭ এপ্রিল মেহেরপুরের বৈদ্যনাথতলায় শপথ নেয়।"), Triple("‘Break the ice’ means —", listOf("to start a conversation", "to break a glass", "to feel very cold", "to end a friendship"), "It means to do or say something that makes people feel relaxed at a first meeting."), Triple("কোনটি শুদ্ধ বানান?", listOf("মুমূর্ষু", "মুমুর্ষু", "মূমুর্ষু", "মুমূর্ষূ"), "‘মুমূর্ষু’ শব্দে প্রথমে হ্রস্ব উ-কার, পরে দীর্ঘ ঊ-কার।"))
    fun set(night: Boolean): App { val a = phone("look$night", questions = 0, h = 20); Sim.night = night; real.forEach { (q, o, why) -> a.api.store.db.run("INSERT INTO question(kind, text, options, answer, status, subject, topic, checked, review, reviewed, created, explanation) VALUES('mcq', ?, ?, 0, 'VERIFIED', 'bangla', 't', 1, 1, 0, 0, ?)", q, o.packed(), why) }; a.choose(); a.rule("""{"f":"gate","v":true}"""); Guard.refresh(a); Sim.run(500); return a }
    for (n in listOf(false, true)) {
        val t = if (n) "dark" else "light"; val a = set(n); Sim.open(FB); Sim.run(1500); sim.Look.save("gate_$t"); Sim.run(5000); val w = real.first { q -> Sim.sees(q.first) }; Sim.tap(w.second[2]); Sim.run(500); sim.Look.save("wrong_$t"); Sim.home(); a.round = null; Sim.run(100)
        a.rule("""{"f":"games","v":true}"""); Guard.refresh(a); Sim.run(500); Sim.open(LUDO); Sim.run(1500); sim.Look.save("closed_$t"); Sim.home(); Sim.run(200); a.rule("""{"f":"alarm","v":true}"""); Guard.refresh(a); until(at(6, 6, 0) + 3000); sim.Look.save("alarm_$t")
        repeat(3) { if (Sim.top() is AlarmActivity) { Sim.run(5000); val q = real.first { q -> Sim.sees(q.first) }; Sim.tap(q.second[0]); Sim.run(900) } }; sim.Look.save("off_$t"); Sim.home(); Sim.run(200)
        val lock = object : Context() { init { pack = "com.israk.jobprep.lock" } }; Sim.lock = lock; Sim.lockApp = true; Sim.answers = com.israk.jobprep.lock.Answers().also { it.context = lock; it.onCreate() }; Sim.owner = true; Strong.ask(a, "start", 1); Sim.start(lock, Intent(lock, com.israk.jobprep.lock.MainActivity::class.java)); Sim.run(200); sim.Look.save("lock_$t"); Sim.home()
    }
    Sim.night = false; ok("saved", true)
}

fun main() {
    val began = System.nanoTime()
    val only = System.getProperty("only").orEmpty().split(",").filter { it.isNotEmpty() }
    for (f in listOf(::theGate, ::closed, ::alarm, ::popups, ::strong, ::restart, ::apps, ::held, ::frozen, ::windows, ::looks)) if (only.isEmpty() || f.name in only) try { f() } catch (e: Throwable) { failed++; println("  FAIL ${e}"); e.printStackTrace(System.out) }
    println("\n${if (failed == 0) "ALL GOOD" else "$failed FAILED"}, ${(System.nanoTime() - began) / 1_000_000_000} s"); exitProcess(if (failed == 0) 0 else 1)
}
