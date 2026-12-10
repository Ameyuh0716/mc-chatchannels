package com.ameyuh.chatchannels;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.common.config.Configuration;

import java.io.File;

public class ChannelConfig {
    private static final String CAT = "general";
    private static final String CAT_TIME = "timestamp";
    private static Configuration config;

    public static Channel channel = Channel.ALL;
    public static boolean showTabs = true;
    public static boolean detectAngleBracketChat = true;
    public static boolean detectOnlinePlayerChat = true;
    public static int tabX = 2;
    public static int tabY = 0;
    /** 每条聊天前面加显 [HH:mm]。 */
    public static boolean showTime = true;
    /** 时间前缀的颜色。 */
    public static TextFormatting timeColor = TextFormatting.GRAY;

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
        detectOnlinePlayerChat = config.getBoolean("detectOnlinePlayerChat", CAT, true,
                "Treat a line as player chat when it contains an online player name before the last colon");
        tabX = config.getInt("tabX", CAT, 4, 0, 4000,
                "Distance in pixels from the left edge of the screen");
        tabY = config.getInt("tabY", CAT, 0, -200, 200,
                "Vertical offset of the tab strip, positive moves down");

        config.setCategoryComment(CAT_TIME, "Chat timestamps");
        showTime = config.getBoolean("showTime", CAT_TIME, true,
                "Prefix every chat line with the time it arrived, e.g. [19:42] (Beijing time, UTC+8)");
        timeColor = TextFormatting.getValueByName(config.getString("timeColor", CAT_TIME, "gray",
                "Color of the time prefix: gray / dark_gray / white / yellow / gold / aqua / blue / red / green"));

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
