package netcrafts.detective.query;

import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public record ProfileOptions(String type, int ticks, MobQueryOptions.Scope scope, int range, boolean debug) {
    public static ProfileOptions fromFields(String type, String ticks, MobQueryOptions.Scope scope,
                                            String range, boolean debug) {
        boolean hasRange = !range.isBlank();
        return new ProfileOptions(type, parseInteger(ticks), hasRange ? MobQueryOptions.Scope.RANGE : scope,
                hasRange ? parseInteger(range) : 0, debug);
    }

    private static int parseInteger(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public @Nullable String validationError() {
        if (type == null || type.isBlank() || (!type.equals("all") && Identifier.tryParse(type) == null)
                || type.length() > 256) return "entity-detective.profile.invalid_type";
        if (ticks < 20 || ticks > 6000) return "entity-detective.profile.invalid_ticks";
        if (scope == null || (scope == MobQueryOptions.Scope.RANGE
                && (range < RangeFilter.MIN_RANGE_CHUNKS || range > RangeFilter.MAX_RANGE_CHUNKS))) {
            return "entity-detective.mob.invalid_range";
        }
        if (debug && (type.equals("all") || scope != MobQueryOptions.Scope.ALL)) {
            return "entity-detective.profile.invalid_debug";
        }
        return null;
    }

    public String command() {
        if (validationError() != null) throw new IllegalStateException("Invalid profile options");
        StringBuilder command = new StringBuilder("entitydetective entity profile ").append(type);
        if (debug) command.append(" --debug");
        if (scope == MobQueryOptions.Scope.RANGE) command.append(" --range ").append(range);
        else if (scope != MobQueryOptions.Scope.ALL) {
            command.append(" --world ").append(scope.name().toLowerCase(Locale.ROOT));
        }
        return command.append(' ').append(ticks).toString();
    }
}
