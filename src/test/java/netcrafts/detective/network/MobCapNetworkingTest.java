package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MobCapNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    @Test
    void roundTripsRequestAndResponse() {
        var requestBuffer = buffer();
        var request = new MobCapNetworking.Request(42);
        MobCapNetworking.Request.CODEC.encode(requestBuffer, request);
        assertEquals(request, MobCapNetworking.Request.CODEC.decode(requestBuffer));

        var responseBuffer = buffer();
        var response = new MobCapNetworking.Response(42, MobCapNetworking.Status.OK, "minecraft:overworld",
                List.of(new MobCapNetworking.Row("monster", 42, 70), new MobCapNetworking.Row("misc", 0, 0)));
        MobCapNetworking.Response.CODEC.encode(responseBuffer, response);
        assertEquals(response, MobCapNetworking.Response.CODEC.decode(responseBuffer));
    }

    @Test
    void rejectsUnknownStatusAndExcessiveRows() {
        var invalidStatus = buffer();
        invalidStatus.writeLong(1);
        invalidStatus.writeVarInt(99);
        assertThrows(DecoderException.class, () -> MobCapNetworking.Response.CODEC.decode(invalidStatus));

        var tooManyRows = buffer();
        tooManyRows.writeLong(1);
        tooManyRows.writeVarInt(MobCapNetworking.Status.OK.ordinal());
        tooManyRows.writeUtf("minecraft:overworld");
        tooManyRows.writeVarInt(33);
        assertThrows(DecoderException.class, () -> MobCapNetworking.Response.CODEC.decode(tooManyRows));
    }

    @Test
    void responseSnapshotsAndBoundsItsRows() {
        var rows = new ArrayList<MobCapNetworking.Row>();
        rows.add(new MobCapNetworking.Row("monster", 1, 70));
        var response = new MobCapNetworking.Response(1, MobCapNetworking.Status.OK, "minecraft:overworld", rows);
        rows.clear();
        assertEquals(1, response.rows().size());

        assertThrows(IllegalArgumentException.class, () -> new MobCapNetworking.Response(1,
                MobCapNetworking.Status.OK, "minecraft:overworld",
                java.util.Collections.nCopies(33, new MobCapNetworking.Row("monster", 1, 70))));
    }
}
