package com.ameyuh.chatchannels.proxy;

import com.ameyuh.chatchannels.ChatClassifier;
import com.ameyuh.chatchannels.ChatFilter;
import com.ameyuh.chatchannels.ChatTabsOverlay;
import com.ameyuh.chatchannels.KeyBinds;
import net.minecraftforge.common.MinecraftForge;

public class ClientProxy extends CommonProxy {
    @Override
    public void init() {
        KeyBinds.register();
        MinecraftForge.EVENT_BUS.register(new KeyBinds());
        MinecraftForge.EVENT_BUS.register(new ChatClassifier());
        MinecraftForge.EVENT_BUS.register(new ChatFilter());
        MinecraftForge.EVENT_BUS.register(new ChatTabsOverlay());
    }
}
