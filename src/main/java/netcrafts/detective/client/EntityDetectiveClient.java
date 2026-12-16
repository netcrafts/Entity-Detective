package netcrafts.detective.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.network.chat.Component;

public final class EntityDetectiveClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        boolean hasGuiLibrary = FabricLoader.getInstance().isModLoaded("tcdcommons");
        if (hasGuiLibrary) MobCapScreen.registerReceiver();

        KeyMapping open = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.entity-detective.open", InputConstants.Type.KEYBOARD, InputConstants.KEY_F10, KeyMapping.Category.MISC));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (open.consumeClick()) {
                if (client.player == null || client.gui.screen() != null) continue;
                if (!hasGuiLibrary) {
                    client.player.sendSystemMessage(Component.translatable("entity-detective.missing_library"));
                } else {
                    MobCapScreen.open(client);
                }
            }
        });
    }
}
