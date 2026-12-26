package com.israk.jobprep.lock;

/** What the lock has promised and what it heard from Job Prep. Only numbers and names, so it can be tested without a phone. */
final class Terms {
    static final long HOUR = 3_600_000L, DAY = 24 * HOUR;
    /** Without a sign of life from the gate for this long, while the screen is on, the lock closes the chosen apps itself. */
    static final long SILENCE = 3 * 60_000L;
    /** No lock is longer than this many days. */
    static final int MOST = 31;

    /** When the lock ends, or 0. */
    long until;
    /** When it ends because the person asked for that, or 0. */
    long exit;
    /** How many locks have ended. The first one lasts only a day. */
    int ended;
    /** When Job Prep last said that the gate works. */
    long beat;
    /** Until then nothing is closed, because Job Prep had trouble. */
    long calm;
    String[] apps = {};

    long end() { return exit > 0 && exit < until ? exit : until; }
    boolean on(long now) { return end() > now; }

    /** Starts the lock, or makes it longer. It never becomes shorter. */
    void start(int days, long now) {
        long span = Math.max(1, Math.min(days, ended == 0 ? 1 : MOST)) * DAY;
        until = on(now) ? Math.max(until, Math.min(until + span, now + MOST * DAY)) : now + span;
        exit = 0;
    }

    /** The person wants out: a day later it is over. */
    void leave(long now) { if (on(now) && exit == 0) exit = Math.min(until, now + DAY); }
    void stay() { exit = 0; }

    /** True once, when the time is over. */
    boolean over(long now) {
        if (until == 0 || on(now)) return false;
        until = 0; exit = 0; ended++; return true;
    }

    void heard(boolean fine, String[] chosen, long now) { if (fine) beat = now; if (chosen != null) apps = chosen; }

    /** True when the lock has to close the chosen apps itself. [lit]: since when the screen is on, or 0. */
    boolean closes(long now, long lit) { return on(now) && now > calm && apps.length > 0 && lit > 0 && now - Math.max(beat, lit) > SILENCE; }

    String write() {
        StringBuilder s = new StringBuilder().append(until).append(' ').append(exit).append(' ').append(ended).append(' ').append(beat).append(' ').append(calm);
        for (String a : apps) s.append(' ').append(a);
        return s.toString();
    }

    /** Anything unreadable means that nothing is locked. */
    static Terms read(String s) {
        Terms t = new Terms();
        if (s == null) return t;
        String[] p = s.split(" ");
        try {
            long until = Long.parseLong(p[0]), exit = Long.parseLong(p[1]); int ended = Integer.parseInt(p[2]); long beat = Long.parseLong(p[3]), calm = Long.parseLong(p[4]);
            t.until = until; t.exit = exit; t.ended = ended; t.beat = beat; t.calm = calm; t.apps = java.util.Arrays.copyOfRange(p, 5, p.length);
        } catch (RuntimeException e) { return new Terms(); }
        return t;
    }
}
