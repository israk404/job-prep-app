package android.os;
public class HandlerThread extends Thread { final Looper l = new Looper(); public HandlerThread(String n) { } @Override public void start() { } public Looper getLooper() { return l; } public boolean quitSafely() { return true; } }
