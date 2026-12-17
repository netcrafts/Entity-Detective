package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import netcrafts.detective.query.EntityProfiler;
import netcrafts.detective.query.MobQueryOptions;
import netcrafts.detective.query.ProfileOptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileNetworkingTest {
    @Test
    void extendedResultsRoundTripAndLegacyResultsExcludeScheduledKinds() {
        var entity = new EntityProfiler.DashboardRow(EntityProfiler.DashboardKind.ENTITY, "minecraft:cow", 100, 10);
        var block = new EntityProfiler.DashboardRow(EntityProfiler.DashboardKind.SCHEDULED_BLOCK, "minecraft:repeater", 40, 2);
        var fluid = new EntityProfiler.DashboardRow(EntityProfiler.DashboardKind.SCHEDULED_FLUID, "minecraft:lava", 30, 1);
        var snapshot = new EntityProfiler.DashboardSnapshot(100, false, List.of(fluid, block, entity));
        var extended = new ProfileNetworking.ExtendedResponse(ProfileNetworking.response(7, snapshot));
        var output = buffer();
        ProfileNetworking.ExtendedResponse.CODEC.encode(output, extended);
        assertEquals(extended, ProfileNetworking.ExtendedResponse.CODEC.decode(output));
        var legacy = ProfileNetworking.legacyResponse(7, snapshot);
        assertEquals(List.of(entity), legacy.rows());
        assertEquals(100, legacy.totalNanos());
        assertEquals(10, legacy.totalCount());
    }

    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsOptionsAndBoundedResults() {
        var request = new ProfileNetworking.Request(7,
                new ProfileOptions("minecraft:hopper", 6000, MobQueryOptions.Scope.RANGE, 32, false));
        var input = buffer();
        ProfileNetworking.Request.CODEC.encode(input, request);
        assertEquals(request, ProfileNetworking.Request.CODEC.decode(input));

        var rows = new ArrayList<EntityProfiler.DashboardRow>();
        for (int i = 0; i < 257; i++) {
            rows.add(new EntityProfiler.DashboardRow(EntityProfiler.DashboardKind.ENTITY, "test:type", 10, 2));
        }
        var response = ProfileNetworking.response(7, new EntityProfiler.DashboardSnapshot(100, false, rows));
        assertTrue(response.truncated());
        assertEquals(2570, response.totalNanos());
        assertEquals(514, response.totalCount());
        assertEquals(256, response.rows().size());
        var output = buffer();
        ProfileNetworking.Response.CODEC.encode(output, response);
        assertEquals(response, ProfileNetworking.Response.CODEC.decode(output));
    }

    @Test
    void rejectsInvalidScopeAndOversizedResponse() {
        var input = buffer();
        input.writeLong(7);
        input.writeUtf("all");
        input.writeVarInt(100);
        input.writeVarInt(99);
        assertThrows(DecoderException.class, () -> ProfileNetworking.Request.CODEC.decode(input));

        var output = buffer();
        output.writeLong(7);
        output.writeVarInt(ProfileNetworking.Status.OK.ordinal());
        output.writeVarInt(100);
        output.writeBoolean(false);
        output.writeBoolean(false);
        output.writeLong(0);
        output.writeLong(0);
        output.writeVarInt(257);
        assertThrows(DecoderException.class, () -> ProfileNetworking.Response.CODEC.decode(output));
    }

    @Test
    void preservesBlockEntityKindForDimensionResults() {
        var row = new EntityProfiler.DashboardRow(EntityProfiler.DashboardKind.BLOCK_ENTITY,
                "minecraft:overworld", 123, 10);
        var response = ProfileNetworking.response(7,
                new EntityProfiler.DashboardSnapshot(100, false, List.of(row)));
        var output = buffer();
        ProfileNetworking.Response.CODEC.encode(output, response);
        assertEquals(row, ProfileNetworking.Response.CODEC.decode(output).rows().getFirst());
    }

    @Test
    void roundTripsPlayerProfileAndCapturedOrigin() {
        var request = new ProfileNetworking.PlayerRequest(42, "Alex");
        var input = buffer();
        ProfileNetworking.PlayerRequest.CODEC.encode(input, request);
        assertEquals(request, ProfileNetworking.PlayerRequest.CODEC.decode(input));

        var started = new ProfileNetworking.PlayerStarted(42,
                new EntityLocateNetworking.Origin("example:custom_dimension", -2, 9));
        var output = buffer();
        ProfileNetworking.PlayerStarted.CODEC.encode(output, started);
        assertEquals(started, ProfileNetworking.PlayerStarted.CODEC.decode(output));
    }
}
