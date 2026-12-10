package com.ameyuh.chatchannels;

import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.util.text.ChatType;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 频道归类。判定链按可靠性从高到低：
 *
 * 1. 协议类型：ChatType.CHAT 一定是玩家发言（客户端能看到真实类型）
 * 2. 死亡播报：以 [Die] 开头的行一定是系统播报（形如 [Die][名字] 被○○撂了）
 * 3. 在线玩家名单：从 NetHandlerPlayClient 取真实在线玩家名/显示名，
 *    文本里出现某个名字、且该名字位于「最右冒号」之前 → 玩家发言。
 *    这一步解决「名字被 ⚔ ✧ 【半神】 之类的装饰包裹」的情况，
 *    而不去猜这些符号本身是不是装饰。
 * 4. 原版 <name> 样式 → 玩家
 * 5. 其余一律系统。
 *
 * 关键取舍：判定为玩家必须同时满足「文本含在线玩家名」和「名字+冒号」，
 * 所以「OptiFine 有新版本」这类没有冒号或没有玩家名的行不会误判。
 */
public class ChatClassifier {

    /** 原版：<Name> text */
    private static final Pattern ANGLE = Pattern.compile("^\\s*<[^<>]{1,32}>\\s*\\S");

    /** 死亡播报前缀 */
    private static final Pattern DEATH_PREFIX = Pattern.compile("^\\s*\\[\\s*Die\\s*\\]", Pattern.CASE_INSENSITIVE);

    /** 名字最短长度，过滤过短名字，避免误命中 */
    private static final int MIN_NAME_LENGTH = 3;

    @SubscribeEvent
    public void onClientChat(ClientChatReceivedEvent event) {
        ITextComponent message = event.getMessage();
        if (message == null) {
            return;
        }
        ChatType type = event.getType();
        if (type == ChatType.GAME_INFO) {
            return;
        }
        // 记录「原文」的频道：聊天栏里存的是加了时间前缀的文本，
        // 时间戳通道已经把前缀登记进 ChatTimeTags，对齐时会剥掉再比。
        ChatFilter.record(resolve(type, message.getUnformattedText()), message);
    }

    private static Channel resolve(ChatType type, String text) {
        // 1. 协议类型确信
        if (type == ChatType.CHAT) {
            return Channel.PLAYER;
        }
        // 2. 死亡播报确信
        if (text != null && DEATH_PREFIX.matcher(text).find()) {
            return Channel.SYSTEM;
        }
        return classifyText(text);
    }

    /** 文本分类，供无法按事件归类的行（以及按行龄被裁后重建的行）使用。 */
    public static Channel classifyText(String text) {
        if (text == null) {
            return Channel.SYSTEM;
        }
        String s = text.trim();
        if (s.isEmpty()) {
            return Channel.SYSTEM;
        }
        if (DEATH_PREFIX.matcher(s).find()) {
            return Channel.SYSTEM;
        }
        if (ChannelConfig.detectAngleBracketChat && ANGLE.matcher(s).find()) {
            return Channel.PLAYER;
        }
        // 3. 在线玩家名单 + 名字在冒号之前
        if (ChannelConfig.detectOnlinePlayerChat && looksLikePlayerSpeech(s)) {
            return Channel.PLAYER;
        }
        return Channel.SYSTEM;
    }

    /**
     * 判断是否「在线玩家名 + 冒号 + 内容」。
     * 冒号取最靠右的一个：等级前缀如 [Lv:4882] 的冒号在最左边，不会被误当成发言冒号。
     */
    private static boolean looksLikePlayerSpeech(String s) {
        int half = s.lastIndexOf(':');
        int full = s.lastIndexOf('：');
        int split = Math.max(half, full);
        if (split <= 0 || split >= s.length() - 1) {
            return false;
        }
        String head = s.substring(0, split);
        String body = s.substring(split + 1).trim();
        if (body.isEmpty()) {
            return false;
        }
        return containsOnlineName(head);
    }

    private static boolean containsOnlineName(String head) {
        List<String> names = onlineNames();
        if (names.isEmpty()) {
            return false;
        }
        String lower = head.toLowerCase(Locale.ROOT);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (name.length() >= MIN_NAME_LENGTH && lower.contains(name)) {
                return true;
            }
        }
        return false;
    }

    /** 在线玩家名 + 显示名，已转小写。名单 1 秒内复用缓存，避免逐行重建。 */
    private static List<String> cachedNames = null;
    private static long cachedNamesAt;

    private static List<String> onlineNames() {
        long now = System.currentTimeMillis();
        if (cachedNames != null && now - cachedNamesAt < 1000L) {
            return cachedNames;
        }
        Minecraft mc = Minecraft.getMinecraft();
        NetHandlerPlayClient handler = mc.getConnection();
        if (handler == null) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<String>();
        try {
            Collection<NetworkPlayerInfo> players = handler.getPlayerInfoMap();
            if (players == null) {
                return Collections.emptyList();
            }
            for (NetworkPlayerInfo info : players) {
                if (info == null) {
                    continue;
                }
                addName(names, info.getGameProfile() == null ? null : info.getGameProfile().getName());
                ITextComponent display = info.getDisplayName();
                if (display != null) {
                    addName(names, display.getUnformattedText());
                }
            }
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
        cachedNames = names;
        cachedNamesAt = now;
        return names;
    }

    private static void addName(List<String> names, String raw) {
        if (raw == null) {
            return;
        }
        String name = raw.trim();
        if (name.length() < MIN_NAME_LENGTH) {
            return;
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (!names.contains(lower)) {
            names.add(lower);
        }
    }
}
