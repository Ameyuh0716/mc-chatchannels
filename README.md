# 聊天频道 / ChatChannels

把 Minecraft 1.12.2 的聊天栏拆成 **全部 / 玩家 / 系统** 三个频道，打开聊天后点按钮即可切换。纯客户端 mod，装在客户端即可，服务器不需要安装。

Client-side chat channel tabs for Minecraft 1.12.2 — split the chat box into **All / Player / System**, click a tab to switch. Client only, no server-side install needed.

## 名称对照 / Naming

| 用途 | 名称 |
|---|---|
| 中文名 | 聊天频道 |
| 本地构建产物 | `[雨模组][聊天频道]ChatChannels-1.3.1.jar` |
| GitHub Release 资产 | `ChatChannels-1.3.1.jar`（GitHub 资产名不支持中文，会自动剥离） |

## 功能 / Features

- **三个频道**：`全部` 与原版完全一致；`玩家` 只保留玩家发言；`系统` 只保留服务器提示（加入/退出、成就、公告等）
- **点击切换**：打开聊天（`T`）后，按钮出现在聊天文字下方、输入条上方的空白带里，不遮挡聊天内容、输入条与快捷栏；关闭聊天（`Esc` / `Enter`）按钮整条隐藏
- **快捷键**：`F6` 循环切换频道，右上角提示当前频道
- **不重写聊天栏**：只在渲染前从待绘制列表里剔除不属于当前频道的行，淡出、滚动翻历史、聊天宽度、可点击链接全部保持原版行为；切回「全部」用原版 `refreshChat()` 恢复完整记录，消息不会丢
- **时间戳**：每条聊天最前面加 `[HH:mm]`（北京时间 UTC+8），颜色可配；行首已带时间样式的消息不重复加
- **记忆频道**：选择写入 `config/chatchannels.cfg`，下次启动保持

## 分类规则 / Classification

判定链按可靠性从高到低，全部基于真实数据而非猜测符号：

1. **协议类型**：`ChatType.CHAT` 一定是玩家发言
2. **死亡播报**：以 `[Die]` 开头的行一定是系统播报（如 `[Die][名字] 被○○撂了`）
3. **在线玩家名单**：从客户端 `NetHandlerPlayClient.getPlayerInfoMap()` 取真实在线玩家名与显示名，文本里出现某个名字、且该名字在**最右冒号**之前 → 玩家发言。这一步不猜 `⚔ ✧ 【半神】` 这些符号是不是装饰，只看名字本身
4. 原版 `<名字> 内容` → 玩家
5. 其余 → 系统

因为判定为玩家必须同时满足「含在线玩家名」与「名字+冒号」，`A new OptiFine version is available: HD Ultra G5` 这类既无玩家名、冒号前也非玩家名的行不会误判。

## 配置 / Config

`config/chatchannels.cfg`

| 项 | 默认 | 说明 |
|---|---|---|
| `channel` | `ALL` | 当前频道，可选 `ALL` / `PLAYER` / `SYSTEM` |
| `showTabs` | `true` | 是否显示频道按钮 |
| `detectAngleBracketChat` | `true` | 把 `<名字> 内容` 形式的消息当作玩家聊天 |
| `detectOnlinePlayerChat` | `true` | 文本含在线玩家名且位于最右冒号之前时当作玩家聊天 |
| `detectLevelTagChat` | `true` | 把以 `[Lv:4882]` / `【LV.12】` 开头的消息当作玩家聊天 |
| `tabX` | `4` | 按钮条水平偏移，正数向右 |
| `tabY` | `0` | 按钮条垂直偏移，正数向下 |
| `showTime` | `true` | 每条聊天前加 `[HH:mm]` 时间戳（北京时间） |
| `timeColor` | `gray` | 时间前缀颜色：`gray` / `dark_gray` / `white` / `yellow` / `gold` / `aqua` / `blue` / `red` / `green` |

位置想微调直接改 `tabX` / `tabY`，重启生效，不需要重新编译。

## 安装 / Install

1. 装好 Minecraft Forge 1.12.2（14.23.5.2860 已验证）
2. 把 `ChatChannels-1.3.1.jar` 放进 `.minecraft/mods`
3. **mods 目录里不要同时存在两份 `chatchannels` 的 jar**，同 modid 重复会让 Forge 拒启

## 从源码构建 / Build

```bash
export JAVA_HOME=/path/to/jdk8      # 必须 JDK 8，自带 javac
./gradlew build --offline
```

产物在 `build/libs/[雨模组][聊天频道]ChatChannels-1.3.1.jar`。

> 构建时 `gradle.properties` 必须带 `-Dfile.encoding=UTF-8`，否则中文产物名会乱码。

## 已知行为 / Known behaviour

- 原版 `ChatLine` 带 counter，`updateLineWidths` 会按「年龄超过 200 tick」从两个列表里**就地**删行，位置不可预知。因此本 mod **每帧整体重写绘制列表**，不做任何增量推算——这样多行消息、满 100 行、行龄裁剪、来回切频道都不会串频道或吞行
- 重建开销为每次 ≤100 次 `setChatLine` 调用，在可控范围内

## 排查 / Troubleshooting

日志（`logs/latest.log`）里相关行：

- `chat hook active: chatLines=N drawnChatLines=M channel=ALL` — 过滤器钩子已挂上
- `channel -> PLAYER : chatLines=N shown=M` — 切换成功，`shown` 是过滤后剩余行数
- `tab click works via poll : mouse=x,y` — 点击命中（走轮询通道）

点击无反应时，先看有没有 `tab click` 开头的日志：没有说明点击没命中按钮矩形，把游戏窗口分辨率与 `tabX`/`tabY` 一并提供。

## 兼容性 / Compatibility

- Minecraft 1.12.2 + Forge，纯客户端
- 与改写聊天渲染路径的 mod（如 DragonCore）共存：过滤挂在与绘制解耦的事件上，点击走轮询而非 GUI 事件
