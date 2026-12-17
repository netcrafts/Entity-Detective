package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;
import netcrafts.detective.query.EntityProfiler;
import netcrafts.detective.query.MobQueryOptions;
import netcrafts.detective.query.ProfileOptions;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class ProfileNetworking {
    private static final int MAX_ROWS = 256;
    private static final int MAX_TEXT = 256;

    private ProfileNetworking() {}

    public enum Status { STARTED, OK, BUSY, DENIED, COOLDOWN, INVALID, UNKNOWN_TYPE, WORLD_UNAVAILABLE, ERROR, PLAYER_OFFLINE }

    public static final int PLAYER_TICKS = 100;
    public static final int PLAYER_RANGE = 10;

    public record PlayerRequest(long id, String playerName) implements CustomPacketPayload {
        public static final Type<PlayerRequest> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "profile_player_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, PlayerRequest> CODEC = StreamCodec.of(
                (buf, request) -> { buf.writeLong(request.id()); buf.writeUtf(request.playerName(), 16); },
                buf -> new PlayerRequest(buf.readLong(), buf.readUtf(16)));
        @Override public Type<PlayerRequest> type() { return TYPE; }
    }

    public record PlayerStarted(long id, EntityLocateNetworking.Origin origin) implements CustomPacketPayload {
        public static final Type<PlayerStarted> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "profile_player_started_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, PlayerStarted> CODEC = StreamCodec.of(
                (buf, response) -> { buf.writeLong(response.id()); EntityLocateNetworking.Origin.write(buf, response.origin()); },
                buf -> new PlayerStarted(buf.readLong(), EntityLocateNetworking.Origin.read(buf)));
        @Override public Type<PlayerStarted> type() { return TYPE; }
    }

    public record Request(long id, ProfileOptions options) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "profile_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> {
                    var options = request.options();
                    buf.writeLong(request.id());
                    buf.writeUtf(options.type(), MAX_TEXT);
                    buf.writeVarInt(options.ticks());
                    buf.writeVarInt(options.scope().ordinal());
                    buf.writeVarInt(options.range());
                    buf.writeBoolean(options.debug());
                },
                buf -> {
                    long id = buf.readLong();
                    String type = buf.readUtf(MAX_TEXT);
                    int ticks = buf.readVarInt();
                    int scope = buf.readVarInt();
                    if (scope < 0 || scope >= MobQueryOptions.Scope.values().length) {
                        throw new DecoderException("Invalid profile scope");
                    }
                    return new Request(id, new ProfileOptions(type, ticks, MobQueryOptions.Scope.values()[scope],
                            buf.readVarInt(), buf.readBoolean()));
                });
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Response(long id, Status status, int ticks, boolean debug, boolean truncated,
                           long totalNanos, long totalCount, List<EntityProfiler.DashboardRow> rows)
            implements CustomPacketPayload {
        public Response {
            rows = List.copyOf(rows);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("Too many profile rows");
        }
        public static final Type<Response> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "profile_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeVarInt(response.ticks());
                    buf.writeBoolean(response.debug());
                    buf.writeBoolean(response.truncated());
                    buf.writeLong(response.totalNanos());
                    buf.writeLong(response.totalCount());
                    buf.writeVarInt(response.rows().size());
                    for (var row : response.rows()) {
                        buf.writeVarInt(row.kind().ordinal());
                        buf.writeUtf(row.label(), MAX_TEXT);
                        buf.writeLong(row.nanos());
                        buf.writeLong(row.count());
                    }
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    if (status < 0 || status >= Status.values().length) throw new DecoderException("Invalid profile status");
                    int ticks = buf.readVarInt();
                    if (status == Status.OK.ordinal() && (ticks < 20 || ticks > 6000)) {
                        throw new DecoderException("Invalid profile duration");
                    }
                    boolean debug = buf.readBoolean();
                    boolean truncated = buf.readBoolean();
                    long totalNanos = buf.readLong();
                    long totalCount = buf.readLong();
                    int count = buf.readVarInt();
                    if (count < 0 || count > MAX_ROWS) throw new DecoderException("Invalid profile row count");
                    var rows = new ArrayList<EntityProfiler.DashboardRow>(count);
                    for (int i = 0; i < count; i++) {
                        int kind = buf.readVarInt();
                        if (kind < 0 || kind >= EntityProfiler.DashboardKind.values().length) {
                            throw new DecoderException("Invalid profile row kind");
                        }
                        rows.add(new EntityProfiler.DashboardRow(EntityProfiler.DashboardKind.values()[kind],
                                buf.readUtf(MAX_TEXT), buf.readLong(), buf.readLong()));
                    }
                    return new Response(id, Status.values()[status], ticks, debug, truncated, totalNanos, totalCount, rows);
                });
        @Override public Type<Response> type() { return TYPE; }
    }

    public record ExtendedResponse(Response response) implements CustomPacketPayload {
        public static final Type<ExtendedResponse> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "profile_response_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ExtendedResponse> CODEC = StreamCodec.of(
                (buf, response) -> Response.CODEC.encode(buf, response.response()),
                buf -> new ExtendedResponse(Response.CODEC.decode(buf)));
        @Override public Type<ExtendedResponse> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PlayerRequest.TYPE, PlayerRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ExtendedResponse.TYPE, ExtendedResponse.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PlayerStarted.TYPE, PlayerStarted.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, Response.TYPE)) return;
            var source = player.createCommandSourceStack();
            if (!LocateCommand.COMMAND_PERMISSION.test(source)) {
                sendStatus(player, request.id(), Status.DENIED);
            } else if (request.options().validationError() != null) {
                sendStatus(player, request.id(), Status.INVALID);
            } else if (!LocateCommand.tryAcquireCooldown(source)) {
                sendStatus(player, request.id(), Status.COOLDOWN);
            } else {
                try {
                    start(player, request);
                } catch (Exception e) {
                    EntityDetective.LOGGER.error("Entity Detective: failed to start dashboard profile", e);
                    sendStatus(player, request.id(), Status.ERROR);
                }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(PlayerRequest.TYPE, (request, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, Response.TYPE)
                    || !ServerPlayNetworking.canSend(player, PlayerStarted.TYPE)) return;
            var source = player.createCommandSourceStack();
            if (!LocateCommand.COMMAND_PERMISSION.test(source)) sendStatus(player, request.id(), Status.DENIED);
            else if (!LocateCommand.tryAcquireCooldown(source)) sendStatus(player, request.id(), Status.COOLDOWN);
            else {
                try {
                    var target = player.level().getServer().getPlayerList().getPlayerByName(request.playerName());
                    if (target == null) {
                        sendStatus(player, request.id(), Status.PLAYER_OFFLINE);
                        return;
                    }
                    var centre = target.position();
                    var chunk = target.chunkPosition();
                    var origin = new EntityLocateNetworking.Origin(target.level().dimension().identifier().toString(),
                            chunk.x(), chunk.z());
                    boolean started = EntityProfiler.INSTANCE.startDashboard(player.getUUID(), player.connection,
                            null, null, PLAYER_TICKS, target.level().dimension(), centre, PLAYER_RANGE, false,
                            snapshot -> sendResult(player, request.id(), snapshot),
                            () -> sendStatusIfConnected(player, request.id(), Status.ERROR));
                    try {
                        if (started) ServerPlayNetworking.send(player, new PlayerStarted(request.id(), origin));
                        else sendStatus(player, request.id(), Status.BUSY);
                    } catch (RuntimeException e) {
                        if (started) EntityProfiler.INSTANCE.cancelDashboard(player.getUUID(), player.connection);
                        throw e;
                    }
                } catch (Exception e) {
                    EntityDetective.LOGGER.error("Entity Detective: failed to start player dashboard profile", e);
                    sendStatus(player, request.id(), Status.ERROR);
                }
            }
        });
    }

    private static void start(ServerPlayer player, Request request) {
        var options = request.options();
        var server = player.level().getServer();
        var world = switch (options.scope()) {
            case ALL -> null;
            case RANGE -> player.level();
            case OVERWORLD -> server.getLevel(Level.OVERWORLD);
            case NETHER -> server.getLevel(Level.NETHER);
            case END -> server.getLevel(Level.END);
        };
        if (world == null && options.scope() != MobQueryOptions.Scope.ALL) {
            sendStatus(player, request.id(), Status.WORLD_UNAVAILABLE);
            return;
        }
        net.minecraft.world.entity.EntityType<?> entityType = null;
        net.minecraft.world.level.block.entity.BlockEntityType<?> blockType = null;
        if (!options.type().equals("all")) {
            Identifier id = Identifier.tryParse(options.type());
            if (id == null) {
                sendStatus(player, request.id(), Status.INVALID);
                return;
            }
            if (!options.debug()) entityType = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
            if (entityType == null) blockType = BuiltInRegistries.BLOCK_ENTITY_TYPE.getOptional(id).orElse(null);
            if (entityType == null && blockType == null) {
                sendStatus(player, request.id(), Status.UNKNOWN_TYPE);
                return;
            }
        }
        var centre = options.scope() == MobQueryOptions.Scope.RANGE ? player.position() : null;
        var dimension = world == null ? null : world.dimension();
        boolean started = EntityProfiler.INSTANCE.startDashboard(player.getUUID(), player.connection, entityType, blockType,
                options.ticks(), dimension, centre, options.range(), options.debug(),
                snapshot -> sendResult(player, request.id(), snapshot),
                () -> sendStatusIfConnected(player, request.id(), Status.ERROR));
        try {
            if (started && options.scope() == MobQueryOptions.Scope.RANGE
                    && ServerPlayNetworking.canSend(player, PlayerStarted.TYPE)) {
                var chunk = player.chunkPosition();
                ServerPlayNetworking.send(player, new PlayerStarted(request.id(), new EntityLocateNetworking.Origin(
                        player.level().dimension().identifier().toString(), chunk.x(), chunk.z())));
            }
            sendStatus(player, request.id(), started ? Status.STARTED : Status.BUSY);
        } catch (RuntimeException e) {
            if (started) EntityProfiler.INSTANCE.cancelDashboard(player.getUUID(), player.connection);
            throw e;
        }
    }

    static Response response(long id, EntityProfiler.DashboardSnapshot snapshot) {
        long nanos = snapshot.rows().stream().mapToLong(EntityProfiler.DashboardRow::nanos).sum();
        long count = snapshot.rows().stream().mapToLong(EntityProfiler.DashboardRow::count).sum();
        var rows = snapshot.rows().stream().limit(MAX_ROWS)
                .map(row -> new EntityProfiler.DashboardRow(row.kind(), MobQueryNetworking.bounded(row.label()),
                        row.nanos(), row.count())).toList();
        return new Response(id, Status.OK, snapshot.ticks(), snapshot.debug(), snapshot.rows().size() > MAX_ROWS,
                nanos, count, rows);
    }

    static Response legacyResponse(long id, EntityProfiler.DashboardSnapshot snapshot) {
        var rows = snapshot.rows().stream().filter(row -> row.kind() != EntityProfiler.DashboardKind.SCHEDULED_BLOCK
                && row.kind() != EntityProfiler.DashboardKind.SCHEDULED_FLUID).toList();
        return response(id, new EntityProfiler.DashboardSnapshot(snapshot.ticks(), snapshot.debug(), rows));
    }

    private static void sendResult(ServerPlayer player, long id, EntityProfiler.DashboardSnapshot snapshot) {
        var recipient = connectedPlayer(player);
        if (recipient != null) {
            if (ServerPlayNetworking.canSend(recipient, ExtendedResponse.TYPE)) {
                ServerPlayNetworking.send(recipient, new ExtendedResponse(response(id, snapshot)));
            } else {
                ServerPlayNetworking.send(recipient, legacyResponse(id, snapshot));
                if (snapshot.rows().stream().anyMatch(row ->
                        row.kind() == EntityProfiler.DashboardKind.SCHEDULED_BLOCK
                                || row.kind() == EntityProfiler.DashboardKind.SCHEDULED_FLUID)) {
                    recipient.sendSystemMessage(Component.literal(
                            "Entity Detective: update the client mod to see scheduled block and fluid timings."));
                }
            }
        }
    }

    private static void sendStatusIfConnected(ServerPlayer player, long id, Status status) {
        var recipient = connectedPlayer(player);
        if (recipient != null) sendStatus(recipient, id, status);
    }

    private static @Nullable ServerPlayer connectedPlayer(ServerPlayer player) {
        var current = player.level().getServer().getPlayerList().getPlayer(player.getUUID());
        return current != null && current.connection == player.connection
                && ServerPlayNetworking.canSend(current, Response.TYPE) ? current : null;
    }

    private static void sendStatus(ServerPlayer player, long id, Status status) {
        var response = new Response(id, status, 0, false, false, 0, 0, List.of());
        if (ServerPlayNetworking.canSend(player, ExtendedResponse.TYPE)) {
            ServerPlayNetworking.send(player, new ExtendedResponse(response));
        } else {
            ServerPlayNetworking.send(player, response);
        }
    }
}
