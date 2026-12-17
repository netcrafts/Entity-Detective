package netcrafts.detective.client;

import netcrafts.detective.network.HotspotNetworking;
import netcrafts.detective.query.EntityProfiler;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HotspotAccumulatorTest {
    private HotspotNetworking.CombinedResponse page(int offset, long nanos) {
        return new HotspotNetworking.CombinedResponse(1, HotspotNetworking.Status.OK, 0, 1,
                "minecraft:overworld", 1, 2, nanos, offset, 2, false,
                List.of(new HotspotNetworking.Contributor(EntityProfiler.DashboardKind.ENTITY,
                        "minecraft:pig", 1, 1)));
    }

    @Test
    void assemblesPagesAndRejectsOutOfOrderOrInconsistentChunks() {
        var accumulator = new HotspotAccumulator();
        assertThrows(IllegalArgumentException.class, () -> accumulator.add(page(1, 2)));
        assertFalse(accumulator.add(page(0, 2)));
        assertThrows(IllegalArgumentException.class, () -> accumulator.add(page(1, 3)));
        assertTrue(accumulator.add(page(1, 2)));
        assertEquals(2, accumulator.result().getFirst().contributors().size());
        accumulator.clear();
        assertThrows(IllegalStateException.class, accumulator::result);
    }
}
