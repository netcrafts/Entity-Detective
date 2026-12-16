package netcrafts.detective.query;

import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public record EntityLocateOptions(String type, MobQueryOptions.Scope scope, int range, boolean lazy, boolean detail) {
    public @Nullable String validationError() {
        if (type == null || type.isBlank() || type.length() > 256 || Identifier.tryParse(type) == null)
            return "entity-detective.locate.invalid_type";
        if (scope == null || (scope == MobQueryOptions.Scope.RANGE
                && (range < RangeFilter.MIN_RANGE_CHUNKS || range > RangeFilter.MAX_RANGE_CHUNKS)))
            return "entity-detective.mob.invalid_range";
        return null;
    }

    public String command() {
        if (validationError() != null) throw new IllegalStateException("Invalid entity locate query");
        var command = new StringBuilder("entitydetective entity locate ").append(type);
        if (scope == MobQueryOptions.Scope.RANGE) command.append(" --range ").append(range);
        if (lazy) command.append(" --lazy-only");
        if (scope != MobQueryOptions.Scope.ALL && scope != MobQueryOptions.Scope.RANGE)
            command.append(" --world ").append(scope.name().toLowerCase(Locale.ROOT));
        if (detail) command.append(" --detail");
        return command.toString();
    }
}
