# QQ 官方 Bot（API v2）接入

XkBot 支持同时接入 OneBot v11 与 QQ 官方机器人（q.qq.com）。两者并行运行，插件按
`Bot.platform` 区分：OneBot 为 `onebot11`，官方 Bot 为 `qq-official`。

## 1. 准备

1. 在 [QQ 开放平台](https://q.qq.com/) 创建机器人，拿到 **AppID** 与 **AppSecret**。
2. 按需在「开发设置 → IP 白名单」中加入服务器出口 IP。
3. 群管理能力（禁言、撤回他人消息、入群审批）要求**机器人是群管理员**。
4. 部分接口（群成员列表、踢人、黑名单）需向平台运营申请白名单，否则返回错误码 `11253`。

## 2. 在控制台添加连接

「Bot 连接 → 新增」选择 **QQ 官方 Bot · API v2**，填写：

| 字段 | 说明 |
|---|---|
| AppID | 纯数字，同时作为框架内的 Bot ID |
| AppSecret | 明文保存在 `data/bot-profiles.json`，**请勿提交进版本库**，并收紧文件权限 |
| 事件接收方式 | WebSocket（推荐）或 Webhook |
| 接收群成员事件 | 入群申请、成员进退群；需平台权限，默认关闭 |
| 接收按钮互动事件 | 按钮回调；需平台权限，默认关闭 |
| 允许主动消息 | 被动回复窗口过期后仍可推送；受官方额度限制 |

### WebSocket

XkBot 主动连接官方网关，无需公网与证书。断线、心跳超时会自动 Resume 重连，
指数退避最长 60 秒。

### Webhook

需要公网 HTTPS。官方要求端口为 80 / 443 / 8080 / 8443，通常由 nginx 终止 TLS 后
转发到 XkBot 的监听端口。回调地址填 `https://你的域名/qqbot/callback`。

XkBot 会：
- 用 AppSecret 派生 ed25519 密钥，自动完成回调地址验证（`op 13`）；
- 对每个推送按 `X-Signature-Ed25519` + `X-Signature-Timestamp` 验签，失败返回 401；
- 验签通过后立即回 `{"op":12}`，业务异步处理；
- 按推送 ID 去重，抵消平台重推。

nginx 片段示例：

```nginx
location /qqbot/callback {
    proxy_pass http://127.0.0.1:8080;
    proxy_set_header Host $host;
    proxy_set_header X-Signature-Ed25519 $http_x_signature_ed25519;
    proxy_set_header X-Signature-Timestamp $http_x_signature_timestamp;
}
```

## 3. 与 OneBot 的差异

| 能力 | 官方 Bot | 说明 |
|---|---|---|
| 主动回复（`event.reply()`） | ✅ | 自动带上被触发消息的 `msg_id`，并按次递增 `msg_seq` |
| 被动回复窗口 | ⚠️ | 群 5 分钟 5 次、单聊 60 分钟 4 次；超限需开启「允许主动消息」 |
| 图片 / 视频 / 语音 / 文件 | ✅ | 单个媒体需先上传再发送，每条消息只能带一个媒体 |
| 撤回消息 | ✅ | 2 分钟内；机器人是管理员时可撤回普通成员消息 |
| 群禁言 / 解禁 | ✅ | 最长 30 天；不能禁言群主、管理员、机器人 |
| 入群申请审批 | ✅ | 转成 `GroupRequestEvent`，`accept()` / `reject()` 直接可用 |
| 群成员列表、踢人、黑名单 | 🔒 | 需白名单，否则错误码 11253 |
| 设管理员、改名片、改群名、退群 | ❌ | 官方无接口，调用抛 `UnsupportedOperationException` |
| 合并转发 | ⚠️ | 降级为一条 Markdown |
| 表情、戳一戳等段 | ⚠️ | 默认降级为文本占位 |
| 好友申请处理 | ❌ | 官方只有「已添加」通知，没有待处理申请 |

## 4. 用户与群 ID

官方只下发字符串 `openid`，且**不是 QQ 号**。框架为每个 openid 分配一个稳定的数字 ID：

- 用户从 `1000000000000` 起，群从 `2000000000000` 起，互不冲突且小于 2^53；
- 映射持久化在数据库表 `qqbot_id_map`，重启后不变；
- 同一 openid 在 OneBot 与官方 Bot 下是**两个不同的 ID**，数据不互通；
- 插件可用 `context.services.getService<QqOfficialIds>()` 按数字 ID 反查 openid / union openid / 昵称。

### `/qqid` 查询命令（仅控制台）

```
/qqid bots                         列出已配置的官方 Bot
/qqid user 1000000000000           按数字 ID 查用户
/qqid user <openid>                按 openid 查用户
/qqid group 2000000000000          按数字 ID 查群
/qqid user <openid> 102030405      多个官方 Bot 时指定 AppID
```

服务器终端与 Web 控制台命令框都可用；QQ 群 / 私聊来源会被拒绝。

## 5. 全量群消息模式

官方默认只推送 @ 机器人的群消息。开启 `GROUP_MESSAGE_CREATE`（需要群主在手机 QQ 授权
「接收全量消息」）后，群里每条消息都会推送。

注意副作用：老插件的关键词触发、消息计数、防撤回缓存、冷却都会被大量非 @ 消息填满。
框架会把非 @ 消息的 `GroupMessageEvent.subType` 标为 `all_message`，@ 消息为 `normal`，
插件可据此过滤。

## 6. 官方文档口径与兜底

以下四点官方文档没有给出确定答案，代码按保守策略实现：

1. **出站 @ 单个用户**：发送消息接口与 Markdown 文档**都没有定义** @ 单个用户的语法（只明确了 `@全体成员` → `<qqbot-at-everyone />`）。当前实现把 `At` 段降级为纯文本 `@数字ID`；万一以后查到正确语法，改 `QqMessageCodec` 即可。
2. **全量模式下 `mentions` 是否包含机器人自身**：`GROUP_AT_MESSAGE_CREATE` 明确"不含@机器人自身"，`GROUP_MESSAGE_CREATE` 未说明。代码做多重判定（mentions → 正文占位符 → 同 msg_id 收到 @ 事件兜底），前两条都不成立也能判对。
3. **被动回复窗口**：群聊已由发送接口页确认「5 分钟 / 最多 5 次」；单聊同一页里页头写「60 分钟 / 4 次」、`msg_id` 字段却写「5 分钟内有效」，自相矛盾。代码按 60 分钟实现，并**以服务端错误码为准**：收到 `40034005` / `304103` / `40034128` 时作废该 `msg_id`，开启「允许主动消息」则自动降级重发，否则抛带中文原因的 `BotActionException`。
4. **全员禁言**：官方变更记录（2026-08-10）只新增了「查询用户禁言状态」与「设置用户禁言」两个接口，`restrict_chat_setting` 的写接口仅接受 `members` 字段，`global_rule` 只出现在查询结果中。因此 `setGroupWholeBan` 明确抛出不支持异常，并指引改用按成员禁言。

只有第 1、2 点属于"文档没写、但有兜底"；第 3 点以服务端错误码兜底；第 4 点已由官方变更记录确认无写入能力，无需实测。



## 7. 日志与排查

官方 Bot 的关键动作都会写 INFO 日志，正常运行时能在控制台看到：

| 时机 | 日志示例 |
|---|---|
| 获取 token | `QQ 官方 Bot access token 已获取：appId=102030405 有效期=7200s` |
| 适配器启动 | `QQ 官方 Bot 适配器已启动，profile 数=1：官方Bot(appId=102030405,WEBSOCKET)` |
| 连接网关 | `连接 QQ 官方 Bot 网关：wss://...` / `QQ 官方 Bot Identify（intents=33554432）` |
| 就绪 | `QQ 官方 Bot 就绪：小助手（session=...）` |
| 收到消息 | `[Chat] [QQ官方][Group:2000000000000] 小明(1000000000000): /help` |
| 发送成功 | `[Chat] [QQ官方][Group:2000000000000] Bot: 你好` |
| 异常 | `QQ 官方 Bot 网关连接异常（qq:102030405）：...` |

启动后如果一行 QQ 相关日志都没有，说明没有任何 `type = "qq-official"` 的连接配置：

1. 看控制台「连接与群组 → 账号配置」里是否有 QQ 官方 Bot；
2. 或直接检查 `data/bot-profiles.json` 是否含 `"type": "qq-official"` 的条目；
3. 配置无效会被跳过并打 WARN：`跳过无效的 QQ 官方 Bot 配置 <id>: <原因>`。

需要看每一帧上下行、事件原始 JSON 时，把 `app/src/main/resources/logback.xml` 里这行的注释去掉（部署环境则是 bootstrap jar 内的同名配置）：

```xml
<logger name="top.zoyn.xkbot.protocol.qqbot" level="DEBUG"/>
```

## 8. 插件开发注意事项

- 判断"是否 @ 了机器人"：官方推送已去掉 @机器人 片段，建议用 `subType`
  （`normal` / `all_message`）或 `mentions` 相关信息，**不要**依赖消息里存在 @机器人 段。
- 官方 Bot 的数字 ID 不是真实 QQ 号，用它拼头像 URL 会得到错误结果。
- 管理类调用失败会抛 `BotActionException`，`wording` 字段带中文原因（如"需白名单"、"无操作权限"）。
- 事件默认投递给所有插件；`xkbot-plugin.json` 可选字段 `platforms: ["onebot11"]`
  可让插件只接收 OneBot 事件。
