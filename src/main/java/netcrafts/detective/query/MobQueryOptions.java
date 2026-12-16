package netcrafts.detective.query;

import net.minecraft.world.entity.MobCategory;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

public record MobQueryOptions(String category, Scope scope, int range, boolean lazy,
                              boolean persistent, String persistenceType, boolean detail) {
    public enum Scope { ALL, OVERWORLD, NETHER, END, RANGE }

    public @Nullable String validationError() {
        if (category == null || Arrays.stream(MobCategory.values())
                .noneMatch(c -> c != MobCategory.MISC && c.getName().equals(category))) {
            return "entity-detective.mob.invalid_category";
        }
        if (scope == null || (scope == Scope.RANGE
                && (range < RangeFilter.MIN_RANGE_CHUNKS || range > RangeFilter.MAX_RANGE_CHUNKS))) {
            return "entity-detective.mob.invalid_range";
        }
        if (persistenceType == null || PersistenceType.fromCommandName(persistenceType) == null
                || (!persistent && !"all".equals(persistenceType))
                || (lazy && persistent && (!"all".equals(persistenceType)
                    || (scope != Scope.ALL && scope != Scope.RANGE)))) {
            return "entity-detective.mob.invalid_combination";
        }
        return null;
    }

    public String command() {
        if (validationError() != null) throw new IllegalStateException("Invalid mob query");
        StringBuilder result = new StringBuilder("entitydetective mob ").append(category);
        if (scope == Scope.RANGE) result.append(" --range ").append(range);
        if (lazy) result.append(" --lazy-only");
        if (persistent) {
            result.append(" --persistent");
            if (!lazy) result.append(" ").append(persistenceType);
        }
        if (scope != Scope.ALL && scope != Scope.RANGE) {
            result.append(" --world ").append(scope.name().toLowerCase(java.util.Locale.ROOT));
        }
        if (detail) result.append(" --detail");
        return result.toString();
    }
}
