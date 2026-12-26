package android.app;
import android.content.*; import android.os.Bundle; import android.view.*;
public class Activity extends ContextWrapper {
    public Intent intent; public boolean finishing, destroyed, visible, resumed; public View content; final Window window = new Window();
    public final Application getApplication() { return (Application) base; } public Intent getIntent() { return intent; } public Window getWindow() { return window; } public void setContentView(View v) { content = v; }
    protected void onCreate(Bundle b) { } protected void onNewIntent(Intent i) { } protected void onStart() { } protected void onResume() { } protected void onPause() { } protected void onStop() { } protected void onDestroy() { } public void onBackPressed() { finish(); }
    public final void runOnUiThread(Runnable r) { sim.Sim.post(this, r, 0); } public void finish() { if (finishing) return; finishing = true; sim.Sim.finish(this); } public boolean isFinishing() { return finishing; } public boolean isDestroyed() { return destroyed; } public void setFinishOnTouchOutside(boolean b) { }
    public void toCreate() { onCreate(null); toStart(); } public void toNew(Intent i) { onNewIntent(i); } public void toStart() { if (!visible) { visible = true; onStart(); } } public void toResume() { toStart(); if (!resumed) { resumed = true; onResume(); } } public void toPause() { if (resumed) { resumed = false; onPause(); } } public void toStop() { toPause(); if (visible) { visible = false; onStop(); } } public void toDestroy() { destroyed = true; onDestroy(); }
}
