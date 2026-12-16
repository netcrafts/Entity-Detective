package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.ItemQueryOptions;
import netcrafts.detective.query.MobQueryOptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ItemNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsItemQueriesAndBothCounts() {
        var request = new ItemNetworking.Request(7,
                new ItemQueryOptions(true, "minecraft:diamond", MobQueryOptions.Scope.RANGE, 10, true, true));
        var input = buffer();
        ItemNetworking.Request.CODEC.encode(input, request);
        assertEquals(request, ItemNetworking.Request.CODEC.decode(input));
        var response = new ItemNetworking.Response(7, MobQueryNetworking.Status.OK, false,
                List.of(new ItemNetworking.Row(ItemNetworking.Kind.TYPE, "minecraft:overworld",
                        "minecraft:diamond", 2, 65, 0, 0, 0, 0, 0)));
        var output = buffer();
        ItemNetworking.Response.CODEC.encode(output, response);
        assertEquals(response, ItemNetworking.Response.CODEC.decode(output));
    }

    @Test
    void rejectsInvalidScopeAndOversizedResults() {
        var input = buffer();
        input.writeLong(7);
        input.writeBoolean(false);
        input.writeUtf("");
        input.writeVarInt(99);
        assertThrows(DecoderException.class, () -> ItemNetworking.Request.CODEC.decode(input));
        var output = buffer();
        output.writeLong(7);
        output.writeVarInt(MobQueryNetworking.Status.OK.ordinal());
        output.writeBoolean(false);
        output.writeVarInt(257);
        assertThrows(DecoderException.class, () -> ItemNetworking.Response.CODEC.decode(output));
    }

    @Test
    void summaryTotalsRemainCorrectWhenRowsAreTruncated() {
        var counts = new ArrayList<EntityQuery.ItemTypeCount>();
        for (int i = 0; i < 256; i++)
            counts.add(new EntityQuery.ItemTypeCount(Identifier.fromNamespaceAndPath("test", "item_" + i), 2, 64));
        var rows = new ArrayList<ItemNetworking.Row>();
        assertFalse(ItemNetworking.addCounts(rows, "minecraft:overworld", counts));
        assertEquals(256, rows.size());
        assertEquals(512, rows.getFirst().entityCount());
        assertEquals(16384, rows.getFirst().itemCount());
        assertEquals("test:item_0", rows.get(1).type());
    }

}
