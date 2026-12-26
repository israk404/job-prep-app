package com.israk.jobprep.lock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** After a restart of the phone, after an update, and when the time is over. */
public class WakeReceiver extends BroadcastReceiver {
    @Override public void onReceive(final Context context, Intent intent) {
        final PendingResult done = goAsync(); final Context c = context.getApplicationContext();
        new Thread(new Runnable() { public void run() { try { Lock.apply(c); } finally { done.finish(); } } }).start();
    }
}
