package netcrafts.detective.query;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.RootCommandNode;
import net.minecraft.commands.CommandSourceStack;
import netcrafts.detective.commands.LocateCommand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EntityLocateOptionsTest {
    @Test
    void fallbackCommandsMatchLocateGrammar() {
        var commands = new CommandDispatcher<CommandSourceStack>();
        LocateCommand.register(commands);
        var root = new RootCommandNode<CommandSourceStack>();
        root.addChild(commands.getRoot().getChild("entitydetective").getChild("entity"));
        var dispatcher = new CommandDispatcher<>(root);
        for (var scope : MobQueryOptions.Scope.values()) {
            for (boolean lazy : new boolean[]{false, true}) {
                for (boolean detail : new boolean[]{false, true}) {
                    var options = new EntityLocateOptions("minecraft:pig", scope, 0, lazy, detail);
                    assertNull(options.validationError());
                    var parsed = dispatcher.parse(options.command().substring("entitydetective ".length()), null);
                    assertFalse(parsed.getReader().canRead(), options.command());
                    assertNotNull(parsed.getContext().getCommand(), options.command());
                }
            }
        }
    }

    @Test
    void rejectsInvalidTypeAndRange() {
        assertNotNull(new EntityLocateOptions("", MobQueryOptions.Scope.ALL, 0, false, false).validationError());
        assertNotNull(new EntityLocateOptions("bad id!", MobQueryOptions.Scope.ALL, 0, false, false).validationError());
        assertNotNull(new EntityLocateOptions("minecraft:pig", MobQueryOptions.Scope.RANGE, 33, false, false).validationError());
        assertNull(new EntityLocateOptions("minecraft:pig", MobQueryOptions.Scope.RANGE, 0, false, true).validationError());
    }
}
