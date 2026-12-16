package netcrafts.detective.client;

import net.minecraft.resources.Identifier;
import netcrafts.detective.network.ProfileTypeNetworking;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class ProfileTypeAccumulator {
    private final List<String> types = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private int expected = -1;

    boolean add(ProfileTypeNetworking.Response page) {
        if (page.status() != ProfileTypeNetworking.Status.OK
                || (expected >= 0 && page.total() != expected)
                || page.offset() != types.size()
                || (page.types().isEmpty() && page.offset() < page.total()))
            throw new IllegalArgumentException("Invalid type sequence");
        for (String type : page.types()) {
            if (Identifier.tryParse(type) == null || !seen.add(type))
                throw new IllegalArgumentException("Invalid or duplicate type");
            types.add(type);
        }
        expected = page.total();
        return types.size() == expected;
    }

    List<String> result() {
        if (expected < 0 || types.size() != expected) throw new IllegalStateException("Types incomplete");
        return List.copyOf(types);
    }

    void clear() {
        types.clear();
        seen.clear();
        expected = -1;
    }
}
