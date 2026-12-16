package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.ItemQueryOptions;
import netcrafts.detective.query.MobQueryOptions;

import java.util.ArrayList;
import java.util.List;

public final class ItemNetworking {
    private static final int MAX_ROWS = 256;
    private static final int MAX_TEXT = 256;

    private ItemNetworking() {}

    public enum Kind { WORLD, TYPE, CHUNK, ITEM }
    public record Row(Kind kind, String dimension, String type, long entityCount, long itemCount,
                      int chunkX, int chunkZ, double x, double y, double z) {}

    public record Request(long id, ItemQueryOptions options) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "item_query_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> {
                    var options = request.options();
                    buf.writeLong(request.id());
                    buf.writeBoolean(options.locate());
                    buf.writeUtf(options.type(), MAX_TEXT);
                    buf.writeVarInt(options.scope().ordinal());
                    buf.writeVarInt(options.range());
                    buf.writeBoolean(options.lazy());
                    buf.writeBoolean(options.detail());
                },
                buf -> {
                    long id = buf.readLong();
                    boolean locate = buf.readBoolean();
                    String type = buf.readUtf(MAX_TEXT);
                    int scope = buf.readVarInt();
                    if (scope < 0 || scope >= MobQueryOptions.Scope.values().length)
                        throw new DecoderException("Invalid item scope");
                    return new Request(id, new ItemQueryOptions(locate, type, MobQueryOptions.Scope.values()[scope],
                            buf.readVarInt(), buf.readBoolean(), buf.readBoolean()));
                });
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Response(long id, MobQueryNetworking.Status status, boolean truncated, List<Row> rows)
            implements CustomPacketPayload {
        public Response {
            rows = List.copyOf(rows);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("Too many item rows");
        }
        public static final Type<Response> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "item_query_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeBoolean(response.truncated());
                    buf.writeVarInt(response.rows().size());
                    for (var row : response.rows()) {
                        buf.writeVarInt(row.kind().ordinal());
                        buf.writeUtf(row.dimension(), MAX_TEXT);
                        buf.writeUtf(row.type(), MAX_TEXT);
                        buf.writeLong(row.entityCount());
                        buf.writeLong(row.itemCount());
                        buf.writeInt(row.chunkX());
                        buf.writeInt(row.chunkZ());
                        buf.writeDouble(row.x());
                        buf.writeDouble(row.y());
                        buf.writeDouble(row.z());
                    }
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    boolean truncated = buf.readBoolean();
                    int size = buf.readVarInt();
                    if (status < 0 || status >= MobQueryNetworking.Status.values().length
                            || size < 0 || size > MAX_ROWS) throw new DecoderException("Invalid item response");
                    var rows = new ArrayList<Row>(size);
                    for (int i = 0; i < size; i++) {
                        int kind = buf.readVarInt();
                        if (kind < 0 || kind >= Kind.values().length) throw new DecoderException("Invalid item row kind");
                        rows.add(new Row(Kind.values()[kind], buf.readUtf(MAX_TEXT), buf.readUtf(MAX_TEXT),
                                buf.readLong(), buf.readLong(), buf.readInt(), buf.readInt(),
                                buf.readDouble(), buf.readDouble(), buf.readDouble()));
                    }
                    return new Response(id, MobQueryNetworking.Status.values()[status], truncated, rows);
                });
        @Override public Type<Response> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, Response.TYPE)) return;
            var source = player.createCommandSourceStack();
            if (!LocateCommand.COMMAND_PERMISSION.test(source)) sendStatus(player, request.id(), MobQueryNetworking.Status.DENIED);
            else if (!LocateCommand.tryAcquireCooldown(source)) sendStatus(player, request.id(), MobQueryNetworking.Status.COOLDOWN);
            else if (request.options().validationError() != null) sendStatus(player, request.id(), MobQueryNetworking.Status.INVALID);
            else {
                try {
                    ServerPlayNetworking.send(player, query(player, request));
                } catch (Exception e) {
                    EntityDetective.LOGGER.error("Entity Detective: failed to query dropped items", e);
                    sendStatus(player, request.id(), MobQueryNetworking.Status.ERROR);
                }
            }
        });
    }

    private static void sendStatus(ServerPlayer player, long id, MobQueryNetworking.Status status) {
        ServerPlayNetworking.send(player, new Response(id, status, false, List.of()));
    }

    private static Response query(ServerPlayer player, Request request) {
        var options = request.options();
        Identifier type = options.locate() ? Identifier.parse(options.type()) : null;
        if (type != null && !BuiltInRegistries.ITEM.containsKey(type))
            return new Response(request.id(), MobQueryNetworking.Status.INVALID, false, List.of());
        List<ServerLevel> worlds = new ArrayList<>();
        var server = player.level().getServer();
        if (options.scope() == MobQueryOptions.Scope.ALL) server.getAllLevels().forEach(worlds::add);
        else {
            var world = switch (options.scope()) {
                case OVERWORLD -> server.getLevel(Level.OVERWORLD);
                case NETHER -> server.getLevel(Level.NETHER);
                case END -> server.getLevel(Level.END);
                case RANGE -> player.level();
                case ALL -> throw new IllegalStateException("Unexpected item scope");
            };
            if (world == null) return new Response(request.id(), MobQueryNetworking.Status.WORLD_UNAVAILABLE, false, List.of());
            worlds.add(world);
        }
        var rows = new ArrayList<Row>();
        boolean truncated = false;
        for (var world : worlds) {
            String dimension = MobQueryNetworking.bounded(world.dimension().identifier().toString());
            if (options.locate() || options.detail()) {
                List<EntityQuery.QueryResult> chunks;
                if (options.locate()) {
                    chunks = options.scope() == MobQueryOptions.Scope.RANGE
                            ? EntityQuery.findItemsByTypeInRange(world, type, options.lazy(), player.position(), options.range())
                            : EntityQuery.findItemsByType(world, type, options.lazy());
                } else {
                    chunks = options.scope() == MobQueryOptions.Scope.RANGE
                            ? EntityQuery.findAllItemEntitiesInRange(world, false, player.position(), options.range())
                            : EntityQuery.findAllItemEntitiesGrouped(world, options.lazy());
                }
                if (!addChunks(rows, dimension, chunks, options.detail())) { truncated = true; break; }
            } else {
                var counts = options.scope() == MobQueryOptions.Scope.RANGE
                        ? EntityQuery.countItemsByTypeInRange(world, player.position(), options.range())
                        : options.lazy() ? EntityQuery.countLazyItemsByType(world) : EntityQuery.countItemsByType(world);
                if (!addCounts(rows, dimension, counts)) { truncated = true; break; }
            }
        }
        return new Response(request.id(), MobQueryNetworking.Status.OK, truncated, rows);
    }

    static boolean addCounts(List<Row> rows, String dimension, List<EntityQuery.ItemTypeCount> counts) {
        long entities = counts.stream().mapToLong(EntityQuery.ItemTypeCount::entityCount).sum();
        long items = counts.stream().mapToLong(EntityQuery.ItemTypeCount::itemTotal).sum();
        if (!add(rows, new Row(Kind.WORLD, dimension, "", entities, items, 0, 0, 0, 0, 0))) return false;
        for (var count : counts) {
            if (!add(rows, new Row(Kind.TYPE, dimension, MobQueryNetworking.bounded(count.itemId().toString()),
                    count.entityCount(), count.itemTotal(), 0, 0, 0, 0, 0))) return false;
        }
        return true;
    }

    static boolean addChunks(List<Row> rows, String dimension, List<EntityQuery.QueryResult> chunks, boolean detail) {
        long entities = chunks.stream().mapToLong(chunk -> chunk.entities().size()).sum();
        long items = chunks.stream().flatMap(chunk -> chunk.entities().stream())
                .mapToLong(ItemNetworking::itemCount).sum();
        if (!add(rows, new Row(Kind.WORLD, dimension, "", entities, items, 0, 0, 0, 0, 0))) return false;
        for (var chunk : chunks) {
            long itemCount = chunk.entities().stream().mapToLong(ItemNetworking::itemCount).sum();
            if (!add(rows, new Row(Kind.CHUNK, dimension, "", chunk.entities().size(), itemCount,
                    chunk.chunkPos().x(), chunk.chunkPos().z(), 0, 0, 0))) return false;
            if (detail) for (var entity : chunk.entities()) {
                if (!(entity instanceof ItemEntity item)) throw new IllegalStateException("Expected item entity");
                var id = BuiltInRegistries.ITEM.getKey(item.getItem().getItem());
                String label = id == null ? "unknown:item" : id.toString();
                if (!add(rows, new Row(Kind.ITEM, dimension, MobQueryNetworking.bounded(label), 1,
                        item.getItem().getCount(), 0, 0, item.getX(), item.getY(), item.getZ()))) return false;
            }
        }
        return true;
    }

    private static long itemCount(Entity entity) {
        if (!(entity instanceof ItemEntity item)) throw new IllegalStateException("Expected item entity");
        return item.getItem().getCount();
    }

    private static boolean add(List<Row> rows, Row row) {
        if (rows.size() >= MAX_ROWS) return false;
        rows.add(row);
        return true;
    }
}
