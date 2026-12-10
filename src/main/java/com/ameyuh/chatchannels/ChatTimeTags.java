package com.ameyuh.chatchannels;

import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;

import java.util.Calendar;
import java.util.LinkedList;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 消息时间戳：在聊天文字最前面加一个 [HH:mm]，固定北京时间（UTC+8）。
 *
 * 做法是在 ClientChatReceivedEvent 里把消息包装一层新组件：外层是时间前缀，
 * 原文作为兄弟节点挂在后面，原文的样式／点击事件／悬停事件原样保留。
 * 前缀挂在外层，所以原文自己带换行时，后续几行也会各自带上时间。
 *
 * 已经带时间味的行（例如服主自己加的 [19:42]）不重复加。
 * 同时记一份「原文文本」，聊天栏对齐时先剥掉前缀再比对。
 */
public final class ChatTimeTags {
    /** 原文 → 已加时间的结果，最近若干条，够聊天栏对齐用。 */
    private static final LinkedList<Entry> RECENT = new LinkedList<Entry>();
    private static final int MAX_RECENT = 512;

    private static final char[] DIGITS = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9'};

    private ChatTimeTags() {
    }

    /** 由 ChatClassifier 在收到聊天消息时调用，返回带前缀的消息。 */
    public static ITextComponent decorate(ITextComponent message) {
        if (message == null || !ChannelConfig.showTime) {
            return message;
        }
        try {
            String text = message.getUnformattedText();
            if (text != null && looksStamped(text)) {
                return message;
            }
            String stamp = "[" + now() + "] ";
            TextComponentString prefix = new TextComponentString(stamp);
            TextFormatting color = ChannelConfig.timeColor;
            if (color != null) {
                prefix.getStyle().setColor(color);
            }
            TextComponentString outer = new TextComponentString(stamp);
            outer.setStyle(prefix.getStyle());
            outer.appendSibling(message);
            remember(outer, text);
            return outer;
        } catch (Throwable ignored) {
            // 包装失败就原样放行，不影响聊天
        }
        return message;
    }

    /** 带出来的字符串是否就是「时间前缀 + 原文」。 */
    public static boolean isDecorated(String shown, String original) {
        if (shown == null || original == null) {
            return false;
        }
        if (shown.equals(original)) {
            return true;
        }
        int at = shown.indexOf("] ");
        if (at < 0 || at > 12) {
            return false;
        }
        String rest = shown.substring(at + 2);
        return rest.equals(original) || rest.startsWith(original.trim());
    }

    /** 原文 → 最近一次带时间的文本，聊天栏对齐失败时用。 */
    public static String decorated(String original) {
        if (original == null) {
            return null;
        }
        java.util.Iterator<Entry> it = RECENT.descendingIterator();
        while (it.hasNext()) {
            Entry entry = it.next();
            if (entry.original != null && entry.original.equals(original)) {
                return entry.shown;
            }
        }
        return null;
    }

    /** 已加过时间的消息，取回原文。 */
    public static String original(String shown) {
        if (shown == null) {
            return null;
        }
        java.util.Iterator<Entry> it = RECENT.descendingIterator();
        while (it.hasNext()) {
            Entry entry = it.next();
            if (shown.equals(entry.shown)) {
                return entry.original;
            }
        }
        return shown;
    }

    private static void remember(TextComponentString outer, String original) {
        RECENT.addLast(new Entry(outer.getUnformattedText(), original));
        while (RECENT.size() > MAX_RECENT) {
            RECENT.removeFirst();
        }
    }

    /** 行首已经像时间标签就不再加，避免 [19:42] [19:42] 叠两层。 */
    private static boolean looksStamped(String text) {
        String s = text.trim();
        if (!s.startsWith("[")) {
            return false;
        }
        int close = s.indexOf(']');
        if (close <= 1 || close > 10) {
            return false;
        }
        String inner = s.substring(1, close);
        if (inner.indexOf(':') < 0 && inner.indexOf('：') < 0) {
            return false;
        }
        for (int i = 0; i < inner.length(); i++) {
            char c = inner.charAt(i);
            if ((c < '0' || c > '9') && c != ':' && c != '：') {
                return false;
            }
        }
        return true;
    }

    /** 当前北京时间，形如 19:42。 */
    private static String now() {
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("GMT+8"), Locale.ROOT);
        int hour = calendar.get(Calendar.HOUR_OF_DAY);
        int minute = calendar.get(Calendar.MINUTE);
        char[] out = new char[5];
        out[0] = DIGITS[hour / 10];
        out[1] = DIGITS[hour % 10];
        out[2] = ':';
        out[3] = DIGITS[minute / 10];
        out[4] = DIGITS[minute % 10];
        return new String(out);
    }

    private static final class Entry {
        final String shown;
        final String original;

        Entry(String shown, String original) {
            this.shown = shown;
            this.original = original;
        }
    }
}
