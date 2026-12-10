package com.ameyuh.chatchannels.proxy;

import com.ameyuh.chatchannels.ChatClassifier;
import com.ameyuh.chatchannels.ChatFilter;
import com.ameyuh.chatchannels.ChatTabsOverlay;
import com.ameyuh.chatchannels.KeyBinds;
import com.ameyuh.chatchannels.TimestampHook;
import net.minecraftforge.common.MinecraftForge;

public class ClientProxy extends CommonProxy {
    @Override
    public void init() {
        KeyBinds.register();
        MinecraftForge.EVENT_BUS.register(new KeyBinds());
        // 时间戳先于其它监听：要在原版把消息写进聊天栏之前把 [HH:mm] 补上
        MinecraftForge.EVENT_BUS.register(new TimestampHook());
        MinecraftForge.EVENT_BUS.register(new ChatClassifier());
        MinecraftForge.EVENT_BUS.register(new ChatFilter());
        MinecraftForge.EVENT_BUS.register(new ChatTabsOverlay());
    }
}
