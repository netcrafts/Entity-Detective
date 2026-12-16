package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProfileTypeNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsATypePage() {
        var response = new ProfileTypeNetworking.Response(3, ProfileTypeNetworking.Status.OK, 2, 4,
                List.of("minecraft:pig", "minecraft:spawner"));
        var buf = buffer();
        ProfileTypeNetworking.Response.CODEC.encode(buf, response);
        assertEquals(response, ProfileTypeNetworking.Response.CODEC.decode(buf));
    }

    @Test
    void rejectsInvalidPageBounds() {
        var buf = buffer();
        buf.writeLong(3);
        buf.writeVarInt(ProfileTypeNetworking.Status.OK.ordinal());
        buf.writeVarInt(0);
        buf.writeVarInt(129);
        buf.writeVarInt(129);
        assertThrows(DecoderException.class, () -> ProfileTypeNetworking.Response.CODEC.decode(buf));
    }

    @Test
    void roundTripsItemRegistryPages() {
        var response = new ProfileTypeNetworking.ItemResponse(new ProfileTypeNetworking.Response(5,
                ProfileTypeNetworking.Status.OK, 0, 2, List.of("minecraft:diamond", "mod:gem")));
        var buf = buffer();
        ProfileTypeNetworking.ItemResponse.CODEC.encode(buf, response);
        assertEquals(response, ProfileTypeNetworking.ItemResponse.CODEC.decode(buf));
    }
}
