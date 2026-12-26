// Only for compiling: this class exists on Android 8 and later, but not in the older Android library the app is compiled with.
// It is never put in the app.
package android.app.admin;

public class DeviceAdminService extends android.app.Service {
    public final android.os.IBinder onBind(android.content.Intent intent) { throw new RuntimeException(); }
}
