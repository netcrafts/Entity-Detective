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
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;
import netcrafts.detective.output.ResultFormatter;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.MobQueryOptions;
import netcrafts.detective.query.PersistenceType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

public final class MobQueryNetworking {
    private static final int MAX_ROWS = 256;
    private static final int MAX_TEXT = 256;

    private MobQueryNetworking() {}

    public record Request(long id, MobQueryOptions options) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "mob_query_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, value) -> {
                    var o = value.options();
                    buf.writeLong(value.id());
                    buf.writeUtf(o.category(), 64);
                    buf.writeVarInt(o.scope().ordinal());
                    buf.writeVarInt(o.range());
                    buf.writeBoolean(o.lazy());
                    buf.writeBoolean(o.persistent());
                    buf.writeUtf(o.persistenceType(), 64);
                    buf.writeBoolean(o.detail());
                },
                buf -> {
                    long id = buf.readLong();
                    String category = buf.readUtf(64);
                    int scope = buf.readVarInt();
                    if (scope < 0 || scope >= MobQueryOptions.Scope.values().length) {
                        throw new DecoderException("Invalid mob query scope");
                    }
                    return new Request(id, new MobQueryOptions(category, MobQueryOptions.Scope.values()[scope],
                            buf.readVarInt(), buf.readBoolean(), buf.readBoolean(), buf.readUtf(64), buf.readBoolean()));
                });

        @Override public Type<Request> type() { return TYPE; }
    }

    public enum Status { OK, DENIED, COOLDOWN, INVALID, WORLD_UNAVAILABLE, ERROR }
    public enum Kind { WORLD, TYPE, CHUNK, ENTITY }

    public record Row(Kind kind, String dimension, String type, String name, String reason,
                      long count, int chunkX, int chunkZ, double x, double y, double z) {}

    public record Response(long id, Status status, boolean truncated, List<Row> rows) implements CustomPacketPayload {
        public Response {
            rows = List.copyOf(rows);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("Too many mob query rows");
        }

        public static final Type<Response> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "mob_query_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeBoolean(response.truncated());
                    buf.writeVarInt(response.rows().size());
                    for (Row row : response.rows()) {
                        buf.writeVarInt(row.kind().ordinal());
                        buf.writeUtf(row.dimension(), MAX_TEXT);
                        buf.writeUtf(row.type(), MAX_TEXT);
                        buf.writeUtf(row.name(), MAX_TEXT);
                        buf.writeUtf(row.reason(), MAX_TEXT);
                        buf.writeLong(row.count());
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
                    if (status < 0 || status >= Status.values().length) throw new DecoderException("Invalid mob query status");
                    boolean truncated = buf.readBoolean();
                    int count = buf.readVarInt();
                    if (count < 0 || count > MAX_ROWS) throw new DecoderException("Invalid mob query row count");
                    List<Row> rows = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        int kind = buf.readVarInt();
                        if (kind < 0 || kind >= Kind.values().length) throw new DecoderException("Invalid mob query row kind");
                        rows.add(new Row(Kind.values()[kind], buf.readUtf(MAX_TEXT), buf.readUtf(MAX_TEXT),
                                buf.readUtf(MAX_TEXT), buf.readUtf(MAX_TEXT), buf.readLong(),
                                buf.readInt(), buf.readInt(), buf.readDouble(), buf.readDouble(), buf.readDouble()));
                    }
                    return new Response(id, Status.values()[status], truncated, rows);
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
            if (!LocateCommand.COMMAND_PERMISSION.test(source)) {
                sendStatus(player, request.id(), Status.DENIED);
            } else if (!LocateCommand.tryAcquireCooldown(source)) {
                sendStatus(player, request.id(), Status.COOLDOWN);
            } else if (request.options().validationError() != null) {
                sendStatus(player, request.id(), Status.INVALID);
            } else {
                try {
                    Response response = query(player, request);
                    ServerPlayNetworking.send(player, response);
                } catch (Exception e) {
                    EntityDetective.LOGGER.error("Entity Detective: failed to retrieve mob results", e);
                    sendStatus(player, request.id(), Status.ERROR);
                }
            }
        });
    }

    private static void sendStatus(ServerPlayer player, long id, Status status) {
        ServerPlayNetworking.send(player, new Response(id, status, false, List.of()));
    }

    private static Response query(ServerPlayer player, Request request) {
        MobQueryOptions o = request.options();
        MobCategory category = Arrays.stream(MobCategory.values())
                .filter(c -> c != MobCategory.MISC && c.getName().equals(o.category())).findFirst().orElseThrow();
        PersistenceType subtype = Objects.requireNonNull(PersistenceType.fromCommandName(o.persistenceType()));
        List<ServerLevel> worlds = new ArrayList<>();
        if (o.scope() == MobQueryOptions.Scope.ALL) {
            player.level().getServer().getAllLevels().forEach(worlds::add);
        } else {
            ServerLevel world = switch (o.scope()) {
                case OVERWORLD -> player.level().getServer().getLevel(Level.OVERWORLD);
                case NETHER -> player.level().getServer().getLevel(Level.NETHER);
                case END -> player.level().getServer().getLevel(Level.END);
                case RANGE -> player.level();
                case ALL -> throw new IllegalStateException("Unexpected scope");
            };
            if (world == null) return new Response(request.id(), Status.WORLD_UNAVAILABLE, false, List.of());
            worlds.add(world);
        }

        List<Row> rows = new ArrayList<>();
        boolean truncated = false;
        for (ServerLevel world : worlds) {
            String dimension = bounded(world.dimension().identifier().toString());
            if (o.detail()) {
                List<EntityQuery.QueryResult> chunks = o.scope() == MobQueryOptions.Scope.RANGE
                        ? EntityQuery.findByCategoryInRange(world, category, o.lazy(), o.persistent(), subtype,
                                player.position(), o.range())
                        : EntityQuery.findEntities(world, category, o.lazy(), o.persistent(), subtype);
                if (!addDetails(rows, dimension, chunks)) {
                    truncated = true;
                    break;
                }
            } else {
                List<EntityQuery.EntityTypeCount> counts;
                if (o.scope() == MobQueryOptions.Scope.RANGE) {
                    counts = o.lazy()
                            ? EntityQuery.countLazyByCategoryInRange(world, category, o.persistent(), subtype, player.position(), o.range())
                            : EntityQuery.countEntitiesByCategoryInRange(world, category, o.persistent(), subtype, player.position(), o.range());
                } else {
                    counts = o.lazy() ? EntityQuery.countLazyByCategory(world, category, o.persistent(), subtype)
                            : EntityQuery.countEntitiesByCategory(world, category, o.persistent(), subtype);
                }
                if (!addCounts(rows, dimension, counts)) {
                    truncated = true;
                    break;
                }
            }
        }
        return new Response(request.id(), Status.OK, truncated, rows);
    }

    static boolean addDetails(List<Row> rows, String dimension, List<EntityQuery.QueryResult> chunks) {
        long total = chunks.stream().mapToLong(chunk -> chunk.entities().size()).sum();
        if (!add(rows, row(Kind.WORLD, dimension, "", total))) return false;
        for (var chunk : chunks) {
            var pos = chunk.chunkPos();
            if (!add(rows, new Row(Kind.CHUNK, dimension, "", "", "", chunk.entities().size(),
                    pos.x(), pos.z(), 0, 0, 0))) return false;
            for (Entity entity : chunk.entities()) {
                Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                String type = id != null ? id.toString() : "unknown:" + entity.getType().getDescriptionId();
                String name = entity.getCustomName() == null ? "" : entity.getCustomName().getString();
                String reason = PersistenceType.ALL.matches(entity) ? ResultFormatter.persistenceReason(entity) : "";
                if (!add(rows, new Row(Kind.ENTITY, dimension, bounded(type), bounded(name), bounded(reason),
                        0, 0, 0, entity.getX(), entity.getY(), entity.getZ()))) return false;
            }
        }
        return true;
    }

    static boolean addCounts(List<Row> rows, String dimension, List<EntityQuery.EntityTypeCount> counts) {
        long total = counts.stream().mapToLong(EntityQuery.EntityTypeCount::count).sum();
        if (!add(rows, row(Kind.WORLD, dimension, "", total))) return false;
        for (var count : counts) {
            if (!add(rows, row(Kind.TYPE, dimension, bounded(count.typeId().toString()), count.count()))) return false;
        }
        return true;
    }

    static Row row(Kind kind, String dimension, String type, long count) {
        return new Row(kind, dimension, type, "", "", count, 0, 0, 0, 0, 0);
    }

    static boolean add(List<Row> rows, Row row) {
        if (rows.size() >= MAX_ROWS) return false;
        rows.add(row);
        return true;
    }

    static String bounded(String text) {
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT - 3) + "...";
    }
}
