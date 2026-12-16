package netcrafts.detective.query;

import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AvailableTypesRangeTest {
    @Test
    void includesOnlyChunksInTheSameSquareUsedByLocate() {
        assertTrue(EntityQuery.inChunkRange(new ChunkPos(-2, 2), -2, 2, 0));
        assertFalse(EntityQuery.inChunkRange(new ChunkPos(-1, 2), -2, 2, 0));
        assertTrue(EntityQuery.inChunkRange(new ChunkPos(-12, -8), -2, 2, 10));
        assertTrue(EntityQuery.inChunkRange(new ChunkPos(8, 12), -2, 2, 10));
        assertFalse(EntityQuery.inChunkRange(new ChunkPos(-13, 2), -2, 2, 10));
        assertFalse(EntityQuery.inChunkRange(new ChunkPos(8, 13), -2, 2, 10));
    }
}
