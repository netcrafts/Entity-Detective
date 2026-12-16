package netcrafts.detective.query;

import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

public record ItemQueryOptions(boolean locate, String type, MobQueryOptions.Scope scope, int range,
                               boolean lazy, boolean detail) {
    public @Nullable String validationError() {
        if (scope == null || (scope == MobQueryOptions.Scope.RANGE
                && (range < RangeFilter.MIN_RANGE_CHUNKS || range > RangeFilter.MAX_RANGE_CHUNKS)))
            return "entity-detective.mob.invalid_range";
        if (locate && (type == null || type.isBlank() || type.length() > 256 || Identifier.tryParse(type) == null))
            return "entity-detective.item.invalid_type";
        if (!locate && scope == MobQueryOptions.Scope.RANGE && lazy)
            return "entity-detective.item.invalid_combination";
        return null;
    }

    public String command() {
        if (validationError() != null) throw new IllegalStateException("Invalid item query");
        var command = new StringBuilder("entitydetective item");
        if (locate) command.append(" locate ").append(type);
        if (scope == MobQueryOptions.Scope.RANGE) command.append(" --range ").append(range);
        if (lazy) command.append(" --lazy-only");
        if (scope != MobQueryOptions.Scope.ALL && scope != MobQueryOptions.Scope.RANGE)
            command.append(" --world ").append(scope.name().toLowerCase(Locale.ROOT));
        if (detail) command.append(" --detail");
        return command.toString();
    }
}
