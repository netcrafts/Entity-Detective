package netcrafts.detective.query;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.RootCommandNode;
import net.minecraft.commands.CommandSourceStack;
import netcrafts.detective.commands.LocateCommand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ItemQueryOptionsTest {
    @Test
    void combinationsMatchRegisteredItemCommands() {
        var commands = new CommandDispatcher<CommandSourceStack>();
        LocateCommand.register(commands);
        var root = new RootCommandNode<CommandSourceStack>();
        root.addChild(commands.getRoot().getChild("entitydetective").getChild("item"));
        var dispatcher = new CommandDispatcher<>(root);
        for (boolean locate : new boolean[]{false, true}) {
            for (var scope : MobQueryOptions.Scope.values()) {
                for (boolean lazy : new boolean[]{false, true}) {
                    for (boolean detail : new boolean[]{false, true}) {
                        var options = new ItemQueryOptions(locate, "minecraft:diamond", scope, 10, lazy, detail);
                        boolean expected = locate || scope != MobQueryOptions.Scope.RANGE || !lazy;
                        assertEquals(expected, options.validationError() == null, options.toString());
                        if (!expected) continue;
                        String command = options.command().substring("entitydetective ".length());
                        var parsed = dispatcher.parse(command, null);
                        assertFalse(parsed.getReader().canRead(), command);
                        assertNotNull(parsed.getContext().getCommand(), command);
                    }
                }
            }
        }
    }

    @Test
    void validatesItemTypeAndRange() {
        assertNull(new ItemQueryOptions(false, "", MobQueryOptions.Scope.RANGE, 32, false, true).validationError());
        assertEquals("entity-detective.mob.invalid_range",
                new ItemQueryOptions(false, "", MobQueryOptions.Scope.RANGE, 33, false, false).validationError());
        assertEquals("entity-detective.item.invalid_type",
                new ItemQueryOptions(true, "bad id!", MobQueryOptions.Scope.ALL, 0, false, false).validationError());
    }
}
