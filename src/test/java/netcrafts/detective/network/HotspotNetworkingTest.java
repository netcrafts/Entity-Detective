package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HotspotNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsRequestAndResult() {
        var request = new HotspotNetworking.Request(12, 2.5);
        var input = buffer();
        HotspotNetworking.Request.CODEC.encode(input, request);
        assertEquals(request, HotspotNetworking.Request.CODEC.decode(input));
        var response = new HotspotNetworking.Response(12, HotspotNetworking.Status.OK,
                List.of(new HotspotNetworking.Row("minecraft:the_nether", -3, 7, "minecraft:hopper", 3.125, 4)));
        var output = buffer();
        HotspotNetworking.Response.CODEC.encode(output, response);
        assertEquals(response, HotspotNetworking.Response.CODEC.decode(output));
    }

    @Test
    void rejectsInvalidThresholdAndOversizedResponse() {
        assertTrue(HotspotNetworking.validThreshold(0));
        assertFalse(HotspotNetworking.validThreshold(-1));
        assertFalse(HotspotNetworking.validThreshold(Double.NaN));
        assertFalse(HotspotNetworking.validThreshold(Double.POSITIVE_INFINITY));
        var input = buffer();
        input.writeLong(1);
        input.writeVarInt(HotspotNetworking.Status.OK.ordinal());
        input.writeVarInt(6);
        assertThrows(DecoderException.class, () -> HotspotNetworking.Response.CODEC.decode(input));
    }
}
