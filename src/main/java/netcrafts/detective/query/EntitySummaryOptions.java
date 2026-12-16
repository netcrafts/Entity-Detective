package netcrafts.detective.query;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public record EntitySummaryOptions(MobQueryOptions.Scope scope, int range, boolean lazy,
                                   boolean persistent, boolean detail) {
    public @Nullable String validationError() {
        if (scope == null || (scope == MobQueryOptions.Scope.RANGE
                && (range < RangeFilter.MIN_RANGE_CHUNKS || range > RangeFilter.MAX_RANGE_CHUNKS))) {
            return "entity-detective.mob.invalid_range";
        }
        if ((scope == MobQueryOptions.Scope.RANGE && (lazy || persistent || detail))
                || (lazy && persistent && scope != MobQueryOptions.Scope.ALL)) {
            return "entity-detective.entity.invalid_combination";
        }
        return null;
    }

    public String command() {
        if (validationError() != null) throw new IllegalStateException("Invalid entity summary query");
        StringBuilder command = new StringBuilder("entitydetective entity");
        if (scope == MobQueryOptions.Scope.RANGE) command.append(" --range ").append(range);
        if (lazy) command.append(" --lazy-only");
        if (persistent) command.append(" --persistent");
        if (scope != MobQueryOptions.Scope.ALL && scope != MobQueryOptions.Scope.RANGE) {
            command.append(" --world ").append(scope.name().toLowerCase(Locale.ROOT));
        }
        if (detail) command.append(" --detail");
        return command.toString();
    }
}
