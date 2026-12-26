package android.content;
import java.io.File; import java.util.*;
public class Context {
    protected String pack = "com.israk.jobprep"; File dir;
    public Context() { } public Context(File d) { dir = d; }
    File root() { File d = dir != null ? dir : new File(sim.Sim.dir, getPackageName()); d.mkdirs(); return d; }
    public File getDatabasePath(String n) { return new File(new File(root(), "databases"), n); }
    public File getFilesDir() { File f = new File(root(), "files"); f.mkdirs(); return f; } public File getCacheDir() { File f = new File(root(), "cache"); f.mkdirs(); return f; }
    public String getPackageName() { return pack; }
    public Context getApplicationContext() { return this; }
    public ContentResolver getContentResolver() { return new ContentResolver(); }
    public android.content.pm.PackageManager getPackageManager() { return new android.content.pm.PackageManager(); }
    public android.content.res.Resources getResources() { return new android.content.res.Resources(); }
    public android.content.res.AssetManager getAssets() { return null; }
    public SharedPreferences getSharedPreferences(String n, int m) { return new Prefs(sim.Sim.prefs.computeIfAbsent(getPackageName() + "/" + n, k -> new HashMap<>())); }
    public Object getSystemService(String n) {
        switch (n) {
            case "usagestats": return new android.app.usage.UsageStatsManager(); case "audio": return new android.media.AudioManager(); case "notification": return new android.app.NotificationManager(); case "power": return new android.os.PowerManager();
            case "alarm": return new android.app.AlarmManager(); case "keyguard": return new android.app.KeyguardManager(); case "device_policy": return new android.app.admin.DevicePolicyManager(); case "appops": return new android.app.AppOpsManager(); case "telecom": return new android.telecom.TelecomManager(); case "window": return new sim.Glass(); default: return null;
        }
    }
    public void startActivity(Intent i) { sim.Sim.start(this, i); }
    public ComponentName startForegroundService(Intent i) { sim.Sim.service(i); return null; }
    public Intent registerReceiver(BroadcastReceiver r, IntentFilter f) { sim.Sim.receivers.add(new Object[]{r, f, this}); return null; }
    public void unregisterReceiver(BroadcastReceiver r) { sim.Sim.receivers.removeIf(x -> x[0] == r); }
    public int getColor(int id) { return sim.Look.color(getPackageName(), id); }
    public void setTheme(int t) { }
}
