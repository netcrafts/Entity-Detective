package netcrafts.detective.client;

import netcrafts.detective.network.AvailableTypeNetworking;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AvailableTypeAccumulatorTest {
    @Test
    void accumulatesDistinctEntityAndBlockEntityIdsAcrossPages() {
        var accumulator = new AvailableTypeAccumulator();
        var entity = new AvailableTypeNetworking.Entry("minecraft:hopper", false);
        var block = new AvailableTypeNetworking.Entry("minecraft:hopper", true);
        assertFalse(accumulator.add(new AvailableTypeNetworking.Response(1,
                AvailableTypeNetworking.Status.OK, 0, 2, List.of(entity)), false));
        assertTrue(accumulator.add(new AvailableTypeNetworking.Response(1,
                AvailableTypeNetworking.Status.OK, 1, 2, List.of(block)), false));
        assertEquals(List.of(entity, block), accumulator.result());
    }

    @Test
    void rejectsStaleIncompleteDuplicateAndWrongKindPages() {
        var accumulator = new AvailableTypeAccumulator();
        var entry = new AvailableTypeNetworking.Entry("minecraft:diamond", false);
        assertFalse(accumulator.add(new AvailableTypeNetworking.Response(1,
                AvailableTypeNetworking.Status.OK, 0, 2, List.of(entry)), true));
        assertThrows(IllegalArgumentException.class, () -> accumulator.add(new AvailableTypeNetworking.Response(1,
                AvailableTypeNetworking.Status.OK, 1, 2, List.of(entry)), true));
        accumulator.clear();
        assertThrows(IllegalArgumentException.class, () -> accumulator.add(new AvailableTypeNetworking.Response(1,
                AvailableTypeNetworking.Status.OK, 1, 2, List.of(entry)), true));
        assertThrows(IllegalArgumentException.class, () -> accumulator.add(new AvailableTypeNetworking.Response(1,
                AvailableTypeNetworking.Status.OK, 0, 1,
                List.of(new AvailableTypeNetworking.Entry("minecraft:hopper", true))), true));
    }
}
