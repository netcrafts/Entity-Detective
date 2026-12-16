package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;
import netcrafts.detective.query.EntityProfiler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class HotspotNetworking {
    private static final int MAX_ROWS = 5;
    private static final int MAX_TEXT = 256;

    private HotspotNetworking() {}

    public enum Status { STARTED, OK, BUSY, DENIED, COOLDOWN, INVALID, ERROR }
    public record Row(String dimension, int chunkX, int chunkZ, String type, double mspt, long count) {}

    public static boolean validThreshold(double value) {
        return Double.isFinite(value) && value >= 0;
    }

    public record Request(long id, double threshold) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "hotspot_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> { buf.writeLong(request.id()); buf.writeDouble(request.threshold()); },
                buf -> new Request(buf.readLong(), buf.readDouble()));
        @Override public Type<Request> type() { return TYPE; }
    }

    public record Response(long id, Status status, List<Row> rows) implements CustomPacketPayload {
        public Response {
            rows = List.copyOf(rows);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("Too many hotspot rows");
        }
        public static final Type<Response> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "hotspot_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeVarInt(response.rows().size());
                    for (var row : response.rows()) {
                        buf.writeUtf(row.dimension(), MAX_TEXT);
                        buf.writeInt(row.chunkX());
                        buf.writeInt(row.chunkZ());
                        buf.writeUtf(row.type(), MAX_TEXT);
                        buf.writeDouble(row.mspt());
                        buf.writeLong(row.count());
                    }
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    if (status < 0 || status >= Status.values().length) throw new DecoderException("Invalid hotspot status");
                    int count = buf.readVarInt();
                    if (count < 0 || count > MAX_ROWS) throw new DecoderException("Invalid hotspot row count");
                    var rows = new ArrayList<Row>(count);
                    for (int i = 0; i < count; i++) {
                        rows.add(new Row(buf.readUtf(MAX_TEXT), buf.readInt(), buf.readInt(),
                                buf.readUtf(MAX_TEXT), buf.readDouble(), buf.readLong()));
                    }
                    return new Response(id, Status.values()[status], rows);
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
            if (!LocateCommand.COMMAND_PERMISSION.test(source)) sendStatus(player, request.id(), Status.DENIED);
            else if (!validThreshold(request.threshold())) sendStatus(player, request.id(), Status.INVALID);
            else if (!LocateCommand.tryAcquireCooldown(source)) sendStatus(player, request.id(), Status.COOLDOWN);
            else {
                try {
                    boolean started = EntityProfiler.INSTANCE.startDashboardHotspot(player.getUUID(), player.connection,
                            request.threshold(), results -> sendResult(player, request.id(), results),
                            () -> sendStatusIfConnected(player, request.id(), Status.ERROR));
                    try {
                        sendStatus(player, request.id(), started ? Status.STARTED : Status.BUSY);
                    } catch (RuntimeException e) {
                        if (started) EntityProfiler.INSTANCE.cancelDashboard(player.getUUID(), player.connection);
                        throw e;
                    }
                } catch (Exception e) {
                    EntityDetective.LOGGER.error("Entity Detective: failed to start dashboard hotspot scan", e);
                    sendStatus(player, request.id(), Status.ERROR);
                }
            }
        });
    }

    static Response response(long id, List<EntityProfiler.HotspotResult> results) {
        return new Response(id, Status.OK, results.stream().map(result -> new Row(
                MobQueryNetworking.bounded(result.dim().identifier().toString()),
                result.chunk().x(), result.chunk().z(), MobQueryNetworking.bounded(result.typeId().toString()),
                result.mspt(), result.count())).toList());
    }

    private static void sendResult(ServerPlayer player, long id, List<EntityProfiler.HotspotResult> results) {
        var recipient = connectedPlayer(player);
        if (recipient != null) ServerPlayNetworking.send(recipient, response(id, results));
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
        ServerPlayNetworking.send(player, new Response(id, status, List.of()));
    }
}
