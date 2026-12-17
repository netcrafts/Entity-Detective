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
    public static final int MAX_CHUNKS = 10;
    public static final int PAGE_SIZE = 128;
    public static final int MAX_CONTRIBUTORS = 16384;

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

    public record CombinedRequest(long id) implements CustomPacketPayload {
        public static final Type<CombinedRequest> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "hotspot_request_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CombinedRequest> CODEC = StreamCodec.of(
                (buf, request) -> buf.writeLong(request.id()), buf -> new CombinedRequest(buf.readLong()));
        @Override public Type<CombinedRequest> type() { return TYPE; }
    }

    public record Contributor(EntityProfiler.DashboardKind kind, String type, long nanos, long count) {}

    public record CombinedResponse(long id, Status status, int chunkIndex, int chunkCount, String dimension,
                                   int chunkX, int chunkZ, long nanos, int offset, int total,
                                   boolean truncated, List<Contributor> contributors) implements CustomPacketPayload {
        public CombinedResponse {
            contributors = List.copyOf(contributors);
            if (chunkCount < 0 || chunkCount > MAX_CHUNKS || chunkIndex < 0
                    || (chunkCount == 0 ? chunkIndex != 0 : chunkIndex >= chunkCount)
                    || offset < 0 || total < 0 || total > MAX_CONTRIBUTORS
                    || contributors.size() > PAGE_SIZE || offset > total || contributors.size() > total - offset)
                throw new IllegalArgumentException("Invalid hotspot page");
        }
        public static final Type<CombinedResponse> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "hotspot_response_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, CombinedResponse> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeVarInt(response.chunkIndex());
                    buf.writeVarInt(response.chunkCount());
                    buf.writeUtf(response.dimension(), MAX_TEXT);
                    buf.writeInt(response.chunkX());
                    buf.writeInt(response.chunkZ());
                    buf.writeLong(response.nanos());
                    buf.writeVarInt(response.offset());
                    buf.writeVarInt(response.total());
                    buf.writeBoolean(response.truncated());
                    buf.writeVarInt(response.contributors().size());
                    for (var contributor : response.contributors()) {
                        buf.writeVarInt(contributor.kind().ordinal());
                        buf.writeUtf(contributor.type(), MAX_TEXT);
                        buf.writeLong(contributor.nanos());
                        buf.writeLong(contributor.count());
                    }
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    int index = buf.readVarInt();
                    int chunks = buf.readVarInt();
                    String dimension = buf.readUtf(MAX_TEXT);
                    int x = buf.readInt();
                    int z = buf.readInt();
                    long nanos = buf.readLong();
                    int offset = buf.readVarInt();
                    int total = buf.readVarInt();
                    boolean truncated = buf.readBoolean();
                    int size = buf.readVarInt();
                    if (status < 0 || status >= Status.values().length || chunks < 0 || chunks > MAX_CHUNKS
                            || index < 0 || (chunks == 0 ? index != 0 : index >= chunks)
                            || offset < 0 || total < 0 || total > MAX_CONTRIBUTORS || size < 0
                            || size > PAGE_SIZE || offset > total || size > total - offset || nanos < 0
                            || (status != Status.OK.ordinal() && (chunks != 0 || total != 0 || size != 0))
                            || (chunks == 0 && (total != 0 || size != 0 || truncated))
                            || (chunks > 0 && (dimension.isEmpty() || total == 0 || size == 0)))
                        throw new DecoderException("Invalid hotspot page");
                    var entries = new ArrayList<Contributor>(size);
                    for (int i = 0; i < size; i++) {
                        int kind = buf.readVarInt();
                        if (kind != EntityProfiler.DashboardKind.ENTITY.ordinal()
                                && kind != EntityProfiler.DashboardKind.BLOCK_ENTITY.ordinal()
                                && kind != EntityProfiler.DashboardKind.SCHEDULED_BLOCK.ordinal()
                                && kind != EntityProfiler.DashboardKind.SCHEDULED_FLUID.ordinal())
                            throw new DecoderException("Invalid hotspot contributor kind");
                        String type = buf.readUtf(MAX_TEXT);
                        long elapsed = buf.readLong();
                        long count = buf.readLong();
                        if (type.isEmpty() || elapsed < 0 || count <= 0)
                            throw new DecoderException("Invalid hotspot contributor");
                        entries.add(new Contributor(EntityProfiler.DashboardKind.values()[kind], type, elapsed, count));
                    }
                    return new CombinedResponse(id, Status.values()[status], index, chunks, dimension, x, z,
                            nanos, offset, total, truncated, entries);
                });
        @Override public Type<CombinedResponse> type() { return TYPE; }
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CombinedRequest.TYPE, CombinedRequest.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CombinedResponse.TYPE, CombinedResponse.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CombinedRequest.TYPE, (request, context) ->
                handleCombined(context.player(), request));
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

    private static void handleCombined(ServerPlayer player, CombinedRequest request) {
        if (!ServerPlayNetworking.canSend(player, CombinedResponse.TYPE)) return;
        var source = player.createCommandSourceStack();
        if (!LocateCommand.COMMAND_PERMISSION.test(source)) sendCombinedStatus(player, request.id(), Status.DENIED);
        else if (!LocateCommand.tryAcquireCooldown(source)) sendCombinedStatus(player, request.id(), Status.COOLDOWN);
        else {
            try {
                boolean started = EntityProfiler.INSTANCE.startCombinedHotspot(player.getUUID(), player.connection,
                        results -> sendCombinedResults(player, request.id(), results),
                        () -> {
                            var recipient = connectedCombinedPlayer(player);
                            if (recipient != null) sendCombinedStatus(recipient, request.id(), Status.ERROR);
                        });
                try {
                    sendCombinedStatus(player, request.id(), started ? Status.STARTED : Status.BUSY);
                } catch (RuntimeException e) {
                    if (started) EntityProfiler.INSTANCE.cancelDashboard(player.getUUID(), player.connection);
                    throw e;
                }
            } catch (Exception e) {
                EntityDetective.LOGGER.error("Entity Detective: failed to start combined hotspot scan", e);
                sendCombinedStatus(player, request.id(), Status.ERROR);
            }
        }
    }

    static List<CombinedResponse> combinedPages(long id, List<EntityProfiler.ChunkHotspot> results) {
        var pages = new ArrayList<CombinedResponse>();
        if (results.isEmpty()) return List.of(emptyCombined(id, Status.OK));
        for (int index = 0; index < results.size(); index++) {
            var chunk = results.get(index);
            int total = Math.min(MAX_CONTRIBUTORS, chunk.contributors().size());
            for (int offset = 0; offset < total; offset += PAGE_SIZE) {
                var contributors = chunk.contributors().subList(offset, Math.min(total, offset + PAGE_SIZE)).stream()
                        .map(row -> new Contributor(row.type().kind(), MobQueryNetworking.bounded(row.type().id()),
                                row.nanos(), row.count())).toList();
                pages.add(new CombinedResponse(id, Status.OK, index, results.size(),
                        MobQueryNetworking.bounded(chunk.dim().identifier().toString()),
                        chunk.chunk().x(), chunk.chunk().z(), chunk.nanos(), offset, total,
                        chunk.contributors().size() > MAX_CONTRIBUTORS, contributors));
            }
        }
        return pages;
    }

    private static void sendCombinedResults(ServerPlayer player, long id, List<EntityProfiler.ChunkHotspot> results) {
        var recipient = connectedCombinedPlayer(player);
        if (recipient != null) for (var page : combinedPages(id, results)) ServerPlayNetworking.send(recipient, page);
    }

    private static @Nullable ServerPlayer connectedCombinedPlayer(ServerPlayer player) {
        var current = player.level().getServer().getPlayerList().getPlayer(player.getUUID());
        return current != null && current.connection == player.connection
                && ServerPlayNetworking.canSend(current, CombinedResponse.TYPE) ? current : null;
    }

    private static CombinedResponse emptyCombined(long id, Status status) {
        return new CombinedResponse(id, status, 0, 0, "", 0, 0, 0, 0, 0, false, List.of());
    }

    private static void sendCombinedStatus(ServerPlayer player, long id, Status status) {
        ServerPlayNetworking.send(player, emptyCombined(id, status));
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
