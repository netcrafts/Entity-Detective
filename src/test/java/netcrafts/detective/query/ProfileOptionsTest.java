package netcrafts.detective.query;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.RootCommandNode;
import net.minecraft.commands.CommandSourceStack;
import netcrafts.detective.commands.LocateCommand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ProfileOptionsTest {
    @Test
    void blankRangeKeepsScopeWhileAnEnteredRangeUsesCurrentDimension() {
        assertEquals(MobQueryOptions.Scope.NETHER,
                ProfileOptions.fromFields("all", "100", MobQueryOptions.Scope.NETHER, "", false).scope());
        var zero = ProfileOptions.fromFields("all", "100", MobQueryOptions.Scope.NETHER, "0", false);
        assertEquals(MobQueryOptions.Scope.RANGE, zero.scope());
        assertEquals(0, zero.range());
        assertNull(zero.validationError());
        assertEquals("entity-detective.mob.invalid_range",
                ProfileOptions.fromFields("all", "100", MobQueryOptions.Scope.ALL, "abc", false).validationError());
    }

    @Test
    void fallbackCommandsMatchTheRegisteredProfileTree() {
        var commands = new CommandDispatcher<CommandSourceStack>();
        LocateCommand.register(commands);
        var root = new RootCommandNode<CommandSourceStack>();
        root.addChild(commands.getRoot().getChild("entitydetective").getChild("entity"));
        var dispatcher = new CommandDispatcher<>(root);
        for (String type : new String[]{"all", "minecraft:hopper"}) {
            for (var scope : MobQueryOptions.Scope.values()) {
                for (boolean debug : new boolean[]{false, true}) {
                    var options = new ProfileOptions(type, 100, scope, 32, debug);
                    boolean expected = !debug || (!type.equals("all") && scope == MobQueryOptions.Scope.ALL);
                    assertEquals(expected, options.validationError() == null, options.toString());
                    if (!expected) continue;
                    var parsed = dispatcher.parse(options.command().substring("entitydetective ".length()), null);
                    assertFalse(parsed.getReader().canRead(), options.command());
                    assertNotNull(parsed.getContext().getCommand(), options.command());
                }
            }
        }
    }

    @Test
    void validatesDurationRangeAndType() {
        assertNull(new ProfileOptions("all", 20, MobQueryOptions.Scope.RANGE, 0, false).validationError());
        assertNull(new ProfileOptions("minecraft:pig", 6000, MobQueryOptions.Scope.RANGE, 32, false).validationError());
        assertEquals("entity-detective.profile.invalid_ticks",
                new ProfileOptions("all", 19, MobQueryOptions.Scope.ALL, 0, false).validationError());
        assertEquals("entity-detective.profile.invalid_ticks",
                new ProfileOptions("all", 6001, MobQueryOptions.Scope.ALL, 0, false).validationError());
        assertEquals("entity-detective.mob.invalid_range",
                new ProfileOptions("all", 100, MobQueryOptions.Scope.RANGE, 33, false).validationError());
        assertEquals("entity-detective.profile.invalid_type",
                new ProfileOptions("bad id!", 100, MobQueryOptions.Scope.ALL, 0, false).validationError());
    }
}
