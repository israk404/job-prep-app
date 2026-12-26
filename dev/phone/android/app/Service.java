package android.app;
import android.content.*;
public abstract class Service extends ContextWrapper {
    public boolean foreground; public Service() { } public final Application getApplication() { return (Application) base; } public void onCreate() { } public void onDestroy() { } public int onStartCommand(Intent i, int f, int id) { return 1; } public abstract android.os.IBinder onBind(Intent i); public void onTaskRemoved(Intent i) { }
    public final void startForeground(int id, Notification n) { foreground = true; sim.Sim.notices.put(id, n.toString()); if (n.full != null && (!sim.Sim.screen || !sim.Sim.unlocked)) sim.Sim.system(n.full); } public final void stopForeground(boolean r) { } public final void stopSelf() { foreground = true; Service me = this; sim.Sim.post(this, () -> { if (sim.Sim.services.remove(me.getClass(), me)) me.onDestroy(); }, 0); }
}
