package netcrafts.detective.query;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.RootCommandNode;
import net.minecraft.commands.CommandSourceStack;
import netcrafts.detective.commands.LocateCommand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class MobQueryOptionsTest {
    @Test
    void buildsCommandsInTheExistingBrigadierOrder() {
        var range = new MobQueryOptions("monster", MobQueryOptions.Scope.RANGE, 10, true, true, "all", true);
        assertNull(range.validationError());
        assertEquals("entitydetective mob monster --range 10 --lazy-only --persistent --detail", range.command());

        var world = new MobQueryOptions("creature", MobQueryOptions.Scope.NETHER, 0, false, true, "name-tagged", true);
        assertNull(world.validationError());
        assertEquals("entitydetective mob creature --persistent name-tagged --world nether --detail", world.command());
    }

    @Test
    void rejectsUnsupportedCombinationsAndInvalidRange() {
        assertEquals("entity-detective.mob.invalid_combination",
                new MobQueryOptions("monster", MobQueryOptions.Scope.NETHER, 0, true, true, "all", false).validationError());
        assertEquals("entity-detective.mob.invalid_combination",
                new MobQueryOptions("monster", MobQueryOptions.Scope.RANGE, 0, true, true, "leashed", false).validationError());
        assertEquals("entity-detective.mob.invalid_range",
                new MobQueryOptions("monster", MobQueryOptions.Scope.RANGE, 33, false, false, "all", false).validationError());
        assertEquals("entity-detective.mob.invalid_category",
                new MobQueryOptions("misc", MobQueryOptions.Scope.ALL, 0, false, false, "all", false).validationError());
    }

    @Test
    void everyAcceptedFilterCombinationParsesInTheRealMobCommandTree() {
        var commands = new CommandDispatcher<CommandSourceStack>();
        LocateCommand.register(commands);
        var root = new RootCommandNode<CommandSourceStack>();
        root.addChild(commands.getRoot().getChild("entitydetective").getChild("mob"));
        var mobCommands = new CommandDispatcher<>(root);

        for (var scope : MobQueryOptions.Scope.values()) {
            for (boolean lazy : new boolean[]{false, true}) {
                for (boolean persistent : new boolean[]{false, true}) {
                    for (String subtype : PersistenceType.COMMAND_NAMES) {
                        for (boolean detail : new boolean[]{false, true}) {
                            var options = new MobQueryOptions("monster", scope, 0, lazy, persistent, subtype, detail);
                            if (options.validationError() != null) continue;
                            String command = options.command().substring("entitydetective ".length());
                            var parsed = mobCommands.parse(command, null);
                            assertFalse(parsed.getReader().canRead(), command);
                            assertNotNull(parsed.getContext().getCommand(), command);
                        }
                    }
                }
            }
        }
    }
}
