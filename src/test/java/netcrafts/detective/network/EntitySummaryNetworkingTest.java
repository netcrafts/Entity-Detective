package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.EntitySummaryOptions;
import netcrafts.detective.query.MobQueryOptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EntitySummaryNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsRequestsAndResponses() {
        var request = new EntitySummaryNetworking.Request(4,
                new EntitySummaryOptions(MobQueryOptions.Scope.ALL, 0, true, true, true));
        var input = buffer();
        EntitySummaryNetworking.Request.CODEC.encode(input, request);
        assertEquals(request, EntitySummaryNetworking.Request.CODEC.decode(input));
        var result = new MobQueryNetworking.Response(4, MobQueryNetworking.Status.OK, true,
                List.of(new MobQueryNetworking.Row(MobQueryNetworking.Kind.TYPE, "minecraft:overworld",
                        "minecraft:pig", "", "", 3, 0, 0, 0, 0, 0)));
        var response = new EntitySummaryNetworking.Response(result);
        var output = buffer();
        EntitySummaryNetworking.Response.CODEC.encode(output, response);
        assertEquals(response, EntitySummaryNetworking.Response.CODEC.decode(output));
    }

    @Test
    void rejectsUnknownScopeAndOversizedResponse() {
        var input = buffer();
        input.writeLong(4);
        input.writeVarInt(99);
        assertThrows(DecoderException.class, () -> EntitySummaryNetworking.Request.CODEC.decode(input));
        var output = buffer();
        output.writeLong(4);
        output.writeVarInt(MobQueryNetworking.Status.OK.ordinal());
        output.writeBoolean(false);
        output.writeVarInt(257);
        assertThrows(DecoderException.class, () -> EntitySummaryNetworking.Response.CODEC.decode(output));
    }

    @Test
    void summaryRowsIncludeFullTotalAndReportTruncation() {
        var counts = new ArrayList<EntityQuery.EntityTypeCount>();
        for (int i = 0; i < 256; i++) {
            counts.add(new EntityQuery.EntityTypeCount(Identifier.fromNamespaceAndPath("test", "type_" + i), i + 1));
        }
        var rows = new ArrayList<MobQueryNetworking.Row>();
        assertFalse(MobQueryNetworking.addCounts(rows, "minecraft:overworld", counts));
        assertEquals(256, rows.size());
        assertEquals(MobQueryNetworking.Kind.WORLD, rows.getFirst().kind());
        assertEquals(32896, rows.getFirst().count());
        assertEquals("test:type_0", rows.get(1).type());
    }
}
