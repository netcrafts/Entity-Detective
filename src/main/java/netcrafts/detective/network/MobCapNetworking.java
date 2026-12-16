package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;
import netcrafts.detective.query.MobCapInfo;

import java.util.ArrayList;
import java.util.List;

public final class MobCapNetworking {
    private static final int MAX_ROWS = 32;
    private static final int MAX_TEXT = 256;

    private MobCapNetworking() {}

    public record Request(long id) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "mob_cap_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC =
                StreamCodec.of((buf, value) -> buf.writeLong(value.id()), buf -> new Request(buf.readLong()));

        @Override
        public Type<Request> type() { return TYPE; }
    }

    public record Row(String category, int current, int max) {}

    public enum Status { OK, DENIED, COOLDOWN, ERROR }

    public record Response(long id, Status status, String dimension, List<Row> rows) implements CustomPacketPayload {
        public Response {
            rows = List.copyOf(rows);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("Too many mob cap rows");
        }

        public static final Type<Response> TYPE = new Type<>(Identifier.fromNamespaceAndPath("entitydetective", "mob_cap_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeUtf(response.dimension(), MAX_TEXT);
                    buf.writeVarInt(response.rows().size());
                    for (Row row : response.rows()) {
                        buf.writeUtf(row.category(), MAX_TEXT);
                        buf.writeVarInt(row.current());
                        buf.writeVarInt(row.max());
                    }
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    if (status < 0 || status >= Status.values().length) throw new DecoderException("Invalid mob cap status");
                    String dimension = buf.readUtf(MAX_TEXT);
                    int count = buf.readVarInt();
                    if (count < 0 || count > MAX_ROWS) throw new DecoderException("Invalid mob cap row count");
                    List<Row> rows = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        rows.add(new Row(buf.readUtf(MAX_TEXT), buf.readVarInt(), buf.readVarInt()));
                    }
                    return new Response(id, Status.values()[status], dimension, List.copyOf(rows));
                });

        @Override
        public Type<Response> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) -> {
            var player = context.player();
            if (!ServerPlayNetworking.canSend(player, Response.TYPE)) return;
            var source = player.createCommandSourceStack();
            if (!LocateCommand.COMMAND_PERMISSION.test(source)) {
                ServerPlayNetworking.send(player, new Response(request.id(), Status.DENIED, "", List.of()));
                return;
            }
            if (!LocateCommand.tryAcquireCooldown(source)) {
                ServerPlayNetworking.send(player, new Response(request.id(), Status.COOLDOWN, "", List.of()));
                return;
            }
            try {
                var world = player.level();
                List<Row> rows = MobCapInfo.getForDimension(world).stream()
                        .map(info -> new Row(info.category().getName(), info.current(), info.max()))
                        .toList();
                if (rows.size() > MAX_ROWS) throw new IllegalStateException("Too many mob categories");
                ServerPlayNetworking.send(player, new Response(request.id(), Status.OK,
                        world.dimension().identifier().toString(), rows));
            } catch (Exception e) {
                EntityDetective.LOGGER.error("Entity Detective: failed to retrieve mob caps", e);
                ServerPlayNetworking.send(player, new Response(request.id(), Status.ERROR, "", List.of()));
            }
        });
    }
}
