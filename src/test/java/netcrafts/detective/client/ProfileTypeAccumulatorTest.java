package netcrafts.detective.client;

import netcrafts.detective.network.ProfileTypeNetworking;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ProfileTypeAccumulatorTest {
    @Test
    void assemblesOrderedServerPagesAndRejectsDuplicates() {
        var pages = new ProfileTypeAccumulator();
        assertFalse(pages.add(new ProfileTypeNetworking.Response(1, ProfileTypeNetworking.Status.OK,
                0, 2, List.of("minecraft:cow"))));
        assertThrows(IllegalArgumentException.class, () -> pages.add(new ProfileTypeNetworking.Response(1,
                ProfileTypeNetworking.Status.OK, 1, 2, List.of("minecraft:cow"))));
        assertTrue(pages.add(new ProfileTypeNetworking.Response(1, ProfileTypeNetworking.Status.OK,
                1, 2, List.of("minecraft:hopper"))));
        assertEquals(List.of("minecraft:cow", "minecraft:hopper"), pages.result());
    }
}
