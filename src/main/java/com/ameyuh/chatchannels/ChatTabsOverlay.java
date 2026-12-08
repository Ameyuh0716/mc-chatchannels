package com.ameyuh.chatchannels;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Mouse;

/**
 * 频道按钮条（左侧）。
 *
 * 位置依据原版几何（均已用字节码核对）：
 *   - 聊天文字：GuiIngameForge.renderChat 把 GuiNewChat 平移到 (0, height-48)，
 *     drawChat 内部再 translate(2, 8)，所以最底一行文字的下边固定在 height-40，永远向上堆叠。
 *   - 输入条：GuiChat.drawScreen 画 drawRect(2, height-14, width-2, height-2)。
 * 于是 height-40 与 height-14 之间是一条不承载任何内容的空带，
 * 按钮条放在这条空带里靠左（底边离输入条 2 像素），既不盖聊天文字也不压输入框。
 *
 * 为何挂 RenderGameOverlayEvent.Post(ALL)：
 *   这个包里 DragonCore 会接管聊天渲染路径，实测 RenderGameOverlayEvent.Chat 收不到、
 *   MouseInputEvent.Pre 也收不到；而 Post(ALL) 是每帧必发的事件，1.1.0 版的按钮正是靠它画出来的。
 *
 * 为何点击用轮询：
 *   Forge 的鼠标事件在本包里没有送达本 mod（1.1.0/1.2.0 两个会话都没有任何点击日志），
 *   所以主通道改成「每帧读 Mouse.isButtonDown(0) 做边沿检测」，
 *   坐标与绘制用同一套几何，所见即所点，不依赖任何事件是否被别的 mod 拦掉。
 *   事件通道仍保留（最高优先级 + receiveCanceled），在正常环境里可提前取消点击、避免同时落到输入框。
 */
@SideOnly(Side.CLIENT)
public class ChatTabsOverlay {
    private static final Logger LOGGER = LogManager.getLogger(ChatChannels.MODID);

    private static final int TAB_WIDTH = 46;
    private static final int TAB_HEIGHT = 11;
    private static final int TAB_GAP = 2;

    /** 原版输入条顶边距屏幕底部的距离。 */
    private static final int BAR_TOP = 14;
    /** 按钮条底边与输入条之间留的空隙。 */
    private static final int BAR_GAP = 2;
    /** 原版快捷栏：顶边 height-22，横向居中、宽 182。 */
    private static final int HOTBAR_TOP = 22;
    private static final int HOTBAR_HALF_WIDTH = 91;
    /** 同一次点击的去抖窗口（毫秒）。 */
    private static final long CLICK_DEBOUNCE = 150L;

    private static long lastClickAt = -100000L;
    private static boolean mouseWasDown;
    private static boolean loggedFirstClick;
    private static boolean loggedEventSeen;

    @SubscribeEvent
    public void onRenderPost(RenderGameOverlayEvent.Post event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (!ChannelConfig.showTabs || mc.fontRenderer == null || !chatVisible(mc)) {
            mouseWasDown = false;
            return;
        }

        int screenWidth = event.getResolution().getScaledWidth();
        int screenHeight = event.getResolution().getScaledHeight();
        int left = stripLeft(screenWidth);
        int top = stripTop(screenWidth, screenHeight);

        int mouseX = Mouse.getX() * screenWidth / mc.displayWidth;
        int mouseY = screenHeight - Mouse.getY() * screenHeight / mc.displayHeight - 1;

        // 主点击通道：不依赖 Forge 鼠标事件
        boolean down = Mouse.isButtonDown(0);
        if (down && !mouseWasDown) {
            click(mouseX, mouseY, screenWidth, screenHeight, "poll");
        }
        mouseWasDown = down;

        Channel selected = ChannelConfig.channel;
        int x = left;
        for (Channel channel : Channel.values()) {
            boolean active = channel == selected;
            boolean hovered = inside(mouseX, mouseY, x, top);
            drawTab(mc, channel, x, top, active, hovered);
            x += TAB_WIDTH + TAB_GAP;
        }
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
    }

    /** 聊天栏是否对玩家可见（打开中）。不只看 GuiChat 类型，兼容接管聊天界面的客户端 mod。 */
    private static boolean chatVisible(Minecraft mc) {
        if (mc.ingameGUI == null) {
            return false;
        }
        if (mc.gameSettings.chatVisibility == EntityPlayer.EnumChatVisibility.HIDDEN) {
            return false;
        }
        if (mc.currentScreen instanceof GuiChat) {
            return true;
        }
        GuiNewChat chat = mc.ingameGUI.getChatGUI();
        return chat != null && chat.getChatOpen();
    }

    private static int stripWidth() {
        int count = Channel.values().length;
        return count * TAB_WIDTH + (count - 1) * TAB_GAP;
    }

    /** 靠左对齐，tabX 为离屏幕左边缘的像素数。 */
    private static int stripLeft(int screenWidth) {
        int width = stripWidth();
        int left = ChannelConfig.tabX;
        int max = screenWidth - width - 2;
        if (max < 2) {
            max = 2;
        }
        if (left > max) {
            left = max;
        }
        if (left < 2) {
            left = 2;
        }
        return left;
    }

    /** 站在输入条上方那条空带里；极窄分辨率下若会压到快捷栏就整体上抬。 */
    private static int stripTop(int screenWidth, int screenHeight) {
        int top = screenHeight - BAR_TOP - BAR_GAP - TAB_HEIGHT + ChannelConfig.tabY;
        if (overlapsHotbar(stripLeft(screenWidth), screenWidth)) {
            int lifted = screenHeight - HOTBAR_TOP - BAR_GAP - TAB_HEIGHT;
            if (lifted < top) {
                top = lifted;
            }
        }
        if (top < 2) {
            top = 2;
        }
        return top;
    }

    private static boolean overlapsHotbar(int left, int screenWidth) {
        int hotbarLeft = screenWidth / 2 - HOTBAR_HALF_WIDTH;
        int hotbarRight = screenWidth / 2 + HOTBAR_HALF_WIDTH;
        return left < hotbarRight && left + stripWidth() > hotbarLeft;
    }

    private static void click(int mouseX, int mouseY, int screenWidth, int screenHeight, String source) {
        int left = stripLeft(screenWidth);
        int top = stripTop(screenWidth, screenHeight);
        Channel hitChannel = null;
        int x = left;
        for (Channel channel : Channel.values()) {
            if (inside(mouseX, mouseY, x, top)) {
                hitChannel = channel;
                break;
            }
            x += TAB_WIDTH + TAB_GAP;
        }
        if (hitChannel == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastClickAt < CLICK_DEBOUNCE) {
            return;
        }
        lastClickAt = now;
        if (!loggedFirstClick) {
            loggedFirstClick = true;
            LOGGER.info("tab click works via {} : mouse={},{} strip={},{}", source, mouseX, mouseY, left, top);
        }
        try {
            ChannelConfig.switchTo(hitChannel);
        } catch (Throwable t) {
            LOGGER.warn("switching channel failed", t);
        }
    }

    private static void drawTab(Minecraft mc, Channel channel, int x, int y, boolean active, boolean hovered) {
        int border = active ? 0xFFBFBFBF : 0xFF3A3A3A;
        int background = active ? 0xD02E2E2E : (hovered ? 0xC01A1A1A : 0x90000000);
        Gui.drawRect(x, y, x + TAB_WIDTH, y + TAB_HEIGHT, border);
        Gui.drawRect(x + 1, y + 1, x + TAB_WIDTH - 1, y + TAB_HEIGHT - 1, background);

        String label = channel.label();
        int color = active ? 0xFFFFFFFF : (hovered ? 0xFFFFFF80 : 0xFF9F9F9F);
        int textWidth = mc.fontRenderer.getStringWidth(label);
        mc.fontRenderer.drawStringWithShadow(label, x + (TAB_WIDTH - textWidth) / 2, y + 2, color);
    }

    private static boolean inside(int mouseX, int mouseY, int x, int y) {
        return mouseX >= x && mouseX < x + TAB_WIDTH && mouseY >= y && mouseY < y + TAB_HEIGHT;
    }

    /** 备用通道：若鼠标事件确实送达，可提前吃掉这次点击，避免同时触发聊天框内的操作。 */
    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onMouseInput(GuiScreenEvent.MouseInputEvent.Pre event) {
        if (!ChannelConfig.showTabs || !(event.getGui() instanceof GuiChat)) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (!loggedEventSeen) {
            loggedEventSeen = true;
            LOGGER.info("mouse event reached mod: button={} state={}", Mouse.getEventButton(), Mouse.getEventButtonState());
        }
        if (!Mouse.getEventButtonState() || Mouse.getEventButton() != 0) {
            return;
        }

        int screenWidth = event.getGui().width;
        int screenHeight = event.getGui().height;
        int mouseX = Mouse.getEventX() * screenWidth / mc.displayWidth;
        int mouseY = screenHeight - Mouse.getEventY() * screenHeight / mc.displayHeight - 1;

        int left = stripLeft(screenWidth);
        int top = stripTop(screenWidth, screenHeight);
        int x = left;
        for (Channel channel : Channel.values()) {
            if (inside(mouseX, mouseY, x, top)) {
                click(mouseX, mouseY, screenWidth, screenHeight, "event");
                if (event.isCancelable()) {
                    event.setCanceled(true);
                }
                return;
            }
            x += TAB_WIDTH + TAB_GAP;
        }
    }
}
