package android.app.admin;
import android.content.ComponentName; import sim.Sim; import java.util.*;
public class DevicePolicyManager {
    void must() { if (!Sim.owner) throw new SecurityException("not the owner"); }
    public boolean isDeviceOwnerApp(String p) { return Sim.owner && p.equals("com.israk.jobprep.lock"); } public void clearDeviceOwnerApp(String p) { must(); Sim.owner = false; }
    public void setUninstallBlocked(ComponentName a, String p, boolean b) { must(); if (b) Sim.noUninstall.add(p); else Sim.noUninstall.remove(p); } public void addUserRestriction(ComponentName a, String r) { must(); Sim.restrictions.add(r); } public void clearUserRestriction(ComponentName a, String r) { must(); Sim.restrictions.remove(r); }
    public void setLockTaskPackages(ComponentName a, String[] p) { must(); Sim.room.clear(); Sim.room.addAll(Arrays.asList(p)); } public void setLockTaskFeatures(ComponentName a, int f) { must(); Sim.policy.add("room features " + f); } public void setUserControlDisabledPackages(ComponentName a, List<String> l) { must(); Sim.noStop.clear(); Sim.noStop.addAll(l); }
    public String[] setPackagesSuspended(ComponentName a, String[] p, boolean b) { must(); if (b) Sim.suspended.addAll(Arrays.asList(p)); else Sim.suspended.removeAll(Arrays.asList(p)); return new String[0]; }
    public void setAutoTimeEnabled(ComponentName a, boolean b) { must(); Sim.policy.add("clock " + b); } public void setBackupServiceEnabled(ComponentName a, boolean b) { must(); Sim.policy.add("backup " + b); } public void setOrganizationName(ComponentName a, CharSequence n) { must(); Sim.policy.add("name " + n); } public void setShortSupportMessage(ComponentName a, CharSequence n) { must(); Sim.policy.add("words"); }
}
