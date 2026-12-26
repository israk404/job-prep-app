package android.view;
public class ViewGroup extends View {
    public static class LayoutParams { public static final int MATCH_PARENT = -1, WRAP_CONTENT = -2; public int w = -1, h = -2; public float weight; } public static class MarginLayoutParams extends LayoutParams { public int leftMargin, topMargin, rightMargin, bottomMargin; }
    public final java.util.List<View> kids = new java.util.ArrayList<>(); public ViewGroup(android.content.Context c) { super(c); } public void addView(View v) { addView(v, null); } public void addView(View v, LayoutParams p) { if (v.up != null) throw new IllegalStateException("The specified child already has a parent"); v.up = this; v.lay = p; kids.add(v); } public View getChildAt(int i) { return kids.get(i); } public int getChildCount() { return kids.size(); } public void removeAllViews() { kids.forEach(k -> k.up = null); kids.clear(); }
}
