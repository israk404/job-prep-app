package com.israk.jobprep.lock;

import android.app.admin.DeviceAdminService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.HandlerThread;

/** Android keeps this alive as long as the app guards the phone. It looks twice a minute, but only while the screen is on. */
public class KeepService extends DeviceAdminService {
    private static final long STEP = 30_000;
    private final HandlerThread thread = new HandlerThread("lock");
    private Handler hand;
    private long woken;

    private final Runnable look = new Runnable() {
        public void run() {
            hand.removeCallbacks(this); Lock.apply(KeepService.this);
            if (Lock.lit == 0) return;
            Terms t = Lock.terms(KeepService.this); long now = System.currentTimeMillis();
            // Job Prep is silent: it may only have been stopped by the phone.
            if (t.on(now) && t.apps.length > 0 && now - t.beat > 90_000 && Math.abs(now - woken) > 120_000) { woken = now; wake(); }
            hand.postDelayed(this, STEP);
        }
    };

    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) Lock.lit = 0; hand.post(look); }
    };

    private void wake() {
        try { Context.class.getMethod("startForegroundService", Intent.class).invoke(this, new Intent().setClassName(Lock.JOB_PREP, Lock.JOB_PREP + ".GuardService")); } catch (Exception e) { android.util.Log.w("JobPrepLock", "wake", e); }
    }

    @Override public void onCreate() {
        super.onCreate(); Lock.guardAgainstMistakes(getApplicationContext()); thread.start(); hand = new Handler(thread.getLooper());
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON); f.addAction(Intent.ACTION_SCREEN_OFF); registerReceiver(power, f);
        if (Lock.owner(this)) Lock.begin(this);
        hand.post(look);
    }

    @Override public void onDestroy() { try { unregisterReceiver(power); } catch (Exception e) { } hand.removeCallbacksAndMessages(null); thread.quitSafely(); super.onDestroy(); }
}
