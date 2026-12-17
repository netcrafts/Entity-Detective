package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;
import netcrafts.detective.query.EntityLocateOptions;
import netcrafts.detective.query.EntityProfiler;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.MobQueryOptions;

import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;

public final class EntityLocateNetworking {
    private EntityLocateNetworking() {}

    public record Origin(String dimension, int chunkX, int chunkZ) {
        public boolean valid() {
            return dimension != null && dimension.length() <= 256 && Identifier.tryParse(dimension) != null
                    && Math.abs((long) chunkX) <= 1_875_000 && Math.abs((long) chunkZ) <= 1_875_000;
        }
        public Vec3 centre() { return new Vec3(chunkX * 16.0 + 8, 0, chunkZ * 16.0 + 8); }
        public static void write(RegistryFriendlyByteBuf buf, Origin origin) {
            buf.writeUtf(origin.dimension(), 256);
            buf.writeInt(origin.chunkX());
            buf.writeInt(origin.chunkZ());
        }
        public static Origin read(RegistryFriendlyByteBuf buf) {
            return new Origin(buf.readUtf(256), buf.readInt(), buf.readInt());
        }
    }

    public record OriginRequest(long id, EntityLocateOptions options, boolean blockOnly, Origin origin)
            implements CustomPacketPayload {
        public static final Type<OriginRequest> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "entity_locate_origin_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, OriginRequest> CODEC = StreamCodec.of(
                (buf, request) -> {
                    Request.CODEC.encode(buf, new Request(request.id(), request.options()));
                    buf.writeBoolean(request.blockOnly());
                    Origin.write(buf, request.origin());
                },
                buf -> {
                    var request = Request.CODEC.decode(buf);
                    return new OriginRequest(request.id(), request.options(), buf.readBoolean(), Origin.read(buf));
                });
        @Override public Type<OriginRequest> type() { return TYPE; }
    }

    public record Request(long id, EntityLocateOptions options) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "entity_locate_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> {
                    var o = request.options();
                    buf.writeLong(request.id());
                    buf.writeUtf(o.type(), 256);
                    buf.writeVarInt(o.scope().ordinal());
                    buf.writeVarInt(o.range());
                    buf.writeBoolean(o.lazy());
                    buf.writeBoolean(o.detail());
                },
                buf -> {
                    long id = buf.readLong();
                    String type = buf.readUtf(256);
                    int scope = buf.readVarInt();
                    if (scope < 0 || scope >= MobQueryOptions.Scope.values().length)
                        throw new DecoderException("Invalid locate scope");
                    return new Request(id, new EntityLocateOptions(type, MobQueryOptions.Scope.values()[scope],
                            buf.readVarInt(), buf.readBoolean(), buf.readBoolean()));
                });
        @Override public Type<Request> type() { return TYPE; }
    }

    public record BlockRequest(long id, EntityLocateOptions options) implements CustomPacketPayload {
        public static final Type<BlockRequest> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "block_locate_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BlockRequest> CODEC = StreamCodec.of(
                (buf, request) -> Request.CODEC.encode(buf, new Request(request.id(), request.options())),
                buf -> {
                    var request = Request.CODEC.decode(buf);
                    return new BlockRequest(request.id(), request.options());
                });
        @Override public Type<BlockRequest> type() { return TYPE; }
    }

    public record Response(MobQueryNetworking.Response result) implements CustomPacketPayload {
        public static final Type<Response> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "entity_locate_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> MobQueryNetworking.Response.CODEC.encode(buf, response.result()),
                buf -> new Response(MobQueryNetworking.Response.CODEC.decode(buf)));
        @Override public Type<Response> type() { return TYPE; }
    }

    public record ScheduledRequest(long id, EntityLocateOptions options, boolean fluid, @Nullable Origin origin)
            implements CustomPacketPayload {
        public static final Type<ScheduledRequest> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "scheduled_locate_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ScheduledRequest> CODEC = StreamCodec.of(
                (buf, request) -> {
                    Request.CODEC.encode(buf, new Request(request.id(), request.options()));
                    buf.writeBoolean(request.fluid());
                    buf.writeBoolean(request.origin() != null);
                    if (request.origin() != null) Origin.write(buf, request.origin());
                },
                buf -> {
                    var request = Request.CODEC.decode(buf);
                    boolean fluid = buf.readBoolean();
                    return new ScheduledRequest(request.id(), request.options(), fluid,
                            buf.readBoolean() ? Origin.read(buf) : null);
                });
        @Override public Type<ScheduledRequest> type() { return TYPE; }
    }

    public enum ScheduledStatus { STARTED, OK, BUSY, DENIED, COOLDOWN, INVALID, WORLD_UNAVAILABLE, ERROR }

    public record ScheduledResponse(long id, ScheduledStatus status, @Nullable MobQueryNetworking.Response result)
            implements CustomPacketPayload {
        public static final Type<ScheduledResponse> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "scheduled_locate_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ScheduledResponse> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    if (response.status() == ScheduledStatus.OK)
                        MobQueryNetworking.Response.CODEC.encode(buf, java.util.Objects.requireNonNull(response.result()));
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    if (status < 0 || status >= ScheduledStatus.values().length)
                        throw new DecoderException("Invalid scheduled locate status");
                    var value = ScheduledStatus.values()[status];
                    return new ScheduledResponse(id, value,
                            value == ScheduledStatus.OK ? MobQueryNetworking.Response.CODEC.decode(buf) : null);
                });
        @Override public Type<ScheduledResponse> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(BlockRequest.TYPE, BlockRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(OriginRequest.TYPE, OriginRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ScheduledRequest.TYPE, ScheduledRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ScheduledResponse.TYPE, ScheduledResponse.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE,
                (request, context) -> handle(context.player(), request, false, null));
        ServerPlayNetworking.registerGlobalReceiver(BlockRequest.TYPE,
                (request, context) -> handle(context.player(), new Request(request.id(), request.options()), true, null));
        ServerPlayNetworking.registerGlobalReceiver(OriginRequest.TYPE, (request, context) ->
                handle(context.player(), new Request(request.id(), request.options()), request.blockOnly(), request.origin()));
        ServerPlayNetworking.registerGlobalReceiver(ScheduledRequest.TYPE,
                (request, context) -> handleScheduled(context.player(), request));
    }

    private static void handleScheduled(ServerPlayer player, ScheduledRequest request) {
        if (!ServerPlayNetworking.canSend(player, ScheduledResponse.TYPE)) return;
        var source = player.createCommandSourceStack();
        if (!LocateCommand.COMMAND_PERMISSION.test(source)) {
            sendScheduledStatus(player, request.id(), ScheduledStatus.DENIED);
        } else if (request.options().validationError() != null || request.options().lazy()
                || (request.origin() != null && (!request.origin().valid()
                || request.options().scope() != MobQueryOptions.Scope.RANGE))) {
            sendScheduledStatus(player, request.id(), ScheduledStatus.INVALID);
        } else if (!LocateCommand.tryAcquireCooldown(source)) {
            sendScheduledStatus(player, request.id(), ScheduledStatus.COOLDOWN);
        } else {
            try {
                startScheduled(player, request);
            } catch (Exception e) {
                EntityDetective.LOGGER.error("Entity Detective: failed to start scheduled tick locate", e);
                sendScheduledStatus(player, request.id(), ScheduledStatus.ERROR);
            }
        }
    }

    private static void startScheduled(ServerPlayer player, ScheduledRequest request) {
        var options = request.options();
        var id = Identifier.parse(options.type());
        var block = request.fluid() ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        var fluid = request.fluid() ? BuiltInRegistries.FLUID.getOptional(id).orElse(null) : null;
        if (block == null && fluid == null) {
            sendScheduledStatus(player, request.id(), ScheduledStatus.INVALID);
            return;
        }
        var server = player.level().getServer();
        ServerLevel world = switch (options.scope()) {
            case ALL -> null;
            case OVERWORLD -> server.getLevel(Level.OVERWORLD);
            case NETHER -> server.getLevel(Level.NETHER);
            case END -> server.getLevel(Level.END);
            case RANGE -> request.origin() == null ? player.level() : server.getLevel(ResourceKey.create(
                    Registries.DIMENSION, Identifier.parse(request.origin().dimension())));
        };
        if (world == null && options.scope() != MobQueryOptions.Scope.ALL) {
            sendScheduledStatus(player, request.id(), ScheduledStatus.WORLD_UNAVAILABLE);
            return;
        }
        Vec3 centre = options.scope() == MobQueryOptions.Scope.RANGE
                ? request.origin() == null ? player.position() : request.origin().centre() : null;
        boolean started = EntityProfiler.INSTANCE.startScheduledLocate(player.getUUID(), player.connection, block, fluid,
                world == null ? null : world.dimension(), centre, options.range(), result -> {
                    var recipient = connectedPlayer(player);
                    if (recipient != null) ServerPlayNetworking.send(recipient,
                            new ScheduledResponse(request.id(), ScheduledStatus.OK,
                                    scheduledResponse(request.id(), options.type(), options.detail(), result)));
                }, () -> {
                    var recipient = connectedPlayer(player);
                    if (recipient != null) sendScheduledStatus(recipient, request.id(), ScheduledStatus.ERROR);
                });
        try {
            sendScheduledStatus(player, request.id(), started ? ScheduledStatus.STARTED : ScheduledStatus.BUSY);
        } catch (RuntimeException e) {
            if (started) EntityProfiler.INSTANCE.cancelDashboard(player.getUUID(), player.connection);
            throw e;
        }
    }

    static MobQueryNetworking.Response scheduledResponse(long id, String type, boolean detail,
                                                           EntityProfiler.ScheduledLocateResult result) {
        List<MobQueryNetworking.Row> rows = new ArrayList<>();
        boolean truncated = result.truncated();
        for (var entry : result.byDimension().entrySet()) {
            if (!addBlockRows(rows, MobQueryNetworking.bounded(entry.getKey().identifier().toString()),
                    type, entry.getValue(), detail)) {
                truncated = true;
                break;
            }
        }
        return new MobQueryNetworking.Response(id, MobQueryNetworking.Status.OK, truncated, rows);
    }

    private static @Nullable ServerPlayer connectedPlayer(ServerPlayer player) {
        var current = player.level().getServer().getPlayerList().getPlayer(player.getUUID());
        return current != null && current.connection == player.connection
                && ServerPlayNetworking.canSend(current, ScheduledResponse.TYPE) ? current : null;
    }

    private static void sendScheduledStatus(ServerPlayer player, long id, ScheduledStatus status) {
        ServerPlayNetworking.send(player, new ScheduledResponse(id, status, null));
    }

    private static void handle(ServerPlayer player, Request request, boolean blockOnly, @Nullable Origin origin) {
        if (!ServerPlayNetworking.canSend(player, Response.TYPE)) return;
        var source = player.createCommandSourceStack();
        if (!LocateCommand.COMMAND_PERMISSION.test(source)) sendStatus(player, request.id(), MobQueryNetworking.Status.DENIED);
        else if (!LocateCommand.tryAcquireCooldown(source)) sendStatus(player, request.id(), MobQueryNetworking.Status.COOLDOWN);
        else if (request.options().validationError() != null || (origin != null
                && (!origin.valid() || request.options().scope() != MobQueryOptions.Scope.RANGE)))
            sendStatus(player, request.id(), MobQueryNetworking.Status.INVALID);
        else {
            try {
                ServerPlayNetworking.send(player, new Response(query(player, request, blockOnly, origin)));
            } catch (Exception e) {
                EntityDetective.LOGGER.error("Entity Detective: failed to locate entities", e);
                sendStatus(player, request.id(), MobQueryNetworking.Status.ERROR);
            }
        }
    }

    private static void sendStatus(ServerPlayer player, long id, MobQueryNetworking.Status status) {
        ServerPlayNetworking.send(player, new Response(new MobQueryNetworking.Response(id, status, false, List.of())));
    }

    private static MobQueryNetworking.Response query(ServerPlayer player, Request request, boolean blockOnly,
                                                      @Nullable Origin origin) {
        var options = request.options();
        var id = Identifier.parse(options.type());
        var entity = blockOnly ? java.util.Optional.<net.minecraft.world.entity.EntityType<?>>empty()
                : BuiltInRegistries.ENTITY_TYPE.getOptional(id);
        var block = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id);
        if (entity.isEmpty() && block.isEmpty())
            return new MobQueryNetworking.Response(request.id(), MobQueryNetworking.Status.INVALID, false, List.of());
        List<ServerLevel> worlds = new ArrayList<>();
        if (options.scope() == MobQueryOptions.Scope.ALL) player.level().getServer().getAllLevels().forEach(worlds::add);
        else {
            ServerLevel world = switch (options.scope()) {
                case OVERWORLD -> player.level().getServer().getLevel(Level.OVERWORLD);
                case NETHER -> player.level().getServer().getLevel(Level.NETHER);
                case END -> player.level().getServer().getLevel(Level.END);
                case RANGE -> origin == null ? player.level() : player.level().getServer().getLevel(
                        ResourceKey.create(Registries.DIMENSION, Identifier.parse(origin.dimension())));
                case ALL -> throw new IllegalStateException("Unexpected scope");
            };
            if (world == null)
                return new MobQueryNetworking.Response(request.id(), MobQueryNetworking.Status.WORLD_UNAVAILABLE, false, List.of());
            worlds.add(world);
        }
        List<MobQueryNetworking.Row> rows = new ArrayList<>();
        boolean truncated = false;
        Vec3 centre = origin == null ? player.position() : origin.centre();
        for (var world : worlds) {
            String dimension = MobQueryNetworking.bounded(world.dimension().identifier().toString());
            if (entity.isPresent()) {
                var chunks = options.scope() == MobQueryOptions.Scope.RANGE
                        ? EntityQuery.findByTypeInRange(world, entity.get(), options.lazy(), centre, options.range())
                        : EntityQuery.findByType(world, entity.get(), options.lazy());
                if (!addEntityRows(rows, dimension, chunks, options.detail())) { truncated = true; break; }
            } else {
                var chunks = options.scope() == MobQueryOptions.Scope.RANGE
                        ? EntityQuery.findBlockEntitiesByTypeInRange(world, block.orElseThrow(), centre, options.range(), false)
                        : EntityQuery.findBlockEntitiesByType(world, block.orElseThrow(), false);
                if (!addBlockRows(rows, dimension, options.type(), chunks, options.detail())) { truncated = true; break; }
            }
        }
        return new MobQueryNetworking.Response(request.id(), MobQueryNetworking.Status.OK, truncated, rows);
    }

    private static boolean addEntityRows(List<MobQueryNetworking.Row> rows, String dimension,
                                         List<EntityQuery.QueryResult> chunks, boolean detail) {
        if (detail) return MobQueryNetworking.addDetails(rows, dimension, chunks);
        if (!MobQueryNetworking.add(rows, MobQueryNetworking.row(MobQueryNetworking.Kind.WORLD, dimension, "",
                chunks.stream().mapToLong(chunk -> chunk.entities().size()).sum()))) return false;
        for (var chunk : chunks) {
            var pos = chunk.chunkPos();
            if (!MobQueryNetworking.add(rows, new MobQueryNetworking.Row(MobQueryNetworking.Kind.CHUNK, dimension,
                    "", "", "", chunk.entities().size(), pos.x(), pos.z(), 0, 0, 0))) return false;
        }
        return true;
    }

    static boolean addBlockRows(List<MobQueryNetworking.Row> rows, String dimension, String type,
                                List<EntityQuery.BELocateResult> chunks, boolean detail) {
        if (!MobQueryNetworking.add(rows, MobQueryNetworking.row(MobQueryNetworking.Kind.WORLD, dimension, "",
                chunks.stream().mapToLong(chunk -> chunk.positions().size()).sum()))) return false;
        for (var chunk : chunks) {
            var pos = chunk.chunkPos();
            if (!MobQueryNetworking.add(rows, new MobQueryNetworking.Row(MobQueryNetworking.Kind.CHUNK, dimension,
                    "", "", "", chunk.positions().size(), pos.x(), pos.z(), 0, 0, 0))) return false;
            if (detail) for (var block : chunk.positions()) {
                if (!MobQueryNetworking.add(rows, new MobQueryNetworking.Row(MobQueryNetworking.Kind.ENTITY,
                        dimension, MobQueryNetworking.bounded(type), "", "", 0, 0, 0,
                        block.getX(), block.getY(), block.getZ()))) return false;
            }
        }
        return true;
    }
}
