package com.ameyuh.chatchannels;

import net.minecraft.util.text.ChatType;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.regex.Pattern;

/**
 * 把收到的聊天消息归类为「玩家聊天」或「系统消息」。
 * 归类结果交给 ChatFilter，按消息在聊天栏中占用的行数归属。
 */
public class ChatClassifier {
    private static final Pattern ANGLE_STYLE = Pattern.compile("^\\s*<[^<>]{1,40}>\\s");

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
        ChatFilter.record(resolve(type, message.getUnformattedText()), message);
    }

    private static Channel resolve(ChatType type, String text) {
        if (type == ChatType.CHAT) {
            return Channel.PLAYER;
        }
        if (ChannelConfig.detectAngleBracketChat && isPlayerShaped(text)) {
            return Channel.PLAYER;
        }
        return Channel.SYSTEM;
    }

    /** 文本兜底分类，供无法按事件归类的行（例如别的 mod 直接塞进聊天栏的内容）使用。 */
    public static Channel classifyText(String text) {
        if (ChannelConfig.detectAngleBracketChat && isPlayerShaped(text)) {
            return Channel.PLAYER;
        }
        return Channel.SYSTEM;
    }

    private static boolean isPlayerShaped(String text) {
        return text != null && ANGLE_STYLE.matcher(text).find();
    }
}
