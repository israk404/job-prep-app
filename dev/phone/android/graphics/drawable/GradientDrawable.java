package android.graphics.drawable;
public class GradientDrawable extends Drawable { public static final int OVAL = 1; public int fill, line, wide, shape; public float round; public void setColor(int c) { fill = c; } public void setStroke(int w, int c) { wide = w; line = c; } public void setCornerRadius(float r) { round = r; } public void setShape(int s) { shape = s; } }
