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

class EntitySummaryOptionsTest {
    @Test
    void onlyAcceptsFilterCombinationsSupportedByTheCommandTree() {
        var commands = new CommandDispatcher<CommandSourceStack>();
        LocateCommand.register(commands);
        var root = new RootCommandNode<CommandSourceStack>();
        root.addChild(commands.getRoot().getChild("entitydetective").getChild("entity"));
        var entityCommands = new CommandDispatcher<>(root);
        for (var scope : MobQueryOptions.Scope.values()) {
            for (boolean lazy : new boolean[]{false, true}) {
                for (boolean persistent : new boolean[]{false, true}) {
                    for (boolean detail : new boolean[]{false, true}) {
                        var options = new EntitySummaryOptions(scope, 0, lazy, persistent, detail);
                        boolean expected = scope == MobQueryOptions.Scope.RANGE
                                ? !lazy && !persistent && !detail
                                : !(lazy && persistent && scope != MobQueryOptions.Scope.ALL);
                        assertEquals(expected, options.validationError() == null, options.toString());
                        if (!expected) continue;
                        String command = options.command().substring("entitydetective ".length());
                        var parsed = entityCommands.parse(command, null);
                        assertFalse(parsed.getReader().canRead(), command);
                        assertNotNull(parsed.getContext().getCommand(), command);
                    }
                }
            }
        }
    }

    @Test
    void validatesRangeAndBuildsFallbackCommands() {
        assertNull(new EntitySummaryOptions(MobQueryOptions.Scope.RANGE, 32, false, false, false).validationError());
        assertEquals("entity-detective.mob.invalid_range",
                new EntitySummaryOptions(MobQueryOptions.Scope.RANGE, 33, false, false, false).validationError());
        assertEquals("entitydetective entity --persistent --world nether --detail",
                new EntitySummaryOptions(MobQueryOptions.Scope.NETHER, 0, false, true, true).command());
    }
}
