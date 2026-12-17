package netcrafts.detective.output;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;

import org.jetbrains.annotations.Nullable;

import netcrafts.detective.query.ChunkLoaderQuery;
import netcrafts.detective.query.ChunkLoaderQuery.ChunkLoaderResult;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderEntry;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderType;
import netcrafts.detective.query.EntityProfiler;
import netcrafts.detective.query.EntityProfiler.HotspotResult;
import netcrafts.detective.query.EntityQuery.BELocateResult;
import netcrafts.detective.query.EntityQuery.ItemTypeCount;
import netcrafts.detective.query.EntityQuery.EntityTypeCount;
import netcrafts.detective.query.EntityQuery.QueryResult;
import netcrafts.detective.query.RangeFilter;
import netcrafts.detective.query.ProfileRate;
import netcrafts.detective.query.MobCapInfo.CategoryInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@SuppressWarnings({"null", "java:S2589"})
public class ResultFormatter {

    private ResultFormatter() {}

    private static final int MAX_CHUNKS_SHOWN = 50;
    private static final String ALL_DIMENSIONS_LABEL = "all dimensions";

    // Color thresholds for mobcap saturation: green → yellow → red
    private static final int COLOR_LOW    = 0x55FF55; // <50%
    private static final int COLOR_MEDIUM = 0xFFFF55; // 50–85%
    private static final int COLOR_HIGH   = 0xFF5555; // >85%

    // Color thresholds for hotspot MSPT: green → yellow → red
    private static final double HOTSPOT_MSPT_MEDIUM = 5.0;
    private static final double HOTSPOT_MSPT_HIGH   = 15.0;

    // -------------------------------------------------------------------------
    // Hotspot display
    // -------------------------------------------------------------------------
    public static void sendCombinedHotspotResults(CommandSourceStack source,
                                                    List<EntityProfiler.ChunkHotspot> results, int ticks) {
        source.sendSuccess(() -> Component.literal("-- Top chunk hotspots (" + ticks + " tick sample) --")
                .withStyle(ChatFormatting.GOLD), false);
        if (results.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  No measured tick activity.")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }
        String currentDim = (source.getEntity() != null ? source.getEntity().level() : source.getLevel())
                .dimension().identifier().toString();
        String target = tpTarget(source);
        for (var row : results) {
            var chunk = row.chunk();
            String dimension = row.dim().identifier().toString();
            String command = String.format("/tp %s %d ~ %d", target,
                    chunk.getMiddleBlockX(), chunk.getMiddleBlockZ());
            var coords = Component.literal("[" + chunk.x() + ", " + chunk.z() + "]")
                    .withStyle(teleportLinkStyle(command, dimension, currentDim, ChatFormatting.AQUA));
            source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT, "  %.3f MSPT  ",
                            row.nanos() / (ticks * 1_000_000.0)))
                    .append(coords).append(Component.literal("  " + dimension).withStyle(ChatFormatting.GRAY)), false);
        }
    }

    public static void sendHotspotResults(
        CommandSourceStack source,
        List<HotspotResult> results,
        int ticks,
        double minMspt) {
    source.sendSuccess(() -> Component.literal(
        "-- Entity Hotspots (" + ticks + " tick sample) --")
        .withStyle(ChatFormatting.GOLD), false);

    if (results.isEmpty()) {
        source.sendSuccess(() -> Component.literal(
            String.format("  No hotspots found above %.1f ms.", minMspt))
            .withStyle(ChatFormatting.YELLOW), false);
        return;
    }

    String tpTarget = tpTarget(source);
    String playerDim = dimensionName(source.getLevel().dimension());
    for (HotspotResult r : results) {
        source.sendSuccess(() -> formatHotspotLine(r, tpTarget, playerDim), false);
    }
    }

    private static MutableComponent formatHotspotLine(HotspotResult r, String tpTarget, String playerDim) {
    ChunkPos pos = r.chunk();
    String dimName = dimensionName(r.dim());
    double mspt = r.mspt();

    // Click-to-tp on chunk coords (centre of chunk, current Y)
    String tpCmd = String.format("/tp " + tpTarget + " %d ~ %d", pos.getMiddleBlockX(), pos.getMiddleBlockZ());
    Style clickStyle = teleportLinkStyle(tpCmd, dimName, playerDim, ChatFormatting.AQUA);

    int msptColor;
    if (mspt < HOTSPOT_MSPT_MEDIUM)      msptColor = COLOR_LOW;
    else if (mspt < HOTSPOT_MSPT_HIGH)   msptColor = COLOR_MEDIUM;
    else                                  msptColor = COLOR_HIGH;

    MutableComponent coords = Component.literal(
        String.format("  [%5d,%5d]", pos.x(), pos.z()))
        .withStyle(clickStyle);
    MutableComponent dim = Component.literal(
        String.format("  %-10s", dimName))
        .withStyle(ChatFormatting.GRAY);
    MutableComponent count = Component.literal(
        String.format("  %5d x ", r.count()))
        .withStyle(ChatFormatting.WHITE);
    MutableComponent type = Component.literal(r.typeId().toString())
        .withStyle(ChatFormatting.GREEN);
    MutableComponent msptPart = Component.literal(
        String.format("  %.1f ms", mspt))
        .withStyle(Style.EMPTY.withColor(msptColor));

    return coords.append(dim).append(count).append(type).append(msptPart);
    }

    // -------------------------------------------------------------------------
    // Mobcap display
    // -------------------------------------------------------------------------

    public static void sendMobcap(CommandSourceStack source, List<CategoryInfo> caps, String dimName) {
        source.sendSuccess(() -> Component.literal("-- Mob Cap [" + dimName + "] --")
                .withStyle(ChatFormatting.GOLD), false);

        if (caps.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  No spawn data yet (no spawn cycle has run).")
                    .withStyle(ChatFormatting.GRAY), false);
            return;
        }

        for (CategoryInfo info : caps) {
            source.sendSuccess(() -> formatCapLine(info), false);
        }
    }

    private static MutableComponent formatCapLine(CategoryInfo info) {
        String label = String.format("  %-30s", info.category().getName());
        MutableComponent line = Component.literal(label).withStyle(ChatFormatting.WHITE);

        if (!info.hasCap()) {
            line.append(Component.literal("no cap").withStyle(ChatFormatting.GRAY));
            return line;
        }

        int cur = info.current();
        int max = info.max();
        double pct = max > 0 ? (double) cur / max : 0;

        int color;
        if (pct < 0.5)       color = COLOR_LOW;
        else if (pct < 0.85) color = COLOR_MEDIUM;
        else                 color = COLOR_HIGH;
        String fraction = cur + " / " + max + String.format("  (%.0f%%)", pct * 100);
        line.append(Component.literal(fraction).withStyle(Style.EMPTY.withColor(color)));
        return line;
    }

    // -------------------------------------------------------------------------
    // Entity locate display
    // -------------------------------------------------------------------------

    public static void sendLocateResults(
            CommandSourceStack source,
            List<QueryResult> results,
            String label,
            String dimName,
            boolean lazyOnly,
            boolean detail) {

        // 5.5.13 — use long to avoid overflow on servers with large entity counts
        long totalEntities = results.stream().mapToLong(r -> r.entities().size()).sum();

        if (totalEntities == 0) {
            source.sendSuccess(() -> Component.literal(
                    "No " + label + " entities found" +
                    (lazyOnly ? " in lazy chunks" : "") + " in " + dimName + ".")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        String header = String.format("-- %s [%s]%s: %d entities in %d chunks --",
                label, dimName,
                lazyOnly ? " (lazy only)" : "",
                totalEntities, results.size());
        source.sendSuccess(() -> Component.literal(header).withStyle(ChatFormatting.GOLD), false);

        String tpTarget = tpTarget(source);
        String playerDim = dimensionName(source.getLevel().dimension());
        int shown = Math.min(results.size(), MAX_CHUNKS_SHOWN);
        for (int i = 0; i < shown; i++) {
            QueryResult r = results.get(i);
            source.sendSuccess(() -> formatChunkLine(r, tpTarget, dimName, playerDim), false);
            if (detail) {
                for (Entity entity : r.entities()) {
                    source.sendSuccess(() -> formatEntityDebugLine(entity, tpTarget, dimName, playerDim), false);
                }
            }
        }

        if (results.size() > MAX_CHUNKS_SHOWN) {
            int remaining = results.size() - MAX_CHUNKS_SHOWN;
            source.sendSuccess(() -> Component.literal("  ...and " + remaining + " more chunks.")
                    .withStyle(ChatFormatting.GRAY), false);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

        private static MutableComponent formatEntityDebugLine(
            Entity entity, String tpTarget, String targetDim, String playerDim) {
        // 5.5.2 / 5.5.8 — getKey() can return null for unregistered modded entity types
        @Nullable Identifier typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        String type = typeKey != null ? typeKey.toString() : "unknown:" + entity.getType().getDescriptionId();
        net.minecraft.network.chat.Component cn = entity.getCustomName();
        String name   = cn != null ? " \"" + cn.getString() + "\"" : "";
        String reason = persistenceReason(entity);
        String coords = String.format("[%d, %d, %d]", (int) entity.getX(), (int) entity.getY(), (int) entity.getZ());
        String tpCommand = String.format("/tp " + tpTarget + " %.1f %.1f %.1f", entity.getX(), entity.getY(), entity.getZ());
        MutableComponent line = Component.literal("    ");
        line.append(Component.literal(coords).withStyle(
            teleportLinkStyle(tpCommand, targetDim, playerDim, ChatFormatting.AQUA)));
        line.append(Component.literal("  —  ").withStyle(ChatFormatting.WHITE));
        line.append(Component.literal(type).withStyle(ChatFormatting.GREEN));
        if (!name.isEmpty()) {
            line.append(Component.literal(name).withStyle(ChatFormatting.WHITE));
        }
        line.append(Component.literal("  (" + reason + ")").withStyle(ChatFormatting.GRAY));
        return line;
    }

    public static String persistenceReason(Entity entity) {
        if (!(entity instanceof Mob mob)) return "non-mob";
        if (mob.hasCustomName() && mob.isPersistenceRequired()) return "name tagged";
        if (mob.isLeashed()) return "leashed";
        if (mob.isPassenger()) return "riding vehicle";
        if (mob.isPersistenceRequired() && (!mob.getMainHandItem().isEmpty() || !mob.getOffhandItem().isEmpty())) return "holding item";
        if (mob.isPersistenceRequired()) return "structure spawn";
        if (mob.requiresCustomPersistence()) return "custom persistence";
        return "unknown";
    }

        private static MutableComponent formatChunkLine(
            QueryResult r, String tpTarget, String targetDim, String playerDim) {
        ChunkPos pos = r.chunkPos();
        int count = r.entities().size();
        int midX = pos.getMiddleBlockX();
        int midZ = pos.getMiddleBlockZ();

        // Suggest /tp so the admin can click to teleport to the chunk center
        String tpCommand = String.format("/tp " + tpTarget + " %d ~ %d", midX, midZ);
        MutableComponent coords = Component.literal(
                String.format("  [%d, %d]", pos.x(), pos.z()))
            .withStyle(teleportLinkStyle(tpCommand, targetDim, playerDim, ChatFormatting.AQUA));

        MutableComponent countPart = Component.literal(" — " + count + " entities")
                .withStyle(ChatFormatting.WHITE);

        return coords.append(countPart);
    }

    // -------------------------------------------------------------------------
    // Block entity locate display
    // -------------------------------------------------------------------------

    public static void sendBELocateResults(
            CommandSourceStack source,
            List<BELocateResult> results,
            String label,
            String dimName,
            boolean detail) {

        long total = results.stream().mapToLong(r -> r.positions().size()).sum();

        if (total == 0) {
            source.sendSuccess(() -> Component.literal(
                    "No " + label + " block entities found in " + dimName + ".")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        String header = String.format("-- %s [%s]: %d block entities in %d chunks --",
                label, dimName, total, results.size());
        source.sendSuccess(() -> Component.literal(header).withStyle(ChatFormatting.GOLD), false);

        String tpTarget = tpTarget(source);
        String playerDim = dimensionName(source.getLevel().dimension());
        int shown = Math.min(results.size(), MAX_CHUNKS_SHOWN);
        for (int i = 0; i < shown; i++) {
            BELocateResult r = results.get(i);
            source.sendSuccess(() -> formatBEChunkLine(r, tpTarget, dimName, playerDim), false);
            if (detail) {
                for (BlockPos pos : r.positions()) {
                    source.sendSuccess(() -> formatBEPosLine(pos, tpTarget, dimName, playerDim), false);
                }
            }
        }

        if (results.size() > MAX_CHUNKS_SHOWN) {
            int remaining = results.size() - MAX_CHUNKS_SHOWN;
            source.sendSuccess(() -> Component.literal("  ...and " + remaining + " more chunks.")
                    .withStyle(ChatFormatting.GRAY), false);
        }
    }

    public static void sendScheduledLocateResults(CommandSourceStack source, EntityProfiler.ScheduledLocateResult result,
                                                   String label, boolean detail) {
        if (result.positions().isEmpty()) {
            source.sendSuccess(() -> Component.literal("No " + label
                    + " updates were observed during the 100-tick scan.").withStyle(ChatFormatting.YELLOW), false);
            return;
        }
        String playerDim = source.getLevel().dimension().identifier().toString();
        String target = tpTarget(source);
        result.byDimension().forEach((dimension, chunks) -> {
            String dimensionId = dimension.identifier().toString();
            String dimName = dimension.identifier().getNamespace().equals("minecraft")
                    ? dimensionName(dimension) : dimensionId;
            long total = chunks.stream().mapToLong(chunk -> chunk.positions().size()).sum();
            source.sendSuccess(() -> Component.literal("-- " + label + " [" + dimName + "]: "
                    + total + " positions observed during 100 ticks --").withStyle(ChatFormatting.GOLD), false);
            int shown = Math.min(chunks.size(), MAX_CHUNKS_SHOWN);
            for (int i = 0; i < shown; i++) {
                var chunk = chunks.get(i);
                source.sendSuccess(() -> formatPositionChunkLine(chunk, target, dimensionId, playerDim, "positions"), false);
                if (detail) for (var pos : chunk.positions())
                    source.sendSuccess(() -> formatBEPosLine(pos, target, dimensionId, playerDim), false);
            }
            if (chunks.size() > shown) source.sendSuccess(() -> Component.literal(
                    "  ...and " + (chunks.size() - shown) + " more chunks.").withStyle(ChatFormatting.GRAY), false);
        });
        if (result.truncated()) source.sendSuccess(() -> Component.literal(
                "  Results truncated; narrow the scope to see more positions.").withStyle(ChatFormatting.YELLOW), false);
    }

        private static MutableComponent formatBEChunkLine(
            BELocateResult r, String tpTarget, String targetDim, String playerDim) {
        return formatPositionChunkLine(r, tpTarget, targetDim, playerDim, "block entities");
    }

    private static MutableComponent formatPositionChunkLine(
            BELocateResult r, String tpTarget, String targetDim, String playerDim, String description) {
        ChunkPos pos = r.chunkPos();
        int count = r.positions().size();
        int midX = pos.getMiddleBlockX();
        int midZ = pos.getMiddleBlockZ();

        String tpCommand = String.format("/tp " + tpTarget + " %d ~ %d", midX, midZ);
        MutableComponent coords = Component.literal(
                String.format("  [%d, %d]", pos.x(), pos.z()))
            .withStyle(teleportLinkStyle(tpCommand, targetDim, playerDim, ChatFormatting.AQUA));

        MutableComponent countPart = Component.literal(" — " + count + " " + description)
                .withStyle(ChatFormatting.WHITE);

        return coords.append(countPart);
    }

    private static MutableComponent formatBEPosLine(
            BlockPos pos, String tpTarget, String targetDim, String playerDim) {
        String coords = String.format("[%d, %d, %d]", pos.getX(), pos.getY(), pos.getZ());
        String tpCommand = String.format("/tp " + tpTarget + " %d %d %d", pos.getX(), pos.getY(), pos.getZ());
        return Component.literal("    ").append(Component.literal(coords).withStyle(
                teleportLinkStyle(tpCommand, targetDim, playerDim, ChatFormatting.AQUA)));
    }

    // -------------------------------------------------------------------------
    // BE debug display (per-position tick counts)
    // -------------------------------------------------------------------------

    /**
     * Report per-position tick counts from a debug profiling session.
     * Entries should be pre-sorted descending by tick count.
     */
    public static void sendBEDebugResults(
            CommandSourceStack source,
            java.util.LinkedHashMap<BlockPos, Integer> counts,
            String label,
            int ticks) {

        if (counts.isEmpty()) {
            source.sendSuccess(() -> Component.literal(
                    "No " + label + " ticked during the " + ticks + "-tick window.")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        int total = counts.size();
        source.sendSuccess(() -> Component.literal(
                String.format("-- %s debug [%d ticks]: %d positions observed --", label, ticks, total))
                .withStyle(ChatFormatting.GOLD), false);

        String tpTarget = tpTarget(source);
        String playerDim = dimensionName(source.getLevel().dimension());
        int shown = Math.min(total, MAX_CHUNKS_SHOWN);
        int i = 0;
        for (Map.Entry<BlockPos, Integer> entry : counts.entrySet()) {
            if (i++ >= shown) break;
            BlockPos pos = entry.getKey();
            int tickCount = entry.getValue();
            int pct = ticks > 0 ? (tickCount * 100 / ticks) : 0;
            // Color: green <50%, yellow 50-85%, red >85%
            int color = pct > 85 ? COLOR_HIGH : pct >= 50 ? COLOR_MEDIUM : COLOR_LOW;
            String tpCommand = String.format("/tp " + tpTarget + " %d %d %d", pos.getX(), pos.getY(), pos.getZ());
            MutableComponent coordPart = Component.literal(
                    String.format("  [%d, %d, %d]", pos.getX(), pos.getY(), pos.getZ()))
                    .withStyle(teleportLinkStyle(tpCommand, null, playerDim, ChatFormatting.AQUA));
            MutableComponent tickPart = Component.literal(
                    String.format(" — %d/%d ticks (%d%%)", tickCount, ticks, pct))
                    .withStyle(Style.EMPTY.withColor(color));
            source.sendSuccess(() -> coordPart.append(tickPart), false);
        }

        if (total > shown) {
            int remaining = total - shown;
            source.sendSuccess(() -> Component.literal("  ...and " + remaining + " more positions.")
                    .withStyle(ChatFormatting.GRAY), false);
        }
    }

    // -------------------------------------------------------------------------
    // Entity type summary display
    // -------------------------------------------------------------------------


    public static void sendEntitySummary(
            CommandSourceStack source,
            List<EntityTypeCount> counts,
            String dimName) {

        long total = counts.stream().mapToLong(EntityTypeCount::count).sum();

        if (total == 0) {
            source.sendSuccess(() -> Component.literal(
                    "No entities found in " + dimName + ".")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        source.sendSuccess(() -> Component.literal(
                "-- Entity Types [" + dimName + "]: " + total + " entities --")
                .withStyle(ChatFormatting.GOLD), false);

        for (EntityTypeCount row : counts) {
            MutableComponent rowLine = Component.literal(String.format("  %5d  ", row.count())).withStyle(ChatFormatting.WHITE);
            rowLine.append(Component.literal(row.typeId().toString()).withStyle(ChatFormatting.GREEN));
            source.sendSuccess(() -> rowLine, false);
        }

        source.sendSuccess(() -> Component.literal(
                "Total: " + total + " entities across " + counts.size() + " types")
                .withStyle(ChatFormatting.GRAY), false);
    }

    // -------------------------------------------------------------------------
    // Item entity display
    // -------------------------------------------------------------------------

    public static void sendItemSummary(
            CommandSourceStack source,
            List<ItemTypeCount> counts,
            String dimName) {

        long totalEntities = counts.stream().mapToLong(ItemTypeCount::entityCount).sum();
        long totalItems    = counts.stream().mapToLong(ItemTypeCount::itemTotal).sum();

        if (totalEntities == 0) {
            source.sendSuccess(() -> Component.literal(
                    "No item entities found in " + dimName + ".")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        source.sendSuccess(() -> Component.literal(
                "-- Item Entities [" + dimName + "]: " + totalEntities + " entities, "
                + totalItems + " items --")
                .withStyle(ChatFormatting.GOLD), false);

        for (ItemTypeCount row : counts) {
            // Colour by item count volume: green <100, yellow <1000, red ≥1000
            ChatFormatting color;
            if (row.itemTotal() < 100)       color = ChatFormatting.GREEN;
            else if (row.itemTotal() < 1000) color = ChatFormatting.YELLOW;
            else                             color = ChatFormatting.RED;
            MutableComponent rowLine = Component.literal(String.format("  %5d items  (%d entities)  ", row.itemTotal(), row.entityCount())).withStyle(color);
            rowLine.append(Component.literal(row.itemId().toString()).withStyle(ChatFormatting.GREEN));
            source.sendSuccess(() -> rowLine, false);
        }

        source.sendSuccess(() -> Component.literal(
                "Total: " + totalItems + " items in " + totalEntities + " entities")
                .withStyle(ChatFormatting.GRAY), false);
    }

    // -------------------------------------------------------------------------
    // Entity profile display
    // -------------------------------------------------------------------------

    /**
     * Sends the result of a single-type entity tick profiling session.
     *
     * @param source        who to send results to
     * @param type          the profiled entity type
     * @param ticks         the sample window (total ticks)
     * @param chunkRange  chunk range used during profiling; 0 means no range restriction
     * @param perDim        per-dimension data: [0] total nanos, [1] total entity-ticks
     */
    public static void sendProfileResults(
            CommandSourceStack source,
            EntityType<?> type,
            int ticks,
            int chunkRange,
            Map<ResourceKey<Level>, long[]> perDim) {

        @Nullable Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        String label = id != null ? (modPrefix(id) + id.getPath()) : type.getDescriptionId();

        String rangeNote = chunkRange > 0 ? " [" + RangeFilter.rangeLabel(chunkRange) + "]" : "";
        double divider = 1.0 / ticks / 1_000_000.0; // nanos per tick → ms per tick
        long totalNanos = perDim.values().stream().mapToLong(d -> d[0]).sum();
        long totalCount = perDim.values().stream().mapToLong(d -> d[1]).sum();

        source.sendSuccess(() -> Component.literal(
                String.format("-- Entity Profile: %s%s (%d ticks) --", label, rangeNote, ticks))
                .withStyle(ChatFormatting.GOLD), false);

        if (totalCount == 0) {
            source.sendSuccess(() -> Component.literal(
                    "  No entities of this type were ticked during the sample window.")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        double totalMs    = divider * totalNanos;
        double perEntityMs = totalNanos / (double) totalCount / 1_000_000.0;
        double avgCount   = (double) totalCount / ticks;

        source.sendSuccess(() -> Component.literal(
                String.format("  Total tick cost:  %.3fmspt", totalMs))
                .withStyle(ChatFormatting.WHITE), false);
        source.sendSuccess(() -> Component.literal(
                String.format("  Avg. tick cost:   %.3fms / entity", perEntityMs))
                .withStyle(ChatFormatting.WHITE), false);
        source.sendSuccess(() -> Component.literal(
                String.format("  Avg. count:       %.1f entities/tick", avgCount))
                .withStyle(ChatFormatting.WHITE), false);

        if (perDim.size() > 1) {
            for (var entry : perDim.entrySet()) {
                String dimName = dimensionName(entry.getKey());
                long[] data = entry.getValue();
                double dimMs        = divider * data[0];
                double dimPerEntity = data[0] / (double) data[1] / 1_000_000.0;
                double dimAvgCount  = (double) data[1] / ticks;
                source.sendSuccess(() -> Component.literal(
                        String.format("  %-12s %.3fmspt  avg: %.3fms  \u00d7%.1f",
                                dimName + ":", dimMs, dimPerEntity, dimAvgCount))
                        .withStyle(ChatFormatting.AQUA), false);
            }
        } else if (!perDim.isEmpty()) {
            String dimName = dimensionName(perDim.keySet().iterator().next());
            source.sendSuccess(() -> Component.literal("  Dimension: " + dimName)
                    .withStyle(ChatFormatting.GRAY), false);
        }
    }

    // -------------------------------------------------------------------------
    // Single-BE-type profile
    // -------------------------------------------------------------------------

    /**
     * Sends the result of a single-block-entity-type profiling session.
     * Mirrors {@link #sendProfileResults} but resolves the type name via the BE registry.
     *
     * @param source        who to send results to
     * @param type          the profiled block entity type
     * @param ticks         the sample window (total ticks)
     * @param chunkRange    chunk range used during profiling; 0 means no range restriction
     * @param perBEDim      per-dimension data: [0] total nanos, [1] total BE-ticks
     */
    public static void sendBEProfileResults(
            CommandSourceStack source,
            BlockEntityType<?> type,
            int ticks,
            int chunkRange,
            Map<ResourceKey<Level>, long[]> perBEDim) {

        @Nullable Identifier id = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type);
        String label = id != null ? (modPrefix(id) + id.getPath()) : type.toString();

        String rangeNote = chunkRange > 0 ? " [" + RangeFilter.rangeLabel(chunkRange) + "]" : "";

        double divider = 1.0 / ticks / 1_000_000.0;
        long totalNanos = perBEDim.values().stream().mapToLong(d -> d[0]).sum();
        long totalCount = perBEDim.values().stream().mapToLong(d -> d[1]).sum();

        source.sendSuccess(() -> Component.literal(
                String.format("-- BE Profile: %s%s (%d ticks) --", label, rangeNote, ticks))
                .withStyle(ChatFormatting.GOLD), false);

        if (totalCount == 0) {
            source.sendSuccess(() -> Component.literal(
                    "  No block entities of this type were ticked during the sample window.")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        double totalMs    = divider * totalNanos;
        double perBEMs    = totalNanos / (double) totalCount / 1_000_000.0;
        double avgCount   = (double) totalCount / ticks;

        source.sendSuccess(() -> Component.literal(
                String.format("  Total tick cost:  %.3fmspt", totalMs))
                .withStyle(ChatFormatting.WHITE), false);
        source.sendSuccess(() -> Component.literal(
                String.format("  Avg. tick cost:   %.3fms / BE", perBEMs))
                .withStyle(ChatFormatting.WHITE), false);
        source.sendSuccess(() -> Component.literal(
                String.format("  Avg. count:       %.1f BEs/tick", avgCount))
                .withStyle(ChatFormatting.WHITE), false);

        if (perBEDim.size() > 1) {
            for (var entry : perBEDim.entrySet()) {
                String dimName = dimensionName(entry.getKey());
                long[] data = entry.getValue();
                double dimMs        = divider * data[0];
                double dimPerBE     = data[0] / (double) data[1] / 1_000_000.0;
                double dimAvgCount  = (double) data[1] / ticks;
                source.sendSuccess(() -> Component.literal(
                        String.format("  %-12s %.3fmspt  avg: %.3fms  \u00d7%.1f",
                                dimName + ":", dimMs, dimPerBE, dimAvgCount))
                        .withStyle(ChatFormatting.AQUA), false);
            }
        } else if (!perBEDim.isEmpty()) {
            String dimName = dimensionName(perBEDim.keySet().iterator().next());
            source.sendSuccess(() -> Component.literal("  Dimension: " + dimName)
                    .withStyle(ChatFormatting.GRAY), false);
        }
    }

    // -------------------------------------------------------------------------
    // Entity census (entity summary --range)
    // -------------------------------------------------------------------------

    /**
     * Sends a census of all entity types within a chunk range.
     *
     * @param chunkRange  the range used, shown in the header
     */
    public static void sendEntityCensus(
            CommandSourceStack source,
            List<EntityTypeCount> counts,
            int chunkRange) {

        long total = counts.stream().mapToLong(EntityTypeCount::count).sum();

        if (total == 0) {
            source.sendSuccess(() -> Component.literal(
                    "No entities found within " + chunkRange + "-chunk range.")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        source.sendSuccess(() -> Component.literal(
                "-- Entity Census: " + chunkRange + "-chunk range: " + total + " entities --")
                .withStyle(ChatFormatting.GOLD), false);

        for (EntityTypeCount row : counts) {
            MutableComponent rowLine = Component.literal(String.format("  %5d  ", row.count()))
                    .withStyle(ChatFormatting.WHITE);
            rowLine.append(Component.literal(row.typeId().toString()).withStyle(ChatFormatting.GREEN));
            source.sendSuccess(() -> rowLine, false);
        }

        source.sendSuccess(() -> Component.literal(
                "Total: " + total + " entities across " + counts.size() + " types")
                .withStyle(ChatFormatting.GRAY), false);
    }

    // -------------------------------------------------------------------------
    // All-types base profile (entity profile all --range)
    // -------------------------------------------------------------------------

    /**
     * Sends the result of an all-types profiling session (entity profile all --range).
     * Merges entity types and block entity types into a single list sorted by descending MSPT cost.
     *
     * @param perType   per-entity-type data: [0] total nanos, [1] total ticks
     * @param perBEType per-block-entity-type data: [0] total nanos, [1] total ticks
     */
    public static void sendBaseProfileResults(
            CommandSourceStack source,
            int ticks,
            String scopeLabel,
            Map<EntityType<?>, long[]> perType,
            Map<BlockEntityType<?>, long[]> perBEType,
            Map<Block, long[]> perBlockType,
            Map<Fluid, long[]> perFluidType) {

        source.sendSuccess(() -> Component.literal(
                String.format("-- Base Profile: %s (%d ticks) --", scopeLabel, ticks))
                .withStyle(ChatFormatting.GOLD), false);

        // Build a unified list of (modPrefix, displayName, nanos, ticks) records
        record ProfileRow(String prefix, String name, long nanos, long count, boolean scheduled) {}
        List<ProfileRow> rows = new ArrayList<>();

        for (var entry : perType.entrySet()) {
            @Nullable Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entry.getKey());
            String prefix = id != null ? modPrefix(id) : "";
            String name   = id != null ? id.getPath() : entry.getKey().getDescriptionId();
            rows.add(new ProfileRow(prefix, name, entry.getValue()[0], entry.getValue()[1], false));
        }

        for (var entry : perBEType.entrySet()) {
            @Nullable Identifier id = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entry.getKey());
            String prefix  = id != null ? modPrefix(id) : "";
            String rawName = id != null ? id.getPath() : entry.getKey().toString();
            // Prefix block entities to distinguish them from mobs with the same short name
            String name = "[be] " + rawName;
            rows.add(new ProfileRow(prefix, name, entry.getValue()[0], entry.getValue()[1], false));
        }

        for (var entry : perBlockType.entrySet()) {
            @Nullable Identifier id = BuiltInRegistries.BLOCK.getKey(entry.getKey());
            rows.add(new ProfileRow(id != null ? modPrefix(id) : "",
                    "[BT] " + (id != null ? id.getPath() : entry.getKey().toString()),
                    entry.getValue()[0], entry.getValue()[1], true));
        }
        for (var entry : perFluidType.entrySet()) {
            @Nullable Identifier id = BuiltInRegistries.FLUID.getKey(entry.getKey());
            rows.add(new ProfileRow(id != null ? modPrefix(id) : "",
                    "[FT] " + (id != null ? id.getPath() : entry.getKey().toString()),
                    entry.getValue()[0], entry.getValue()[1], true));
        }
        long totalNanos = rows.stream().mapToLong(ProfileRow::nanos).sum();
        long totalCount = rows.stream().mapToLong(ProfileRow::count).sum();

        if (totalCount == 0) {
            source.sendSuccess(() -> Component.literal(
                    "  No measured entity, block entity, scheduled block or fluid ticks in the sample window.")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        double divider = 1.0 / ticks / 1_000_000.0;

        double totalMs = divider * totalNanos;
        double totalAvg = (double) totalCount / ticks;
        boolean hasScheduled = !perBlockType.isEmpty() || !perFluidType.isEmpty();
        String totalLine = hasScheduled
                ? String.format("  %7.3fmspt  TOTAL (%s ticks/updates per server tick)",
                        totalMs, ProfileRate.format(totalCount, ticks))
                : String.format("  %7.3fmspt  TOTAL \u00d7%.0f", totalMs, totalAvg);
        source.sendSuccess(() -> Component.literal(totalLine)
                .withStyle(ChatFormatting.GOLD), false);

        rows.sort((a, b) -> Long.compare(b.nanos(), a.nanos()));

        for (ProfileRow row : rows) {
            double ms = divider * row.nanos();
            double avgCount = (double) row.count() / ticks;
            double msPerTick = avgCount > 0 ? ms / avgCount : 0.0;
            MutableComponent line = Component.literal(
                    String.format("  %7.3fmspt  avg: %6.3fms  ", ms, msPerTick))
                    .withStyle(ChatFormatting.WHITE);
            if (!row.prefix().isEmpty()) {
                line.append(Component.literal(row.prefix()).withStyle(ChatFormatting.GOLD));
            }
            line.append(Component.literal(row.scheduled()
                    ? String.format("%s %s updates/tick", row.name(),
                            ProfileRate.format(row.count(), ticks))
                    : String.format("%s \u00d7%.0f", row.name(), avgCount))
                    .withStyle(ChatFormatting.WHITE));
            source.sendSuccess(() -> line, false);
        }

        source.sendSuccess(() -> Component.literal(totalLine)
                .withStyle(ChatFormatting.GOLD), false);
    }

    // -------------------------------------------------------------------------
    // Chunk-grouped detail view (--detail on mob / entity / item)
    // -------------------------------------------------------------------------

    /**
     * Sends a chunk-grouped detail listing for mob / entity / item commands when --detail is used.
     * Each chunk is a clickable /tp line; each entity line is a clickable /tp with
     * persistence reason shown only when the entity is actually persistent.
     */
    public static void sendChunkGroupedDetail(
            CommandSourceStack source,
            List<QueryResult> results,
            String label,
            String dimName) {

        long totalEntities = results.stream().mapToLong(r -> r.entities().size()).sum();

        if (totalEntities == 0) {
            source.sendSuccess(() -> Component.literal(
                    "No " + label + " entities found in " + dimName + " (--detail).")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        String header = String.format("-- %s [%s] (--detail): %d entities in %d chunks --",
                label, dimName, totalEntities, results.size());
        source.sendSuccess(() -> Component.literal(header).withStyle(ChatFormatting.GOLD), false);

        String tpTarget = tpTarget(source);
        String playerDim = dimensionName(source.getLevel().dimension());
        int shown = Math.min(results.size(), MAX_CHUNKS_SHOWN);
        for (int i = 0; i < shown; i++) {
            QueryResult r = results.get(i);
            source.sendSuccess(() -> formatDetailChunkLine(r, tpTarget, dimName, playerDim), false);
            for (Entity entity : r.entities()) {
                source.sendSuccess(() -> formatDetailEntityLine(entity, tpTarget, dimName, playerDim), false);
            }
        }

        if (results.size() > MAX_CHUNKS_SHOWN) {
            int remaining = results.size() - MAX_CHUNKS_SHOWN;
            source.sendSuccess(() -> Component.literal("  ...and " + remaining + " more chunks.")
                    .withStyle(ChatFormatting.GRAY), false);
        }

        long finalTotal = totalEntities;
        source.sendSuccess(() -> Component.literal("Total: " + finalTotal + " entities")
                .withStyle(ChatFormatting.GRAY), false);
    }

    private static MutableComponent formatDetailChunkLine(
            QueryResult r, String tpTarget, String targetDim, String playerDim) {
        ChunkPos pos = r.chunkPos();
        int count = r.entities().size();
        int midX = pos.getMiddleBlockX();
        int midZ = pos.getMiddleBlockZ();
        String tpCmd = String.format("/tp " + tpTarget + " %d ~ %d", midX, midZ);
        String text = String.format("  Chunk (%d, %d)  \u00d7  %d", pos.x(), pos.z(), count);
        return Component.literal(text)
            .withStyle(teleportLinkStyle(tpCmd, targetDim, playerDim, ChatFormatting.AQUA));
    }

        private static MutableComponent formatDetailEntityLine(
            Entity entity, String tpTarget, String targetDim, String playerDim) {
        String type;
        if (entity instanceof net.minecraft.world.entity.item.ItemEntity ie) {
            @Nullable Identifier itemKey = BuiltInRegistries.ITEM.getKey(ie.getItem().getItem());
            type = itemKey != null ? itemKey.toString() : "unknown:item";
        } else {
            @Nullable Identifier typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            type = typeKey != null ? typeKey.toString() : "unknown:" + entity.getType().getDescriptionId();
        }
        net.minecraft.network.chat.Component cn = entity.getCustomName();
        String name = cn != null ? " \"" + cn.getString() + "\"" : "";
        String coords = String.format("[%d, %d, %d]", (int) entity.getX(), (int) entity.getY(), (int) entity.getZ());
        String tpCmd = String.format("/tp " + tpTarget + " %.1f %.1f %.1f", entity.getX(), entity.getY(), entity.getZ());

        MutableComponent line = Component.literal("    ");
        line.append(Component.literal(coords).withStyle(
            teleportLinkStyle(tpCmd, targetDim, playerDim, ChatFormatting.AQUA)));
        line.append(Component.literal("  \u2014  ").withStyle(ChatFormatting.WHITE));
        line.append(Component.literal(type).withStyle(ChatFormatting.GREEN));
        if (!name.isEmpty()) {
            line.append(Component.literal(name).withStyle(ChatFormatting.WHITE));
        }
        if (isActuallyPersistent(entity)) {
            line.append(Component.literal("  (" + persistenceReason(entity) + ")").withStyle(ChatFormatting.GRAY));
        }
        return line;
    }

    private static boolean isActuallyPersistent(Entity entity) {
        return entity instanceof Mob mob
                && (mob.isPersistenceRequired()
                    || mob.requiresCustomPersistence()
                    || mob.isPassenger()
                    || mob.isLeashed());
    }

    // -------------------------------------------------------------------------
    // Mob category type-count summary
    // -------------------------------------------------------------------------

    public static void sendMobSummary(
            CommandSourceStack source,
            List<EntityTypeCount> counts,
            String category,
            String dimName) {

        long total = counts.stream().mapToLong(EntityTypeCount::count).sum();

        if (total == 0) {
            source.sendSuccess(() -> Component.literal(
                    "No " + category + " entities found in " + dimName + ".")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        source.sendSuccess(() -> Component.literal(
                "-- " + category + " [" + dimName + "]: " + total + " entities --")
                .withStyle(ChatFormatting.GOLD), false);

        for (EntityTypeCount row : counts) {
            MutableComponent rowLine = Component.literal(String.format("  %5d  ", row.count())).withStyle(ChatFormatting.WHITE);
            rowLine.append(Component.literal(row.typeId().toString()).withStyle(ChatFormatting.GREEN));
            source.sendSuccess(() -> rowLine, false);
        }

        source.sendSuccess(() -> Component.literal(
                "Total: " + total + " entities across " + counts.size() + " types")
                .withStyle(ChatFormatting.GRAY), false);
    }

    // -------------------------------------------------------------------------
    // Lazy entity flat list (--lazy-only on bare mob / entity / item)
    // -------------------------------------------------------------------------

    public static void sendLazyEntityList(
            CommandSourceStack source,
            List<Entity> entities,
            String label,
            String dimName) {

        if (entities.isEmpty()) {
            source.sendSuccess(() -> Component.literal(
                    "No lazy " + label + " entities found in " + dimName + ".")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        source.sendSuccess(() -> Component.literal(
                "-- lazy " + label + " [" + dimName + "]: " + entities.size() + " entities --")
                .withStyle(ChatFormatting.GOLD), false);

        String tpTarget = tpTarget(source);
        String playerDim = dimensionName(source.getLevel().dimension());
        for (Entity entity : entities) {
            source.sendSuccess(() -> formatLazyEntityLine(entity, tpTarget, dimName, playerDim), false);
        }

        source.sendSuccess(() -> Component.literal(
                "Total: " + entities.size() + " entities")
                .withStyle(ChatFormatting.GRAY), false);
    }

    public static void sendPersistentEntityList(
            CommandSourceStack source,
            List<Entity> entities,
            String label,
            String dimName) {

        if (entities.isEmpty()) {
            source.sendSuccess(() -> Component.literal(
                    "No persistent " + label + " entities found in " + dimName + ".")
                    .withStyle(ChatFormatting.YELLOW), false);
            return;
        }

        source.sendSuccess(() -> Component.literal(
                "-- persistent " + label + " [" + dimName + "]: " + entities.size() + " entities --")
                .withStyle(ChatFormatting.GOLD), false);

        String tpTarget = tpTarget(source);
        String playerDim = dimensionName(source.getLevel().dimension());
        for (Entity entity : entities) {
            source.sendSuccess(() -> formatLazyEntityLine(entity, tpTarget, dimName, playerDim), false);
        }

        source.sendSuccess(() -> Component.literal(
                "Total: " + entities.size() + " entities")
                .withStyle(ChatFormatting.GRAY), false);
    }

        private static MutableComponent formatLazyEntityLine(
            Entity entity, String tpTarget, String targetDim, String playerDim) {
        String type;
        if (entity instanceof net.minecraft.world.entity.item.ItemEntity ie) {
            @Nullable Identifier itemKey = BuiltInRegistries.ITEM.getKey(ie.getItem().getItem());
            type = itemKey != null ? itemKey.toString() : "unknown:item";
        } else {
            @Nullable Identifier typeKey = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            type = typeKey != null ? typeKey.toString() : "unknown:" + entity.getType().getDescriptionId();
        }
        net.minecraft.network.chat.Component cn2 = entity.getCustomName();
        String name   = cn2 != null ? " \"" + cn2.getString() + "\"" : "";
        String coords = String.format("[%d, %d, %d]", (int) entity.getX(), (int) entity.getY(), (int) entity.getZ());
        String tpCmd  = String.format("/tp " + tpTarget + " %.1f %.1f %.1f", entity.getX(), entity.getY(), entity.getZ());
        MutableComponent line = Component.literal("  ");
        line.append(Component.literal(coords).withStyle(
            teleportLinkStyle(tpCmd, targetDim, playerDim, ChatFormatting.AQUA)));
        line.append(Component.literal("  —  ").withStyle(ChatFormatting.WHITE));
        line.append(Component.literal(type).withStyle(ChatFormatting.GREEN));
        if (!name.isEmpty()) {
            line.append(Component.literal(name).withStyle(ChatFormatting.WHITE));
        }
        return line;
    }

    // -------------------------------------------------------------------------
    // Chunk loaders display
    // -------------------------------------------------------------------------

    public static void sendChunkLoaderResults(CommandSourceStack source, List<ChunkLoaderResult> results) {
        List<ChunkLoaderResult> sortedResults = results.stream()
            .sorted(chunkLoaderResultOrder())
            .toList();
        source.sendSuccess(() -> Component.literal(chunkLoaderHeader(results))
                .withStyle(ChatFormatting.GOLD), false);

        String playerDim = source.getLevel().dimension().identifier().getPath();
        String tpTarget = tpTarget(source);
        sendChunkLoaderGroups(source, sortedResults, playerDim, tpTarget);
    }

    private static String chunkLoaderHeader(List<ChunkLoaderResult> results) {
        long portalCount = results.stream().filter(r -> r.primary().type() == LoaderType.PORTAL).count();
        long pearlCount  = results.stream().filter(r -> r.primary().type() == LoaderType.ENDER_PEARL).count();
        Set<LoaderEntry> uniqueEndpoints = new HashSet<>();
        for (ChunkLoaderResult result : results) {
            uniqueEndpoints.add(result.primary());
            if (result.paired() != null) uniqueEndpoints.add(result.paired());
        }
        long overworldLazyMobs = uniqueEndpoints.stream()
            .filter(entry -> entry.dimPath().equals("overworld"))
            .mapToLong(LoaderEntry::lazyMonsterCount)
            .sum();
        long netherLazyMobs = uniqueEndpoints.stream()
            .filter(entry -> entry.dimPath().equals("the_nether"))
            .mapToLong(LoaderEntry::lazyMonsterCount)
            .sum();
        if (portalCount == 0 && pearlCount == 0) return "-- chunk loaders: none found --";

        StringBuilder header = new StringBuilder("-- chunk loaders: ");
        if (portalCount > 0) {
            header.append(portalCount).append(" portal loader").append(portalCount > 1 ? "s" : "");
        }
        if (portalCount > 0 && pearlCount > 0) header.append(", ");
        if (pearlCount > 0) {
            header.append(pearlCount).append(" stasis chamber").append(pearlCount > 1 ? "s" : "");
        }
        header.append(", OW Lazy Mobs: ").append(overworldLazyMobs)
            .append(", Nether Lazy Mobs: ").append(netherLazyMobs);
        return header.append(" --").toString();
    }

    private static void sendChunkLoaderGroups(
            CommandSourceStack source, List<ChunkLoaderResult> results, String playerDim, String tpTarget) {
        for (int i = 0; i < results.size(); i++) {
            for (MutableComponent line : formatChunkLoaderLines(results.get(i), playerDim, tpTarget)) {
                source.sendSuccess(() -> line, false);
            }
            if (i < results.size() - 1) {
                source.sendSuccess(() -> Component.literal(" "), false);
            }
        }
    }

    public static Comparator<ChunkLoaderResult> chunkLoaderResultOrder() {
        return Comparator.comparingInt(ResultFormatter::chunkLoaderMobPriority)
            .thenComparingInt(ResultFormatter::chunkLoaderSortGroup)
                .thenComparing(result -> chunkLoaderSortEntry(result).dimPath())
                .thenComparingInt(result -> chunkLoaderSortEntry(result).pos().x())
                .thenComparingInt(result -> chunkLoaderSortEntry(result).pos().z())
                .thenComparing(result -> result.primary().dimPath())
                .thenComparingInt(result -> result.primary().pos().x())
                .thenComparingInt(result -> result.primary().pos().z());
    }

    private static int chunkLoaderMobPriority(ChunkLoaderResult result) {
        if (result.primary().type() != LoaderType.PORTAL) return 2;
        if (result.hasLazyMobs()) return 1;
        return 0;
    }

    private static int chunkLoaderSortGroup(ChunkLoaderResult result) {
        if (result.primary().type() != LoaderType.PORTAL) return 3;
        if (result.paired() != null || result.primary().dimPath().equals("the_nether")) return 0;
        if (result.primary().dimPath().equals("overworld")) return 1;
        return 2;
    }

    private static LoaderEntry chunkLoaderSortEntry(ChunkLoaderResult result) {
        return result.paired() != null ? result.paired() : result.primary();
    }

    private static List<MutableComponent> formatChunkLoaderLines(
            ChunkLoaderResult result, String playerDim, String tpTarget) {
        LoaderEntry primary = result.primary();
        LoaderEntry paired = result.paired();
        if (paired != null) {
            LoaderEntry nether = primary.dimPath().equals("the_nether") ? primary : paired;
            LoaderEntry overworld = nether == primary ? paired : primary;
            return List.of(
                    formatChunkLoaderEndpoint("  ", nether, false, playerDim, tpTarget),
                    formatChunkLoaderEndpoint("  ", overworld, false, playerDim, tpTarget));
        }

        if (primary.type() == LoaderType.PORTAL && primary.dimPath().equals("the_nether")) {
            return List.of(
                formatChunkLoaderEndpoint("  ", primary, false, playerDim, tpTarget),
                formatUnconfirmedEndpoint("OW"));
        }
        if (primary.type() == LoaderType.PORTAL && primary.dimPath().equals("overworld")) {
            return List.of(
                formatUnconfirmedEndpoint("Nether"),
                formatChunkLoaderEndpoint("  ", primary, false, playerDim, tpTarget));
        }

        String prefix = primary.type() == LoaderType.PORTAL ? "  " : "  Pearl   ";
        return List.of(formatChunkLoaderEndpoint(
            prefix, primary, false, playerDim, tpTarget));
        }

        private static MutableComponent formatUnconfirmedEndpoint(String dimension) {
        return Component.literal("  " + dimension + " (unconfirmed)").withStyle(ChatFormatting.GRAY);
    }

    private static MutableComponent formatChunkLoaderEndpoint(
            String prefix, LoaderEntry entry, boolean unconfirmed, String playerDim, String tpTarget) {
        MutableComponent line = Component.literal(prefix).withStyle(ChatFormatting.WHITE);
        line.append(formatChunkLink(entry, playerDim, tpTarget));
        if (unconfirmed) {
            line.append(Component.literal("  (unconfirmed)").withStyle(ChatFormatting.GRAY));
        }
        if (entry.lazyMonsterCount() > 0) {
            line.append(Component.literal("  Lazy Mobs: " + entry.lazyMonsterCount())
                    .withStyle(ChatFormatting.YELLOW));
        }
        return line;
    }

    private static MutableComponent formatChunkLink(LoaderEntry entry, String playerDim, String tpTarget) {
        String dimLabel = switch (entry.dimPath()) {
            case "overworld"  -> "OW";
            case "the_nether" -> "Nether";
            case "the_end"    -> "End";
            default           -> entry.dimPath();
        };
        String coords = String.format("%s (%d, %d)", dimLabel, entry.pos().x(), entry.pos().z());
        String tpCommand = String.format("/tp " + tpTarget + " %d ~ %d",
                entry.pos().getMiddleBlockX(), entry.pos().getMiddleBlockZ());
        return Component.literal(coords).withStyle(
                teleportLinkStyle(tpCommand, entry.dimPath(), playerDim, ChatFormatting.GREEN));
    }

    private static Style teleportLinkStyle(
            String tpCommand, @Nullable String targetDimension, String playerDimension, ChatFormatting localColor) {
        if (targetDimension != null
                && !targetDimension.equals(ALL_DIMENSIONS_LABEL)
                && normalizeDimension(targetDimension).equals(normalizeDimension(playerDimension))) {
            return Style.EMPTY.withColor(localColor)
                    .withClickEvent(new ClickEvent.SuggestCommand(tpCommand));
        }

        String instruction;
        if (targetDimension == null || targetDimension.equals(ALL_DIMENSIONS_LABEL)) {
            instruction = "Switch to the dimension containing this result, then rerun the command to get clickable teleport links.";
        } else {
            instruction = "Switch to " + dimensionInstructionName(targetDimension)
                    + ", then rerun the command to get clickable teleport links.";
        }
        return Style.EMPTY.withColor(ChatFormatting.RED)
            .withHoverEvent(new HoverEvent.ShowText(Component.literal(instruction)));
        }

    private static String normalizeDimension(String dimension) {
        return switch (dimension) {
            case "the_nether", "nether" -> "nether";
            case "the_end", "end" -> "end";
            default -> dimension;
        };
    }

    private static String dimensionInstructionName(String dimension) {
        return switch (normalizeDimension(dimension)) {
            case "overworld" -> "the Overworld";
            case "nether" -> "the Nether";
            case "end" -> "the End";
            default -> dimension;
        };
    }

    static String tpTarget(CommandSourceStack source) {
        return source.getEntity() != null ? source.getTextName() : "@s";
    }

    /**
     * Returns "[namespace] " for non-vanilla registry IDs, or "" for minecraft IDs.
     * Used to attribute modded types in profile output.
     */
    private static String modPrefix(Identifier id) {
        return "minecraft".equals(id.getNamespace()) ? "" : "[" + id.getNamespace() + "] ";
    }

    public static String dimensionName(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> key) {
        String path = key.identifier().getPath();
        return switch (path) {
            case "overworld" -> "overworld";
            case "the_nether" -> "nether";
            case "the_end"    -> "end";
            default           -> path;
        };
    }
}
