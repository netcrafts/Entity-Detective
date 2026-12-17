package netcrafts.detective.query;

import java.util.Locale;

public final class ProfileRate {
    private ProfileRate() {}

    public static String format(long count, int ticks) {
        double rate = count / (double) ticks;
        return rate > 0 && rate < 0.01 ? "<0.01" : String.format(Locale.ROOT, "%.2f", rate);
    }
}
