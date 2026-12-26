// Only for compiling: these classes exist on Android 8 and later, but not in the older Android library the app is compiled with.
// They are never put in the app.
package android.app;

public class NotificationChannel {
    public NotificationChannel(String id, CharSequence name, int importance) { throw new RuntimeException(); }
    public void setSound(android.net.Uri sound, android.media.AudioAttributes how) { throw new RuntimeException(); }
    public void setLockscreenVisibility(int visibility) { throw new RuntimeException(); }
    public void setShowBadge(boolean show) { throw new RuntimeException(); }
}
