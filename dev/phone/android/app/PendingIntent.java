package android.app;
import android.content.*;
public final class PendingIntent {
    public static final int FLAG_UPDATE_CURRENT = 1 << 27, FLAG_IMMUTABLE = 1 << 26; final String kind; final int code; final Intent i; final Context c; PendingIntent(String k, Context c, int n, Intent i) { kind = k; this.c = c; code = n; this.i = i; }
    public String key() { return kind + code + "/" + (i.component == null ? "" : i.component[1]) + "/" + i.action; }
    public static PendingIntent getActivity(Context c, int n, Intent i, int f) { return new PendingIntent("a", c, n, i); } public static PendingIntent getBroadcast(Context c, int n, Intent i, int f) { return new PendingIntent("b", c, n, i); } public static PendingIntent getService(Context c, int n, Intent i, int f) { return new PendingIntent("s", c, n, i); }
    public void go() { try { if (kind.equals("a")) sim.Sim.start(c, i); else if (kind.equals("b")) ((BroadcastReceiver) Class.forName(i.component[1]).getDeclaredConstructor().newInstance()).onReceive(i.component[0].equals("com.israk.jobprep") ? sim.Sim.app : sim.Sim.lock, i); else sim.Sim.service(i); } catch (ReflectiveOperationException e) { throw new RuntimeException(e); } }
}
