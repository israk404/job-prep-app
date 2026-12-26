package android.content;
public class IntentFilter { public final java.util.Set<String> actions = new java.util.HashSet<>(); public IntentFilter(String a) { actions.add(a); } public final void addAction(String a) { actions.add(a); } }
