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
import netcrafts.detective.output.ResultFormatter;
import netcrafts.detective.query.ChunkLoaderQuery;
import netcrafts.detective.query.ChunkLoaderQuery.ChunkLoaderResult;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderEntry;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public final class ChunkLoaderNetworking {
    private static final int MAX_ROWS = 256;
    private static final int MAX_DIMENSION = 256;
    private ChunkLoaderNetworking() {}

    public enum Filter {
        ALL("entitydetective chunks"),
        LOADERS("entitydetective chunks loaders"),
        STASIS("entitydetective chunks stasis");

        private final String command;
        Filter(String command) { this.command = command; }
        public String command(boolean hasMobs) { return command + (hasMobs ? " --hasmobs" : ""); }
        boolean matches(LoaderType type) {
            return this == ALL || (this == LOADERS && type == LoaderType.PORTAL)
                    || (this == STASIS && type == LoaderType.ENDER_PEARL);
        }
    }

    public record Endpoint(String dimension, int chunkX, int chunkZ, long lazyMobs) {}
    public record Row(LoaderType type, Endpoint primary, @Nullable Endpoint paired) {}

    public record LegacyRequest(long id, Filter filter) implements CustomPacketPayload {
        public static final Type<LegacyRequest> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "chunk_loaders_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, LegacyRequest> CODEC = StreamCodec.of(
                (buf, request) -> { buf.writeLong(request.id()); buf.writeVarInt(request.filter().ordinal()); },
                buf -> new LegacyRequest(buf.readLong(), readFilter(buf)));
        @Override public Type<LegacyRequest> type() { return TYPE; }
    }

    public record Request(long id, Filter filter, boolean hasMobs) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "chunk_loaders_request_v2"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> {
                    buf.writeLong(request.id());
                    buf.writeVarInt(request.filter().ordinal());
                    buf.writeBoolean(request.hasMobs());
                },
                buf -> new Request(buf.readLong(), readFilter(buf), buf.readBoolean()));
        @Override public Type<Request> type() { return TYPE; }
    }

    private static Filter readFilter(RegistryFriendlyByteBuf buf) {
        int filter = buf.readVarInt();
        if (filter < 0 || filter >= Filter.values().length) throw new DecoderException("Invalid chunk loader filter");
        return Filter.values()[filter];
    }

    public record Response(long id, MobQueryNetworking.Status status, boolean truncated,
                           long portals, long stasis, long overworldLazy, long netherLazy, List<Row> rows)
            implements CustomPacketPayload {
        public Response {
            rows = List.copyOf(rows);
            if (rows.size() > MAX_ROWS) throw new IllegalArgumentException("Too many chunk loader rows");
        }
        public static final Type<Response> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "chunk_loaders_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> {
                    buf.writeLong(response.id());
                    buf.writeVarInt(response.status().ordinal());
                    buf.writeBoolean(response.truncated());
                    buf.writeLong(response.portals());
                    buf.writeLong(response.stasis());
                    buf.writeLong(response.overworldLazy());
                    buf.writeLong(response.netherLazy());
                    buf.writeVarInt(response.rows().size());
                    for (var row : response.rows()) {
                        buf.writeVarInt(row.type().ordinal());
                        writeEndpoint(buf, row.primary());
                        buf.writeBoolean(row.paired() != null);
                        if (row.paired() != null) writeEndpoint(buf, row.paired());
                    }
                },
                buf -> {
                    long id = buf.readLong();
                    int status = buf.readVarInt();
                    boolean truncated = buf.readBoolean();
                    long portals = buf.readLong();
                    long stasis = buf.readLong();
                    long overworldLazy = buf.readLong();
                    long netherLazy = buf.readLong();
                    int size = buf.readVarInt();
                    if (status < 0 || status >= MobQueryNetworking.Status.values().length || size < 0 || size > MAX_ROWS)
                        throw new DecoderException("Invalid chunk loader response");
                    var rows = new ArrayList<Row>(size);
                    for (int i = 0; i < size; i++) {
                        int type = buf.readVarInt();
                        if (type < 0 || type >= LoaderType.values().length) throw new DecoderException("Invalid loader type");
                        var primary = readEndpoint(buf);
                        var paired = buf.readBoolean() ? readEndpoint(buf) : null;
                        rows.add(new Row(LoaderType.values()[type], primary, paired));
                    }
                    return new Response(id, MobQueryNetworking.Status.values()[status], truncated,
                            portals, stasis, overworldLazy, netherLazy, rows);
                });
        @Override public Type<Response> type() { return TYPE; }
    }

    private static void writeEndpoint(RegistryFriendlyByteBuf buf, Endpoint endpoint) {
        buf.writeUtf(endpoint.dimension(), MAX_DIMENSION);
        buf.writeInt(endpoint.chunkX());
        buf.writeInt(endpoint.chunkZ());
        buf.writeLong(endpoint.lazyMobs());
    }

    private static Endpoint readEndpoint(RegistryFriendlyByteBuf buf) {
        return new Endpoint(buf.readUtf(MAX_DIMENSION), buf.readInt(), buf.readInt(), buf.readLong());
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(LegacyRequest.TYPE, LegacyRequest.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Response.TYPE, Response.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(LegacyRequest.TYPE, (request, context) ->
                handle(context.player(), request.id(), request.filter(), false));
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (request, context) ->
                handle(context.player(), request.id(), request.filter(), request.hasMobs()));
    }

    private static void handle(ServerPlayer player, long id, Filter filter, boolean hasMobs) {
        if (!ServerPlayNetworking.canSend(player, Response.TYPE)) return;
        var source = player.createCommandSourceStack();
        if (!LocateCommand.COMMAND_PERMISSION.test(source)) sendStatus(player, id, MobQueryNetworking.Status.DENIED);
        else if (!LocateCommand.tryAcquireCooldown(source)) sendStatus(player, id, MobQueryNetworking.Status.COOLDOWN);
        else {
            try {
                ServerPlayNetworking.send(player, response(id, filter, hasMobs,
                        ChunkLoaderQuery.findAll(player.level().getServer())));
            } catch (Exception e) {
                EntityDetective.LOGGER.error("Entity Detective: failed to retrieve chunk loaders", e);
                sendStatus(player, id, MobQueryNetworking.Status.ERROR);
            }
        }
    }

    static Response response(long id, Filter filter, boolean hasMobs, List<ChunkLoaderResult> results) {
        var filtered = results.stream().filter(result -> filter.matches(result.primary().type())
                        && (!hasMobs || result.hasLazyMobs()))
                .sorted(ResultFormatter.chunkLoaderResultOrder()).toList();
        long portals = filtered.stream().filter(result -> result.primary().type() == LoaderType.PORTAL).count();
        long stasis = filtered.size() - portals;
        var endpoints = new HashSet<LoaderEntry>();
        for (var result : filtered) {
            endpoints.add(result.primary());
            if (result.paired() != null) endpoints.add(result.paired());
        }
        long overworldLazy = endpoints.stream().filter(entry -> entry.dimPath().equals("overworld"))
                .mapToLong(LoaderEntry::lazyMonsterCount).sum();
        long netherLazy = endpoints.stream().filter(entry -> entry.dimPath().equals("the_nether"))
                .mapToLong(LoaderEntry::lazyMonsterCount).sum();
        var rows = filtered.stream().limit(MAX_ROWS).map(result -> new Row(result.primary().type(),
                endpoint(result.primary()), result.paired() == null ? null : endpoint(result.paired()))).toList();
        return new Response(id, MobQueryNetworking.Status.OK, filtered.size() > MAX_ROWS,
                portals, stasis, overworldLazy, netherLazy, rows);
    }

    private static Endpoint endpoint(LoaderEntry entry) {
        if (entry.dimensionId().length() > MAX_DIMENSION)
            throw new IllegalArgumentException("Chunk loader dimension identifier exceeds network limit");
        return new Endpoint(entry.dimensionId(), entry.pos().x(), entry.pos().z(),
                entry.lazyMonsterCount());
    }

    private static void sendStatus(ServerPlayer player, long id, MobQueryNetworking.Status status) {
        ServerPlayNetworking.send(player, new Response(id, status, false, 0, 0, 0, 0, List.of()));
    }
}
