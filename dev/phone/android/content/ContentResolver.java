package android.content;
public class ContentResolver { public final android.os.Bundle call(android.net.Uri u, String m, String a, android.os.Bundle b) { if (!sim.Sim.lockApp) throw new IllegalArgumentException("Unknown authority " + u); return ((ContentProvider) sim.Sim.answers).call(m, a, b); } }
