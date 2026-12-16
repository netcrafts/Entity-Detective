package netcrafts.detective.network;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import netcrafts.detective.query.EntityLocateOptions;
import netcrafts.detective.query.EntityQuery;
import netcrafts.detective.query.MobQueryOptions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EntityLocateNetworkingTest {
    @Test
    void roundTripsLocateRequest() {
        var request = new EntityLocateNetworking.Request(9,
                new EntityLocateOptions("minecraft:hopper", MobQueryOptions.Scope.RANGE, 32, true, true));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        EntityLocateNetworking.Request.CODEC.encode(buf, request);
        assertEquals(request, EntityLocateNetworking.Request.CODEC.decode(buf));
    }

    @Test
    void roundTripsExplicitBlockEntityRequest() {
        var request = new EntityLocateNetworking.BlockRequest(10,
                new EntityLocateOptions("minecraft:hopper", MobQueryOptions.Scope.NETHER, 0, false, false));
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        EntityLocateNetworking.BlockRequest.CODEC.encode(buf, request);
        assertEquals(request, EntityLocateNetworking.BlockRequest.CODEC.decode(buf));
    }

    @Test
    void capturedOriginKeepsDimensionAndNegativeChunksForBothLocateKinds() {
        var origin = new EntityLocateNetworking.Origin("example:custom_dimension", -2, -1);
        assertTrue(origin.valid());
        var chunk = ChunkPos.containing(BlockPos.containing(origin.centre()));
        assertEquals(-2, chunk.x());
        assertEquals(-1, chunk.z());
        for (boolean blockOnly : new boolean[]{false, true}) {
            var request = new EntityLocateNetworking.OriginRequest(11,
                    new EntityLocateOptions("minecraft:hopper", MobQueryOptions.Scope.RANGE, 10, false, true),
                    blockOnly, origin);
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            EntityLocateNetworking.OriginRequest.CODEC.encode(buf, request);
            assertEquals(request, EntityLocateNetworking.OriginRequest.CODEC.decode(buf));
        }
        assertFalse(new EntityLocateNetworking.Origin("invalid dimension!", 0, 0).valid());
        assertFalse(new EntityLocateNetworking.Origin("minecraft:overworld", Integer.MIN_VALUE, 0).valid());
    }

    @Test
    void rejectsUnknownScope() {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        buf.writeLong(9);
        buf.writeUtf("minecraft:pig");
        buf.writeVarInt(99);
        assertThrows(DecoderException.class, () -> EntityLocateNetworking.Request.CODEC.decode(buf));
    }

    @Test
    void blockEntityResultsContainChunksAndOptionalPositions() {
        var chunk = new EntityQuery.BELocateResult(new ChunkPos(2, 3),
                List.of(new BlockPos(33, 64, 49), new BlockPos(34, 65, 50)));
        var rows = new ArrayList<MobQueryNetworking.Row>();
        assertTrue(EntityLocateNetworking.addBlockRows(rows, "minecraft:overworld", "minecraft:hopper",
                List.of(chunk), false));
        assertEquals(List.of(MobQueryNetworking.Kind.WORLD, MobQueryNetworking.Kind.CHUNK),
                rows.stream().map(MobQueryNetworking.Row::kind).toList());
        assertEquals(2, rows.getFirst().count());
        rows.clear();
        assertTrue(EntityLocateNetworking.addBlockRows(rows, "minecraft:overworld", "minecraft:hopper",
                List.of(chunk), true));
        assertEquals(4, rows.size());
        assertEquals(33, rows.get(2).x());
        assertEquals(64, rows.get(2).y());
        assertEquals(49, rows.get(2).z());
    }

    @Test
    void blockEntityResultsRespectRowLimit() {
        var positions = new ArrayList<BlockPos>();
        for (int i = 0; i < 300; i++) positions.add(new BlockPos(i, 0, 0));
        var rows = new ArrayList<MobQueryNetworking.Row>();
        assertFalse(EntityLocateNetworking.addBlockRows(rows, "minecraft:overworld", "minecraft:hopper",
                List.of(new EntityQuery.BELocateResult(new ChunkPos(0, 0), positions)), true));
        assertEquals(256, rows.size());
    }
}
