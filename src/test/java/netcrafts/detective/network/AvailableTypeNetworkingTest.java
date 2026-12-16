package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import netcrafts.detective.query.MobQueryOptions;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AvailableTypeNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsFiltersCapturedOriginAndDistinctKinds() {
        var request = new AvailableTypeNetworking.Request(8, false, MobQueryOptions.Scope.RANGE, 10, true,
                new EntityLocateNetworking.Origin("example:dimension", -3, 5));
        var input = buffer();
        AvailableTypeNetworking.Request.CODEC.encode(input, request);
        assertEquals(request, AvailableTypeNetworking.Request.CODEC.decode(input));
        var page = new AvailableTypeNetworking.Response(8, AvailableTypeNetworking.Status.OK, 0, 2,
                List.of(new AvailableTypeNetworking.Entry("minecraft:hopper", false),
                        new AvailableTypeNetworking.Entry("minecraft:hopper", true)));
        var output = buffer();
        AvailableTypeNetworking.Response.CODEC.encode(output, page);
        assertEquals(page, AvailableTypeNetworking.Response.CODEC.decode(output));
    }

    @Test
    void validatesRangeAndOriginAndRejectsBadPacketBounds() {
        var origin = new EntityLocateNetworking.Origin("minecraft:overworld", 0, 0);
        assertTrue(new AvailableTypeNetworking.Request(1, false, MobQueryOptions.Scope.RANGE, 0, true, origin).valid());
        assertFalse(new AvailableTypeNetworking.Request(1, false, MobQueryOptions.Scope.RANGE, 33, false, null).valid());
        assertFalse(new AvailableTypeNetworking.Request(1, true, MobQueryOptions.Scope.RANGE, 10, false, origin).valid());
        assertFalse(new AvailableTypeNetworking.Request(1, false, MobQueryOptions.Scope.ALL, 0, false, origin).valid());
        var buf = buffer();
        buf.writeLong(1);
        buf.writeVarInt(AvailableTypeNetworking.Status.OK.ordinal());
        buf.writeVarInt(0);
        buf.writeVarInt(129);
        buf.writeVarInt(129);
        assertThrows(DecoderException.class, () -> AvailableTypeNetworking.Response.CODEC.decode(buf));
    }
}
