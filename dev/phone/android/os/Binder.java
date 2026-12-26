package android.os;
public class Binder { public static int getCallingUid() { return 1; } public static long clearCallingIdentity() { return 0; } public static void restoreCallingIdentity(long l) { } }
