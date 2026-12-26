package android.view;
public class KeyEvent { public static final int KEYCODE_BACK = 4, ACTION_DOWN = 0, ACTION_UP = 1; final int a, k; public KeyEvent(int a, int k) { this.a = a; this.k = k; } public final int getAction() { return a; } public final int getKeyCode() { return k; } public final boolean isCanceled() { return false; } }
