package android.widget;
public class Toast { String s; public static final int LENGTH_LONG = 1, LENGTH_SHORT = 0; public static Toast makeText(android.content.Context c, CharSequence t, int l) { Toast x = new Toast(); x.s = t.toString(); return x; } public void show() { sim.Sim.toasts.add(s); } }
