package com.israk.jobprep.lock;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/** Where Job Prep asks and tells. It has no data for anybody else. */
public class Answers extends ContentProvider {
    @Override public boolean onCreate() { Lock.guardAgainstMistakes(getContext().getApplicationContext()); return true; }

    @Override public Bundle call(String what, String arg, Bundle more) {
        final Context c = getContext().getApplicationContext();
        if (c.getPackageManager().checkSignatures(Binder.getCallingUid(), Process.myUid()) != PackageManager.SIGNATURE_MATCH) throw new SecurityException("Only Job Prep may ask.");
        // What follows is done with the rights of this app, not with those of the caller.
        long who = Binder.clearCallingIdentity();
        try { return answer(c, what, more == null ? new Bundle() : more); } finally { Binder.restoreCallingIdentity(who); }
    }

    private static Bundle answer(Context c, String what, Bundle more) {
        Bundle out = new Bundle(); boolean owner = Lock.owner(c); long now = System.currentTimeMillis();
        synchronized (Lock.class) {
            Terms t = Lock.terms(c);
            switch (what) {
                case "beat": t.heard(more.getBoolean("fine"), more.getStringArray("apps"), now); break;
                case "start": case "longer": if (owner) { t.start(more.getInt("days", 1), now); t.beat = now; } break;
                case "exit": t.leave(now); break;
                case "stay": t.stay(); break;
                case "broken": t.calm = now + 12 * Terms.HOUR; break;
                case "room": out.putBoolean("ok", Lock.room(c, true)); break;
                case "remove": if (!t.on(now)) { Lock.remove(c); t = Lock.terms(c); owner = Lock.owner(c); } break;
                default: break;
            }
            if (!what.equals("state") && !what.equals("remove") && !what.equals("room")) Lock.save(c, t);
        }
        Lock.apply(c);
        Terms t = Lock.terms(c);
        out.putBoolean("owner", owner); out.putLong("until", t.until); out.putLong("exit", t.exit); out.putBoolean("tried", t.ended > 0);
        return out;
    }

    @Override public Cursor query(Uri uri, String[] a, String b, String[] d, String e) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String a, String[] b) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String a, String[] b) { return 0; }
}
