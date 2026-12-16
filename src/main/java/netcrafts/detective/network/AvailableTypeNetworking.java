package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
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
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.MobQueryOptions;
import netcrafts.detective.query.RangeFilter;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AvailableTypeNetworking {
    public static final int MAX_TYPES = 16384;
    private static final int PAGE_SIZE = 128;
    private static final Map<UUID, Long> LAST_REQUEST = new HashMap<>();
    private AvailableTypeNetworking() {}

    public enum Status { OK, DENIED, COOLDOWN, INVALID, WORLD_UNAVAILABLE, TOO_MANY, ERROR }
    public record Entry(String id, boolean blockEntity) {}

    public record Request(long id, boolean items, MobQueryOptions.Scope scope, int range, boolean lazy,
                          @Nullable EntityLocateNetworking.Origin origin) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "available_types_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> {
                    buf.writeLong(request.id());
                    buf.writeBoolean(request.items());
                    buf.writeVarInt(request.scope().ordinal());
                    buf.writeVarInt(request.range());
                    buf.writeBoolean(request.lazy());
                    buf.writeBoolean(request.origin() != null);
                    if (request.origin() != null) EntityLocateNetworking.Origin.write(buf, request.origin());
                },
                buf -> {
                    long id = buf.readLong();
                    boolean items = buf.readBoolean();
                    int scope = buf.readVarInt();
                    if (scope < 0 || scope >= MobQueryOptions.Scope.values().length)
                        throw new DecoderException("Invalid available types scope");
                    int range = buf.readVarInt();
                    boolean lazy = buf.readBoolean();
                    var origin = buf.readBoolean() ? EntityLocateNetworking.Origin.read(buf) : null;
                    return new Request(id, items, MobQueryOptions.Scope.values()[scope], range, lazy, origin);
                });
        @Override public Type<Request> type() { return TYPE; }
        public boolean valid() {
            return scope != null && (scope != MobQueryOptions.Scope.RANGE
                    || (range >= RangeFilter.MIN_RANGE_CHUNKS && range <= RangeFilter.MAX_RANGE_CHUNKS))
                    && (origin == null || (!items && scope == MobQueryOptions.Scope.RANGE && origin.valid()));
        }
    }

    public record Response(long id, Status status, int offset, int total, List<Entry> entries)
            implements CustomPacketPayload {
        public Response {
            entries = List.copyOf(entries);
            if (offset < 0 || total < 0 || total > MAX_TYPES || entries.size() > PAGE_SIZE
                    || offset > total || entries.size() > total - offset)
                throw new IllegalArgumentException("Invalid available types page");
        }
        public static final Type<Response> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "available_types_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeVarInt(response.offset());
                    buf.writeVarInt(response.total());
                    buf.writeVarInt(response.entries().size());
                    for (var entry : response.entries()) {
                        buf.writeUtf(entry.id(), 256);
                        buf.writeBoolean(entry.blockEntity());
                    }
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    int offset = buf.readVarInt();
                    int total = buf.readVarInt();
                    int size = buf.readVarInt();
                    if (status < 0 || status >= Status.values().length || offset < 0 || total < 0
                            || total > MAX_TYPES || size < 0 || size > PAGE_SIZE
                            || offset > total || size > total - offset)
                        throw new DecoderException("Invalid available types page");
                    var entries = new ArrayList<Entry>(size);
                    for (int i = 0; i < size; i++) entries.add(new Entry(buf.readUtf(256), buf.readBoolean()));
                    return new Response(id, Status.values()[status], offset, total, entries);
                });
        @Override public Type<Response> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, Response.TYPE)) return;
            if (!LocateCommand.COMMAND_PERMISSION.test(player.createCommandSourceStack())) {
                sendStatus(player, request.id(), Status.DENIED);
            } else if (!request.valid()) {
                sendStatus(player, request.id(), Status.INVALID);
            } else {
                long now = player.level().getServer().getTickCount();
                Long last = LAST_REQUEST.get(player.getUUID());
                if (last != null && now - last < 20) {
                    sendStatus(player, request.id(), Status.COOLDOWN);
                    return;
                }
                LAST_REQUEST.put(player.getUUID(), now);
                try {
                    sendResults(player, request);
                } catch (Exception e) {
                    EntityDetective.LOGGER.error("Entity Detective: failed to retrieve available types", e);
                    sendStatus(player, request.id(), Status.ERROR);
                }
            }
        });
    }

    private static void sendResults(ServerPlayer player, Request request) {
        var server = player.level().getServer();
        List<ServerLevel> worlds = new ArrayList<>();
        if (request.scope() == MobQueryOptions.Scope.ALL) server.getAllLevels().forEach(worlds::add);
        else {
            var world = switch (request.scope()) {
                case OVERWORLD -> server.getLevel(Level.OVERWORLD);
                case NETHER -> server.getLevel(Level.NETHER);
                case END -> server.getLevel(Level.END);
                case RANGE -> request.origin() == null ? player.level() : server.getLevel(ResourceKey.create(
                        Registries.DIMENSION, Identifier.parse(request.origin().dimension())));
                case ALL -> throw new IllegalStateException("Unexpected scope");
            };
            if (world == null) {
                sendStatus(player, request.id(), Status.WORLD_UNAVAILABLE);
                return;
            }
            worlds.add(world);
        }
        Vec3 centre = request.scope() != MobQueryOptions.Scope.RANGE ? null
                : request.origin() == null ? player.position() : request.origin().centre();
        var types = new HashSet<EntityQuery.AvailableType>();
        for (var world : worlds)
            types.addAll(EntityQuery.availableTypes(world, request.items(), request.lazy(), centre, request.range()));
        if (types.size() > MAX_TYPES || types.stream().anyMatch(type -> type.id().toString().length() > 256)) {
            sendStatus(player, request.id(), Status.TOO_MANY);
            return;
        }
        var entries = types.stream().map(type -> new Entry(type.id().toString(), type.blockEntity()))
                .sorted(Comparator.comparing(Entry::id).thenComparing(Entry::blockEntity)).toList();
        if (entries.isEmpty()) sendStatus(player, request.id(), Status.OK);
        for (int offset = 0; offset < entries.size(); offset += PAGE_SIZE)
            ServerPlayNetworking.send(player, new Response(request.id(), Status.OK, offset, entries.size(),
                    entries.subList(offset, Math.min(offset + PAGE_SIZE, entries.size()))));
    }

    private static void sendStatus(ServerPlayer player, long id, Status status) {
        ServerPlayNetworking.send(player, new Response(id, status, 0, 0, List.of()));
    }
    public static void clearCooldown(UUID player) { LAST_REQUEST.remove(player); }
    public static void clearCooldowns() { LAST_REQUEST.clear(); }
}
