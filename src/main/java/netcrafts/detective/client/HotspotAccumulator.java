package netcrafts.detective.client;

import netcrafts.detective.network.HotspotNetworking;

import java.util.ArrayList;
import java.util.List;

final class HotspotAccumulator {
    record Chunk(String dimension, int x, int z, long nanos, boolean truncated,
                 List<HotspotNetworking.Contributor> contributors) {
        Chunk { contributors = List.copyOf(contributors); }
    }

    private final List<Chunk> chunks = new ArrayList<>();
    private final List<HotspotNetworking.Contributor> contributors = new ArrayList<>();
    private HotspotNetworking.CombinedResponse first;
    private int expectedChunks = -1;

    boolean add(HotspotNetworking.CombinedResponse page) {
        if (page.status() != HotspotNetworking.Status.OK
                || (expectedChunks >= 0 && expectedChunks != page.chunkCount())
                || page.chunkIndex() != chunks.size() || page.offset() != contributors.size())
            throw new IllegalArgumentException("Invalid hotspot page sequence");
        expectedChunks = page.chunkCount();
        if (expectedChunks == 0) {
            if (page.total() != 0 || !page.contributors().isEmpty())
                throw new IllegalArgumentException("Invalid empty hotspot results");
            return true;
        }
        if (page.total() == 0 || page.contributors().isEmpty())
            throw new IllegalArgumentException("Empty hotspot chunk");
        if (first == null) first = page;
        else if (!first.dimension().equals(page.dimension()) || first.chunkX() != page.chunkX()
                || first.chunkZ() != page.chunkZ() || first.nanos() != page.nanos()
                || first.total() != page.total() || first.truncated() != page.truncated())
            throw new IllegalArgumentException("Inconsistent hotspot chunk");
        contributors.addAll(page.contributors());
        if (contributors.size() == page.total()) {
            chunks.add(new Chunk(page.dimension(), page.chunkX(), page.chunkZ(), page.nanos(),
                    page.truncated(), contributors));
            contributors.clear();
            first = null;
        }
        return chunks.size() == expectedChunks;
    }

    List<Chunk> result() {
        if (expectedChunks < 0 || chunks.size() != expectedChunks || first != null)
            throw new IllegalStateException("Hotspot results incomplete");
        return List.copyOf(chunks);
    }

    void clear() {
        chunks.clear();
        contributors.clear();
        first = null;
        expectedChunks = -1;
    }
}
