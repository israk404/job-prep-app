package android.os;
import java.util.*;
public final class Bundle { final Map<String, Object> m = new HashMap<>(); public Bundle() { } public Object get(String k) { return m.get(k); }
    public boolean getBoolean(String k) { return (boolean) m.getOrDefault(k, false); } public int getInt(String k, int d) { return (int) m.getOrDefault(k, d); } public long getLong(String k) { return (long) m.getOrDefault(k, 0L); } public String[] getStringArray(String k) { return (String[]) m.get(k); }
    public void putBoolean(String k, boolean v) { m.put(k, v); } public void putInt(String k, int v) { m.put(k, v); } public void putLong(String k, long v) { m.put(k, v); } public void putStringArray(String k, String[] v) { m.put(k, v); } }
