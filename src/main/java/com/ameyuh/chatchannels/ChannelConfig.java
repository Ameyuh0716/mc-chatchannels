package com.ameyuh.chatchannels;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.config.Configuration;

import java.io.File;

public class ChannelConfig {
    private static final String CAT = "general";
    private static Configuration config;

    public static Channel channel = Channel.ALL;
    public static boolean showTabs = true;
    public static boolean detectAngleBracketChat = true;
    public static boolean detectLevelTagChat = true;
    public static boolean detectDecorChat = true;
    public static boolean detectPlainChat = true;
    public static int tabX = 2;
    public static int tabY = 0;

    public static void init(File file) {
        config = new Configuration(file);
        config.load();
        config.setCategoryComment(CAT, "Chat Channels / chat tabs");

        channel = Channel.byName(config.getString("channel", CAT, "ALL",
                "Default channel on startup: ALL / PLAYER / SYSTEM"));
        showTabs = config.getBoolean("showTabs", CAT, true,
                "Show the three channel tabs while the chat box is open");
        detectAngleBracketChat = config.getBoolean("detectAngleBracketChat", CAT, true,
                "Treat server messages shaped like <name> text as player chat");
        detectLevelTagChat = config.getBoolean("detectLevelTagChat", CAT, true,
                "Treat messages starting with a level tag such as [Lv:4882] or [LV.12] as player chat");
        detectDecorChat = config.getBoolean("detectDecorChat", CAT, true,
                "Treat messages with title or guild decoration plus a speech colon as player chat");
        detectPlainChat = config.getBoolean("detectPlainChat", CAT, true,
                "Treat short plain sentences (question words or ending punctuation) as player chat");
        tabX = config.getInt("tabX", CAT, 4, 0, 4000,
                "Distance in pixels from the left edge of the screen");
        tabY = config.getInt("tabY", CAT, 0, -200, 200,
                "Vertical offset of the tab strip, positive moves down");

        if (config.hasChanged()) {
            config.save();
        }
    }

    public static void setChannel(Channel value) {
        channel = value;
        if (config != null) {
            config.get(CAT, "channel", "ALL").set(value.name());
            config.save();
        }
    }

    public static void switchTo(Channel value) {
        setChannel(value);
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.ingameGUI != null) {
            String text = I18n.format("chatchannels.msg.channel", value.label());
            if (text.startsWith("chatchannels.")) {
                text = value.label();
            }
            mc.ingameGUI.setOverlayMessage(new TextComponentString(text), false);
        }
    }
}
