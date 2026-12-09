package com.ameyuh.chatchannels;

import net.minecraft.util.text.ChatType;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.util.regex.Pattern;

/**
 * 把收到的聊天消息归类为「玩家聊天」或「系统消息」。
 *
 * 只靠 ChatType 不够：很多中文服务器用 tellraw / 插件全发到系统通道，
 * 玩家发言和公告混在同一种类型里。所以文本侧做多特征判定，
 * 命中任意一种玩家样式就归玩家，其余归系统。
 */
public class ChatClassifier {

    /** 英文原版：<Name> text */
    private static final Pattern ANGLE = Pattern.compile("^\\s*<[^<>]{1,32}>\\s*\\S");

    /** 中文服务器常见：【LV.xxx】 或 [Lv:4882]，等级/前缀标签 */
    private static final Pattern LEVEL_TAG = Pattern.compile("^\\s*(【\\s*(?:LV|Lv|lv)\\.?\\s*\\d+|\\[\\s*[Ll][Vv]\\s*[:：]?\\s*\\d+\\s*\\])");
    private static final Pattern LEVEL_TAG_ANY = Pattern.compile("(【\\s*(?:LV|Lv|lv)\\.?\\s*\\d+|\\[\\s*[Ll][Vv]\\s*[:：]\\s*\\d+\\s*\\])");

    /** 称号/公会/职业这类标记，玩家发言与系统提示都会用到，单独不足以判定 */
    private static final Pattern DECOR = Pattern.compile("(【[^】]{1,12}】|「[^」]{1,12}」|〔[^〕]{1,12}〕|『[^』]{1,12}』)");

    /** 玩家发言标志：发言分隔冒号（全角/半角，且其前有内容） */
    private static final Pattern SPEECH_COLON = Pattern.compile("[^\\s:：][ \\t]*[:：][ \\t]*\\S");

    /** 系统提示的标志 */
    private static final Pattern SYSTEM_MARK = Pattern.compile(
            "(被[^\\n]{0,40}(击杀|杀死|击杀|撂|打|斩|灭|砍|炸)|夺得|获得|完成了|达成|升级到|升到了|"
                    + "有奖|公告|公告牌|活动|奖励|领取|商店|购买|出售|投票|抽奖|兑换|签到|排行|榜单|"
                    + "上线|下线|加入了|退出了|离开了|欢迎|服务器|重启|维护|版本|更新|"
                    + "任务|副本|组队|邀请|申请|拒绝|经验\\+|金币\\+|点券)");

    /** 折行尾巴的判据：疑问词 / 句末标点 */
    private static final Pattern PLAIN_INTERROGATIVE = Pattern.compile(
            "(吗|吧|呢|啊|呀|嘛|么|啥|怎么|为什么|有没有|是不是|好不好)[\\s?？!！。~～]*$");
    private static final Pattern PLAIN_END = Pattern.compile("[?？!！。~～]$");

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
        return classifyText(text);
    }

    /** 文本分类，供无法按事件归类的行（以及按年龄被裁后重建的行）使用。 */
    public static Channel classifyText(String text) {
        if (text == null) {
            return Channel.SYSTEM;
        }
        String s = text.trim();
        if (s.isEmpty()) {
            return Channel.SYSTEM;
        }

        // 1. 明确的玩家样式
        if (ChannelConfig.detectAngleBracketChat && ANGLE.matcher(s).find()) {
            return Channel.PLAYER;
        }
        if (ChannelConfig.detectLevelTagChat && LEVEL_TAG.matcher(s).find()) {
            return Channel.PLAYER;
        }

        // 2. 系统标志优先：被○○撂了 / 夺得 / 有奖抢答 之类
        if (SYSTEM_MARK.matcher(s).find()) {
            return Channel.SYSTEM;
        }

        // 3. 有等级标签又带发言冒号 → 玩家
        if (ChannelConfig.detectLevelTagChat && LEVEL_TAG_ANY.matcher(s).find()
                && SPEECH_COLON.matcher(s).find()) {
            return Channel.PLAYER;
        }

        // 4. 带称号装饰 + 发言冒号 → 玩家（公告通常没有「内容」冒号）
        if (ChannelConfig.detectDecorChat && DECOR.matcher(s).find()
                && SPEECH_COLON.matcher(s).find()) {
            return Channel.PLAYER;
        }

        // 5. 没有「[Die] / [§x-]」这类方括号系统前缀、又有发言冒号 → 玩家
        if (!s.startsWith("[")) {
            if (SPEECH_COLON.matcher(s).find()) {
                return Channel.PLAYER;
            }
            // 折行后的尾巴：没有冒号的纯口语片段，也算玩家
            if (ChannelConfig.detectPlainChat && isPlainSentence(s)) {
                return Channel.PLAYER;
            }
        }

        // 6. 有方括号前缀（等级/称号）却没命中任何系统标志 → 玩家。
        //    系统公告几乎都会带「被/夺得/有奖/获得」这类动词，命中早在第 2 步就返回了。
        if (LEVEL_TAG_ANY.matcher(s).find() || DECOR.matcher(s).find()) {
            return Channel.PLAYER;
        }

        return Channel.SYSTEM;
    }

    /** 是否有歧义的普语句：无冒号、无事件动词、带句末标点或疑问词。 */
    private static boolean isPlainSentence(String s) {
        if (s.length() < 2 || s.length() > 200) {
            return false;
        }
        if (SYSTEM_MARK.matcher(s).find()) {
            return false;
        }
        if (s.indexOf(':') >= 0 || s.indexOf('：') >= 0) {
            return false;
        }
        return PLAIN_INTERROGATIVE.matcher(s).find() || PLAIN_END.matcher(s).find();
    }
}
