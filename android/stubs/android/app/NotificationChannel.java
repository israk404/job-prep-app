// Only for compiling: these classes exist on Android 8 and later, but not in the older Android library the app is compiled with.
// They are never put in the app.
package android.app;

public class NotificationChannel {
    public NotificationChannel(String id, CharSequence name, int importance) { throw new RuntimeException(); }
}
