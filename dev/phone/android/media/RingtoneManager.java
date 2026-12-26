package android.media;
public class RingtoneManager { public static final int TYPE_RINGTONE = 1, TYPE_NOTIFICATION = 2, TYPE_ALARM = 4; public static android.net.Uri getActualDefaultRingtoneUri(android.content.Context c, int t) { return android.net.Uri.parse("sound:" + t); } public static android.net.Uri getDefaultUri(int t) { return android.net.Uri.parse("sound:" + t); } }
