package netcrafts.detective.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RefreshSchedulerTest {
    @Test
    void coalescesSelectionsAndRespectsMinimumInterval() {
        var scheduler = new RefreshScheduler();
        scheduler.schedule(0, true);
        scheduler.schedule(200, true);
        assertFalse(scheduler.takeIfReady(449));
        assertTrue(scheduler.takeIfReady(450));

        scheduler.schedule(500, false);
        scheduler.schedule(600, true);
        assertFalse(scheduler.takeIfReady(1549));
        assertTrue(scheduler.takeIfReady(1550));
    }

    @Test
    void retriesCooldownWithinBoundsAndCanCancel() {
        var scheduler = new RefreshScheduler();
        scheduler.schedule(0, false);
        assertTrue(scheduler.takeIfReady(0));
        long now = 0;
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertTrue(scheduler.retryAfterCooldown(now));
            assertTrue(scheduler.isPending());
            now += Math.min(5000, 1100L * attempt);
            assertTrue(scheduler.takeIfReady(now));
        }
        assertFalse(scheduler.retryAfterCooldown(now));
        scheduler.schedule(now, true);
        scheduler.cancel();
        assertFalse(scheduler.isPending());
        assertFalse(scheduler.takeIfReady(now + 10000));
    }
}
