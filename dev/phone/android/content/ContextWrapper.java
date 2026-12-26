package android.content;
import java.io.File;
public class ContextWrapper extends Context {
    public Context base;
    public ContextWrapper(Context b) { base = b; } public ContextWrapper() { }
    @Override public String getPackageName() { return base == null ? pack : base.getPackageName(); }
    @Override public Context getApplicationContext() { return base == null ? this : base; }
    @Override File root() { return base == null ? super.root() : base.root(); }
}
