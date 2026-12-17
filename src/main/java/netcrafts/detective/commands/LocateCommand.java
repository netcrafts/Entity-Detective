package netcrafts.detective.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.IdentifierArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.SuggestLiteralString;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.Vec3;

import netcrafts.detective.EntityDetective;
import netcrafts.detective.output.ResultFormatter;
import netcrafts.detective.query.ChunkLoaderQuery;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderType;
import netcrafts.detective.query.EntityProfiler;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.EntityQuery.ItemTypeCount;
import netcrafts.detective.query.EntityQuery.EntityTypeCount;
import netcrafts.detective.query.MobCapInfo;
import netcrafts.detective.query.PersistenceType;
import netcrafts.detective.query.RangeFilter;

import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;


@SuppressWarnings({"null", "java:S2589"})
public class LocateCommand {

    private LocateCommand() {}

    private static final String ERR_INTERNAL  = "An internal error occurred. Check server logs.";
    private static final String ERR_DIM       = "Unknown dimension: ";
    private static final String ERR_CATEGORY  = "Unknown category: ";
    private static final String ERR_ENTITY    = "Unknown entity type: ";

    // 5.5.5 — Per-player cooldown: prevents command spam from stalling the server
    private static final Map<UUID, Long> LAST_USE = new HashMap<>();
    private static final int COOLDOWN_TICKS = 20; // 1 second
    public static final Predicate<CommandSourceStack> COMMAND_PERMISSION =
            PermissionPredicates.require(Identifier.fromNamespaceAndPath("entitydetective", "command"),
                    PermissionLevel.GAMEMASTERS);

    /** Called on player disconnect to free the cooldown entry. */
    public static void clearCooldown(UUID playerId) {
        LAST_USE.remove(playerId);
    }

    /** Returns true (and sends a failure message) if the player is on cooldown. Console is never rate-limited. */
    private static boolean onCooldown(CommandContext<CommandSourceStack> ctx) {
        if (tryAcquireCooldown(ctx.getSource())) return false;
        ctx.getSource().sendFailure(Component.literal("Command on cooldown, please wait a moment."));
        return true;
    }

    public static boolean tryAcquireCooldown(CommandSourceStack source) {
        Entity entity = source.getEntity();
        if (entity == null) return true; // console source — never rate-limited
        UUID id = entity.getUUID();
        long now = source.getServer().getTickCount();
        if (now - LAST_USE.getOrDefault(id, 0L) < COOLDOWN_TICKS) {
            return false;
        }
        LAST_USE.put(id, now);
        return true;
    }

    private static final List<String> CATEGORIES = Arrays.stream(MobCategory.values())
            .filter(c -> c != MobCategory.MISC)
            .map(MobCategory::getName)
            .toList();

    private static final List<String> DIMENSIONS = List.of("overworld", "nether", "end");

    private static final SuggestionProvider<CommandSourceStack> CATEGORY_SUGGESTIONS =
            SuggestLiteralString.suggestLiteral(CATEGORIES.toArray(new String[0]));

    private static final SuggestionProvider<CommandSourceStack> DIM_SUGGESTIONS =
            SuggestLiteralString.suggestLiteral(DIMENSIONS.toArray(new String[0]));

    private static final SuggestionProvider<CommandSourceStack> PERSIST_TYPE_SUGGESTIONS =
            SuggestLiteralString.suggestLiteral(PersistenceType.COMMAND_NAMES.toArray(new String[0]));

    private static PersistenceType parsePersistenceType(CommandContext<CommandSourceStack> ctx) {
        String name = StringArgument.getString(ctx, "persistType");
        PersistenceType t = PersistenceType.fromCommandName(name);
        if (t == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "Unknown persistence type '" + name + "'. Valid: " + String.join(", ", PersistenceType.COMMAND_NAMES)));
        }
        return t != null ? t : PersistenceType.ALL;
    }

    private static final SuggestionProvider<CommandSourceStack> ENTITY_TYPE_SUGGESTIONS =
            SuggestionProviders.serverOnly((server, ctx, builder) -> {
                java.util.Set<String> keys = new java.util.TreeSet<>();
                java.util.ArrayList<Entity> buf = new java.util.ArrayList<>();
                server.getAllLevels().forEach(level -> {
                    buf.clear();
                    level.getEntities(EntityTypeTest.forClass(Entity.class), e -> true, buf);
                    for (Entity e : buf) {
                        Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType());
                        if (key != null) keys.add(key.toString());
                    }
                });
                String remaining = builder.getRemaining().toLowerCase();
                // Also include all registered block entity types for BE profiling
                BuiltInRegistries.BLOCK_ENTITY_TYPE.keySet().forEach(key -> keys.add(key.toString()));
                keys.stream()
                        .filter(k -> k.toLowerCase().contains(remaining))
                        .forEach(builder::suggest);
                return builder.buildFuture();
            });

    // Dynamic suggestions: only item types that currently have at least one loaded ItemEntity
    private static final SuggestionProvider<CommandSourceStack> ITEM_TYPE_SUGGESTIONS =
            SuggestionProviders.serverOnly((server, ctx, builder) -> {
                java.util.Set<String> keys = new java.util.TreeSet<>();
                java.util.ArrayList<ItemEntity> buf = new java.util.ArrayList<>();
                server.getAllLevels().forEach(level -> {
                    buf.clear();
                    level.getEntities(EntityTypeTest.forClass(ItemEntity.class), e -> true, buf);
                    for (ItemEntity ie : buf) {
                        Identifier key = BuiltInRegistries.ITEM.getKey(ie.getItem().getItem());
                        if (key != null) keys.add(key.toString());
                    }
                });
                String remaining = builder.getRemaining().toLowerCase();
                keys.stream()
                        .filter(k -> k.toLowerCase().contains(remaining))
                        .forEach(builder::suggest);
                return builder.buildFuture();
            });

    private static final SuggestionProvider<CommandSourceStack> ONLINE_PLAYER_SUGGESTIONS =
            SuggestionProviders.serverOnly((server, ctx, builder) -> {
                server.getPlayerList().getPlayers()
                        .stream().map(p -> p.getName().getString())
                        .forEach(builder::suggest);
                return builder.buildFuture();
            });

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var permission = COMMAND_PERMISSION;
        LiteralCommandNode<CommandSourceStack> mainNode = dispatcher.register(
            Commands.literal("entitydetective")
                // 26.4 rejects custom lambdas here; only vanilla/Fabric permission predicates are allowed
                .requires(permission)

                // /entitydetective mob cap
                // /entitydetective mob <category> [--lazy-only] [--persistent] [--world <dim>] [--detail]
                .then(Commands.literal("mob")

                    // mob cap — shows live mob cap for player's current dimension
                    .then(Commands.literal("cap")
                        .executes(ctx -> executeMobcap(ctx, null))
                    )

                    // mob <category> [flags]
                    .then(Commands.argument("category", StringArgument.word())
                        .suggests(CATEGORY_SUGGESTIONS)
                        .executes(ctx -> executeMobSummary(ctx, null, false))
                        .then(Commands.literal("--detail")
                            .executes(ctx -> executeMobDetail(ctx, null, false, false, PersistenceType.ALL))
                        )
                        .then(Commands.literal("--lazy-only")
                            .executes(ctx -> executeLazyMobList(ctx, null, false))
                            .then(Commands.literal("--detail")
                                .executes(ctx -> executeMobDetail(ctx, null, true, false, PersistenceType.ALL))
                            )
                            .then(Commands.literal("--world")
                                .then(Commands.argument("dim", StringArgument.word())
                                    .suggests(DIM_SUGGESTIONS)
                                    .executes(ctx -> executeLazyMobList(ctx, StringArgument.getString(ctx, "dim"), false))
                                    .then(Commands.literal("--detail")
                                        .executes(ctx -> executeMobDetail(ctx, StringArgument.getString(ctx, "dim"), true, false, PersistenceType.ALL))
                                    )
                                )
                            )
                            .then(Commands.literal("--persistent")
                                .executes(ctx -> executeLazyMobList(ctx, null, true))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeMobDetail(ctx, null, true, true, PersistenceType.ALL))
                                )
                            )
                        )
                        .then(Commands.literal("--persistent")
                            .executes(ctx -> executePersistentMobList(ctx, null, PersistenceType.ALL))
                            .then(Commands.argument("persistType", StringArgument.word())
                                .suggests(PERSIST_TYPE_SUGGESTIONS)
                                .executes(ctx -> executePersistentMobList(ctx, null, parsePersistenceType(ctx)))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeMobDetail(ctx, null, false, true, parsePersistenceType(ctx)))
                                )
                                .then(Commands.literal("--world")
                                    .then(Commands.argument("dim", StringArgument.word())
                                        .suggests(DIM_SUGGESTIONS)
                                        .executes(ctx -> executePersistentMobList(ctx, StringArgument.getString(ctx, "dim"), parsePersistenceType(ctx)))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeMobDetail(ctx, StringArgument.getString(ctx, "dim"), false, true, parsePersistenceType(ctx)))
                                        )
                                    )
                                )
                            )
                        )
                        .then(Commands.literal("--world")
                            .then(Commands.argument("dim", StringArgument.word())
                                .suggests(DIM_SUGGESTIONS)
                                .executes(ctx -> executeMobSummary(ctx, StringArgument.getString(ctx, "dim"), false))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeMobDetail(ctx, StringArgument.getString(ctx, "dim"), false, false, PersistenceType.ALL))
                                )
                            )
                        )
                        .then(Commands.literal("--range")
                            .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                                .executes(ctx -> executeMobSummaryRange(ctx))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeMobDetailRange(ctx, false, false, PersistenceType.ALL))
                                )
                                .then(Commands.literal("--lazy-only")
                                    .executes(ctx -> executeMobLazyListRange(ctx, false))
                                    .then(Commands.literal("--detail")
                                        .executes(ctx -> executeMobDetailRange(ctx, true, false, PersistenceType.ALL))
                                    )
                                    .then(Commands.literal("--persistent")
                                        .executes(ctx -> executeMobLazyListRange(ctx, true))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeMobDetailRange(ctx, true, true, PersistenceType.ALL))
                                        )
                                    )
                                )
                                .then(Commands.literal("--persistent")
                                    .executes(ctx -> executeMobPersistentListRange(ctx, PersistenceType.ALL))
                                    .then(Commands.argument("persistType", StringArgument.word())
                                        .suggests(PERSIST_TYPE_SUGGESTIONS)
                                        .executes(ctx -> executeMobPersistentListRange(ctx, parsePersistenceType(ctx)))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeMobDetailRange(ctx, false, true, parsePersistenceType(ctx)))
                                        )
                                    )
                                )
                            )
                        )
                    )
                )

                // /entitydetective entity              — summary of all entity types by count
                // /entitydetective entity --range <n>  — census of all entity types in range
                // /entitydetective entity --lazy-only  — filtered type-count table
                // /entitydetective entity locate <type> [--lazy-only] [--world <dim>] [--detail]
                // /entitydetective entity profile <type> [<ticks>]
                .then(Commands.literal("entity")
                    .executes(ctx -> executeEntitySummary(ctx, null, false))
                    .then(Commands.literal("--detail")
                        .executes(ctx -> executeEntityDetail(ctx, null, false, false))
                    )
                    .then(Commands.literal("--world")
                        .then(Commands.argument("dim", StringArgument.word())
                            .suggests(DIM_SUGGESTIONS)
                            .executes(ctx -> executeEntitySummary(ctx, StringArgument.getString(ctx, "dim"), false))
                            .then(Commands.literal("--detail")
                                .executes(ctx -> executeEntityDetail(ctx, StringArgument.getString(ctx, "dim"), false, false))
                            )
                        )
                    )
                    .then(Commands.literal("--persistent")
                        .executes(ctx -> executePersistentEntityList(ctx, null))
                        .then(Commands.literal("--detail")
                            .executes(ctx -> executeEntityDetail(ctx, null, false, true))
                        )
                        .then(Commands.literal("--world")
                            .then(Commands.argument("dim", StringArgument.word())
                                .suggests(DIM_SUGGESTIONS)
                                .executes(ctx -> executePersistentEntityList(ctx, StringArgument.getString(ctx, "dim")))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeEntityDetail(ctx, StringArgument.getString(ctx, "dim"), false, true))
                                )
                            )
                        )
                    )
                    .then(Commands.literal("--lazy-only")
                        .executes(ctx -> executeLazyEntityList(ctx, null, false))
                        .then(Commands.literal("--detail")
                            .executes(ctx -> executeEntityDetail(ctx, null, true, false))
                        )
                        .then(Commands.literal("--world")
                            .then(Commands.argument("dim", StringArgument.word())
                                .suggests(DIM_SUGGESTIONS)
                                .executes(ctx -> executeLazyEntityList(ctx, StringArgument.getString(ctx, "dim"), false))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeEntityDetail(ctx, StringArgument.getString(ctx, "dim"), true, false))
                                )
                            )
                        )
                        .then(Commands.literal("--persistent")
                            .executes(ctx -> executeLazyEntityList(ctx, null, true))
                            .then(Commands.literal("--detail")
                                .executes(ctx -> executeEntityDetail(ctx, null, true, true))
                            )
                        )
                    )

                    // entity locate <entityType> [flags]
                    .then(Commands.literal("locate")
                        .then(scheduledLocateBranch(false))
                        .then(scheduledLocateBranch(true))
                        .then(Commands.argument("entityType", IdentifierArgument.id())
                            .suggests(ENTITY_TYPE_SUGGESTIONS)
                            .executes(ctx -> executeEntityLocate(ctx, false, null, false, false))
                            .then(Commands.literal("--detail")
                                .executes(ctx -> executeEntityLocate(ctx, false, null, true, false))
                            )
                            .then(Commands.literal("--lazy-only")
                                .executes(ctx -> executeEntityLocate(ctx, true, null, false, false))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeEntityLocate(ctx, true, null, true, false))
                                )
                                .then(Commands.literal("--world")
                                    .then(Commands.argument("dim", StringArgument.word())
                                        .suggests(DIM_SUGGESTIONS)
                                        .executes(ctx -> executeEntityLocate(ctx, true, StringArgument.getString(ctx, "dim"), false, false))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeEntityLocate(ctx, true, StringArgument.getString(ctx, "dim"), true, false))
                                        )
                                    )
                                )
                            )
                            .then(Commands.literal("--world")
                                .then(Commands.argument("dim", StringArgument.word())
                                    .suggests(DIM_SUGGESTIONS)
                                    .executes(ctx -> executeEntityLocate(ctx, false, StringArgument.getString(ctx, "dim"), false, false))
                                    .then(Commands.literal("--detail")
                                        .executes(ctx -> executeEntityLocate(ctx, false, StringArgument.getString(ctx, "dim"), true, false))
                                    )
                                )
                            )
                            .then(Commands.literal("--ticking-only")
                                .executes(ctx -> executeEntityLocate(ctx, false, null, false, true))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeEntityLocate(ctx, false, null, true, true))
                                )
                            )
                            .then(Commands.literal("--range")
                                .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                                    .executes(ctx -> executeEntityLocateRange(ctx, false, false, false))
                                    .then(Commands.literal("--lazy-only")
                                        .executes(ctx -> executeEntityLocateRange(ctx, true, false, false))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeEntityLocateRange(ctx, true, true, false))
                                        )
                                    )
                                    .then(Commands.literal("--ticking-only")
                                        .executes(ctx -> executeEntityLocateRange(ctx, false, false, true))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeEntityLocateRange(ctx, false, true, true))
                                        )
                                    )
                                    .then(Commands.literal("--detail")
                                        .executes(ctx -> executeEntityLocateRange(ctx, false, true, false))
                                    )
                                )
                            )
                        )
                    )
                    .then(Commands.literal("--range")
                        .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                            .executes(ctx -> executeEntityCensus(ctx))
                        )
                    )

                    // entity profile all [ticks] --range <n>
                    // entity profile <type> [ticks] [--range <n>]
                    .then(Commands.literal("profile")
                        .then(Commands.literal("all")
                            .executes(ctx -> executeProfileAllGlobal(ctx, 100))
                            .then(Commands.argument("ticks", IntegerArgument.integer(20, 6000))
                                .executes(ctx -> executeProfileAllGlobal(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                            )
                            .then(Commands.literal("--world")
                                .then(Commands.argument("dim", StringArgument.word())
                                    .suggests(DIM_SUGGESTIONS)
                                    .executes(ctx -> executeProfileAllWorld(ctx, 100))
                                    .then(Commands.argument("ticks", IntegerArgument.integer(20, 6000))
                                        .executes(ctx -> executeProfileAllWorld(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                    )
                                )
                            )
                            .then(Commands.literal("--range")
                                .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                                    .executes(ctx -> executeProfileAll(ctx, 100))
                                    .then(Commands.argument("ticks", IntegerArgument.integer(20, 6000))
                                        .executes(ctx -> executeProfileAll(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                    )
                                )
                            )
                        )
                        .then(Commands.argument("entityType", IdentifierArgument.id())
                            .suggests(ENTITY_TYPE_SUGGESTIONS)
                            .executes(ctx -> executeProfile(ctx, 100))
                            .then(Commands.argument("ticks", IntegerArgument.integer(20, 6000))
                                .executes(ctx -> executeProfile(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                .then(Commands.literal("--range")
                                    .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                                        .executes(ctx -> executeProfileRange(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                    )
                                )
                                .then(Commands.literal("--debug")
                                    .executes(ctx -> executeProfileDebug(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                )
                            )
                            .then(Commands.literal("--world")
                                .then(Commands.argument("dim", StringArgument.word())
                                    .suggests(DIM_SUGGESTIONS)
                                    .executes(ctx -> executeProfileWorld(ctx, 100))
                                    .then(Commands.argument("ticks", IntegerArgument.integer(20, 6000))
                                        .executes(ctx -> executeProfileWorld(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                    )
                                )
                            )
                            .then(Commands.literal("--range")
                                .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                                    .executes(ctx -> executeProfileRange(ctx, 100))
                                    .then(Commands.argument("ticks", IntegerArgument.integer(20, 6000))
                                        .executes(ctx -> executeProfileRange(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                    )
                                )
                            )
                            .then(Commands.literal("--debug")
                                .executes(ctx -> executeProfileDebug(ctx, 100))
                                .then(Commands.argument("ticks", IntegerArgument.integer(20, 6000))
                                    .executes(ctx -> executeProfileDebug(ctx, IntegerArgument.getInteger(ctx, "ticks")))
                                )
                            )
                        )
                    )
                )

                // /entitydetective item              — summary across all dimensions
                // /entitydetective item --world <dim>
                // /entitydetective item locate <item_id> [--world <dim>]
                .then(Commands.literal("item")
                    .executes(ctx -> executeItemSummary(ctx, null))
                    .then(Commands.literal("--detail")
                        .executes(ctx -> executeItemDetail(ctx, null, false))
                    )
                    .then(Commands.literal("--world")
                        .then(Commands.argument("dim", StringArgument.word())
                            .suggests(DIM_SUGGESTIONS)
                            .executes(ctx -> executeItemSummary(ctx, StringArgument.getString(ctx, "dim")))
                            .then(Commands.literal("--detail")
                                .executes(ctx -> executeItemDetail(ctx, StringArgument.getString(ctx, "dim"), false))
                            )
                        )
                    )
                    .then(Commands.literal("--lazy-only")
                        .executes(ctx -> executeLazyItemList(ctx, null))
                        .then(Commands.literal("--detail")
                            .executes(ctx -> executeItemDetail(ctx, null, true))
                        )
                        .then(Commands.literal("--world")
                            .then(Commands.argument("dim", StringArgument.word())
                                .suggests(DIM_SUGGESTIONS)
                                .executes(ctx -> executeLazyItemList(ctx, StringArgument.getString(ctx, "dim")))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeItemDetail(ctx, StringArgument.getString(ctx, "dim"), true))
                                )
                            )
                        )
                    )
                    .then(Commands.literal("--range")
                        .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                            .executes(ctx -> executeItemSummaryRange(ctx))
                            .then(Commands.literal("--detail")
                                .executes(ctx -> executeItemDetailRange(ctx, false))
                            )
                        )
                    )
                    .then(Commands.literal("locate")
                        .then(Commands.argument("itemType", IdentifierArgument.id())
                            .suggests(ITEM_TYPE_SUGGESTIONS)
                            .executes(ctx -> executeItemLocate(ctx, false, null, false))
                            .then(Commands.literal("--detail")
                                .executes(ctx -> executeItemLocate(ctx, false, null, true))
                            )
                            .then(Commands.literal("--lazy-only")
                                .executes(ctx -> executeItemLocate(ctx, true, null, false))
                                .then(Commands.literal("--detail")
                                    .executes(ctx -> executeItemLocate(ctx, true, null, true))
                                )
                                .then(Commands.literal("--world")
                                    .then(Commands.argument("dim", StringArgument.word())
                                        .suggests(DIM_SUGGESTIONS)
                                        .executes(ctx -> executeItemLocate(ctx, true, StringArgument.getString(ctx, "dim"), false))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeItemLocate(ctx, true, StringArgument.getString(ctx, "dim"), true))
                                        )
                                    )
                                )
                            )
                            .then(Commands.literal("--world")
                                .then(Commands.argument("dim", StringArgument.word())
                                    .suggests(DIM_SUGGESTIONS)
                                    .executes(ctx -> executeItemLocate(ctx, false, StringArgument.getString(ctx, "dim"), false))
                                    .then(Commands.literal("--detail")
                                        .executes(ctx -> executeItemLocate(ctx, false, StringArgument.getString(ctx, "dim"), true))
                                    )
                                )
                            )
                            .then(Commands.literal("--range")
                                .then(Commands.argument("range", IntegerArgument.integer(RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                                    .executes(ctx -> executeItemLocateRange(ctx, false, false))
                                    .then(Commands.literal("--detail")
                                        .executes(ctx -> executeItemLocateRange(ctx, false, true))
                                    )
                                    .then(Commands.literal("--lazy-only")
                                        .executes(ctx -> executeItemLocateRange(ctx, true, false))
                                        .then(Commands.literal("--detail")
                                            .executes(ctx -> executeItemLocateRange(ctx, true, true))
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
                // /entitydetective hotspot — top-10 combined chunk scan
                .then(Commands.literal("hotspot")
                    .executes(LocateCommand::executeHotspot)
                )

                // /entitydetective chunks — list all active portal loaders and stasis chambers
                .then(Commands.literal("chunks")
                    .executes(ctx -> executeChunkLoaders(ctx, null, false))
                    .then(Commands.literal("--hasmobs")
                        .executes(ctx -> executeChunkLoaders(ctx, null, true))
                    )
                    .then(Commands.literal("loaders")
                        .executes(ctx -> executeChunkLoaders(ctx, LoaderType.PORTAL, false))
                        .then(Commands.literal("--hasmobs")
                            .executes(ctx -> executeChunkLoaders(ctx, LoaderType.PORTAL, true))
                        )
                    )
                    .then(Commands.literal("stasis")
                        .executes(ctx -> executeChunkLoaders(ctx, LoaderType.ENDER_PEARL, false))
                        .then(Commands.literal("--hasmobs")
                            .executes(ctx -> executeChunkLoaders(ctx, LoaderType.ENDER_PEARL, true))
                        )
                    )
                )
                // /entitydetective nark <playerName> — profile all entities in 21x21 chunks around target
                .then(Commands.literal("nark")
                    .then(Commands.argument("playerName", StringArgument.word())
                        .suggests(ONLINE_PLAYER_SUGGESTIONS)
                        .executes(ctx -> executeNark(ctx))
                    )
                )
        );
        dispatcher.register(Commands.literal("ed").requires(permission).redirect(mainNode));
    }

    private static int executeHotspot(CommandContext<CommandSourceStack> ctx) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            ServerPlayer player = source.getEntity() instanceof ServerPlayer p ? p : null;
            if (!EntityProfiler.INSTANCE.startCombinedHotspot(player == null ? null : player.getUUID(),
                    player == null ? null : player.connection,
                    results -> ResultFormatter.sendCombinedHotspotResults(source, results, 20),
                    () -> source.sendFailure(Component.literal(ERR_INTERNAL)))) {
                source.sendFailure(Component.literal("A profile is already running. Wait for it to complete."));
                return 0;
            }
            source.sendSuccess(() -> Component.literal("Scanning chunk hotspots (20 ticks)..."), false);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in hotspot command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeChunkLoaders(CommandContext<CommandSourceStack> ctx, @Nullable LoaderType filter, boolean hasMobs) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            var results = ChunkLoaderQuery.findAll(source.getServer());
            if (filter != null || hasMobs) {
                results = results.stream()
                        .filter(r -> (filter == null || r.primary().type() == filter)
                                && (!hasMobs || r.hasLazyMobs()))
                        .toList();
            }
            ResultFormatter.sendChunkLoaderResults(source, results);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in chunks command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeNark(CommandContext<CommandSourceStack> ctx) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            String playerName = StringArgument.getString(ctx, "playerName");
            ServerPlayer target = source.getServer().getPlayerList().getPlayerByName(playerName);
            if (target == null) {
                source.sendFailure(Component.literal("Player '" + playerName + "' is not online."));
                return 0;
            }
            Vec3 centre = target.position();
            ResourceKey<Level> dim = target.level().dimension();
            EntityProfiler.INSTANCE.startAllTypesForPlayer(source, 100, playerName, centre, dim, 10);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in nark command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeMobcap(CommandContext<CommandSourceStack> ctx, String dimArg) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            ServerLevel world = resolveWorld(source, dimArg);
            if (world == null) {
                source.sendFailure(Component.literal(ERR_DIM + dimArg));
                return 0;
            }
            String dimName = ResultFormatter.dimensionName(world.dimension());
            ResultFormatter.sendMobcap(source, MobCapInfo.getForDimension(world), dimName);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in mobcap command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeMobSummary(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg,
            boolean persistent) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst()
                    .orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }

            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var counts = EntityQuery.countEntitiesByCategory(world, category, persistent, PersistenceType.ALL);
                ResultFormatter.sendMobSummary(source, counts, categoryName, dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in mob summary command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeLazyMobList(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg,
            boolean persistent) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst()
                    .orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }

            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var counts = EntityQuery.countLazyByCategory(world, category, persistent, PersistenceType.ALL);
                String label = categoryName + (persistent ? " (lazy + persistent)" : " (lazy only)");
                ResultFormatter.sendMobSummary(source, counts, label, dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in lazy mob list command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executePersistentMobList(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg,
            PersistenceType subType) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst()
                    .orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }

            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var counts = EntityQuery.countEntitiesByCategory(world, category, true, subType);
                String subLabel = subType != PersistenceType.ALL ? ": " + subType.name().toLowerCase().replace('_', '-') : "";
                ResultFormatter.sendMobSummary(source, counts, categoryName + " (persistent" + subLabel + ")", dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in persistent mob list command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executePersistentEntityList(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var counts = EntityQuery.countEntitiesByType(world, true);
                ResultFormatter.sendEntitySummary(source, counts, dimName + " (persistent)");
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in persistent entity list command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<CommandSourceStack> scheduledLocateBranch(boolean fluid) {
        return Commands.literal(fluid ? "--ft" : "--bt")
                .then(Commands.argument("tickType", IdentifierArgument.id())
                        .suggests(SuggestionProviders.serverOnly((server, ctx, builder) -> {
                            var ids = fluid ? BuiltInRegistries.FLUID.keySet() : BuiltInRegistries.BLOCK.keySet();
                            String remaining = builder.getRemaining().toLowerCase(java.util.Locale.ROOT);
                            ids.stream().map(Identifier::toString).filter(id -> id.contains(remaining))
                                    .sorted().forEach(builder::suggest);
                            return builder.buildFuture();
                        }))
                        .executes(ctx -> executeScheduledLocate(ctx, fluid, null, false, false))
                        .then(Commands.literal("--detail")
                                .executes(ctx -> executeScheduledLocate(ctx, fluid, null, false, true)))
                        .then(Commands.literal("--world")
                                .then(Commands.argument("dim", StringArgument.word()).suggests(DIM_SUGGESTIONS)
                                        .executes(ctx -> executeScheduledLocate(ctx, fluid,
                                                StringArgument.getString(ctx, "dim"), false, false))
                                        .then(Commands.literal("--detail")
                                                .executes(ctx -> executeScheduledLocate(ctx, fluid,
                                                        StringArgument.getString(ctx, "dim"), false, true)))))
                        .then(Commands.literal("--range")
                                .then(Commands.argument("range", IntegerArgument.integer(
                                                RangeFilter.MIN_RANGE_CHUNKS, RangeFilter.MAX_RANGE_CHUNKS))
                                        .executes(ctx -> executeScheduledLocate(ctx, fluid, null, true, false))
                                        .then(Commands.literal("--detail")
                                                .executes(ctx -> executeScheduledLocate(ctx, fluid, null, true, true))))));
    }

    private static int executeScheduledLocate(CommandContext<CommandSourceStack> ctx, boolean fluid,
                                               @Nullable String dimArg, boolean range, boolean detail) {
        if (onCooldown(ctx)) return 0;
        var source = ctx.getSource();
        try {
            var id = IdentifierArgument.getId(ctx, "tickType");
            var block = fluid ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
            var fluidType = fluid ? BuiltInRegistries.FLUID.getOptional(id).orElse(null) : null;
            if (block == null && fluidType == null) {
                source.sendFailure(Component.literal("Unknown " + (fluid ? "fluid" : "block") + " type: " + id));
                return 0;
            }
            if (range && RangeFilter.sourceIsNotPlayer(source)) return 0;
            ServerLevel world = dimArg != null ? resolveWorld(source, dimArg) : range ? source.getLevel() : null;
            if (dimArg != null && world == null) {
                source.sendFailure(Component.literal(ERR_DIM + dimArg));
                return 0;
            }
            ServerPlayer player = source.getEntity() instanceof ServerPlayer p ? p : null;
            String label = (fluid ? "[FT] " : "[BT] ") + id;
            boolean started = EntityProfiler.INSTANCE.startScheduledLocate(player == null ? null : player.getUUID(),
                    player == null ? null : player.connection, block, fluidType, world == null ? null : world.dimension(),
                    range ? source.getPosition() : null, range ? IntegerArgument.getInteger(ctx, "range") : 0,
                    result -> ResultFormatter.sendScheduledLocateResults(source, result, label, detail),
                    () -> source.sendFailure(Component.literal(ERR_INTERNAL)));
            if (!started) {
                source.sendFailure(Component.literal("A profile or observation is already running. Wait for it to complete."));
                return 0;
            }
            source.sendSuccess(() -> Component.literal("Observing " + label + " for 100 server ticks..."), false);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("Entity Detective: failed to locate scheduled ticks", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeEntityLocate(
            CommandContext<CommandSourceStack> ctx,
            boolean lazyOnly,
            String dimArg,
            boolean detail,
            boolean tickingOnly) {

        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            Identifier id = IdentifierArgument.getId(ctx, "entityType");
            Optional<EntityType<?>> typeOpt = BuiltInRegistries.ENTITY_TYPE.getOptional(id);

            // Block entity fallback — locate BEs in loaded chunks
            if (typeOpt.isEmpty()) {
                Optional<BlockEntityType<?>> beTypeOpt = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id);
                if (beTypeOpt.isEmpty()) {
                    source.sendFailure(Component.literal(ERR_ENTITY + id));
                    return 0;
                }
                BlockEntityType<?> beType = beTypeOpt.get();
                if (tickingOnly) {
                    // Silently run a profiling window and report positions observed ticking.
                    EntityProfiler.INSTANCE.startBELocate(source, beType, 20, detail);
                    return 1;
                }
                String label = id.toString();
                List<ServerLevel> beWorlds;
                if (dimArg == null) {
                    beWorlds = new java.util.ArrayList<>();
                    source.getServer().getAllLevels().forEach(beWorlds::add);
                } else {
                    ServerLevel beWorld = resolveWorld(source, dimArg);
                    if (beWorld == null) {
                        source.sendFailure(Component.literal(ERR_DIM + dimArg));
                        return 0;
                    }
                    beWorlds = List.of(beWorld);
                }
                for (ServerLevel beWorld : beWorlds) {
                    String dimName = ResultFormatter.dimensionName(beWorld.dimension());
                    var beResults = EntityQuery.findBlockEntitiesByType(beWorld, beType, false);
                    ResultFormatter.sendBELocateResults(source, beResults, label, dimName, detail);
                }
                return 1;
            }

            EntityType<?> entityType = typeOpt.get();
            String label = id.toString();

            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var results = EntityQuery.findByType(world, entityType, lazyOnly);
                ResultFormatter.sendLocateResults(source, results, label, dimName, lazyOnly, detail);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in entity locate command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeLazyEntityList(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg,
            boolean persistent) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var counts = EntityQuery.countLazyEntities(world, persistent);
                String filterNote = persistent ? " (lazy + persistent)" : " (lazy only)";
                ResultFormatter.sendEntitySummary(source, counts, dimName + filterNote);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in lazy entity list command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeEntitySummary(CommandContext<CommandSourceStack> ctx, @Nullable String dimArg, boolean persistent) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                List<EntityTypeCount> counts = EntityQuery.countEntitiesByType(world, persistent);
                ResultFormatter.sendEntitySummary(source, counts, dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in entity summary command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeLazyItemList(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var counts = EntityQuery.countLazyItemsByType(world);
                ResultFormatter.sendItemSummary(source, counts, dimName + " (lazy only)");
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in lazy item list command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeItemSummary(CommandContext<CommandSourceStack> ctx, @Nullable String dimArg) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                List<ItemTypeCount> counts = EntityQuery.countItemsByType(world);
                ResultFormatter.sendItemSummary(source, counts, dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in item_summary command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeItemLocate(CommandContext<CommandSourceStack> ctx, boolean lazyOnly, @Nullable String dimArg, boolean detail) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            Identifier id = IdentifierArgument.getId(ctx, "itemType");
            // Validate item exists in registry
            if (!BuiltInRegistries.ITEM.containsKey(id)) {
                source.sendFailure(Component.literal("Unknown item: " + id));
                return 0;
            }
            String label = id.toString();

            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }

            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var results = EntityQuery.findItemsByType(world, id, lazyOnly);
                ResultFormatter.sendLocateResults(source, results, label, dimName, lazyOnly, detail);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in item_locate command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeProfile(CommandContext<CommandSourceStack> ctx, int ticks) {
        CommandSourceStack source = ctx.getSource();
        try {
            Identifier id = IdentifierArgument.getId(ctx, "entityType");
            Optional<EntityType<?>> typeOpt = BuiltInRegistries.ENTITY_TYPE.getOptional(id);
            if (typeOpt.isPresent()) {
                EntityProfiler.INSTANCE.start(source, typeOpt.get(), ticks);
                return 1;
            }
            Optional<BlockEntityType<?>> beTypeOpt = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id);
            if (beTypeOpt.isPresent()) {
                EntityProfiler.INSTANCE.startBE(source, beTypeOpt.get(), ticks);
                return 1;
            }
            source.sendFailure(Component.literal(ERR_ENTITY + id));
            return 0;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in profile command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeProfileDebug(CommandContext<CommandSourceStack> ctx, int ticks) {
        CommandSourceStack source = ctx.getSource();
        try {
            Identifier id = IdentifierArgument.getId(ctx, "entityType");
            Optional<BlockEntityType<?>> beTypeOpt = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id);
            if (beTypeOpt.isPresent()) {
                EntityProfiler.INSTANCE.startBEDebug(source, beTypeOpt.get(), ticks);
                return 1;
            }
            source.sendFailure(Component.literal("--debug is only supported for block entity types (e.g. minecraft:hopper)."));
            return 0;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in profile debug command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    // -------------------------------------------------------------------------
    // --detail executor methods
    // -------------------------------------------------------------------------

    private static int executeMobDetail(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg,
            boolean lazyOnly,
            boolean persistent,
            PersistenceType subType) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst().orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }
            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var results = EntityQuery.findEntities(world, category, lazyOnly, persistent, subType);
                String subLabel = (persistent && subType != PersistenceType.ALL) ? ": " + subType.name().toLowerCase().replace('_', '-') : "";
                String filter = (lazyOnly ? " (lazy)" : "") + (persistent ? " (persistent" + subLabel + ")" : "");
                ResultFormatter.sendChunkGroupedDetail(source, results, categoryName + filter, dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in mob detail command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeMobDetailRange(
            CommandContext<CommandSourceStack> ctx,
            boolean lazyOnly,
            boolean persistent,
            PersistenceType subType) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst().orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var results = EntityQuery.findByCategoryInRange(world, category, lazyOnly, persistent, subType, centre, chunkRange);
            String subLabel = (persistent && subType != PersistenceType.ALL) ? ": " + subType.name().toLowerCase().replace('_', '-') : "";
            String filter = (lazyOnly ? " (lazy)" : "") + (persistent ? " (persistent" + subLabel + ")" : "");
            ResultFormatter.sendChunkGroupedDetail(source, results,
                    categoryName + " (" + RangeFilter.rangeLabel(chunkRange) + ")" + filter,
                    ResultFormatter.dimensionName(world.dimension()));
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in mob detail range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeEntityDetail(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg,
            boolean lazyOnly,
            boolean persistent) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }
            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var results = EntityQuery.findAllEntitiesGrouped(world, lazyOnly, persistent);
                String filter = (lazyOnly ? " (lazy)" : "") + (persistent ? " (persistent)" : "");
                ResultFormatter.sendChunkGroupedDetail(source, results, "entity" + filter, dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in entity detail command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeItemDetail(
            CommandContext<CommandSourceStack> ctx,
            @Nullable String dimArg,
            boolean lazyOnly) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        try {
            List<ServerLevel> worlds;
            if (dimArg == null) {
                worlds = new java.util.ArrayList<>();
                source.getServer().getAllLevels().forEach(worlds::add);
            } else {
                ServerLevel world = resolveWorld(source, dimArg);
                if (world == null) {
                    source.sendFailure(Component.literal(ERR_DIM + dimArg));
                    return 0;
                }
                worlds = List.of(world);
            }
            for (ServerLevel world : worlds) {
                String dimName = ResultFormatter.dimensionName(world.dimension());
                var results = EntityQuery.findAllItemEntitiesGrouped(world, lazyOnly);
                String filter = lazyOnly ? " (lazy)" : "";
                ResultFormatter.sendChunkGroupedDetail(source, results, "item" + filter, dimName);
            }
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in item detail command", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeItemDetailRange(
            CommandContext<CommandSourceStack> ctx,
            boolean lazyOnly) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var results = EntityQuery.findAllItemEntitiesInRange(world, lazyOnly, centre, chunkRange);
            String filter = lazyOnly ? " (lazy)" : "";
            ResultFormatter.sendChunkGroupedDetail(source, results,
                    "item (" + RangeFilter.rangeLabel(chunkRange) + ")" + filter,
                    ResultFormatter.dimensionName(world.dimension()));
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in item detail range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    // -------------------------------------------------------------------------
    // Range executor methods
    // -------------------------------------------------------------------------

    private static int executeMobSummaryRange(CommandContext<CommandSourceStack> ctx) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst().orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var counts = EntityQuery.countEntitiesByCategoryInRange(world, category, false, PersistenceType.ALL, centre, chunkRange);
            ResultFormatter.sendMobSummary(source, counts,
                    categoryName + " (" + RangeFilter.rangeLabel(chunkRange) + ")",
                    ResultFormatter.dimensionName(world.dimension()));
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in mob summary range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeMobLazyListRange(CommandContext<CommandSourceStack> ctx, boolean persistent) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst().orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var counts = EntityQuery.countLazyByCategoryInRange(world, category, persistent, PersistenceType.ALL, centre, chunkRange);
            String label = categoryName + " (" + RangeFilter.rangeLabel(chunkRange) + ")" + (persistent ? " (lazy + persistent)" : " (lazy only)");
            ResultFormatter.sendMobSummary(source, counts, label,
                    ResultFormatter.dimensionName(world.dimension()));
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in mob lazy range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeMobPersistentListRange(CommandContext<CommandSourceStack> ctx, PersistenceType subType) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            String categoryName = StringArgument.getString(ctx, "category");
            MobCategory category = Arrays.stream(MobCategory.values())
                    .filter(c -> c.getName().equals(categoryName))
                    .findFirst().orElse(null);
            if (category == null || category == MobCategory.MISC) {
                source.sendFailure(Component.literal(ERR_CATEGORY + categoryName
                        + ". Valid: " + String.join(", ", CATEGORIES)));
                return 0;
            }
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var counts = EntityQuery.countEntitiesByCategoryInRange(world, category, true, subType, centre, chunkRange);
            String subLabel = subType != PersistenceType.ALL ? ": " + subType.name().toLowerCase().replace('_', '-') : "";
            ResultFormatter.sendMobSummary(source, counts,
                    categoryName + " (" + RangeFilter.rangeLabel(chunkRange) + ") (persistent" + subLabel + ")",
                    ResultFormatter.dimensionName(world.dimension()));
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in mob persistent range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeEntityLocateRange(
            CommandContext<CommandSourceStack> ctx, boolean lazyOnly, boolean detail,
            boolean tickingOnly) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            Identifier id = IdentifierArgument.getId(ctx, "entityType");
            Optional<EntityType<?>> typeOpt = BuiltInRegistries.ENTITY_TYPE.getOptional(id);

            // Block entity fallback
            if (typeOpt.isEmpty()) {
                Optional<BlockEntityType<?>> beTypeOpt = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id);
                if (beTypeOpt.isEmpty()) {
                    source.sendFailure(Component.literal(ERR_ENTITY + id));
                    return 0;
                }
                int chunkRange = IntegerArgument.getInteger(ctx, "range");
                Vec3 centre = source.getPosition();
                ServerLevel beWorld = source.getLevel();
                if (tickingOnly) {
                    EntityProfiler.INSTANCE.startBELocateWithRange(source, beTypeOpt.get(), 20,
                            centre, beWorld.dimension(), chunkRange, detail);
                    return 1;
                }
                var beResults = EntityQuery.findBlockEntitiesByTypeInRange(beWorld, beTypeOpt.get(), centre, chunkRange, false);
                ResultFormatter.sendBELocateResults(source, beResults,
                        id + " (" + RangeFilter.rangeLabel(chunkRange) + ")",
                        ResultFormatter.dimensionName(beWorld.dimension()), detail);
                return 1;
            }

            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var results = EntityQuery.findByTypeInRange(world, typeOpt.get(), lazyOnly, centre, chunkRange);
            ResultFormatter.sendLocateResults(source, results,
                    id + " (" + RangeFilter.rangeLabel(chunkRange) + ")",
                    ResultFormatter.dimensionName(world.dimension()), lazyOnly, detail);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in entity locate range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeEntityCensus(CommandContext<CommandSourceStack> ctx) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var counts = EntityQuery.countAllEntitiesInRange(world, centre, chunkRange);
            ResultFormatter.sendEntityCensus(source, counts, chunkRange);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in entity census", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeProfileRange(CommandContext<CommandSourceStack> ctx, int ticks) {
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            Identifier id = IdentifierArgument.getId(ctx, "entityType");
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            Optional<EntityType<?>> typeOpt = BuiltInRegistries.ENTITY_TYPE.getOptional(id);
            if (typeOpt.isPresent()) {
                EntityProfiler.INSTANCE.startWithRange(source, typeOpt.get(), ticks,
                        centre, source.getLevel().dimension(), chunkRange);
                return 1;
            }
            Optional<BlockEntityType<?>> beTypeOpt = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id);
            if (beTypeOpt.isPresent()) {
                EntityProfiler.INSTANCE.startBEWithRange(source, beTypeOpt.get(), ticks,
                        centre, source.getLevel().dimension(), chunkRange);
                return 1;
            }
            source.sendFailure(Component.literal(ERR_ENTITY + id));
            return 0;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in profile range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeProfileAll(CommandContext<CommandSourceStack> ctx, int ticks) {
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            EntityProfiler.INSTANCE.startAllTypes(source, ticks,
                    centre, source.getLevel().dimension(), chunkRange);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in profile all", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeProfileWorld(CommandContext<CommandSourceStack> ctx, int ticks) {
        CommandSourceStack source = ctx.getSource();
        try {
            Identifier id = IdentifierArgument.getId(ctx, "entityType");
            String dimArg = StringArgument.getString(ctx, "dim");
            ServerLevel world = resolveWorld(source, dimArg);
            if (world == null) {
                source.sendFailure(Component.literal(ERR_DIM + dimArg));
                return 0;
            }
            Optional<EntityType<?>> typeOpt = BuiltInRegistries.ENTITY_TYPE.getOptional(id);
            if (typeOpt.isPresent()) {
                EntityProfiler.INSTANCE.startWithDimension(source, typeOpt.get(), ticks, world.dimension());
                return 1;
            }
            Optional<BlockEntityType<?>> beTypeOpt = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id);
            if (beTypeOpt.isPresent()) {
                EntityProfiler.INSTANCE.startBEWithDimension(source, beTypeOpt.get(), ticks, world.dimension());
                return 1;
            }
            source.sendFailure(Component.literal(ERR_ENTITY + id));
            return 0;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in profile world", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeProfileAllGlobal(CommandContext<CommandSourceStack> ctx, int ticks) {
        CommandSourceStack source = ctx.getSource();
        try {
            EntityProfiler.INSTANCE.startAllTypesGlobal(source, ticks);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in profile all global", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeProfileAllWorld(CommandContext<CommandSourceStack> ctx, int ticks) {
        CommandSourceStack source = ctx.getSource();
        try {
            String dimArg = StringArgument.getString(ctx, "dim");
            ServerLevel world = resolveWorld(source, dimArg);
            if (world == null) {
                source.sendFailure(Component.literal(ERR_DIM + dimArg));
                return 0;
            }
            EntityProfiler.INSTANCE.startAllTypesDimension(source, ticks, world.dimension());
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in profile all world", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeItemSummaryRange(CommandContext<CommandSourceStack> ctx) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var counts = EntityQuery.countItemsByTypeInRange(world, centre, chunkRange);
            ResultFormatter.sendItemSummary(source, counts, RangeFilter.rangeLabel(chunkRange));
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in item summary range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    private static int executeItemLocateRange(CommandContext<CommandSourceStack> ctx, boolean lazyOnly, boolean detail) {
        if (onCooldown(ctx)) return 0;
        CommandSourceStack source = ctx.getSource();
        if (RangeFilter.sourceIsNotPlayer(source)) return 0;
        try {
            Identifier id = IdentifierArgument.getId(ctx, "itemType");
            if (!BuiltInRegistries.ITEM.containsKey(id)) {
                source.sendFailure(Component.literal("Unknown item: " + id));
                return 0;
            }
            int chunkRange = IntegerArgument.getInteger(ctx, "range");
            Vec3 centre = source.getPosition();
            ServerLevel world = source.getLevel();
            var results = EntityQuery.findItemsByTypeInRange(world, id, lazyOnly, centre, chunkRange);
            ResultFormatter.sendLocateResults(source, results,
                    id + " (" + RangeFilter.rangeLabel(chunkRange) + ")",
                    ResultFormatter.dimensionName(world.dimension()), lazyOnly, detail);
            return 1;
        } catch (Exception e) {
            EntityDetective.LOGGER.error("EntityDetective: unexpected error in item locate range", e);
            source.sendFailure(Component.literal(ERR_INTERNAL));
            return 0;
        }
    }

    @Nullable
    private static ServerLevel resolveWorld(CommandSourceStack source, @Nullable String dimArg) {
        if (dimArg == null) return source.getLevel();
        ResourceKey<Level> key = switch (dimArg) {
            case "overworld" -> Level.OVERWORLD;
            case "nether"    -> Level.NETHER;
            case "end"       -> Level.END;
            default          -> null;
        };
        if (key == null) return null;
        return source.getServer().getLevel(key);
    }
}
