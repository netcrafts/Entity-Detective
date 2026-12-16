package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import netcrafts.detective.query.MobQueryOptions;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MobQueryNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsFiltersAndDetailedResults() {
        var request = new MobQueryNetworking.Request(8,
                new MobQueryOptions("monster", MobQueryOptions.Scope.RANGE, 32, true, true, "all", true));
        var requestBuffer = buffer();
        MobQueryNetworking.Request.CODEC.encode(requestBuffer, request);
        assertEquals(request, MobQueryNetworking.Request.CODEC.decode(requestBuffer));

        var row = new MobQueryNetworking.Row(MobQueryNetworking.Kind.ENTITY, "minecraft:overworld",
                "minecraft:zombie", "Bob", "name tagged", 0, 0, 0, -1.5, 64.0, 12.5);
        var response = new MobQueryNetworking.Response(8, MobQueryNetworking.Status.OK, true, List.of(row));
        var responseBuffer = buffer();
        MobQueryNetworking.Response.CODEC.encode(responseBuffer, response);
        assertEquals(response, MobQueryNetworking.Response.CODEC.decode(responseBuffer));
    }

    @Test
    void rejectsInvalidScopeAndOversizedResponses() {
        var request = buffer();
        request.writeLong(1);
        request.writeUtf("monster");
        request.writeVarInt(99);
        assertThrows(DecoderException.class, () -> MobQueryNetworking.Request.CODEC.decode(request));

        var response = buffer();
        response.writeLong(1);
        response.writeVarInt(MobQueryNetworking.Status.OK.ordinal());
        response.writeBoolean(false);
        response.writeVarInt(257);
        assertThrows(DecoderException.class, () -> MobQueryNetworking.Response.CODEC.decode(response));
    }
}
