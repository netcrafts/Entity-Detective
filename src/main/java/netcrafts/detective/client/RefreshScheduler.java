package netcrafts.detective.client;

final class RefreshScheduler {
    private static final long DEBOUNCE_MS = 250;
    private static final long MIN_INTERVAL_MS = 1100;
    private static final int MAX_COOLDOWN_RETRIES = 5;

    private long lastSent = -MIN_INTERVAL_MS;
    private long due = -1;
    private int retries;

    void schedule(long now, boolean debounce) {
        retries = 0;
        due = Math.max(now + (debounce ? DEBOUNCE_MS : 0), lastSent + MIN_INTERVAL_MS);
    }

    boolean retryAfterCooldown(long now) {
        if (retries >= MAX_COOLDOWN_RETRIES) return false;
        retries++;
        due = Math.max(now, lastSent) + Math.min(5000, MIN_INTERVAL_MS * retries);
        return true;
    }

    boolean takeIfReady(long now) {
        if (due < 0 || now < due) return false;
        due = -1;
        lastSent = now;
        return true;
    }

    boolean isPending() {
        return due >= 0;
    }

    void cancel() {
        due = -1;
    }
}
