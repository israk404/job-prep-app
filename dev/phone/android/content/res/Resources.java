package android.content.res;
public class Resources { public Configuration getConfiguration() { Configuration c = new Configuration(); c.orientation = 1; c.uiMode = sim.Sim.night ? 0x20 : 0x10; return c; } public android.util.DisplayMetrics getDisplayMetrics() { return new android.util.DisplayMetrics(); } }
