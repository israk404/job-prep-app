package android.graphics;
public class Color { public static final int TRANSPARENT = 0, WHITE = -1; public static int parseColor(String s) { return (int) Long.parseLong(s.substring(1), 16); } }
