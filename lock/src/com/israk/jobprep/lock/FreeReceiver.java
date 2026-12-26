package com.israk.jobprep.lock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The way out at any moment, with a PC. Only a PC with USB debugging can send this. */
public class FreeReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Lock.remove(context.getApplicationContext());
        if (isOrderedBroadcast()) { setResultCode(1); setResultData(Lock.owner(context) ? "still locked" : "free"); }
    }
}
