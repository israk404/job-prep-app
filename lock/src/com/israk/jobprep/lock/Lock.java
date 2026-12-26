package com.israk.jobprep.lock;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;
import android.telecom.TelecomManager;
import android.util.Log;
import java.util.LinkedHashSet;
import java.util.Set;

/** Puts the terms into effect. Everything here can be called as often as one likes, from any thread. */
final class Lock {
    static final String JOB_PREP = "com.israk.jobprep";
    /** What may not be changed while the lock is on: the clock, because that would end the lock, and a second user with copies of the apps. A factory reset, USB debugging and new apps stay possible. */
    private static final String[] RULES = {"no_config_date_time", "no_add_user"};
    /** Since when the screen is on, or 0. */
    static volatile long lit;
    private static Boolean held;
    private static long ends;

    private Lock() { }

    private static SharedPreferences store(Context c) { return c.getSharedPreferences("lock", Context.MODE_PRIVATE); }
    static DevicePolicyManager policy(Context c) { return (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE); }
    static ComponentName admin(Context c) { return new ComponentName(c, AdminReceiver.class); }
    static boolean owner(Context c) { return policy(c).isDeviceOwnerApp(c.getPackageName()); }
    static synchronized Terms terms(Context c) { return Terms.read(store(c).getString("terms", null)); }
    static synchronized void save(Context c, Terms t) { store(c).edit().putString("terms", t.write()).commit(); }

    interface Step { void run() throws Exception; }
    /** One thing that fails must not keep the others from being done. */
    private static void attempt(String what, Step s) { try { s.run(); } catch (Throwable e) { Log.w("JobPrepLock", what, e); } }

    /** Calls a method that the Android library used for compiling does not know yet. */
    private static Object newer(DevicePolicyManager d, String name, Class<?>[] types, Object... values) throws Exception { return DevicePolicyManager.class.getMethod(name, types).invoke(d, values); }

    /** Compares the phone with the terms and puts right what differs. */
    static synchronized void apply(final Context c) {
        if (!owner(c)) return;
        long now = System.currentTimeMillis(); Terms t = terms(c);
        PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        if (!power.isInteractive()) lit = 0; else if (lit == 0) lit = now;
        if (t.over(now)) save(c, t);
        boolean on = t.on(now);
        if (held == null || held != on) { hold(c, on); held = on; }
        close(c, t.closes(now, lit) ? t.apps : new String[0]);
        if (on) wakeAt(c, t.end());
    }

    private static void hold(final Context c, final boolean on) {
        final DevicePolicyManager d = policy(c); final ComponentName a = admin(c);
        for (final String app : new String[]{JOB_PREP, c.getPackageName()}) attempt("uninstall", new Step() { public void run() { d.setUninstallBlocked(a, app, on); } });
        // No "Force stop" and no "Clear data" for both apps.
        if (Build.VERSION.SDK_INT >= 30) {
            attempt("force stop", new Step() { public void run() throws Exception { newer(d, "setUserControlDisabledPackages", new Class<?>[]{ComponentName.class, java.util.List.class}, a, on ? java.util.Arrays.asList(JOB_PREP, c.getPackageName()) : java.util.Collections.emptyList()); } });
            if (on) attempt("clock", new Step() { public void run() throws Exception { newer(d, "setAutoTimeEnabled", new Class<?>[]{ComponentName.class, boolean.class}, a, true); } });
        }
        for (final String rule : RULES) attempt(rule, new Step() { public void run() { if (on) d.addUserRestriction(a, rule); else d.clearUserRestriction(a, rule); } });
        if (Build.VERSION.SDK_INT >= 34) attempt("clones", new Step() { public void run() { if (on) d.addUserRestriction(a, "no_add_clone_profile"); else d.clearUserRestriction(a, "no_add_clone_profile"); } });
        if (!on) room(c, false);
    }

    /** Closes these apps and opens all others that were closed before. */
    private static void close(Context c, String[] apps) {
        final Set<String> want = new LinkedHashSet<>(java.util.Arrays.asList(apps)); final Set<String> had = new LinkedHashSet<>(store(c).getStringSet("closed", new LinkedHashSet<String>()));
        if (want.equals(had)) return;
        final Set<String> open = new LinkedHashSet<>(had); open.removeAll(want); final Set<String> shut = new LinkedHashSet<>(want); shut.removeAll(had);
        // First written down, so nothing is forgotten if the phone stops in between.
        had.addAll(want); store(c).edit().putStringSet("closed", had).commit();
        final DevicePolicyManager d = policy(c); final ComponentName a = admin(c);
        for (final String app : open) attempt("open", new Step() { public void run() throws Exception { newer(d, "setPackagesSuspended", new Class<?>[]{ComponentName.class, String[].class, boolean.class}, a, new String[]{app}, false); } });
        for (final String app : shut) attempt("close", new Step() { public void run() throws Exception { newer(d, "setPackagesSuspended", new Class<?>[]{ComponentName.class, String[].class, boolean.class}, a, new String[]{app}, true); } });
        store(c).edit().putStringSet("closed", want).commit();
    }

    static boolean closed(Context c) { return !store(c).getStringSet("closed", new LinkedHashSet<String>()).isEmpty(); }

    /** The exam room: only Job Prep and calls. */
    static boolean room(Context c, final boolean on) {
        if (!owner(c)) return false;
        final DevicePolicyManager d = policy(c); final ComponentName a = admin(c); final boolean[] done = {false}; String dialer = ((TelecomManager) c.getSystemService(Context.TELECOM_SERVICE)).getDefaultDialerPackage();
        final String[] apps = !on ? new String[0] : dialer == null ? new String[]{JOB_PREP, "com.android.incallui", "com.android.server.telecom"} : new String[]{JOB_PREP, dialer, "com.android.incallui", "com.android.server.telecom"};
        attempt("room", new Step() { public void run() { d.setLockTaskPackages(a, apps); done[0] = true; } });
        // 1 clock and battery, 16 the menu of the power button, 32 the lock screen.
        if (on && Build.VERSION.SDK_INT >= 28) attempt("room features", new Step() { public void run() throws Exception { newer(d, "setLockTaskFeatures", new Class<?>[]{ComponentName.class, int.class}, a, 1 | 16 | 32); } });
        return done[0];
    }

    /** Said once, when the phone has accepted this app. */
    static void begin(final Context c) {
        final DevicePolicyManager d = policy(c); final ComponentName a = admin(c);
        // Android switches its backup to the Google account off for a guarded phone. Here it stays on.
        attempt("backup", new Step() { public void run() throws Exception { newer(d, "setBackupServiceEnabled", new Class<?>[]{ComponentName.class, boolean.class}, a, true); } });
        attempt("name", new Step() { public void run() throws Exception { newer(d, "setOrganizationName", new Class<?>[]{ComponentName.class, CharSequence.class}, a, "Job Prep"); } });
        attempt("words", new Step() { public void run() throws Exception { newer(d, "setShortSupportMessage", new Class<?>[]{ComponentName.class, CharSequence.class}, a, "This is closed by your own strong lock. Open Job Prep and look under Rules, Strong lock."); } });
    }

    /** Gives everything back, whatever the terms say. */
    static synchronized void free(Context c) {
        Terms t = terms(c); t.until = 0; t.exit = 0; t.apps = new String[0]; save(c, t);
        if (!owner(c)) return;
        close(c, new String[0]); hold(c, false); held = false;
    }

    /** Frees the phone and forgets the strong lock. After this the app can be uninstalled like any other. */
    @SuppressWarnings("deprecation")
    static synchronized void remove(final Context c) { free(c); if (owner(c)) attempt("remove", new Step() { public void run() { policy(c).clearDeviceOwnerApp(c.getPackageName()); } }); }

    private static void wakeAt(Context c, long at) {
        if (at == ends) return;
        ends = at;
        PendingIntent wake = PendingIntent.getBroadcast(c, 1, new Intent(c, WakeReceiver.class), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at + 1000, wake);
    }

    /** This app fails again and again: then it gives everything back. */
    static void guardAgainstMistakes(final Context c) {
        final Thread.UncaughtExceptionHandler usual = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                try {
                    long now = System.currentTimeMillis(), first = store(c).getLong("falls.since", 0); int n = now - first > 600_000 || now < first ? 1 : store(c).getInt("falls", 0) + 1;
                    store(c).edit().putLong("falls.since", n == 1 ? now : first).putInt("falls", n).commit();
                    if (n >= 3) free(c);
                } catch (Throwable x) { }
                if (usual != null) usual.uncaughtException(t, e);
            }
        });
    }
}
