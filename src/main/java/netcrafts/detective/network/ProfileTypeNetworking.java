package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class ProfileTypeNetworking {
    public static final int MAX_TYPES = 16384;
    private static final int PAGE_SIZE = 128;
    private static final int MAX_ID_LENGTH = 256;
    private static final Map<UUID, Long> LAST_REQUEST = new HashMap<>();
    private static final Map<UUID, Long> LAST_ITEM_REQUEST = new HashMap<>();

    private ProfileTypeNetworking() {}

    public enum Status { OK, DENIED, COOLDOWN, TOO_MANY, ERROR }

    public record Request(long id) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "profile_types_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC =
                StreamCodec.of((buf, value) -> buf.writeLong(value.id()), buf -> new Request(buf.readLong()));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record ItemRequest(long id) implements CustomPacketPayload {
        public static final Type<ItemRequest> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "item_types_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ItemRequest> CODEC =
                StreamCodec.of((buf, value) -> buf.writeLong(value.id()), buf -> new ItemRequest(buf.readLong()));
        @Override public Type<ItemRequest> type() { return TYPE; }
    }

    public record ItemResponse(Response page) implements CustomPacketPayload {
        public static final Type<ItemResponse> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "item_types_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ItemResponse> CODEC =
                StreamCodec.of((buf, value) -> Response.CODEC.encode(buf, value.page()),
                        buf -> new ItemResponse(Response.CODEC.decode(buf)));
        @Override public Type<ItemResponse> type() { return TYPE; }
    }

    public record Response(long id, Status status, int offset, int total, List<String> types) implements CustomPacketPayload {
        public Response {
            types = List.copyOf(types);
            if (offset < 0 || total < 0 || total > MAX_TYPES || types.size() > PAGE_SIZE
                    || offset > total || types.size() > total - offset) {
                throw new IllegalArgumentException("Invalid profile type page");
            }
        }
        public static final Type<Response> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "profile_types_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeVarInt(response.offset());
                    buf.writeVarInt(response.total());
                    buf.writeVarInt(response.types().size());
                    for (String type : response.types()) buf.writeUtf(type, MAX_ID_LENGTH);
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    int offset = buf.readVarInt();
                    int total = buf.readVarInt();
                    int size = buf.readVarInt();
                    if (status < 0 || status >= Status.values().length || offset < 0 || total < 0
                            || total > MAX_TYPES || size < 0 || size > PAGE_SIZE || offset > total || size > total - offset) {
                        throw new DecoderException("Invalid profile type page");
                    }
                    var types = new ArrayList<String>(size);
                    for (int i = 0; i < size; i++) types.add(buf.readUtf(MAX_ID_LENGTH));
                    return new Response(id, Status.values()[status], offset, total, types);
                });
        @Override public Type<Response> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ItemRequest.TYPE, ItemRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ItemResponse.TYPE, ItemResponse.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, Response.TYPE)) return;
            sendTypes(player, request.id(), LAST_REQUEST, "profile", () -> {
                var ids = new TreeSet<String>();
                BuiltInRegistries.ENTITY_TYPE.keySet().forEach(id -> ids.add(id.toString()));
                BuiltInRegistries.BLOCK_ENTITY_TYPE.keySet().forEach(id -> ids.add(id.toString()));
                return ids;
            }, response -> ServerPlayNetworking.send(player, response));
        });
        ServerPlayNetworking.registerGlobalReceiver(ItemRequest.TYPE, (request, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, ItemResponse.TYPE)) return;
            sendTypes(player, request.id(), LAST_ITEM_REQUEST, "item", () -> {
                var ids = new TreeSet<String>();
                BuiltInRegistries.ITEM.keySet().forEach(id -> ids.add(id.toString()));
                return ids;
            }, response -> ServerPlayNetworking.send(player, new ItemResponse(response)));
        });
    }

    private static void sendTypes(ServerPlayer player, long id, Map<UUID, Long> cooldowns, String label,
                                  Supplier<TreeSet<String>> collect, Consumer<Response> send) {
        if (!LocateCommand.COMMAND_PERMISSION.test(player.createCommandSourceStack())) {
            send.accept(new Response(id, Status.DENIED, 0, 0, List.of()));
            return;
        }
        long now = player.level().getServer().getTickCount();
        Long previous = cooldowns.get(player.getUUID());
        if (previous != null && now - previous < 20) {
            send.accept(new Response(id, Status.COOLDOWN, 0, 0, List.of()));
            return;
        }
        cooldowns.put(player.getUUID(), now);
        try {
            var ids = collect.get();
            if (ids.size() > MAX_TYPES || ids.stream().anyMatch(type -> type.length() > MAX_ID_LENGTH)) {
                send.accept(new Response(id, Status.TOO_MANY, 0, 0, List.of()));
                return;
            }
            var all = List.copyOf(ids);
            for (int offset = 0; offset < all.size(); offset += PAGE_SIZE)
                send.accept(new Response(id, Status.OK, offset, all.size(),
                        all.subList(offset, Math.min(offset + PAGE_SIZE, all.size()))));
            if (all.isEmpty()) send.accept(new Response(id, Status.OK, 0, 0, List.of()));
        } catch (Exception e) {
            EntityDetective.LOGGER.error("Entity Detective: failed to retrieve {} types", label, e);
            send.accept(new Response(id, Status.ERROR, 0, 0, List.of()));
        }
    }

    public static void clearCooldown(UUID playerId) {
        LAST_REQUEST.remove(playerId);
        LAST_ITEM_REQUEST.remove(playerId);
    }

    public static void clearCooldowns() {
        LAST_REQUEST.clear();
        LAST_ITEM_REQUEST.clear();
    }
}
