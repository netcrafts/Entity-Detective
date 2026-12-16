package netcrafts.detective.client;

import netcrafts.detective.query.EntityProfiler;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;

final class ProfileTable {
    enum Column { MSPT, AVERAGE, NAME, COUNT }

    private ProfileTable() {}

    static boolean isDroppedItem(EntityProfiler.DashboardRow row) {
        return row.kind() == EntityProfiler.DashboardKind.ENTITY && row.label().equals("minecraft:item");
    }

    static String name(EntityProfiler.DashboardRow row, @Nullable String profiledType) {
        if (profiledType != null && !profiledType.equals("all")
                && (row.kind() == EntityProfiler.DashboardKind.DIMENSION
                || row.kind() == EntityProfiler.DashboardKind.BLOCK_ENTITY)) {
            return profiledType + " (" + row.label() + ")";
        }
        return row.label();
    }

    static List<EntityProfiler.DashboardRow> sorted(List<EntityProfiler.DashboardRow> rows, Column column,
                                                     boolean ascending, @Nullable String profiledType) {
        Comparator<EntityProfiler.DashboardRow> comparator = switch (column) {
            case MSPT -> Comparator.comparingLong(EntityProfiler.DashboardRow::nanos);
            case AVERAGE -> Comparator.comparingDouble(ProfileTable::averageNanos);
            case NAME -> Comparator.comparing(row -> name(row, profiledType), String.CASE_INSENSITIVE_ORDER);
            case COUNT -> Comparator.comparingLong(EntityProfiler.DashboardRow::count);
        };
        if (!ascending) comparator = comparator.reversed();
        return rows.stream().sorted(comparator.thenComparing(row -> name(row, profiledType))
                .thenComparing(EntityProfiler.DashboardRow::kind)).toList();
    }

    static double averageNanos(EntityProfiler.DashboardRow row) {
        return row.count() == 0 ? 0 : row.nanos() / (double) row.count();
    }

    static long roundedCount(long entityTicks, int ticks) {
        return Math.round(entityTicks / (double) ticks);
    }
}
