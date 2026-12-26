package android.content;
import java.util.*;
public class Intent {
    public String action; public String[] component; public final Set<String> cats = new HashSet<>(); public final Map<String, Object> more = new HashMap<>();
    public Intent() { } public Intent(String a) { action = a; } public Intent(String a, android.net.Uri u) { action = a; } public Intent(Context c, Class<?> k) { component = new String[]{k.getName().startsWith("com.israk.jobprep.lock") ? "com.israk.jobprep.lock" : "com.israk.jobprep", k.getName()}; }
    public Intent(Intent i) { action = i.action; component = i.component; cats.addAll(i.cats); more.putAll(i.more); }
    public Intent addCategory(String c) { cats.add(c); return this; } public Intent addFlags(int f) { return this; } public Intent setAction(String a) { action = a; return this; } public String getAction() { return action; } public Intent setClassName(String p, String c) { component = new String[]{p, c}; return this; } public Intent setPackage(String p) { return this; }
    public Intent putExtra(String k, String v) { more.put(k, v); return this; } public Intent putExtra(String k, boolean v) { more.put(k, v); return this; }
    public String getStringExtra(String k) { return (String) more.get(k); } public boolean getBooleanExtra(String k, boolean d) { return (boolean) more.getOrDefault(k, d); } public void removeExtra(String k) { more.remove(k); }
}
