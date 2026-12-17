package netcrafts.detective.query;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityProfilerDashboardTest {
    @Test
    void combinedHotspotRanksChunkTotalsAndSeparatesCategories() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var profiler = EntityProfiler.INSTANCE;
        var owner = UUID.randomUUID();
        var connection = new Object();
        var result = new AtomicReference<List<EntityProfiler.ChunkHotspot>>();
        try {
            assertTrue(profiler.startCombinedHotspot(owner, connection, result::set, () -> {}));
            assertFalse(profiler.startCombinedHotspot(owner, connection, ignored -> {}, () -> {}));
            for (int i = 0; i < 12; i++)
                profiler.recordCombinedHotspot(Level.OVERWORLD, new BlockPos(i * 16, 0, 0),
                        EntityProfiler.DashboardKind.ENTITY, "minecraft:test", i + 1);
            for (var kind : List.of(EntityProfiler.DashboardKind.ENTITY, EntityProfiler.DashboardKind.BLOCK_ENTITY,
                    EntityProfiler.DashboardKind.SCHEDULED_BLOCK, EntityProfiler.DashboardKind.SCHEDULED_FLUID))
                profiler.recordCombinedHotspot(Level.NETHER, BlockPos.ZERO, kind, "minecraft:test", 10);
            profiler.recordCombinedHotspot(Level.NETHER, BlockPos.ZERO,
                    EntityProfiler.DashboardKind.ENTITY, "minecraft:test", 5);
            for (int i = 0; i < 19; i++) profiler.onServerTick(null);
            assertNull(result.get());
            profiler.onServerTick(null);
            assertEquals(10, result.get().size());
            var first = result.get().getFirst();
            assertEquals(Level.NETHER, first.dim());
            assertEquals(45, first.nanos());
            assertEquals(4, first.contributors().size());
            assertEquals(2, first.contributors().getFirst().count());
            assertEquals(12, result.get().get(1).nanos());
            assertEquals(4, result.get().getLast().nanos());
            assertTrue(profiler.startCombinedHotspot(owner, connection, result::set, () -> {}));
            for (int i = 0; i < 20; i++) profiler.onServerTick(null);
            assertTrue(result.get().isEmpty());
        } finally {
            profiler.cancelCombinedHotspot();
        }
    }

    @Test
    void cancelledAndFailedCombinedHotspotReleaseProfiler() {
        var profiler = EntityProfiler.INSTANCE;
        var owner = UUID.randomUUID();
        var connection = new Object();
        var failed = new AtomicBoolean();
        try {
            assertTrue(profiler.startCombinedHotspot(owner, connection, ignored -> {}, () -> {}));
            profiler.cancelDashboard(owner, new Object());
            assertFalse(profiler.startCombinedHotspot(owner, connection, ignored -> {}, () -> {}));
            profiler.cancelDashboard(owner, connection);
            assertTrue(profiler.startCombinedHotspot(null, null, ignored -> {}, () -> {}));
            profiler.cancelCombinedHotspot();
            assertTrue(profiler.startCombinedHotspot(owner, connection,
                    ignored -> { throw new IllegalStateException("test failure"); }, () -> failed.set(true)));
            for (int i = 0; i < 20; i++) profiler.onServerTick(null);
            assertTrue(failed.get());
            assertTrue(profiler.startCombinedHotspot(owner, connection, ignored -> {}, () -> {}));
        } finally {
            profiler.cancelCombinedHotspot();
        }
    }

    @Test
    void scheduledLocateObservesOnlyMatchingPositionsWithinScopeAndReleasesProfiler() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var profiler = EntityProfiler.INSTANCE;
        var owner = UUID.randomUUID();
        var connection = new Object();
        var result = new AtomicReference<EntityProfiler.ScheduledLocateResult>();
        try {
            assertTrue(profiler.startScheduledLocate(owner, connection, Blocks.REPEATER, null,
                    Level.OVERWORLD, new Vec3(0, 64, 0), 0, result::set, () -> {}));
            assertFalse(profiler.startDashboard(owner, connection, null, null, 1, null, null, 0,
                    false, ignored -> {}, () -> {}));
            profiler.observeScheduledBlock(Blocks.REPEATER, Level.OVERWORLD, new BlockPos(1, 64, 1));
            profiler.observeScheduledBlock(Blocks.REPEATER, Level.OVERWORLD, new BlockPos(1, 64, 1));
            profiler.observeScheduledBlock(Blocks.REPEATER, Level.OVERWORLD, new BlockPos(16, 64, 1));
            profiler.observeScheduledBlock(Blocks.REPEATER, Level.NETHER, new BlockPos(1, 64, 1));
            profiler.observeScheduledBlock(Blocks.STONE, Level.OVERWORLD, new BlockPos(2, 64, 2));
            profiler.observeScheduledFluid(Fluids.LAVA, Level.OVERWORLD, new BlockPos(3, 64, 3));
            for (int i = 0; i < 99; i++) profiler.onServerTick(null);
            assertNull(result.get());
            profiler.onServerTick(null);
            assertEquals(List.of(new EntityProfiler.ScheduledPosition(Level.OVERWORLD, new BlockPos(1, 64, 1))),
                    result.get().positions());
            assertFalse(result.get().truncated());
            assertTrue(profiler.startScheduledLocate(owner, connection, null, Fluids.LAVA,
                    null, null, 0, result::set, () -> {}));
            profiler.observeScheduledFluid(Fluids.LAVA, Level.OVERWORLD, BlockPos.ZERO);
            profiler.observeScheduledFluid(Fluids.LAVA, Level.NETHER, BlockPos.ZERO);
            for (int i = 0; i < 100; i++) profiler.onServerTick(null);
            assertEquals(2, result.get().positions().size());
            assertEquals(2, result.get().byDimension().size());
        } finally {
            profiler.cancelScheduledLocate();
        }
    }

    @Test
    void scheduledLocateBoundsUniquePositionsAndSupportsCancellation() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var profiler = EntityProfiler.INSTANCE;
        var result = new AtomicReference<EntityProfiler.ScheduledLocateResult>();
        var owner = UUID.randomUUID();
        var connection = new Object();
        try {
            assertTrue(profiler.startScheduledLocate(owner, connection, Blocks.REPEATER, null,
                    null, null, 0, result::set, () -> {}));
            for (int i = 0; i < EntityProfiler.MAX_SCHEDULED_POSITIONS; i++)
                profiler.observeScheduledBlock(Blocks.REPEATER, Level.OVERWORLD, new BlockPos(i, 0, 0));
            profiler.observeScheduledBlock(Blocks.REPEATER, Level.OVERWORLD, BlockPos.ZERO);
            profiler.observeScheduledBlock(Blocks.REPEATER, Level.OVERWORLD,
                    new BlockPos(EntityProfiler.MAX_SCHEDULED_POSITIONS, 0, 0));
            for (int i = 0; i < 100; i++) profiler.onServerTick(null);
            assertEquals(EntityProfiler.MAX_SCHEDULED_POSITIONS, result.get().positions().size());
            assertTrue(result.get().truncated());
            assertTrue(profiler.startScheduledLocate(owner, connection, Blocks.REPEATER, null,
                    null, null, 0, result::set, () -> {}));
            profiler.cancelDashboard(owner, connection);
            assertTrue(profiler.startDashboard(owner, connection, null, null, 1,
                    null, null, 0, false, ignored -> {}, () -> {}));
        } finally {
            profiler.cancelScheduledLocate();
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void scheduledTicksRespectScopeAndAreClearedBetweenSessions() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var profiler = EntityProfiler.INSTANCE;
        var result = new AtomicReference<EntityProfiler.DashboardSnapshot>();
        var owner = UUID.randomUUID();
        var connection = new Object();
        try {
            assertFalse(profiler.shouldTimeScheduledTick(Level.OVERWORLD, BlockPos.ZERO));
            assertTrue(profiler.startDashboard(owner, connection, null, null, 2, Level.OVERWORLD,
                    new Vec3(0, 64, 0), 0, false, result::set, () -> {}));
            assertTrue(profiler.shouldTimeScheduledTick(Level.OVERWORLD, new BlockPos(15, 64, 15)));
            assertFalse(profiler.shouldTimeScheduledTick(Level.OVERWORLD, new BlockPos(-1, 64, 0)));
            assertFalse(profiler.shouldTimeScheduledTick(Level.NETHER, BlockPos.ZERO));
            profiler.recordScheduledBlock(Blocks.REPEATER, 100);
            profiler.recordScheduledBlock(Blocks.REPEATER, 200);
            profiler.recordScheduledFluid(Fluids.LAVA, 500);
            profiler.onServerTick(null);
            profiler.onServerTick(null);
            assertEquals(EntityProfiler.DashboardKind.SCHEDULED_FLUID, result.get().rows().getFirst().kind());
            assertEquals("minecraft:lava", result.get().rows().getFirst().label());
            assertEquals(2, result.get().rows().get(1).count());
            assertEquals(300, result.get().rows().get(1).nanos());
            assertTrue(profiler.startDashboard(owner, connection, null, null, 1, null, null, 0,
                    false, result::set, () -> {}));
            assertTrue(profiler.shouldTimeScheduledTick(Level.NETHER, BlockPos.ZERO));
            profiler.onServerTick(null);
            assertTrue(result.get().rows().isEmpty());
            var pig = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.fromNamespaceAndPath("minecraft", "pig"))
                    .orElseThrow();
            assertTrue(profiler.startDashboard(owner, connection, pig,
                    null, 1, null, null, 0, false, result::set, () -> {}));
            assertFalse(profiler.shouldTimeScheduledTick(Level.OVERWORLD, BlockPos.ZERO));
            profiler.onServerTick(null);
            assertTrue(profiler.startDashboardHotspot(owner, connection, 0, ignored -> {}, () -> {}));
            assertFalse(profiler.shouldTimeScheduledTick(Level.OVERWORLD, BlockPos.ZERO));
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void dashboardHotspotUsesTheCommandRankingAndThreshold() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var profiler = EntityProfiler.INSTANCE;
        var result = new AtomicReference<java.util.List<EntityProfiler.HotspotResult>>();
        var pig = Identifier.fromNamespaceAndPath("minecraft", "pig");
        var cow = Identifier.fromNamespaceAndPath("minecraft", "cow");
        var owner = UUID.randomUUID();
        var connection = new Object();
        try {
            assertTrue(profiler.startDashboardHotspot(owner, connection, 2.0, result::set,
                    () -> { throw new AssertionError("Hotspot failed"); }));
            assertFalse(profiler.startDashboard(UUID.randomUUID(), new Object(), null, null, 20, null, null, 0,
                    false, ignored -> {}, () -> {}));
            profiler.cancelDashboard(owner, new Object());
            for (int x = 0; x < 6; x++) {
                var dimension = x == 5 ? Level.NETHER : Level.OVERWORLD;
                profiler.recordHotspotMeasurement(dimension, new ChunkPos(x, 0), pig, (x + 2) * 20_000_000L);
            }
            profiler.recordHotspotMeasurement(Level.NETHER, new ChunkPos(5, 0), cow, 120_000_000L);
            for (int i = 0; i < 19; i++) profiler.onServerTick(null);
            assertNull(result.get());
            profiler.onServerTick(null);
            assertNotNull(result.get());
            assertEquals(5, result.get().size());
            assertEquals(Level.NETHER, result.get().getFirst().dim());
            assertEquals(pig, result.get().getFirst().typeId());
            assertEquals(7.0, result.get().getFirst().mspt());
            assertEquals(1, result.get().getFirst().count());
            assertEquals(3.0, result.get().getLast().mspt());

            assertTrue(profiler.startDashboardHotspot(owner, connection, 2.0, result::set,
                    () -> { throw new AssertionError("Hotspot failed"); }));
            profiler.recordHotspotMeasurement(Level.OVERWORLD, new ChunkPos(0, 0), pig, 40_000_000);
            profiler.recordHotspotMeasurement(Level.OVERWORLD, new ChunkPos(1, 0), pig, 39_000_000);
            for (int i = 0; i < 20; i++) profiler.onServerTick(null);
            assertEquals(1, result.get().size());
            assertEquals(2.0, result.get().getFirst().mspt());
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void failedOrCancelledDashboardHotspotReleasesProfiler() {
        var profiler = EntityProfiler.INSTANCE;
        var owner = UUID.randomUUID();
        var connection = new Object();
        var failed = new AtomicBoolean();
        try {
            assertTrue(profiler.startDashboardHotspot(owner, connection, 0,
                    ignored -> { throw new IllegalStateException("test failure"); }, () -> failed.set(true)));
            for (int i = 0; i < 20; i++) profiler.onServerTick(null);
            assertTrue(failed.get());
            assertTrue(profiler.startDashboardHotspot(owner, connection, 0, ignored -> {}, () -> {}));
            profiler.cancelDashboard(owner, connection);
            assertTrue(profiler.startDashboard(owner, connection, null, null, 20, null, null, 0,
                    false, ignored -> {}, () -> {}));
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void playerProfileCapturesDimensionAndTwentyOneByTwentyOneChunkArea() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var profiler = EntityProfiler.INSTANCE;
        try {
            assertTrue(profiler.startDashboard(UUID.randomUUID(), new Object(), null, null, 100,
                    Level.NETHER, new Vec3(-16.1, 64, 32.5), 10, false, ignored -> {}, () -> {}));
            int included = 0;
            for (int x = -13; x <= 9; x++) {
                for (int z = -9; z <= 13; z++) {
                    if (profiler.containsChunk(Level.NETHER, x, z)) included++;
                    assertFalse(profiler.containsChunk(Level.OVERWORLD, x, z));
                }
            }
            assertEquals(441, included);
            assertTrue(profiler.containsChunk(Level.NETHER, -12, -8));
            assertTrue(profiler.containsChunk(Level.NETHER, 8, 12));
            assertFalse(profiler.containsChunk(Level.NETHER, -13, 2));
            assertFalse(profiler.containsChunk(Level.NETHER, 8, 13));
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void reportsCompletionFailuresAndReleasesProfiler() {
        var profiler = EntityProfiler.INSTANCE;
        var failed = new AtomicBoolean();
        try {
            assertTrue(profiler.startDashboard(UUID.randomUUID(), new Object(), null, null, 1, null, null, 0,
                    false, ignored -> { throw new IllegalStateException("test failure"); }, () -> failed.set(true)));
            profiler.onServerTick(null);
            assertTrue(failed.get());
            assertTrue(profiler.startDashboard(UUID.randomUUID(), new Object(), null, null, 1, null, null, 0,
                    false, ignored -> {}, () -> {}));
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void debugSnapshotCountsBlockEntityPositions() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var hopper = BuiltInRegistries.BLOCK_ENTITY_TYPE
                .getOptional(Identifier.fromNamespaceAndPath("minecraft", "hopper")).orElseThrow();
        var profiler = EntityProfiler.INSTANCE;
        var result = new AtomicReference<EntityProfiler.DashboardSnapshot>();
        try {
            assertTrue(profiler.startDashboard(UUID.randomUUID(), new Object(), null, hopper, 2, null, null, 0,
                    true, result::set, () -> { throw new AssertionError("Profile failed"); }));
            profiler.recordByBlockEntityType(hopper, 0, null, new BlockPos(1, 64, 2));
            profiler.recordByBlockEntityType(hopper, 0, null, new BlockPos(1, 64, 2));
            profiler.recordByBlockEntityType(hopper, 0, null, new BlockPos(3, 64, 4));
            profiler.onServerTick(null);
            profiler.onServerTick(null);
            assertNotNull(result.get());
            assertTrue(result.get().debug());
            assertEquals("1, 64, 2", result.get().rows().getFirst().label());
            assertEquals(2, result.get().rows().getFirst().count());
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void capturesAndSortsActualTypeMeasurements() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var profiler = EntityProfiler.INSTANCE;
        var result = new AtomicReference<EntityProfiler.DashboardSnapshot>();
        var pig = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.fromNamespaceAndPath("minecraft", "pig")).orElseThrow();
        var cow = BuiltInRegistries.ENTITY_TYPE.getOptional(Identifier.fromNamespaceAndPath("minecraft", "cow")).orElseThrow();
        try {
            assertTrue(profiler.startDashboard(UUID.randomUUID(), new Object(), null, null, 2, null, null, 0,
                    false, result::set, () -> { throw new AssertionError("Profile failed"); }));
            profiler.recordByType(pig, 1_000_000);
            profiler.recordByType(cow, 3_000_000);
            profiler.recordByType(pig, 1_000_000);
            profiler.onServerTick(null);
            profiler.onServerTick(null);
            assertNotNull(result.get());
            assertEquals("minecraft:cow", result.get().rows().getFirst().label());
            assertEquals(3_000_000, result.get().rows().getFirst().nanos());
            assertEquals(2, result.get().rows().get(1).count());
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }

    @Test
    void oneSessionRunsToCompletionAndCannotBeCancelledByAnotherPlayer() {
        var profiler = EntityProfiler.INSTANCE;
        var owner = UUID.randomUUID();
        var other = UUID.randomUUID();
        var ownerConnection = new Object();
        var otherConnection = new Object();
        var result = new AtomicReference<EntityProfiler.DashboardSnapshot>();
        try {
            assertTrue(profiler.startDashboard(owner, ownerConnection, null, null, 2, null, null, 0,
                    false, result::set, () -> { throw new AssertionError("Profile failed"); }));
            assertFalse(profiler.startDashboard(other, otherConnection, null, null, 2, null, null, 0,
                    false, ignored -> {}, () -> {}));
            profiler.cancelDashboard(other, otherConnection);
            profiler.cancelDashboard(owner, otherConnection);
            profiler.onServerTick(null);
            assertNull(result.get());
            profiler.onServerTick(null);
            assertNotNull(result.get());
            assertEquals(2, result.get().ticks());
            assertTrue(result.get().rows().isEmpty());
            assertTrue(profiler.startDashboard(other, otherConnection, null, null, 2, null, null, 0,
                    false, ignored -> {}, () -> {}));
            profiler.cancelDashboard(other, otherConnection);
            assertTrue(profiler.startDashboard(owner, ownerConnection, null, null, 2, null, null, 0,
                    false, ignored -> {}, () -> {}));
        } finally {
            profiler.cancelDashboard(null, null);
        }
    }
}
