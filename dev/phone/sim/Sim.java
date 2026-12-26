package sim;
import android.app.*; import android.content.*; import android.os.*; import java.util.*; import java.io.File;
/** The pretend phone: one clock, one screen, some apps, and what the person does. Everything with a screen happens in run(). */
public final class Sim {
    public static long now = 1_798_790_400_000L, boot = now - 500_000; static long seq;
    static final class Job { final long at, n; final Object who; final Runnable what; Job(long a, Object w, Runnable r) { at = a; n = seq++; who = w; what = r; } }
    static final PriorityQueue<Job> jobs = new PriorityQueue<>((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Long.compare(a.n, b.n));
    public static synchronized void post(Object who, Runnable r, long delay) { jobs.add(new Job(now + Math.max(0, delay), who, r)); }
    public static synchronized void drop(Object who, Runnable r) { jobs.removeIf(j -> j.who == who && (r == null || j.what == r)); }
    static synchronized Job next(long end) { Job j = jobs.peek(); if (j == null || j.at > end) return null; jobs.poll(); return j; }
    /** True while a thread of the app is at work. A pool thread that waits for its next task is idle. */
    static boolean busy() {
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            String n = e.getKey().getName(); if (!n.startsWith("pool-") && !n.startsWith("Thread-") || e.getValue().length == 0) continue;
            boolean waits = false; for (StackTraceElement s : e.getValue()) waits |= s.getMethodName().equals("getTask");
            if (!waits || e.getKey().getState() == Thread.State.RUNNABLE) return true;
        }
        return false;
    }
    static void settle() { try { for (int i = 0; i < 4000; i++) { if (!busy()) { Thread.sleep(1); if (!busy()) return; } Thread.sleep(1); } throw new IllegalStateException("a thread never ends"); } catch (InterruptedException e) { throw new RuntimeException(e); } }
    /** Lets the phone live for some milliseconds. After every step that shows something, the app's threads may finish first. */
    public static void run(long ms) {
        long end = now + ms; settle();
        // A frozen app does nothing, and does it all when it is let go.
        if (!frozen) for (Job j; (j = next(end)) != null; ) { now = Math.max(now, j.at); Object was = top(); j.what.run(); if (!quick(j.what) || top() != was) settle(); }
        now = end;
    }
    static boolean quick(Runnable r) { return r.getClass().getName().contains("GuardService$look"); }

    /** Forgets everything that was planned, or everything that belonged to the process that ended. [keep]: this service lives on. */
    public static synchronized void fresh() { jobs.clear(); }
    public static synchronized void fresh(Class<?> keep) { jobs.removeIf(j -> j.what.getClass().getName().contains("jobprep.Guard")); }

    // ---- what is allowed, and what the phone is like ----
    public static boolean night, overlay = true, usage = true, screen = true, unlocked = true, lockApp = false; public static int audio = 0; public static File dir; public static int alarmVolume = 5;
    /** How a phone can stand in the way: it holds back pages from the background, or even the way to the home screen; it freezes the app; a page comes late; Android notes an opened app late, or with a clock that is some time off. */
    public static boolean holdPages, holdHome, frozen, silent; public static long slowPage, slowNotes, skew;
    /** The window over other apps. */
    public static android.view.View window;
    public static final Map<String, Map<String, Object>> prefs = new HashMap<>();
    public static final List<String> log = new ArrayList<>(), toasts = new ArrayList<>(); public static final TreeMap<Integer, String> notices = new TreeMap<>();
    public static final Set<String> suspended = new TreeSet<>(), restrictions = new TreeSet<>(), noUninstall = new TreeSet<>(), noStop = new TreeSet<>(), room = new TreeSet<>(); public static boolean owner; public static final List<String> policy = new ArrayList<>();
    public static Application app; public static Context lock; public static Object answers;

    // ---- the screen ----
    /** Bottom to top: names of other apps, or activities of our apps. */
    public static final List<Object> stack = new ArrayList<>(Arrays.asList((Object) "launcher"));
    public static final List<Object[]> events = new ArrayList<>();
    static String name(Object o) { return o instanceof Activity ? ((Activity) o).getPackageName() : (String) o; }
    public static Object top() { return stack.get(stack.size() - 1); }
    static void event(int type, String p) { events.add(new Object[]{now + skew, type, p, now + slowNotes}); }
    static void pause() { Object t = top(); event(2, name(t)); if (t instanceof Activity) ((Activity) t).toPause(); }
    static void stopped(Object t) { if (t instanceof Activity && t != top()) ((Activity) t).toStop(); }
    static void resume() { Object t = top(); if (t instanceof Activity) ((Activity) t).toResume(); event(1, name(t)); }
    /** The person opens an app. */
    public static void open(String p) { if (suspended.contains(p)) { log.add("closed by the lock: " + p); return; } if (p.equals(top())) return; Object was = top(); pause(); stack.remove(p); stack.add(p); resume(); stopped(was); }
    public static void home() { open("launcher"); }
    public static void start(Context from, Intent i) {
        boolean behind = !(from instanceof Activity);
        if (i.cats.contains("android.intent.category.HOME")) { if (!behind || !holdHome) home(); return; }
        if (i.component == null) { log.add("opens " + i.action); return; }
        if (i.component[1].equals("com.israk.jobprep.MainActivity")) { if (behind && holdHome) return; log.add("Job Prep opens at " + i.more.get("open")); open("com.israk.jobprep"); return; }
        if (behind && holdPages) { held++; return; }
        if (behind && slowPage > 0) { post("page", () -> show(i), slowPage); return; }
        show(i);
    }
    public static int held;
    /** Android itself opens a page: a notice over the lock screen. Nothing holds that back. */
    public static void system(PendingIntent p) { post("system", () -> { boolean h = holdPages; holdPages = false; try { p.go(); } finally { holdPages = h; } }, 300); }
    static void show(Intent i) {
        try {
            Class<?> c = Class.forName(i.component[1]); Object was = top();
            for (Object o : stack) if (o.getClass() == c) { Activity a = (Activity) o; if (o != was) { pause(); stack.remove(o); stack.add(o); } a.toNew(i); if (o != was) { resume(); stopped(was); } return; }
            pause(); Activity a = (Activity) c.getDeclaredConstructor().newInstance(); a.base = i.component[0].equals("com.israk.jobprep") ? app : lock; a.intent = i; stack.add(a); a.toCreate(); if (!a.finishing) resume(); stopped(was);
        } catch (ReflectiveOperationException e) { throw new RuntimeException(i.component[1], e); }
    }
    public static void finish(Activity a) { post(a, () -> { if (!stack.contains(a)) return; boolean top = top() == a; if (top) pause(); stack.remove(a); if (top) resume(); a.toStop(); a.toDestroy(); }, 0); }
    public static void screenOff() { screen = false; unlocked = false; Object t = top(); pause(); if (t instanceof Activity) ((Activity) t).toStop(); if (window != null) window.onScreenStateChanged(0); event(16, "android"); broadcast("android.intent.action.SCREEN_OFF"); }
    public static void screenOn() { screen = true; broadcast("android.intent.action.SCREEN_ON"); unlocked = true; if (top() instanceof Activity) ((Activity) top()).toStart(); resume(); broadcast("android.intent.action.USER_PRESENT"); }

    // ---- receivers and services ----
    public static final List<Object[]> receivers = new ArrayList<>(); public static final Map<Class<?>, Service> services = new LinkedHashMap<>();
    static void broadcast(String action) { for (Object[] r : new ArrayList<>(receivers)) if (((IntentFilter) r[1]).actions.contains(action)) post(r[0], () -> ((BroadcastReceiver) r[0]).onReceive((Context) r[2], new Intent(action)), 0); }
    static Context of(String p) { return p.equals("com.israk.jobprep") ? app : lock; }
    public static void service(Intent i) { post("service", () -> { try { Class<?> c = Class.forName(i == null ? null : i.component[1]); Service s = services.get(c); if (s == null) { s = (Service) c.getDeclaredConstructor().newInstance(); s.base = of(i.component[0]); services.put(c, s); s.onCreate(); } s.foreground = false; int r = s.onStartCommand(i, 0, 1); if (!s.foreground && services.containsKey(c)) throw new IllegalStateException("startForeground was not called: " + c); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); } }, 0); }
    /** Android itself holds on to a service. */
    public static void bind(Class<?> c, Context base) { try { Service s = (Service) c.getDeclaredConstructor().newInstance(); s.base = base; services.put(c, s); s.onCreate(); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); } }
    /** Android ended the process: everything in memory is gone. */
    public static void kill(Service s) { services.remove(s.getClass()); receivers.removeIf(r -> r[2] == s); }
    public static final Map<String, Object[]> alarms = new TreeMap<>();
    static void alarm(PendingIntent p, long at) { cancel(p); Runnable r = () -> { alarms.remove(p.key()); p.go(); }; alarms.put(p.key(), new Object[]{at, r}); synchronized (Sim.class) { jobs.add(new Job(Math.max(at, now), "alarm", r)); } }
    static void cancel(PendingIntent p) { Object[] a = alarms.remove(p.key()); if (a != null) drop("alarm", (Runnable) a[1]); }

    // ---- hands and eyes ----
    public static void back() { if (window != null) { for (int a = 0; a < 2; a++) if (window != null) window.dispatchKeyEvent(new android.view.KeyEvent(a, 4)); } else if (top() instanceof Activity) ((Activity) top()).onBackPressed(); }
    static void walk(android.view.View v, List<android.view.View> out) { out.add(v); if (v instanceof android.view.ViewGroup) for (android.view.View k : ((android.view.ViewGroup) v).kids) walk(k, out); }
    public static List<android.view.View> views() { List<android.view.View> l = new ArrayList<>(); if (window != null) walk(window, l); else if (top() instanceof Activity && ((Activity) top()).content != null) walk(((Activity) top()).content, l); return l; }
    /** All words on the screen. */
    public static List<String> words() { List<String> l = new ArrayList<>(); for (android.view.View v : views()) if (v instanceof android.widget.TextView && v.visibility == 0 && v.shown()) l.add(((android.widget.TextView) v).text); return l; }
    public static boolean sees(String s) { for (String w : words()) if (w.contains(s)) return true; return false; }
    public static boolean tap(String s) { for (android.view.View v : views()) if (v instanceof android.widget.TextView && v.shown() && ((android.widget.TextView) v).text.contains(s)) for (android.view.View x = v; x != null; x = x.up) if (x.click != null && x.clickable) { x.click.onClick(x); return true; } return false; }
}
