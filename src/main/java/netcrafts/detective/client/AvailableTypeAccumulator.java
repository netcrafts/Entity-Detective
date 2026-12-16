package netcrafts.detective.client;

import net.minecraft.resources.Identifier;
import netcrafts.detective.network.AvailableTypeNetworking;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class AvailableTypeAccumulator {
    private final List<AvailableTypeNetworking.Entry> entries = new ArrayList<>();
    private final Set<AvailableTypeNetworking.Entry> seen = new HashSet<>();
    private int expected = -1;

    boolean add(AvailableTypeNetworking.Response page, boolean items) {
        if (page.status() != AvailableTypeNetworking.Status.OK
                || (expected >= 0 && page.total() != expected)
                || page.offset() != entries.size()
                || (page.entries().isEmpty() && page.offset() < page.total()))
            throw new IllegalArgumentException("Invalid available type sequence");
        for (var entry : page.entries()) {
            if (Identifier.tryParse(entry.id()) == null || (items && entry.blockEntity()) || !seen.add(entry))
                throw new IllegalArgumentException("Invalid available type");
            entries.add(entry);
        }
        expected = page.total();
        return entries.size() == expected;
    }

    List<AvailableTypeNetworking.Entry> result() {
        if (expected < 0 || entries.size() != expected) throw new IllegalStateException("Types incomplete");
        return List.copyOf(entries);
    }

    void clear() {
        entries.clear();
        seen.clear();
        expected = -1;
    }
}
