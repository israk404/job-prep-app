package android.app.usage;
public final class UsageStatsManager { public UsageEvents queryEvents(long a, long b) { java.util.List<Object[]> l = new java.util.ArrayList<>(); if (sim.Sim.usage) for (Object[] e : sim.Sim.events) if ((long) e[0] >= a && (long) e[0] < b && (long) e[3] <= sim.Sim.now) l.add(e); return new UsageEvents(l); } }
