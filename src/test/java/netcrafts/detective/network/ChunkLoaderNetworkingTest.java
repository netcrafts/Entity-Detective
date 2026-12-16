package netcrafts.detective.network;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.RootCommandNode;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.RegistryAccess;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.level.ChunkPos;
import netcrafts.detective.query.ChunkLoaderQuery.ChunkLoaderResult;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderEntry;
import netcrafts.detective.query.ChunkLoaderQuery.LoaderType;
import netcrafts.detective.commands.LocateCommand;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChunkLoaderNetworkingTest {
    private RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    private LoaderEntry entry(LoaderType type, String dimension, int x, long mobs) {
        return new LoaderEntry(new ChunkPos(x, 0), type, dimension.substring(dimension.indexOf(':') + 1), dimension, mobs);
    }

    @Test
    void filtersAndPreservesPairsTotalsAndCommandOrdering() {
        var overworld = entry(LoaderType.PORTAL, "minecraft:overworld", 8, 2);
        var nether = entry(LoaderType.PORTAL, "minecraft:the_nether", 1, 3);
        var unpaired = entry(LoaderType.PORTAL, "other:overworld", 4, 0);
        var pearl = entry(LoaderType.ENDER_PEARL, "minecraft:the_end", 2, 0);
        var results = List.of(new ChunkLoaderResult(pearl, null), new ChunkLoaderResult(overworld, nether),
                new ChunkLoaderResult(unpaired, null));
        var all = ChunkLoaderNetworking.response(9, ChunkLoaderNetworking.Filter.ALL, false, results);
        assertEquals(2, all.portals());
        assertEquals(1, all.stasis());
        assertEquals(2, all.overworldLazy());
        assertEquals(3, all.netherLazy());
        assertEquals("other:overworld", all.rows().get(0).primary().dimension());
        assertEquals("minecraft:the_nether", all.rows().get(1).paired().dimension());
        assertEquals(3, all.rows().get(1).paired().lazyMobs());
        assertEquals(LoaderType.ENDER_PEARL, all.rows().get(2).type());
        assertEquals(2, ChunkLoaderNetworking.response(9, ChunkLoaderNetworking.Filter.LOADERS, false, results).rows().size());
        assertEquals(1, ChunkLoaderNetworking.response(9, ChunkLoaderNetworking.Filter.STASIS, false, results).rows().size());
    }

    @Test
    void truncationRetainsCompleteCounts() {
        var results = new ArrayList<ChunkLoaderResult>();
        for (int i = 0; i < 257; i++)
            results.add(new ChunkLoaderResult(entry(LoaderType.PORTAL, "minecraft:overworld", i, 1), null));
        var response = ChunkLoaderNetworking.response(1, ChunkLoaderNetworking.Filter.ALL, false, results);
        assertTrue(response.truncated());
        assertEquals(256, response.rows().size());
        assertEquals(257, response.portals());
        assertEquals(257, response.overworldLazy());
    }

    @Test
    void codecsRoundTripAndRejectInvalidInput() {
        var request = new ChunkLoaderNetworking.Request(4, ChunkLoaderNetworking.Filter.LOADERS, true);
        var input = buffer();
        ChunkLoaderNetworking.Request.CODEC.encode(input, request);
        assertEquals(request, ChunkLoaderNetworking.Request.CODEC.decode(input));
        var legacy = new ChunkLoaderNetworking.LegacyRequest(5, ChunkLoaderNetworking.Filter.STASIS);
        var legacyBuffer = buffer();
        ChunkLoaderNetworking.LegacyRequest.CODEC.encode(legacyBuffer, legacy);
        assertEquals(legacy, ChunkLoaderNetworking.LegacyRequest.CODEC.decode(legacyBuffer));
        var response = ChunkLoaderNetworking.response(4, ChunkLoaderNetworking.Filter.ALL, false,
                List.of(new ChunkLoaderResult(entry(LoaderType.PORTAL, "minecraft:overworld", 1, 2),
                        entry(LoaderType.PORTAL, "minecraft:the_nether", 2, 3))));
        var output = buffer();
        ChunkLoaderNetworking.Response.CODEC.encode(output, response);
        assertEquals(response, ChunkLoaderNetworking.Response.CODEC.decode(output));
        var invalid = buffer();
        invalid.writeLong(4);
        invalid.writeVarInt(99);
        assertThrows(DecoderException.class, () -> ChunkLoaderNetworking.Request.CODEC.decode(invalid));
        var oversized = buffer();
        oversized.writeLong(4);
        oversized.writeVarInt(MobQueryNetworking.Status.OK.ordinal());
        oversized.writeBoolean(false);
        for (int i = 0; i < 4; i++) oversized.writeLong(0);
        oversized.writeVarInt(257);
        assertThrows(DecoderException.class, () -> ChunkLoaderNetworking.Response.CODEC.decode(oversized));
    }

    @Test
    void oversizedDimensionDoesNotCreateAnAmbiguousTeleportTarget() {
        var result = new ChunkLoaderResult(entry(LoaderType.PORTAL, "test:" + "a".repeat(252), 0, 0), null);
        assertThrows(IllegalArgumentException.class,
                () -> ChunkLoaderNetworking.response(1, ChunkLoaderNetworking.Filter.ALL, false, List.of(result)));
    }

    @Test
    void hasMobsIncludesEitherPortalEndpointAndPearlsBeforeCountingAndTruncating() {
        var noMobs = new ChunkLoaderResult(entry(LoaderType.PORTAL, "minecraft:overworld", 0, 0), null);
        var pair = new ChunkLoaderResult(entry(LoaderType.PORTAL, "minecraft:overworld", 8, 0),
                entry(LoaderType.PORTAL, "minecraft:the_nether", 1, 3));
        var primary = new ChunkLoaderResult(entry(LoaderType.PORTAL, "minecraft:the_nether", 9, 1), null);
        var pearl = new ChunkLoaderResult(entry(LoaderType.ENDER_PEARL, "minecraft:overworld", 3, 2), null);
        var results = List.of(noMobs, pair, primary, pearl);
        var all = ChunkLoaderNetworking.response(1, ChunkLoaderNetworking.Filter.ALL, true, results);
        assertEquals(3, all.rows().size());
        assertEquals(2, all.portals());
        assertEquals(1, all.stasis());
        assertEquals(4, all.netherLazy());
        assertEquals(2, all.overworldLazy());
        assertEquals(2, ChunkLoaderNetworking.response(1, ChunkLoaderNetworking.Filter.LOADERS, true, results).rows().size());
        assertEquals(1, ChunkLoaderNetworking.response(1, ChunkLoaderNetworking.Filter.STASIS, true, results).rows().size());
        assertTrue(ChunkLoaderNetworking.response(1, ChunkLoaderNetworking.Filter.ALL, true, List.of(noMobs)).rows().isEmpty());
        var many = new ArrayList<ChunkLoaderResult>();
        for (int i = 0; i < 257; i++)
            many.add(new ChunkLoaderResult(entry(LoaderType.PORTAL, "minecraft:overworld", i, 0), null));
        many.add(pair);
        var filtered = ChunkLoaderNetworking.response(1, ChunkLoaderNetworking.Filter.ALL, true, many);
        assertEquals(1, filtered.rows().size());
        assertFalse(filtered.truncated());
    }

    @Test
    void generatedCommandsParseWithAndWithoutHasMobs() {
        assertEquals("entitydetective chunks", ChunkLoaderNetworking.Filter.ALL.command(false));
        assertEquals("entitydetective chunks --hasmobs", ChunkLoaderNetworking.Filter.ALL.command(true));
        assertEquals("entitydetective chunks loaders --hasmobs", ChunkLoaderNetworking.Filter.LOADERS.command(true));
        assertEquals("entitydetective chunks stasis --hasmobs", ChunkLoaderNetworking.Filter.STASIS.command(true));
        var commands = new CommandDispatcher<CommandSourceStack>();
        LocateCommand.register(commands);
        var root = new RootCommandNode<CommandSourceStack>();
        root.addChild(commands.getRoot().getChild("entitydetective").getChild("chunks"));
        var dispatcher = new CommandDispatcher<>(root);
        for (var filter : ChunkLoaderNetworking.Filter.values()) {
            for (boolean hasMobs : new boolean[]{false, true}) {
                String command = filter.command(hasMobs).substring("entitydetective ".length());
                var parsed = dispatcher.parse(command, null);
                assertFalse(parsed.getReader().canRead(), command);
                assertNotNull(parsed.getContext().getCommand(), command);
            }
        }
    }
}
