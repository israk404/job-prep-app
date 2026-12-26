package android.content;
import java.util.*;
class Prefs implements SharedPreferences {
    final Map<String, Object> m; Prefs(Map<String, Object> m) { this.m = m; }
    @SuppressWarnings("unchecked") <T> T of(String k, T d) { synchronized (m) { Object v = m.get(k); return v == null ? d : (T) v; } }
    public Map<String, ?> getAll() { return m; } public String getString(String k, String d) { return of(k, d); } public Set<String> getStringSet(String k, Set<String> d) { return of(k, d); } public int getInt(String k, int d) { return of(k, d); } public long getLong(String k, long d) { return of(k, d); } public float getFloat(String k, float d) { return of(k, d); } public boolean getBoolean(String k, boolean d) { return of(k, d); } public boolean contains(String k) { return m.containsKey(k); }
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { } public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
    public Editor edit() { return new Editor() {
        final Map<String, Object> n = new HashMap<>(); final Set<String> gone = new HashSet<>(); Editor put(String k, Object v) { n.put(k, v); return this; }
        public Editor putString(String k, String v) { return put(k, v); } public Editor putStringSet(String k, Set<String> v) { return put(k, v == null ? null : new LinkedHashSet<>(v)); } public Editor putInt(String k, int v) { return put(k, v); } public Editor putLong(String k, long v) { return put(k, v); } public Editor putFloat(String k, float v) { return put(k, v); } public Editor putBoolean(String k, boolean v) { return put(k, v); }
        public Editor remove(String k) { gone.add(k); return this; } public Editor clear() { gone.addAll(m.keySet()); return this; } public boolean commit() { synchronized (m) { gone.forEach(m::remove); m.putAll(n); } return true; } public void apply() { commit(); } }; }
}
