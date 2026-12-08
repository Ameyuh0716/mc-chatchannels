package com.ameyuh.chatchannels;

import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import org.lwjgl.input.Keyboard;

public class KeyBinds {
    public static KeyBinding cycleChannel;

    public static void register() {
        cycleChannel = new KeyBinding("key.chatchannels.cycle", Keyboard.KEY_F6, "key.categories.chatchannels");
        ClientRegistry.registerKeyBinding(cycleChannel);
    }

    @SubscribeEvent
    public void onKeyInput(InputEvent.KeyInputEvent event) {
        if (cycleChannel == null || !cycleChannel.isPressed()) {
            return;
        }
        ChannelConfig.switchTo(ChannelConfig.channel.next());
    }
}
