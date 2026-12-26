package android.media;
public class AudioManager { public static final int MODE_NORMAL = 0, STREAM_ALARM = 4; public int getMode() { return sim.Sim.audio; } public int getStreamMaxVolume(int s) { return 15; } public int getStreamVolume(int s) { return sim.Sim.alarmVolume; } public void setStreamVolume(int s, int v, int f) { sim.Sim.alarmVolume = v; } }
