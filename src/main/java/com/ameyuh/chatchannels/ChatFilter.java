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
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * 频道过滤：每帧把绘制列表整体改写成「只含当前频道」的样子。
 *
 * 为什么不用增量方案：原版每个 ChatLine 带 counter，updateLineWidths 会按
 * 「年龄超过 200 tick」从两个列表里就地删行，位置不可预知。任何
 * 「头部加 N 行 / 尾部裁 N 行」的推算都会被这种删除打乱，进而串频道、吞行。
 * 所以这里每帧都从 chatLines + MIRROR 完整派生绘制列表（全等长、全有序），
 * 不保留跨帧的绘制列表状态。
 *
 * 性能（1.3.3 起）：派生不再走原版 setChatLine（每次调用都会重新拆行、
 * 一次切频道等于上百次文本拆行）。每条消息一进聊天栏就拆一次行并缓存
 * （到达即分流），之后切频道、来新消息触发的重写都只是搬运现成的行。
 * 缓存随消息被裁自动释放（弱引用），聊天宽度 / 缩放变化时整体失效。
 * 切回「全部」也不再调原版 refreshChat，同样走缓存重写；
 * refreshChat 顺带的滚动复位改由本类自己做（settleScroll）。
 */
public class ChatFilter {
    private static final Logger LOGGER = LogManager.getLogger(ChatChannels.MODID);

    private static final int MAX_PENDING = 128;
    /** 原版 setChatLine 对 drawnChatLines 的上限。 */
    private static final int MAX_DRAWN_LINES = 100;
    private static final int CH_NONE = 0;
    private static final int CH_CHANGE = 1;
    private static final int CH_RESET = 2;
    /** 诊断：靠文本猜测（而不是消息记录）定频道的累计次数。 */
    private static int guessTotal;

    /**
     * 与 chatLines 逐行对齐的频道表，下标 0 = 最新一行。
     * 注意 chatLines 是「一条消息一条记录」（完整文本），拆行只发生在 drawnChatLines，
     * 所以对齐单位是消息，不是视觉行。
     */
    private static final List<Channel> MIRROR = new ArrayList<Channel>();
    /** 已经收到、但还没在 chatLines 里对上号的消息，最新在末尾。 */
    private static final LinkedList<Record> PENDING = new LinkedList<Record>();

    /** 拆行缓存：消息 ChatLine → 绘制行列表（p1..pN 视觉顺序），键弱引用。 */
    private static final Map<Object, List<Object>> SPLIT_CACHE = new WeakHashMap<Object, List<Object>>();
    private static int cacheWidth = -1;
    private static float cacheScale = -1.0F;

    private static Field fieldAll;
    private static Field fieldDrawn;
    private static boolean resolved;
    private static boolean broken;

    private static int lastSize = -1;
    private static Object lastHead;
    private static Channel applied;
    private static boolean loggedHook;

    /** 一条刚收到、还没进聊天栏的消息。 */
    private static final class Record {
        final Channel channel;
        final String text;

        Record(Channel channel, String text) {
            this.channel = channel;
            this.text = text;
        }
    }

    /** 由聊天事件调用，此时这条消息还没进入聊天栏。 */
    static void record(Channel channel, ITextComponent message) {
        if (broken) {
            return;
        }
        if (message == null) {
            return;
        }
        PENDING.addLast(new Record(channel, message.getUnformattedText()));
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

        if (target == Channel.ALL) {
            if (switching) {
                // 从过滤频道切回全部：drawn 里缺被滤掉的行，按缓存整体重建
                long nanos = System.nanoTime();
                int shown = rewrite(drawn, all, Channel.ALL);
                settleScroll(chat, switching);
                applied = Channel.ALL;
                LOGGER.info("channel -> ALL : chatLines={} shown={} mirror={} pending={} guesses={} took={}us",
                        all.size(), shown, MIRROR.size(), PENDING.size(), guessTotal,
                        (System.nanoTime() - nanos) / 1000L);
            }
            applied = Channel.ALL;
            return;
        }

        // 过滤频道：切过来、或有新消息/行被裁，才需要重写
        if (!switching && flags == CH_NONE) {
            return;
        }
        long nanos = System.nanoTime();
        int shown = rewrite(drawn, all, target);
        settleScroll(chat, switching);
        applied = target;
        if (switching) {
            LOGGER.info("channel -> {} : chatLines={} shown={} mirror={} pending={} guesses={} took={}us",
                    target, all.size(), shown, MIRROR.size(), PENDING.size(), guessTotal,
                    (System.nanoTime() - nanos) / 1000L);
        }
    }

    /**
     * 重写后整理滚动位置。
     * 原版 refreshChat 会顺带 resetScroll，这里不再走 refreshChat，必须自己复位；
     * 否则滚轮往上翻过之后再切到行数更少的频道，会停在列表末尾之外，聊天栏看起来是空的。
     * 不切频道时只做夹取（scroll(0) 会把越界的滚动位置拉回范围内）。
     */
    private static void settleScroll(GuiNewChat chat, boolean switching) {
        try {
            if (switching) {
                chat.resetScroll();
            } else {
                chat.scroll(0);
            }
        } catch (Throwable ignored) {
            // 滚动位置只是观感问题，不影响过滤本身
        }
    }

    /**
     * 取一条消息的绘制行（带缓存）。键是 chatLines 里的消息 ChatLine，
     * 消息被裁掉后缓存条目随弱引用自动消失。
     */
    private static List<Object> partsOf(Object line) {
        GuiNewChat chat = currentChat();
        try {
            // 先核对宽度/缩放再查缓存：聊天窗口变了就不能再命中旧结果
            float scale = chat.getChatScale();
            if (scale <= 0.0F) {
                scale = 1.0F;
            }
            int width = MathHelper.floor((float) chat.getChatWidth() / scale);
            if (width != cacheWidth || scale != cacheScale) {
                SPLIT_CACHE.clear();
                cacheWidth = width;
                cacheScale = scale;
            }
        } catch (Throwable ignored) {
            // 读不到宽度就沿用现有缓存
        }
        List<Object> cached = SPLIT_CACHE.get(line);
        if (cached != null) {
            return cached;
        }
        Minecraft mc = Minecraft.getMinecraft();
        List<Object> parts = new ArrayList<Object>();
        try {
            ChatLine message = (ChatLine) line;
            List<ITextComponent> split = GuiUtilRenderComponents.splitText(
                    message.getChatComponent(), cacheWidth, mc.fontRenderer, false, false);
            for (ITextComponent part : split) {
                parts.add(new ChatLine(message.getUpdatedCounter(), part, 0));
            }
            if (parts.isEmpty()) {
                parts.add(line);
            }
        } catch (Throwable t) {
            LOGGER.warn("splitting chat line failed, showing raw message", t);
            parts.clear();
            parts.add(line);
        }
        SPLIT_CACHE.put(line, parts);
        return parts;
    }

    /**
     * 用 chatLines + MIRROR 整体重写绘制列表，返回写进的视觉行数。
     * 绘制列表最新在下标 0；从新到旧遍历消息、每条消息从最后一行到第一行
     * 依次追加到末尾，一次成型，与原版逐行 add(0, ...) 的顺序完全一致。
     */
    private static int rewrite(List<?> drawn, List<?> all, Channel target) {
        try {
            ArrayList<Object> out = new ArrayList<Object>(all.size());
            for (int i = 0; i < all.size(); i++) {
                if (target != Channel.ALL) {
                    Channel channel = (i < MIRROR.size()) ? MIRROR.get(i) : guess(all.get(i));
                    if (channel != target) {
                        continue;
                    }
                }
                List<Object> parts = partsOf(all.get(i));
                for (int k = parts.size() - 1; k >= 0; k--) {
                    out.add(parts.get(k));
                }
            }
            // 与原版一致：绘制列表最多保留 100 行，超出部分裁掉最旧的
            if (out.size() > MAX_DRAWN_LINES) {
                out.subList(MAX_DRAWN_LINES, out.size()).clear();
            }
            drawn.clear();
            // List<?> 的通配符捕获不接受 addAll，这里元素只会是 ChatLine，强转安全
            @SuppressWarnings({"unchecked", "rawtypes"})
            List rawDrawn = (List) drawn;
            rawDrawn.addAll(out);
            return out.size();
        } catch (Throwable t) {
            broken = true;
            LOGGER.warn("rewriting chat lines failed, channel filtering disabled", t);
            drawn.clear();
            return 0;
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
            return CH_RESET;
        }
        // 上一帧的最新行在新表里的下标 = 这次插到头部的新行数。
        // 不用长度差：原版按行龄裁行会让长度保持不变甚至反向变化。
        int added = indexOf(all, lastHead);
        if (added < 0) {
            // 旧头被原版按年龄删掉了：重新按文本推断整表
            rebuildMirror(all);
            lastSize = size;
            lastHead = head;
            return CH_RESET;
        }
        if (added == 0) {
            // 头部没变，只可能是中间/尾部有行被裁
            rebuildMirror(all);
            lastSize = size;
            lastHead = head;
            return CH_CHANGE;
        }
        assignHead(all, added);
        // 到达即分流：新消息一进聊天栏就把拆行结果算好放进缓存，
        // 之后不管在哪个频道之间切多少次，都只是搬运现成的行，不再做文本处理。
        for (int i = 0; i < added; i++) {
            partsOf(all.get(i));
        }
        trimTail(lastSize - (size - added));
        lastSize = size;
        lastHead = head;
        return CH_CHANGE;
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

    /**
     * 把新增的 added 条消息逐条对上频道：一条消息 = chatLines 一个记录，
     * 消息记录（PENDING）也是一条对一个，从最新开始配对，靠文本校验。
     * 旧版按「视觉行数」拆分对齐是错的：chatLines 存完整消息、只有一条记录，
     * 按行数消费会留下残留的半条记录，导致后续消息被标成上一条的频道，
     * 表现为切频道瞬间列表是乱的、要等新消息陆续把标签纠正回来。
     */
    private static void assignHead(List<?> all, int added) {
        int index = 0;
        while (index < added && !PENDING.isEmpty()) {
            Record record = PENDING.peekLast();
            if (!textMatches(all.get(index), record.text)) {
                // 这条消息被别的 mod 拦掉了，没进聊天栏：丢弃
                PENDING.pollLast();
                continue;
            }
            MIRROR.add(index, record.channel);
            index++;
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
            MIRROR.add(labelFor(all.get(i)));
        }
    }

    /**
     * 重建整表时的单行归类：先按完整文本从 PENDING 找回频道（可靠），
     * 找不到才退回按文本猜（可能被装饰名骗）。
     * 聊天栏里的文本可能带着本 mod 的 [HH:mm] 前缀，比对前先剥掉。
     */
    private static Channel labelFor(Object line) {
        if (line instanceof ChatLine) {
            ITextComponent component = ((ChatLine) line).getChatComponent();
            String shown = component == null ? null : component.getUnformattedText();
            if (shown != null && !shown.isEmpty()) {
                String stripped = ChatTimeTags.original(shown);
                java.util.Iterator<Record> it = PENDING.descendingIterator();
                while (it.hasNext()) {
                    Record record = it.next();
                    if (record.text == null) {
                        continue;
                    }
                    if (record.text.equals(shown) || record.text.equals(stripped)) {
                        return record.channel;
                    }
                }
            }
        }
        return guess(line);
    }

    private static Channel guess(Object line) {
        guessTotal++;
        if (!(line instanceof ChatLine)) {
            return Channel.SYSTEM;
        }
        ITextComponent component = ((ChatLine) line).getChatComponent();
        String shown = component == null ? null : component.getUnformattedText();
        // 分类看原文：[19:42] 前缀没有冒号以外的判定价值，剥掉更保险
        return ChatClassifier.classifyText(ChatTimeTags.original(shown));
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
        String b = shown.trim();
        if (ChatTimeTags.isDecorated(shown, text)) {
            return true;
        }
        String a = text.trim();
        return b.isEmpty() || a.equals(b) || a.startsWith(b) || b.startsWith(a);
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
}
