package sim;
import android.view.*;
/** Windows over other apps. */
public final class Glass implements WindowManager {
    public Display getDefaultDisplay() { return null; }
    public void removeViewImmediate(View v) { removeView(v); }
    public void addView(View v, ViewGroup.LayoutParams p) { if (!Sim.overlay) throw new IllegalStateException("permission denied for this window type"); if (Sim.window != null) throw new IllegalStateException("two windows at once"); Sim.window = v; }
    public void updateViewLayout(View v, ViewGroup.LayoutParams p) { }
    public void removeView(View v) { if (Sim.window != v) throw new IllegalArgumentException("not attached"); Sim.window = null; }
}
