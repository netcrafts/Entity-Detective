package netcrafts.detective.query;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.BlockPos;

import netcrafts.detective.access.ChunkMapAccessor;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@SuppressWarnings({"null", "java:S2589"})
public class EntityQuery {

    public record QueryResult(ChunkPos chunkPos, List<Entity> entities) {}

    /** Locate result for block entities: one entry per occupied chunk. */
    public record BELocateResult(ChunkPos chunkPos, List<BlockPos> positions) {}

    public record AvailableType(Identifier id, boolean blockEntity) {}

    public static List<AvailableType> availableTypes(ServerLevel world, boolean items, boolean lazyOnly,
                                                      @Nullable Vec3 centre, int chunkRange) {
        int cx = centre == null ? 0 : toChunkCoord(centre.x);
        int cz = centre == null ? 0 : toChunkCoord(centre.z);
        var types = new java.util.HashSet<AvailableType>();
        var entities = new ArrayList<Entity>();
        world.getEntities(EntityTypeTest.forClass(Entity.class),
                entity -> (!items || entity instanceof ItemEntity)
                        && (centre == null || inChunkRange(entity, cx, cz, chunkRange))
                        && (!lazyOnly || ChunkStatusUtil.isLazy(world, entity)), entities);
        for (var entity : entities) {
            Identifier id = items && entity instanceof ItemEntity item ? itemEntityKey(item)
                    : BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (id != null) types.add(new AvailableType(id, false));
        }
        if (!items) {
            ((ChunkMapAccessor) world.getChunkSource().chunkMap)
                    .detective_allChunksWithAtLeastStatus(ChunkStatus.FULL).forEach(holder -> {
                        var chunk = holder.getTickingChunk();
                        if (chunk == null) return;
                        var pos = chunk.getPos();
                        if (centre != null && !inChunkRange(pos, cx, cz, chunkRange)) return;
                        for (var blockPos : chunk.getBlockEntitiesPos()) {
                            var block = chunk.getBlockEntity(blockPos);
                            if (block == null) continue;
                            Identifier id = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(block.getType());
                            if (id != null) types.add(new AvailableType(id, true));
                        }
                    });
        }
        return List.copyOf(types);
    }

    /**
     * Summary row for item_summary: one entry per distinct item type.
     *
     * @param itemId      registry key, e.g. minecraft:cobblestone
     * @param entityCount number of ItemEntity instances
     * @param itemTotal   sum of ItemStack.getCount() across all those entities
     */
    public record ItemTypeCount(Identifier itemId, long entityCount, long itemTotal) {}

    /**
     * Summary row for entity_summary: one entry per distinct entity type.
     *
     * @param typeId registry key, e.g. minecraft:zombie
     * @param count  number of loaded entities of this type
     */
    public record EntityTypeCount(Identifier typeId, long count) {}

    /**
     * Finds all entities of the given MobCategory in the given dimension.
     */
    public static List<QueryResult> findEntities(
            ServerLevel world,
            MobCategory category,
            boolean lazyOnly,
            boolean includePersistent,
            PersistenceType subType) {

        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();

        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(
            EntityTypeTest.forClass(Entity.class),
            entity -> {
                if (entity.getType().getCategory() != category) return false;

                boolean isPersistent = entity instanceof Mob mob
                        && (mob.isPersistenceRequired()
                            || mob.requiresCustomPersistence()
                            || mob.isPassenger()
                            || mob.isLeashed());

                if (includePersistent) {
                    return isPersistent && (subType == PersistenceType.ALL || subType.matches(entity));
                } else {
                    return !isPersistent;
                }
            },
            matched
        );

        for (Entity entity : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, entity)) continue;
            ChunkPos pos = ChunkPos.containing(entity.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(entity);
        }

        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    /**
     * Finds all entities of the given EntityType in the given dimension,
     * grouped by chunk.
     */
    public static List<QueryResult> findByType(
            ServerLevel world,
            EntityType<?> entityType,
            boolean lazyOnly) {

        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(
            EntityTypeTest.forClass(Entity.class),
            entity -> entity.getType() == entityType,
            matched
        );

        for (Entity entity : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, entity)) continue;
            ChunkPos pos = ChunkPos.containing(entity.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(entity);
        }

        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    /**
     * Counts all loaded entities in the given dimension, grouped by entity type.
     * Results are sorted descending by count.
     * Entities whose registry key is null (unregistered modded entities) are skipped.
     */
    public static List<EntityTypeCount> countEntitiesByType(ServerLevel world, boolean persistentOnly) {
        ArrayList<Entity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (persistentOnly) {
                return entity instanceof Mob mob
                        && (mob.isPersistenceRequired()
                            || mob.requiresCustomPersistence()
                            || mob.isPassenger()
                            || mob.isLeashed());
            }
            return true;
        }, all);

        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (Entity entity : all) {
            @Nullable Identifier key = entityTypeKey(entity);
            if (key == null) continue;
            counts.computeIfAbsent(key, k -> new long[]{0L})[0] += 1;
        }

        return counts.entrySet().stream()
                .map(e -> new EntityTypeCount(e.getKey(), e.getValue()[0]))
                .sorted(Comparator.<EntityTypeCount>comparingLong(r -> -r.count()))
                .toList();
    }

    /**
     * Counts all loaded item entities in the given dimension, grouped by item type.
     * Each row contains both entity count and total item count (stack × quantity).
     * Results are sorted descending by item total.
     * Items whose registry key is null (unregistered modded items) are skipped.
     */
    public static List<ItemTypeCount> countItemsByType(ServerLevel world) {
        ArrayList<ItemEntity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(ItemEntity.class), e -> true, all);

        // entity count and item total keyed by Identifier
        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (ItemEntity ie : all) {
            @Nullable Identifier key = itemEntityKey(ie);
            if (key == null) continue;
            long[] row = counts.computeIfAbsent(key, k -> new long[]{0L, 0L});
            row[0] += 1;                       // entity count
            row[1] += ie.getItem().getCount(); // item total
        }

        return counts.entrySet().stream()
                .map(e -> new ItemTypeCount(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .sorted(Comparator.<ItemTypeCount>comparingLong(r -> -r.itemTotal()))
                .toList();
    }

    /**
     * Finds all item entities in the given dimension matching the given item ID,
     * grouped by chunk, sorted descending by entity count per chunk.
     * Used for /entitydetective item locate.
     *
     * @param lazyOnly if true, only include items in lazy (non-block-ticking) chunks
     */
    public static List<QueryResult> findItemsByType(ServerLevel world, Identifier itemId, boolean lazyOnly) {
        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<ItemEntity> matched = new ArrayList<>();
        world.getEntities(
            EntityTypeTest.forClass(ItemEntity.class),
            ie -> {
                @Nullable Identifier key = BuiltInRegistries.ITEM.getKey(ie.getItem().getItem());
                return itemId.equals(key);
            },
            matched
        );

        for (ItemEntity ie : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, ie)) continue;
            ChunkPos pos = ChunkPos.containing(ie.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(ie);
        }

        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    /**
     * Counts all entities of the given MobCategory in the given dimension, grouped by entity type.
     * If persistent is true, only counts persistent mobs; otherwise excludes them.
     */
    public static List<EntityTypeCount> countEntitiesByCategory(
            ServerLevel world, MobCategory category, boolean persistent, PersistenceType subType) {
        ArrayList<Entity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistent == isPersistent && (subType == PersistenceType.ALL || !persistent || subType.matches(entity));
        }, all);

        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (Entity entity : all) {
            @Nullable Identifier key = entityTypeKey(entity);
            if (key == null) continue;
            counts.computeIfAbsent(key, k -> new long[]{0L})[0] += 1;
        }

        return counts.entrySet().stream()
                .map(e -> new EntityTypeCount(e.getKey(), e.getValue()[0]))
                .sorted(Comparator.<EntityTypeCount>comparingLong(r -> -r.count()))
                .toList();
    }

    /**
     * Counts entities of the given MobCategory in lazy chunks, grouped by entity type.
     * If persistentOnly is true, counts only persistent mobs; otherwise counts all lazy
     * mobs (including persistent ones, matching what the old flat-list showed).
     * Results are sorted descending by count.
     */
    public static List<EntityTypeCount> countLazyByCategory(
            ServerLevel world, MobCategory category, boolean persistentOnly, PersistenceType subType) {
        ArrayList<Entity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            if (!ChunkStatusUtil.isLazy(world, entity)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistentOnly == isPersistent && (subType == PersistenceType.ALL || !persistentOnly || subType.matches(entity));
        }, all);
        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (Entity entity : all) {
            @Nullable Identifier key = entityTypeKey(entity);
            if (key == null) continue;
            counts.computeIfAbsent(key, k -> new long[]{0L})[0] += 1;
        }
        return counts.entrySet().stream()
                .map(e -> new EntityTypeCount(e.getKey(), e.getValue()[0]))
                .sorted(Comparator.<EntityTypeCount>comparingLong(r -> -r.count()))
                .toList();
    }

    /**
     * Counts all entity types in lazy chunks.
     * If persistentOnly is true, counts only persistent mobs.
     * Results are sorted descending by count.
     */
    public static List<EntityTypeCount> countLazyEntities(ServerLevel world, boolean persistentOnly) {
        ArrayList<Entity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (!ChunkStatusUtil.isLazy(world, entity)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistentOnly == isPersistent;
        }, all);
        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (Entity entity : all) {
            @Nullable Identifier key = entityTypeKey(entity);
            if (key == null) continue;
            counts.computeIfAbsent(key, k -> new long[]{0L})[0] += 1;
        }
        return counts.entrySet().stream()
                .map(e -> new EntityTypeCount(e.getKey(), e.getValue()[0]))
                .sorted(Comparator.<EntityTypeCount>comparingLong(r -> -r.count()))
                .toList();
    }

    /**
     * Counts item entities in lazy chunks, grouped by item type.
     * Each row contains entity count and total item count (stack × quantity).
     * Results are sorted descending by item total.
     */
    public static List<ItemTypeCount> countLazyItemsByType(ServerLevel world) {
        ArrayList<ItemEntity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(ItemEntity.class),
                ie -> ChunkStatusUtil.isLazy(world, ie), all);
        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (ItemEntity ie : all) {
            @Nullable Identifier key = itemEntityKey(ie);
            if (key == null) continue;
            long[] row = counts.computeIfAbsent(key, k -> new long[]{0L, 0L});
            row[0] += 1;
            row[1] += ie.getItem().getCount();
        }
        return counts.entrySet().stream()
                .map(e -> new ItemTypeCount(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .sorted(Comparator.<ItemTypeCount>comparingLong(r -> -r.itemTotal()))
                .toList();
    }

    /**
     * Returns all lazy entities of the given MobCategory, sorted by squared XZ distance
     * from spawn (0, 0). If persistent is true, also applies persistent filter.
     */
    public static List<Entity> findLazyByCategory(
            ServerLevel world, MobCategory category, boolean persistent) {
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            if (!ChunkStatusUtil.isLazy(world, entity)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistent == isPersistent;
        }, matched);
        matched.sort(Comparator.comparingDouble(e -> e.getX() * e.getX() + e.getZ() * e.getZ()));
        return matched;
    }

    /**
     * Returns lazy entities in the given dimension, sorted by squared XZ distance from spawn.
     * If persistentOnly is true, only returns persistent mobs.
     */
    public static List<Entity> findLazyEntities(ServerLevel world, boolean persistentOnly) {
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (!ChunkStatusUtil.isLazy(world, entity)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistentOnly == isPersistent;
        }, matched);
        matched.sort(Comparator.comparingDouble(e -> e.getX() * e.getX() + e.getZ() * e.getZ()));
        return matched;
    }

    /**
     * Returns all persistent entities of the given MobCategory across all loaded chunks,
     * sorted by squared XZ distance from spawn (0, 0).
     */
    public static List<Entity> findPersistentByCategory(
            ServerLevel world, MobCategory category) {
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            return entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
        }, matched);
        matched.sort(Comparator.comparingDouble(e -> e.getX() * e.getX() + e.getZ() * e.getZ()));
        return matched;
    }

    /**
     * Returns all persistent entities of any type across all loaded chunks,
     * sorted by squared XZ distance from spawn (0, 0).
     */
    public static List<Entity> findPersistentEntities(ServerLevel world) {
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class),
                entity -> entity instanceof Mob mob
                        && (mob.isPersistenceRequired()
                            || mob.requiresCustomPersistence()
                            || mob.isPassenger()
                            || mob.isLeashed()),
                matched);
        matched.sort(Comparator.comparingDouble(e -> e.getX() * e.getX() + e.getZ() * e.getZ()));
        return matched;
    }

    /**
     * Returns all lazy item entities in the given dimension, sorted by squared XZ distance
     * from spawn (0, 0).
     */
    public static List<Entity> findLazyItemEntities(ServerLevel world) {
        ArrayList<ItemEntity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(ItemEntity.class),
                ie -> ChunkStatusUtil.isLazy(world, ie), all);
        List<Entity> result = new ArrayList<>(all);
        result.sort(Comparator.comparingDouble(e -> e.getX() * e.getX() + e.getZ() * e.getZ()));
        return result;
    }

    // -------------------------------------------------------------------------
    // Range-filtered query variants (chunk-square check)
    // All accept Vec3 centre and int chunkRange.
    // --range N covers a (2N+1) x (2N+1) square of chunks centred on the player's chunk.
    // -------------------------------------------------------------------------

    /** Returns the chunk coordinate for a world-space coordinate. */
    private static int toChunkCoord(double worldCoord) {
        return (int) Math.floor(worldCoord) >> 4;
    }

    /** Returns true if the entity's chunk is within chunkRange of (pcx, pcz). */
    private static boolean inChunkRange(Entity entity, int pcx, int pcz, int chunkRange) {
        return inChunkRange(ChunkPos.containing(entity.blockPosition()), pcx, pcz, chunkRange);
    }

    static boolean inChunkRange(ChunkPos chunk, int pcx, int pcz, int chunkRange) {
        return Math.abs(chunk.x() - pcx) <= chunkRange && Math.abs(chunk.z() - pcz) <= chunkRange;
    }

    /** Registry key lookup declared @Nullable to allow defensive null checks (modded entities may be unregistered). */
    private static @Nullable Identifier entityTypeKey(Entity entity) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
    }

    /** Registry key lookup declared @Nullable to allow defensive null checks (modded items may be unregistered). */
    private static @Nullable Identifier itemEntityKey(ItemEntity ie) {
        return BuiltInRegistries.ITEM.getKey(ie.getItem().getItem());
    }

    /**
     * Counts entities of the given MobCategory within chunkRange of centre, by entity type.
     * Used by mob &lt;category&gt; --range (summary mode).
     */
    public static List<EntityTypeCount> countEntitiesByCategoryInRange(
            ServerLevel world,
            MobCategory category,
            boolean persistent,
            PersistenceType subType,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        ArrayList<Entity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            if (!inChunkRange(entity, pcx, pcz, chunkRange)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistent == isPersistent && (subType == PersistenceType.ALL || !persistent || subType.matches(entity));
        }, all);

        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (Entity entity : all) {
            @Nullable Identifier key = entityTypeKey(entity);
            if (key == null) continue;
            counts.computeIfAbsent(key, k -> new long[]{0L})[0] += 1;
        }
        return counts.entrySet().stream()
                .map(e -> new EntityTypeCount(e.getKey(), e.getValue()[0]))
                .sorted(Comparator.<EntityTypeCount>comparingLong(r -> -r.count()))
                .toList();
    }

    /**
     * Counts entities of the given MobCategory in lazy chunks within chunkRange of centre,
     * grouped by entity type. Used by mob &lt;category&gt; --range --lazy-only (summary mode).
     * If persistentOnly is true, counts only persistent mobs.
     */
    public static List<EntityTypeCount> countLazyByCategoryInRange(
            ServerLevel world,
            MobCategory category,
            boolean persistentOnly,
            PersistenceType subType,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        ArrayList<Entity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            if (!inChunkRange(entity, pcx, pcz, chunkRange)) return false;
            if (!ChunkStatusUtil.isLazy(world, entity)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistentOnly == isPersistent && (subType == PersistenceType.ALL || !persistentOnly || subType.matches(entity));
        }, all);
        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (Entity entity : all) {
            @Nullable Identifier key = entityTypeKey(entity);
            if (key == null) continue;
            counts.computeIfAbsent(key, k -> new long[]{0L})[0] += 1;
        }
        return counts.entrySet().stream()
                .map(e -> new EntityTypeCount(e.getKey(), e.getValue()[0]))
                .sorted(Comparator.<EntityTypeCount>comparingLong(r -> -r.count()))
                .toList();
    }

    /**
     * Returns lazy entities of the given category within chunkRange of centre.
     * Used by mob &lt;category&gt; --range --lazy-only.
     */
    public static List<Entity> findLazyByCategoryInRange(
            ServerLevel world,
            MobCategory category,
            boolean persistent,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            if (!inChunkRange(entity, pcx, pcz, chunkRange)) return false;
            if (!ChunkStatusUtil.isLazy(world, entity)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistent == isPersistent;
        }, matched);
        matched.sort(Comparator.comparingDouble(e -> e.getX() * e.getX() + e.getZ() * e.getZ()));
        return matched;
    }

    /**
     * Returns persistent entities of the given category within chunkRange of centre.
     * Used by mob &lt;category&gt; --range --persistent.
     */
    public static List<Entity> findPersistentByCategoryInRange(
            ServerLevel world,
            MobCategory category,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            if (!inChunkRange(entity, pcx, pcz, chunkRange)) return false;
            return entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
        }, matched);
        matched.sort(Comparator.comparingDouble(e -> e.getX() * e.getX() + e.getZ() * e.getZ()));
        return matched;
    }

    /**
     * Finds entities of the given EntityType within chunkRange of centre, grouped by chunk.
     * Used by entity locate &lt;type&gt; --range.
     */
    public static List<QueryResult> findByTypeInRange(
            ServerLevel world,
            EntityType<?> entityType,
            boolean lazyOnly,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType() != entityType) return false;
            return inChunkRange(entity, pcx, pcz, chunkRange);
        }, matched);

        for (Entity entity : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, entity)) continue;
            ChunkPos pos = ChunkPos.containing(entity.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(entity);
        }
        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    // -------------------------------------------------------------------------
    // Block entity locate
    // -------------------------------------------------------------------------

    /**
     * Finds all loaded block entities of the given type in the given dimension,
     * grouped by chunk, sorted descending by count per chunk.
     */
    public static List<BELocateResult> findBlockEntitiesByType(
            ServerLevel world, BlockEntityType<?> targetType, boolean tickingOnly) {

        Map<ChunkPos, List<BlockPos>> byChunk = new HashMap<>();
        ((ChunkMapAccessor) world.getChunkSource().chunkMap)
                .detective_allChunksWithAtLeastStatus(ChunkStatus.FULL)
                .forEach(holder -> {
                    LevelChunk chunk = holder.getTickingChunk();
                    if (chunk == null) return;
                    ChunkPos chunkPos = chunk.getPos();
                    if (tickingOnly && !world.shouldTickBlocksAt(chunkPos.pack())) return;
                    chunk.getBlockEntitiesPos().forEach(pos -> {
                        BlockEntity be = chunk.getBlockEntity(pos);
                        if (be == null || be.getType() != targetType) return;
                        byChunk.computeIfAbsent(chunkPos, k -> new ArrayList<>()).add(pos);
                    });
                });
        return byChunk.entrySet().stream()
                .map(e -> new BELocateResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.positions().size()))
                .toList();
    }

    /**
     * Finds block entities of the given type within chunkRange of centre, grouped by chunk.
     * Used by entity locate &lt;be_type&gt; --range.
     */
    public static List<BELocateResult> findBlockEntitiesByTypeInRange(
            ServerLevel world, BlockEntityType<?> targetType, Vec3 centre, int chunkRange,
            boolean tickingOnly) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        Map<ChunkPos, List<BlockPos>> byChunk = new HashMap<>();
        ((ChunkMapAccessor) world.getChunkSource().chunkMap)
                .detective_allChunksWithAtLeastStatus(ChunkStatus.FULL)
                .forEach(holder -> {
                    LevelChunk chunk = holder.getTickingChunk();
                    if (chunk == null) return;
                    ChunkPos chunkPos = chunk.getPos();
                    if (!inChunkRange(chunkPos, pcx, pcz, chunkRange)) return;
                    if (tickingOnly && !world.shouldTickBlocksAt(chunkPos.pack())) return;
                    chunk.getBlockEntitiesPos().forEach(pos -> {
                        BlockEntity be = chunk.getBlockEntity(pos);
                        if (be == null || be.getType() != targetType) return;
                        byChunk.computeIfAbsent(chunkPos, k -> new ArrayList<>()).add(pos);
                    });
                });
        return byChunk.entrySet().stream()
                .map(e -> new BELocateResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.positions().size()))
                .toList();
    }

    /**
     * Counts ALL entity types within chunkRange of centre.
     * Used by entity summary --range (census query).
     */
    public static List<EntityTypeCount> countAllEntitiesInRange(
            ServerLevel world,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        ArrayList<Entity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class),
                entity -> inChunkRange(entity, pcx, pcz, chunkRange), all);

        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (Entity entity : all) {
            @Nullable Identifier key = entityTypeKey(entity);
            if (key == null) continue;
            counts.computeIfAbsent(key, k -> new long[]{0L})[0] += 1;
        }
        return counts.entrySet().stream()
                .map(e -> new EntityTypeCount(e.getKey(), e.getValue()[0]))
                .sorted(Comparator.<EntityTypeCount>comparingLong(r -> -r.count()))
                .toList();
    }

    /**
     * Counts item entities within chunkRange of centre, grouped by item type.
     * Used by item --range.
     */
    public static List<ItemTypeCount> countItemsByTypeInRange(
            ServerLevel world,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        ArrayList<ItemEntity> all = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(ItemEntity.class),
                ie -> inChunkRange(ie, pcx, pcz, chunkRange), all);

        Map<Identifier, long[]> counts = new LinkedHashMap<>();
        for (ItemEntity ie : all) {
            @Nullable Identifier key = itemEntityKey(ie);
            if (key == null) continue;
            long[] row = counts.computeIfAbsent(key, k -> new long[]{0L, 0L});
            row[0] += 1;
            row[1] += ie.getItem().getCount();
        }
        return counts.entrySet().stream()
                .map(e -> new ItemTypeCount(e.getKey(), e.getValue()[0], e.getValue()[1]))
                .sorted(Comparator.<ItemTypeCount>comparingLong(r -> -r.itemTotal()))
                .toList();
    }

    /**
     * Finds entities of the given MobCategory within chunkRange of centre, grouped by chunk.
     * Used by mob &lt;category&gt; --range --detail.
     * persistentOnly=true  → only persistent mobs
     * persistentOnly=false → only non-persistent mobs
     */
    public static List<QueryResult> findByCategoryInRange(
            ServerLevel world,
            MobCategory category,
            boolean lazyOnly,
            boolean persistentOnly,
            PersistenceType subType,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (entity.getType().getCategory() != category) return false;
            if (!inChunkRange(entity, pcx, pcz, chunkRange)) return false;
            boolean isPersistent = entity instanceof Mob mob
                    && (mob.isPersistenceRequired()
                        || mob.requiresCustomPersistence()
                        || mob.isPassenger()
                        || mob.isLeashed());
            return persistentOnly == isPersistent && (subType == PersistenceType.ALL || !persistentOnly || subType.matches(entity));
        }, matched);

        for (Entity entity : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, entity)) continue;
            ChunkPos pos = ChunkPos.containing(entity.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(entity);
        }
        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    /**
     * Finds all entities of any type, grouped by chunk.
     * Used by entity --detail and entity --lazy-only --detail.
     * persistentOnly=true  → only persistent mobs
     * persistentOnly=false → all entities (not filtered by persistence)
     */
    public static List<QueryResult> findAllEntitiesGrouped(
            ServerLevel world,
            boolean lazyOnly,
            boolean persistentOnly) {

        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<Entity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(Entity.class), entity -> {
            if (persistentOnly) {
                return entity instanceof Mob mob
                        && (mob.isPersistenceRequired()
                            || mob.requiresCustomPersistence()
                            || mob.isPassenger()
                            || mob.isLeashed());
            }
            return true;
        }, matched);

        for (Entity entity : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, entity)) continue;
            ChunkPos pos = ChunkPos.containing(entity.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(entity);
        }
        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    /**
     * Finds all item entities, optionally limited to lazy chunks, grouped by chunk.
     * Used by item --detail and item --lazy-only --detail.
     */
    public static List<QueryResult> findAllItemEntitiesGrouped(ServerLevel world, boolean lazyOnly) {
        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<ItemEntity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(ItemEntity.class), ie -> true, matched);

        for (ItemEntity ie : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, ie)) continue;
            ChunkPos pos = ChunkPos.containing(ie.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(ie);
        }
        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    /**
     * Finds all item entities within chunkRange of centre, grouped by chunk.
     * Used by item --range --detail.
     */
    public static List<QueryResult> findAllItemEntitiesInRange(
            ServerLevel world,
            boolean lazyOnly,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<ItemEntity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(ItemEntity.class),
                ie -> inChunkRange(ie, pcx, pcz, chunkRange), matched);

        for (ItemEntity ie : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, ie)) continue;
            ChunkPos pos = ChunkPos.containing(ie.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(ie);
        }
        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }

    /**
     * Finds item entities of the given item ID within chunkRange of centre, grouped by chunk.
     * Used by item locate &lt;id&gt; --range.
     */
    public static List<QueryResult> findItemsByTypeInRange(
            ServerLevel world,
            Identifier itemId,
            boolean lazyOnly,
            Vec3 centre,
            int chunkRange) {

        int pcx = toChunkCoord(centre.x);
        int pcz = toChunkCoord(centre.z);
        Map<ChunkPos, List<Entity>> byChunk = new HashMap<>();
        ArrayList<ItemEntity> matched = new ArrayList<>();
        world.getEntities(EntityTypeTest.forClass(ItemEntity.class), ie -> {
            if (!inChunkRange(ie, pcx, pcz, chunkRange)) return false;
            @Nullable Identifier key = BuiltInRegistries.ITEM.getKey(ie.getItem().getItem());
            return itemId.equals(key);
        }, matched);

        for (ItemEntity ie : matched) {
            if (lazyOnly && !ChunkStatusUtil.isLazy(world, ie)) continue;
            ChunkPos pos = ChunkPos.containing(ie.blockPosition());
            byChunk.computeIfAbsent(pos, k -> new ArrayList<>()).add(ie);
        }
        return byChunk.entrySet().stream()
                .map(e -> new QueryResult(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingInt(r -> -r.entities().size()))
                .toList();
    }
}

