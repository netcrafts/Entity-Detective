package netcrafts.detective.client;

import netcrafts.detective.query.EntityProfiler.DashboardKind;
import netcrafts.detective.query.EntityProfiler.DashboardRow;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileTableTest {
    private final DashboardRow cow = new DashboardRow(DashboardKind.ENTITY, "minecraft:cow", 100, 2);
    private final DashboardRow pig = new DashboardRow(DashboardKind.ENTITY, "minecraft:pig", 90, 1);
    private final DashboardRow hopper = new DashboardRow(DashboardKind.BLOCK_ENTITY, "minecraft:hopper", 20, 10);
    private final List<DashboardRow> rows = List.of(pig, hopper, cow);

    @Test
    void scheduledRatesPreserveInfrequentUpdatesWithoutChangingEntityCounts() {
        assertEquals("<0.01", ProfileTable.count(
                new DashboardRow(DashboardKind.SCHEDULED_FLUID, "minecraft:lava", 20, 1), 6000));
        assertEquals("0.01", ProfileTable.count(
                new DashboardRow(DashboardKind.SCHEDULED_BLOCK, "minecraft:repeater", 20, 1), 100));
        assertEquals("0.00", ProfileTable.count(
                new DashboardRow(DashboardKind.SCHEDULED_BLOCK, "minecraft:repeater", 0, 0), 100));
        assertEquals("1", ProfileTable.count(cow, 2));
    }

    @Test
    void onlyDroppedItemEntityOpensItemSummary() {
        assertTrue(ProfileTable.isDroppedItem(new DashboardRow(DashboardKind.ENTITY, "minecraft:item", 1, 1)));
        assertFalse(ProfileTable.isDroppedItem(new DashboardRow(DashboardKind.BLOCK_ENTITY, "minecraft:item", 1, 1)));
        assertFalse(ProfileTable.isDroppedItem(new DashboardRow(DashboardKind.ENTITY, "other:item", 1, 1)));
    }

    @Test
    void roundsAverageTickingCountsToWholeNumbers() {
        assertEquals(26, ProfileTable.roundedCount(2590, 100));
        assertEquals(25, ProfileTable.roundedCount(2549, 100));
        assertEquals(26, ProfileTable.roundedCount(2550, 100));
        assertEquals(0, ProfileTable.roundedCount(0, 100));
    }

    @Test
    void sortsAllColumnsByUnroundedValuesInBothDirections() {
        assertEquals(List.of(cow, pig, hopper), ProfileTable.sorted(rows, ProfileTable.Column.MSPT, false, "all"));
        assertEquals(List.of(hopper, pig, cow), ProfileTable.sorted(rows, ProfileTable.Column.MSPT, true, "all"));
        assertEquals(List.of(pig, cow, hopper), ProfileTable.sorted(rows, ProfileTable.Column.AVERAGE, false, "all"));
        assertEquals(List.of(hopper, cow, pig), ProfileTable.sorted(rows, ProfileTable.Column.AVERAGE, true, "all"));
        assertEquals(List.of(cow, hopper, pig), ProfileTable.sorted(rows, ProfileTable.Column.NAME, true, "all"));
        assertEquals(List.of(pig, hopper, cow), ProfileTable.sorted(rows, ProfileTable.Column.NAME, false, "all"));
        assertEquals(List.of(hopper, cow, pig), ProfileTable.sorted(rows, ProfileTable.Column.COUNT, false, "all"));
        assertEquals(List.of(pig, cow, hopper), ProfileTable.sorted(rows, ProfileTable.Column.COUNT, true, "all"));
    }

    @Test
    void includesDimensionForSingleTypeAndHandlesZeroCounts() {
        var dimension = new DashboardRow(DashboardKind.BLOCK_ENTITY, "minecraft:overworld", 0, 0);
        assertEquals("minecraft:hopper (minecraft:overworld)", ProfileTable.name(dimension, "minecraft:hopper"));
        assertEquals(0, ProfileTable.averageNanos(dimension));
        assertEquals("minecraft:hopper", ProfileTable.name(hopper, "all"));
    }
}
