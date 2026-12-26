package com.israk.jobprep.lock

import org.junit.Assert.*
import org.junit.Test

/** The strong lock's promises: it always ends, and there is always a way out. */
class LockTest {
    private val hour = 3_600_000L; private val day = 24 * hour; private val minute = 60_000L; private val t0 = 1_800_000_000_000L

    @Test fun theFirstLockIsOneDay() {
        val t = Terms(); assertFalse(t.on(t0)); t.start(30, t0); assertTrue(t.on(t0 + day - 1)); assertFalse(t.on(t0 + day))
        assertFalse("still running", t.over(t0 + hour)); assertTrue(t.over(t0 + day)); assertFalse("told once", t.over(t0 + day)); assertEquals(0, t.until); assertEquals(1, t.ended)
        t.start(7, t0 + 2 * day); assertTrue(t.on(t0 + 9 * day - 1)); assertFalse(t.on(t0 + 9 * day))
        t.start(7, t0 + 3 * day); assertEquals("longer", t0 + 16 * day, t.until); repeat(20) { t.start(31, t0 + 3 * day) }; assertEquals("never more than a month ahead", t0 + 34 * day, t.until)
        t.start(1, t0 + 3 * day); assertEquals("never shorter", t0 + 34 * day, t.until); val z = Terms(); z.ended = 1; z.start(-5, t0); assertEquals(t0 + day, z.until)
    }

    @Test fun thereIsAlwaysAWayOut() {
        val t = Terms(); t.ended = 1; t.start(30, t0); t.leave(t0 + hour); assertEquals(t0 + 25 * hour, t.end()); t.leave(t0 + 5 * hour); assertEquals("asking again does not make it longer", t0 + 25 * hour, t.end())
        t.stay(); assertEquals(t0 + 30 * day, t.end()); t.leave(t0 + hour); assertTrue(t.on(t0 + 25 * hour - 1)); assertTrue(t.over(t0 + 25 * hour)); assertFalse(t.on(t0 + 26 * hour))
        val s = Terms(); s.start(1, t0); s.leave(t0 + 20 * hour); assertEquals("not later than the lock itself", t0 + day, s.end())
        val n = Terms(); n.leave(t0); assertEquals(0, n.exit)
    }

    @Test fun silenceClosesTheAppsAndTroubleOpensThem() {
        val t = Terms(); t.start(1, t0); t.heard(true, arrayOf("fb", "ludo"), t0)
        assertFalse(t.closes(t0 + 2 * minute, t0)); assertTrue(t.closes(t0 + 4 * minute, t0)); assertFalse("the screen is off", t.closes(t0 + 4 * minute, 0)); assertFalse("it came on a minute ago", t.closes(t0 + 60 * minute, t0 + 59 * minute))
        t.heard(false, null, t0 + 4 * minute); assertTrue("the gate lost its permission", t.closes(t0 + 4 * minute, t0)); t.heard(true, null, t0 + 5 * minute); assertFalse(t.closes(t0 + 6 * minute, t0)); assertEquals(2, t.apps.size)
        t.calm = t0 + 12 * hour; assertFalse("Job Prep closed by itself", t.closes(t0 + 3 * hour, t0)); assertTrue(t.closes(t0 + 13 * hour, t0)); assertFalse("the lock is over", t.closes(t0 + 25 * hour, t0))
        t.heard(true, arrayOf(), t0); assertFalse("nothing is chosen", t.closes(t0 + 13 * hour, t0))
    }

    @Test fun itIsReadBackAsItWasWritten() {
        val t = Terms(); t.start(1, t0); t.leave(t0); t.heard(true, arrayOf("com.facebook.katana", "com.ludo.king"), t0 + 5); t.calm = 9; t.ended = 4
        val r = Terms.read(t.write()); assertEquals(t.until, r.until); assertEquals(t.exit, r.exit); assertEquals(4, r.ended); assertEquals(t0 + 5, r.beat); assertEquals(9, r.calm); assertArrayEquals(t.apps, r.apps)
        assertEquals(0, Terms.read(Terms().write()).apps.size); for (bad in listOf(null, "", "x", "1 2", "1 2 3 4 z")) { val b = Terms.read(bad); assertEquals("nothing is locked", 0, b.until); assertFalse(b.on(t0)) }
    }
}
