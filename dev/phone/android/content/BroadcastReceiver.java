package android.content;
public abstract class BroadcastReceiver {
    public static class PendingResult { public final void finish() { } }
    public abstract void onReceive(Context c, Intent i); public final PendingResult goAsync() { return new PendingResult(); } public final boolean isOrderedBroadcast() { return true; } public final void setResultCode(int c) { } public final void setResultData(String d) { sim.Sim.log.add("result " + d); }
}
