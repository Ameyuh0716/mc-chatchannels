package com.ameyuh.chatchannels;

import com.ameyuh.chatchannels.proxy.CommonProxy;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.SidedProxy;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

@Mod(modid = ChatChannels.MODID, name = ChatChannels.NAME, version = ChatChannels.VERSION,
        acceptedMinecraftVersions = "[1.12.2]", clientSideOnly = true)
public class ChatChannels {
    public static final String MODID = "chatchannels";
    public static final String NAME = "Chat Channels";
    public static final String VERSION = "1.3.1";

    @Mod.Instance(MODID)
    public static ChatChannels instance;

    @SidedProxy(clientSide = "com.ameyuh.chatchannels.proxy.ClientProxy",
                serverSide = "com.ameyuh.chatchannels.proxy.CommonProxy")
    public static CommonProxy proxy;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        ChannelConfig.init(event.getSuggestedConfigurationFile());
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        proxy.init();
    }
}
