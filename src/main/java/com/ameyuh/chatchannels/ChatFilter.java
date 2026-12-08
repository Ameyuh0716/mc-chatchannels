package com.ameyuh.chatchannels;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/**
 * 频道过滤：把 GuiNewChat 的「绘制列表」按频道重建。
 *
 * 关键点：不依赖原版两个 List 等长，也不依赖消息插入顺序。
 * MIRROR 与 chatLines 逐行对齐地记录每行属于哪个频道，
 * 绘制列表完全由 chatLines + MIRROR 派生出来，
 * 因此多行消息、100 行上限裁剪、别的 mod 直接往聊天栏塞内容都不会错位。
 */
public class ChatFilter {
    private static final Logger LOGGER = LogManager.getLogger(ChatChannels.MODID);

    private static final int MAX_PENDING = 128;
    private static final int CH_NONE = 0;
    private static final int CH_HEAD = 1;
    private static final int CH_RESET = 2;

    /** 与 chatLines 逐行对齐的频道表，下标 0 = 最新一行。 */
    private static final List<Channel> MIRROR = new ArrayList<Channel>();
    /** 已经收到、但还没在 chatLines 里对上号的消息，最新在末尾。 */
    private static final LinkedList<Record> PENDING = new LinkedList<Record>();

    private static Field fieldAll;
    private static Field fieldDrawn;
    private static Method mSetChatLine;
    private static boolean resolved;
    private static boolean broken;

    private static int lastSize = -1;
    private static Object lastHead;
    private static int headAdded;
    private static Channel applied;
    private static boolean loggedHook;

    /** 一条消息会占用几行。 */
    private static final class Record {
        final Channel channel;
        final String text;
        int lines;
        boolean partial;

        Record(Channel channel, int lines, String text) {
            this.channel = channel;
            this.lines = lines;
            this.text = text;
        }
    }

    /** 由聊天事件调用，此时这条消息还没进入聊天栏。 */
    static void record(Channel channel, ITextComponent message) {
        if (broken) {
            return;
        }
        GuiNewChat chat = currentChat();
        Minecraft mc = Minecraft.getMinecraft();
        if (chat == null || mc.fontRenderer == null || message == null) {
            return;
        }
        int lines;
        try {
            float scale = chat.getChatScale();
            if (scale <= 0.0F) {
                scale = 1.0F;
            }
            int width = MathHelper.floor((float) chat.getChatWidth() / scale);
            lines = GuiUtilRenderComponents.splitText(message, width, mc.fontRenderer, false, false).size();
        } catch (Throwable t) {
            lines = 1;
        }
        if (lines <= 0) {
            return;
        }
        PENDING.addLast(new Record(channel, lines, message.getUnformattedText()));
        while (PENDING.size() > MAX_PENDING) {
            PENDING.removeFirst();
        }
    }

    private static GuiNewChat currentChat() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.ingameGUI == null) {
            return null;
        }
        return mc.ingameGUI.getChatGUI();
    }

    /**
     * 每帧在所有 overlay 元素之前跑，早于聊天栏绘制，改完列表当帧就生效。
     * 挂在 Pre(ALL) 而不是 RenderGameOverlayEvent.Chat：后者由 renderChat 发出，
     * 被改写聊天渲染的客户端 mod 绕过后就收不到了。
     */
    @SubscribeEvent
    public void onOverlayPre(RenderGameOverlayEvent.Pre event) {
        if (broken) {
            return;
        }
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) {
            return;
        }
        GuiNewChat chat = currentChat();
        if (chat == null) {
            return;
        }
        List<?> all = allLines(chat);
        List<?> drawn = drawnLines(chat);
        if (all == null || drawn == null) {
            return;
        }
        if (!loggedHook) {
            loggedHook = true;
            LOGGER.info("chat hook active: chatLines={} drawnChatLines={} channel={}",
                    all.size(), drawn.size(), ChannelConfig.channel);
        }

        int flags = sync(all);
        Channel target = ChannelConfig.channel;
        boolean switching = target != applied;
        if (switching) {
            flags |= CH_RESET;
        }

        if (target == Channel.ALL) {
            if (applied != null && applied != Channel.ALL) {
                refresh(chat);
            }
            applied = Channel.ALL;
            return;
        }
        if (flags == CH_NONE) {
            applied = target;
            return;
        }

        if ((flags & CH_RESET) != 0) {
            refresh(chat);
            List<?> fresh = drawnLines(chat);
            if (fresh == null) {
                return;
            }
            applyAll(fresh, all, chat, target);
            applied = target;
            if (switching) {
                LOGGER.info("channel -> {} : chatLines={} shown={}", target, all.size(), fresh.size());
            }
            return;
        }

        if ((flags & CH_HEAD) != 0) {
            dropHead(drawn, target);
        }
        applied = target;
    }

    private static void refresh(GuiNewChat chat) {
        try {
            chat.refreshChat();
        } catch (Throwable t) {
            broken = true;
            LOGGER.warn("refreshChat failed, channel filtering disabled", t);
        }
    }

    /** 切频道：原版重建后两边等长同序，按 MIRROR 逐行剔除。 */
    private static void applyAll(List<?> drawn, List<?> all, GuiNewChat chat, Channel target) {
        if (drawn.size() == all.size() && MIRROR.size() == all.size()) {
            for (int i = all.size() - 1; i >= 0; i--) {
                if (MIRROR.get(i) != target) {
                    drawn.remove(i);
                }
            }
            return;
        }
        rebuild(chat, drawn, all, target);
    }

    /** 兜底：自己按 MIRROR 重建绘制列表，完全不看原版是否等长。 */
    private static void rebuild(GuiNewChat chat, List<?> drawn, List<?> all, Channel target) {
        if (mSetChatLine == null) {
            refresh(chat);
            return;
        }
        try {
            drawn.clear();
            for (int i = all.size() - 1; i >= 0; i--) {
                if (i >= MIRROR.size() || MIRROR.get(i) != target) {
                    continue;
                }
                ChatLine line = (ChatLine) all.get(i);
                mSetChatLine.invoke(chat, line.getChatComponent(), Integer.valueOf(0),
                        Integer.valueOf(line.getUpdatedCounter()), Boolean.TRUE);
            }
        } catch (Throwable t) {
            broken = true;
            LOGGER.warn("rebuilding chat lines failed, channel filtering disabled", t);
            refresh(chat);
        }
    }

    /** 新消息是原版直接插到列表头部的，只按数量剔除头部这一段。 */
    private static void dropHead(List<?> drawn, Channel target) {
        int drop = 0;
        for (int i = 0; i < headAdded && i < MIRROR.size(); i++) {
            if (MIRROR.get(i) != target) {
                drop++;
            }
        }
        if (drop <= 0) {
            return;
        }
        if (drop > drawn.size()) {
            drop = drawn.size();
        }
        for (int i = 0; i < drop; i++) {
            drawn.remove(0);
        }
    }

    /** 让 MIRROR 跟上 chatLines 的变化。 */
    private static int sync(List<?> all) {
        int size = all.size();
        if (size == 0) {
            boolean had = lastSize > 0 || !MIRROR.isEmpty();
            MIRROR.clear();
            PENDING.clear();
            lastSize = 0;
            lastHead = null;
            return had ? CH_RESET : CH_NONE;
        }
        Object head = all.get(0);
        if (size == lastSize && head == lastHead) {
            return CH_NONE;
        }
        if (lastSize < 0) {
            rebuildMirror(all);
            lastSize = size;
            lastHead = head;
            headAdded = 0;
            return CH_RESET;
        }
        // 上一帧的最新行在新表里的下标 = 这次插到头部的新行数。
        // 聊天栏满 100 行时是「头部加 n、尾部裁 n」，长度不变，靠这一招才能算准。
        int added = indexOf(all, lastHead);
        if (added < 0) {
            rebuildMirror(all);
            lastSize = size;
            lastHead = head;
            headAdded = 0;
            return CH_RESET;
        }
        if (added == 0) {
            // 头部没变，只可能是尾部被裁
            trimTail(lastSize - size);
            lastSize = size;
            lastHead = head;
            headAdded = 0;
            return CH_NONE;
        }
        assignHead(all, added);
        trimTail(lastSize - (size - added));
        lastSize = size;
        lastHead = head;
        headAdded = added;
        return CH_HEAD;
    }

    private static int indexOf(List<?> list, Object target) {
        if (target == null) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == target) {
                return i;
            }
        }
        return -1;
    }

    private static void trimTail(int count) {
        for (int i = 0; i < count && !MIRROR.isEmpty(); i++) {
            MIRROR.remove(MIRROR.size() - 1);
        }
    }

    private static void assignHead(List<?> all, int added) {
        int index = 0;
        while (index < added && !PENDING.isEmpty()) {
            Record record = PENDING.peekLast();
            if (!record.partial && !textMatches(all.get(index), record.text)) {
                // 这条消息被别的 mod 拦掉了，没进聊天栏
                PENDING.pollLast();
                continue;
            }
            int take = Math.min(record.lines, added - index);
            for (int k = 0; k < take; k++) {
                MIRROR.add(index + k, record.channel);
            }
            index += take;
            record.lines -= take;
            if (record.lines > 0) {
                record.partial = true;
                break;
            }
            PENDING.pollLast();
        }
        while (index < added) {
            MIRROR.add(index, guess(all.get(index)));
            index++;
        }
    }

    private static void rebuildMirror(List<?> all) {
        MIRROR.clear();
        for (int i = 0; i < all.size(); i++) {
            MIRROR.add(guess(all.get(i)));
        }
    }

    private static Channel guess(Object line) {
        if (!(line instanceof ChatLine)) {
            return Channel.SYSTEM;
        }
        ITextComponent component = ((ChatLine) line).getChatComponent();
        return ChatClassifier.classifyText(component == null ? null : component.getUnformattedText());
    }

    private static boolean textMatches(Object line, String text) {
        if (text == null || !(line instanceof ChatLine)) {
            return true;
        }
        ITextComponent component = ((ChatLine) line).getChatComponent();
        if (component == null) {
            return true;
        }
        String shown = component.getUnformattedText();
        if (shown == null) {
            return true;
        }
        String a = text.trim();
        String b = shown.trim();
        return b.isEmpty() || a.equals(b) || a.startsWith(b);
    }

    private static List<?> allLines(GuiNewChat chat) {
        return read(chat, resolveFields() ? fieldAll : null, "chatLines");
    }

    private static List<?> drawnLines(GuiNewChat chat) {
        return read(chat, resolveFields() ? fieldDrawn : null, "drawnChatLines");
    }

    private static boolean resolveFields() {
        if (resolved) {
            return fieldAll != null && fieldDrawn != null;
        }
        resolved = true;
        fieldAll = findField("field_146252_h", "chatLines");
        fieldDrawn = findField("field_146253_i", "drawnChatLines");
        mSetChatLine = findMethod("func_146237_a", "setChatLine", ITextComponent.class,
                Integer.TYPE, Integer.TYPE, Boolean.TYPE);
        if (fieldAll == null || fieldDrawn == null) {
            broken = true;
            LOGGER.warn("GuiNewChat chat line fields not found, channel filtering disabled");
            return false;
        }
        return true;
    }

    private static List<?> read(GuiNewChat chat, Field field, String label) {
        if (field == null || chat == null) {
            return null;
        }
        try {
            Object value = field.get(chat);
            if (value instanceof List) {
                return (List<?>) value;
            }
        } catch (Throwable t) {
            broken = true;
            LOGGER.warn("chat field " + label + " is not readable, channel filtering disabled", t);
        }
        return null;
    }

    private static Field findField(String srgName, String mcpName) {
        Field field = declaredField(srgName);
        if (field == null) {
            field = declaredField(mcpName);
        }
        return field;
    }

    private static Field declaredField(String name) {
        try {
            Field field = GuiNewChat.class.getDeclaredField(name);
            if (!List.class.isAssignableFrom(field.getType())) {
                return null;
            }
            field.setAccessible(true);
            return field;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method findMethod(String srgName, String mcpName, Class<?>... params) {
        Method method = declaredMethod(srgName, params);
        if (method == null) {
            method = declaredMethod(mcpName, params);
        }
        return method;
    }

    private static Method declaredMethod(String name, Class<?>... params) {
        try {
            Method method = GuiNewChat.class.getDeclaredMethod(name, params);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
