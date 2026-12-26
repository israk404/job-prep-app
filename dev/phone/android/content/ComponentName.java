package android.content;
public final class ComponentName { final String p, c; public ComponentName(Context x, Class<?> k) { p = x.getPackageName(); c = k.getName(); } public ComponentName(String a, String b) { p = a; c = b; } }
