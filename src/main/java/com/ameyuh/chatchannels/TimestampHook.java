package com.ameyuh.chatchannels;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.lang.reflect.Method;

/**
 * 时间戳的落地通道：在别的 mod 之前拿到聊天消息，加好 [HH:mm]，再让原版按这份文本进聊天栏。
 *
 * 为什么不等原版自己接：Forge 的 ClientChatReceivedEvent 发完，原版 GuiIngame
 * 才拿事件里那份组件去 setChatLine。本类在最高优先级里把带时间的组件替回去，
 * 原版就会把 [HH:mm] 连同原文一起写进 chatLines；之后本 mod 每帧重写绘制列表
 * 自然也是带时间的，切频道、往下翻历史都不丢。
 *
 * 两份事件：Forge 对系统消息和玩家消息是两次 postAndUpdate，这里一并接。
 */
@SuppressWarnings("unused")
public class TimestampHook {

    private static Method mPrintChatMessage;
    private static boolean printResolved;

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onSystemChat(ClientChatReceivedEvent event) {
        stamp(event);
    }

    private static void stamp(ClientChatReceivedEvent event) {
        ITextComponent original = event.getMessage();
        if (original == null || !ChannelConfig.showTime) {
            return;
        }
        try {
            ITextComponent decorated = ChatTimeTags.decorate(original);
            if (decorated != original) {
                event.setMessage(decorated);
            }
        } catch (Throwable ignored) {
            // 加不了时间就照原样走
        }
    }

    /** 兜底补写：只有消息确实没进聊天栏（被别的 mod 吞了）才会被调用。 */
    static void writeBack(ITextComponent decorated) {
        GuiNewChat chat = chat();
        if (chat == null || decorated == null) {
            return;
        }
        Method method = printMethod();
        if (method == null) {
            return;
        }
        try {
            method.invoke(chat, decorated);
        } catch (Throwable ignored) {
            // 失败就算了，总比打崩游戏好
        }
    }

    private static GuiNewChat chat() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.ingameGUI == null) {
            return null;
        }
        return mc.ingameGUI.getChatGUI();
    }

    private static Method printMethod() {
        if (printResolved) {
            return mPrintChatMessage;
        }
        printResolved = true;
        mPrintChatMessage = method("printChatMessage", "func_146227_a");
        return mPrintChatMessage;
    }

    private static Method method(String mcpName, String srgName) {
        Method method = declared(GuiNewChat.class, srgName);
        if (method == null) {
            method = declared(GuiNewChat.class, mcpName);
        }
        return method;
    }

    private static Method declared(Class<?> owner, String name) {
        try {
            Method method = owner.getDeclaredMethod(name, ITextComponent.class);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
