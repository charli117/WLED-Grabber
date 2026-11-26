package com.abrenoch.wledgrabber.common.startup;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Ownership contract of the process-wide automatic-start gate hold. A stale
 * gate instance finishing late must never unlock a newer attempt, and a gate
 * that owns nothing must not release anyone else's hold. The clock is fake so
 * the expiry boundary is exercised without waiting.
 */
public class AttemptHoldTest {
    private final long[] now = {0L};
    private final AttemptHold hold = new AttemptHold(() -> now[0]);

    @Test
    public void holdBlocksUntilTheDeadlineExpires() {
        hold.hold(25_000L);
        assertTrue(hold.held());
        now[0] = 24_999L;
        assertTrue(hold.held());
        now[0] = 25_000L;
        assertFalse("the fallback must open the gate exactly at the deadline", hold.held());
    }

    @Test
    public void ownerReleaseClearsTheHoldEarly() {
        long id = hold.hold(25_000L);
        hold.release(id);
        assertFalse(hold.held());
    }

    @Test
    public void staleOwnerReleaseCannotClearANewerHold() {
        long first = hold.hold(25_000L);
        now[0] = 25_000L;
        long second = hold.hold(25_000L);

        hold.release(first);
        assertTrue("a late finish of the old gate must keep the newer attempt held", hold.held());

        hold.release(second);
        assertFalse(hold.held());
    }

    @Test
    public void releaseWithoutOwnershipIsIgnored() {
        hold.hold(25_000L);
        hold.release(0L);
        hold.release(999L);
        assertTrue("a manual gate or unknown id must not release the active hold", hold.held());
    }

    @Test
    public void eachHoldGetsADistinctOwner() {
        long first = hold.hold(25_000L);
        long second = hold.hold(25_000L);
        assertNotEquals(first, second);
        hold.release(first);
        assertTrue(hold.held());
    }

    @Test
    public void clearResetsTheGate() {
        hold.hold(25_000L);
        hold.clear();
        assertFalse(hold.held());
    }
}
