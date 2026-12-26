package com.israk.jobprep.lock;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

/** Android knows the lock by this name. */
public class AdminReceiver extends DeviceAdminReceiver {
    @Override public void onEnabled(Context context, Intent intent) { if (Lock.owner(context)) Lock.begin(context); }
}
