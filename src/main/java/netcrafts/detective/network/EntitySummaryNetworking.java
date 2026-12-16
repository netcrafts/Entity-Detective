package netcrafts.detective.network;

import io.netty.handler.codec.DecoderException;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import netcrafts.detective.EntityDetective;
import netcrafts.detective.commands.LocateCommand;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.EntitySummaryOptions;
import netcrafts.detective.query.MobQueryOptions;

import java.util.ArrayList;
import java.util.List;

public final class EntitySummaryNetworking {
    private EntitySummaryNetworking() {}

    public record Request(long id, EntitySummaryOptions options) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "entity_summary_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, request) -> {
                    var options = request.options();
                    buf.writeLong(request.id());
                    buf.writeVarInt(options.scope().ordinal());
                    buf.writeVarInt(options.range());
                    buf.writeBoolean(options.lazy());
                    buf.writeBoolean(options.persistent());
                    buf.writeBoolean(options.detail());
                },
                buf -> {
                    long id = buf.readLong();
                    int scope = buf.readVarInt();
                    if (scope < 0 || scope >= MobQueryOptions.Scope.values().length) {
                        throw new DecoderException("Invalid entity summary scope");
                    }
                    return new Request(id, new EntitySummaryOptions(MobQueryOptions.Scope.values()[scope],
                            buf.readVarInt(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));
                });

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Response(MobQueryNetworking.Response result) implements CustomPacketPayload {
        public static final Type<Response> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath("entitydetective", "entity_summary_response_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Response> CODEC = StreamCodec.of(
                (buf, response) -> MobQueryNetworking.Response.CODEC.encode(buf, response.result()),
                buf -> new Response(MobQueryNetworking.Response.CODEC.decode(buf)));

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
                sendStatus(player, request.id(), MobQueryNetworking.Status.DENIED);
            } else if (!LocateCommand.tryAcquireCooldown(source)) {
                sendStatus(player, request.id(), MobQueryNetworking.Status.COOLDOWN);
            } else if (request.options().validationError() != null) {
                sendStatus(player, request.id(), MobQueryNetworking.Status.INVALID);
            } else {
                try {
                    ServerPlayNetworking.send(player, new Response(query(player, request)));
                } catch (Exception e) {
                    EntityDetective.LOGGER.error("Entity Detective: failed to retrieve entity summary", e);
                    sendStatus(player, request.id(), MobQueryNetworking.Status.ERROR);
                }
            }
        });
    }

    private static void sendStatus(ServerPlayer player, long id, MobQueryNetworking.Status status) {
        ServerPlayNetworking.send(player, new Response(new MobQueryNetworking.Response(id, status, false, List.of())));
    }

    private static MobQueryNetworking.Response query(ServerPlayer player, Request request) {
        var options = request.options();
        List<ServerLevel> worlds = new ArrayList<>();
        if (options.scope() == MobQueryOptions.Scope.ALL) {
            player.level().getServer().getAllLevels().forEach(worlds::add);
        } else {
            ServerLevel world = switch (options.scope()) {
                case OVERWORLD -> player.level().getServer().getLevel(Level.OVERWORLD);
                case NETHER -> player.level().getServer().getLevel(Level.NETHER);
                case END -> player.level().getServer().getLevel(Level.END);
                case RANGE -> player.level();
                case ALL -> throw new IllegalStateException("Unexpected scope");
            };
            if (world == null) {
                return new MobQueryNetworking.Response(request.id(), MobQueryNetworking.Status.WORLD_UNAVAILABLE, false, List.of());
            }
            worlds.add(world);
        }

        List<MobQueryNetworking.Row> rows = new ArrayList<>();
        boolean truncated = false;
        for (ServerLevel world : worlds) {
            String dimension = MobQueryNetworking.bounded(world.dimension().identifier().toString());
            if (options.detail()) {
                var chunks = EntityQuery.findAllEntitiesGrouped(world, options.lazy(), options.persistent());
                if (!MobQueryNetworking.addDetails(rows, dimension, chunks)) {
                    truncated = true;
                    break;
                }
            } else {
                List<EntityQuery.EntityTypeCount> counts = options.scope() == MobQueryOptions.Scope.RANGE
                        ? EntityQuery.countAllEntitiesInRange(world, player.position(), options.range())
                        : options.lazy() ? EntityQuery.countLazyEntities(world, options.persistent())
                        : EntityQuery.countEntitiesByType(world, options.persistent());
                if (!MobQueryNetworking.addCounts(rows, dimension, counts)) {
                    truncated = true;
                    break;
                }
            }
        }
        return new MobQueryNetworking.Response(request.id(), MobQueryNetworking.Status.OK, truncated, rows);
    }
}
