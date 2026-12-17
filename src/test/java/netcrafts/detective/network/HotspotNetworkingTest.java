package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.SharedConstants;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import netcrafts.detective.query.EntityProfiler;

import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class HotspotNetworkingTest {
    @Test
    void combinedResultsArePagedAndReportTruncation() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var contributors = IntStream.range(0, HotspotNetworking.MAX_CONTRIBUTORS + 1)
                .mapToObj(i -> new EntityProfiler.HotspotContributor(
                        new EntityProfiler.HotspotType(EntityProfiler.DashboardKind.ENTITY, "test:" + i), i, 1))
                .toList();
        var chunks = List.of(new EntityProfiler.ChunkHotspot(new ChunkPos(-1, 2), Level.NETHER, 123, contributors));
        var pages = HotspotNetworking.combinedPages(7, chunks);
        assertEquals(HotspotNetworking.MAX_CONTRIBUTORS / HotspotNetworking.PAGE_SIZE, pages.size());
        assertTrue(pages.getFirst().truncated());
        assertEquals(123, pages.getLast().nanos());
        assertEquals(HotspotNetworking.MAX_CONTRIBUTORS - HotspotNetworking.PAGE_SIZE, pages.getLast().offset());
        for (var page : pages) {
            var buffer = buffer();
            HotspotNetworking.CombinedResponse.CODEC.encode(buffer, page);
            assertEquals(page, HotspotNetworking.CombinedResponse.CODEC.decode(buffer));
        }
        assertTrue(HotspotNetworking.combinedPages(7, List.of()).getFirst().contributors().isEmpty());
    }

    @Test
    void combinedCodecRejectsOversizedPage() {
        var input = buffer();
        input.writeLong(1);
        input.writeVarInt(HotspotNetworking.Status.OK.ordinal());
        input.writeVarInt(0);
        input.writeVarInt(1);
        input.writeUtf("minecraft:overworld");
        input.writeInt(0);
        input.writeInt(0);
        input.writeLong(0);
        input.writeVarInt(0);
        input.writeVarInt(HotspotNetworking.PAGE_SIZE + 1);
        input.writeBoolean(false);
        input.writeVarInt(HotspotNetworking.PAGE_SIZE + 1);
        assertThrows(DecoderException.class, () -> HotspotNetworking.CombinedResponse.CODEC.decode(input));
    }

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
