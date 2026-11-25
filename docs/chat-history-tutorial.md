# 聊天历史 API 教程

面向插件作者：**怎么用 `context.history` 把群消息读出来**，按"我要做什么"组织，每个例子都能直接改改就用。
合同细节（字段含义、异常族、语义保证）见 [聊天历史](chat-history.md)；封装限制见文末「坑位清单」。

```kotlin
// 通用 import
import top.zoyn.xkbot.api.history.*
```

---

## 0. 三条前置认知

1. **默认没有数据**：会话必须由管理员 `/history enable` 开启采集，否则 `query()` 返回空页（不是报错）。
   先看 `status()` 再干活。
2. **所有查询都必须带 `scope`**：服务端不接受"全库查询"。`scope` 必须与产生消息的 Bot 一致
   （`platform` = `Bot.platform`，`botId` = `Bot.id`）。
3. **出错会抛异常，不会返回空列表冒充**：`Unavailable` 表示"现在读不到"，不要当成"没有数据"。

```kotlin
val scope = ConversationKey(
    platform = "onebot11",        // 或 "qq-official"
    botId = 1661492751L,          // OneBot = 机器人 QQ 号；官方 Bot = AppID 数字
    type = ConversationType.GROUP,
    conversationId = "970509047", // 群号 / 官方 Bot 的映射群 ID
)
```

---

## 1. 我能不能读？——`status()`

```kotlin
val status = context.history.status(scope)
// status.state      : DISABLED / AVAILABLE / DEGRADED
// status.enabled    : 全局功能是否开启
// status.collecting : 这个群当前是否在采集（false 时已有历史仍可读）
// status.readable   : 是否允许读取
// status.message    : 降级原因（如"存在写入失败 2 条、队列丢弃 0 条"）

if (!status.readable) {
    logger.info("聊天历史不可读：{}", status.message)
    return
}
```

`DEGRADED` 不是不能用，而是"可能缺数据"：说明发生过写入失败或队列丢弃，此时**不要宣称历史完整**。

---

## 2. 取最近 N 条（最常用）

```kotlin
val page = context.history.query(
    HistoryQuery(scope = scope, order = HistoryOrder.DESC, limit = 50),
)
page.items.forEach { msg ->
    // msg.text      纯文本（含 @ / 表情的占位），用于展示与检索
    // msg.message   结构化消息段，需要精确内容时用它
    // msg.direction INBOUND（别人发的）/ OUTBOUND（机器人发的）
    // msg.senderId  msg.senderName  msg.recordId  msg.messageId
    // msg.recalled  是否被撤回（撤回只打标记，正文仍保留，见 §9）
    println("#${msg.recordId} ${msg.direction} ${msg.senderName}: ${msg.text}")
}
```

`limit` 上限 = `min(配置的 max-page-size, 500)`，默认配置就是 500；超了抛 `InvalidQuery`。

---

## 3. 翻完整个群的历史

**要点：必须复用同一个快照**，否则翻页期间新消息涌入会造成重复或遗漏。

```kotlin
var page = context.history.query(
    HistoryQuery(scope = scope, order = HistoryOrder.ASC, limit = 500),
)
val snapshot = page.snapshot          // 上界已钉死在这一刻
val all = page.items.toMutableList()

while (page.nextCursor != null) {
    page = context.history.query(
        HistoryQuery(
            scope = scope,
            snapshot = snapshot,          // ← 关键：同一个快照
            order = HistoryOrder.ASC,
            limit = 500,
            cursor = page.nextCursor,
        ),
    )
    all += page.items
}
// all 即"快照那一刻之前"的全部消息，顺序稳定
```

游标是不透明字符串、绑定快照与过滤条件、有有效期（默认 10 分钟）；
过期/服务重启后继续用会抛 `SnapshotExpired`，此时**重新从头查**即可（不要去猜游标格式）。

### 单次上限 500，总量不封顶

- `limit` 的上限是 `min(配置的 history.max-page-size, 500)`，**配置只能调小、不能突破 500**，超了抛 `InvalidQuery`；
- 但这只是"一页"的大小：**总量没有上限**，靠 `nextCursor` 一直翻；
- 每翻一页都会拿到**新游标**（有效期从该页起算），所以一次长翻页只要求"每页之间不超过 TTL"，不是总共 10 分钟；
- 一页 500 条、10 万条的历史 = 200 页，每页都是索引范围扫 + 500 行回表，通常几毫秒级，翻完在秒级；
- **不要把所有消息累积到一个 List**：带消息段的 1 万条可能几十 MB。日报这类场景要**逐页处理**
  （累加统计量、拼接前 N 条摘要），别攒全量。

```kotlin
// 逐页消费的骨架：统计量与摘要一边翻一边算
var speakerCount = 0
val recent = ArrayDeque<String>()
var cursor: String? = null
var snapshot: HistorySnapshot? = null

do {
    val page = context.history.query(
        HistoryQuery(
            scope = scope,
            snapshot = snapshot,
            order = HistoryOrder.ASC,
            limit = 500,
            cursor = cursor,
        ),
    )
    snapshot = page.snapshot
    speakerCount += page.items.map { it.senderId }.distinct().size
    page.items.takeLast(5).forEach { recent += "${it.senderName}: ${it.text}" }
    cursor = page.nextCursor
} while (cursor != null)
```

只想要数字、不需要正文时，直接用 `statistics()`——它忽略分页，一次就能给出条数与参与人数，不必翻页。

---

## 4. 只取"上次之后的新消息"（增量同步）

API 没有 `sinceRecordId` 参数，增量同步的标准做法是**按时间下界 + 本地记录位点**：

```kotlin
// 上次处理到哪了：把这两个值存进插件 KV
var lastEffectiveAt = context.storage.kv().get("cursor.at")?.decodeToString()?.toLongOrNull() ?: 0L
var lastRecordId    = context.storage.kv().get("cursor.id")?.decodeToString()?.toLongOrNull() ?: 0L

val page = context.history.query(
    HistoryQuery(scope = scope, order = HistoryOrder.ASC, fromInclusive = lastEffectiveAt, limit = 500),
)
val fresh = page.items.filter { it.effectiveAt > lastEffectiveAt || it.recordId > lastRecordId }

fresh.lastOrNull()?.let {
    lastEffectiveAt = it.effectiveAt
    lastRecordId = it.recordId
    context.storage.kv().put("cursor.at", it.effectiveAt.toString().encodeToByteArray())
    context.storage.kv().put("cursor.id", it.recordId.toString().encodeToByteArray())
}
```

`fromInclusive` 是**闭区间下界**，所以同一毫秒的多条消息不会漏；用 `(effectiveAt, recordId)` 组合去重，
`recordId` 是全局自增、单调递增，适合作位点。

> 注意 `recordId` **跨会话共享**（别的群的消息也会涨数字），所以位点要按 `scope` 分开存。

---

## 5. 按时间窗口取（日报 / 周报）
```kotlin
val end = System.currentTimeMillis()
val start = end - 24 * 60 * 60 * 1000L          // 最近 24 小时

val page = context.history.query(
    HistoryQuery(
        scope = scope,
        fromInclusive = start,                   // 含
        toExclusive = end,                       // 不含
        order = HistoryOrder.ASC,
        limit = 500,
    ),
)
```

时间都是 epoch 毫秒，过滤用的是 `effectiveAt`（= 平台发送时间，缺失时退化为框架接收时间），
时间来源看 `msg.timeSource`：`PLATFORM` / `LOCAL_RECEIVE`。
入站消息首版一律 `sentAt = null`、`timeSource = LOCAL_RECEIVE`（不伪造平台时间）。

---

## 6. 只看某个人说了什么

```kotlin
val page = context.history.query(
    HistoryQuery(scope = scope, senderId = 1838115958L, limit = 100),
)
```

多协议注意：官方 Bot 下 `senderId` 是**映射后的数字 ID**（稳定但不对应真实 QQ 号），
需要还原身份时查 `QqOfficialIds.openIdOf(botId, senderId)`。

---

## 7. 关键词搜索

```kotlin
// 关键词检索必须给时间窗：text 是 CLOB，LIKE '%…%' 走不了索引
val page = context.history.query(
    HistoryQuery(
        scope = scope,
        keyword = "报名",
        fromInclusive = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000,   // 最近 7 天（必填）
        limit = 100,
    ),
)
```

- **必须带 `fromInclusive`**，否则抛 `InvalidQuery`（避免无界扫表）；
- 时间窗不能超过 `history.keyword-max-lookback-days`（默认 30 天），超了同样抛 `InvalidQuery`；
- 字面量包含匹配，不解释 SQL、不支持正则；
- 仍是扫表操作（10 万条量级几百毫秒），配合较窄的时间窗最好；不要在每条消息的回调里调用。

---

## 8. 单条 + 上下文（做"引用回复"）

```kotlin
val key = MessageKey(scope, "896932625")            // 平台消息 ID
val one = context.history.get(key)                  // 不存在/已清理 → null（不是异常）
val around = context.history.context(key, before = 10, after = 10)

around.items.forEach { println("${it.senderName}: ${it.text}") }
```

`before` / `after` 各自 0..50（`ChatHistoryService.MAX_CONTEXT`），越界抛 `InvalidQuery`；
目标消息不存在抛 `InvalidQuery`（不是返回空页）。

---

## 9. 撤回、统计、完整性

**撤回**：`msg.recalled == true`，但**正文仍在**（本框架策略：撤回不等于删除）。
是否展示、是否标注"已撤回"由你决定：

```kotlin
val label = if (msg.recalled) "（已撤回）" else ""
println("${msg.senderName}: ${msg.text}$label")
```

**统计**（忽略分页与排序，拒绝带游标）：

```kotlin
val stats = context.history.statistics(HistoryQuery(scope = scope, fromInclusive = start))
// stats.count            条数
// stats.participantCount 不同 senderId 数量（活跃人数）
```

**完整性**——决定文案能不能说"完整群历史"：

```kotlin
val coverage = page.coverage
// coverage.kind          FULL / MENTION_ONLY / OBSERVED_ONLY / UNKNOWN
// coverage.gapCount      已知缺口数（队列溢出、写入失败）
// coverage.collectingSince 从什么时候开始采集
// coverage.note          诊断信息

val trustWorthy = coverage.kind == CoverageKind.FULL && coverage.gapCount == 0
val header = if (trustWorthy) "本群完整记录" else "本群部分记录（可能不完整）"
```

`collectingSince` 之前的历史**不存在**（还没开始采集），写文案时别暗示"建群以来全部消息"。

---

## 10. 异常怎么处理

```kotlin
try {
    val page = context.history.query(HistoryQuery(scope = scope, limit = 100))
    // 正常路径
} catch (e: HistoryException.Disabled) {
    // 全局功能关闭：告诉用户「未启用」，不要静默跳过
} catch (e: HistoryException.Unavailable) {
    // 暂时读不到（数据库不可用、写入积压导致快照超时）：可以重试一次，失败就如实报错
} catch (e: HistoryException.InvalidQuery) {
    // 参数写错了（limit 越界、scope 缺失、快照与查询的会话不一致）——是 bug，修代码
} catch (e: HistoryException.SnapshotExpired) {
    // 游标/快照过期：丢掉游标重新开始，不要重试同一个游标
} catch (e: HistoryException.AccessDenied) {
    // 无权读该会话
}
```

**不要**把 `Unavailable` 吞掉当成"没有消息"——那会让用户在数据读不到时以为群里没人说话。

---

## 11. 一个完整例子：每日播报

```kotlin
class DailyReportPlugin : XkBotPlugin() {

    // 目标群：platform / botId 要与产生消息的 Bot 一致
    private val scope = ConversationKey(
        platform = "onebot11",
        botId = 1661492751L,
        type = ConversationType.GROUP,
        conversationId = "970509047",
    )

    override suspend fun onEnable(context: PluginContext) {
        commands("日报") {
            description("最近 24 小时的群聊播报")
            requires { hasPermission("dailyreport.use") }

            executes { src ->
                val end = System.currentTimeMillis()
                val start = end - 24 * 60 * 60 * 1000L

                val page = context.history.query(
                    HistoryQuery(scope = scope, fromInclusive = start, toExclusive = end, limit = 500),
                )
                val stats = context.history.statistics(
                    HistoryQuery(scope = scope, fromInclusive = start, toExclusive = end),
                )

                val speakers = page.items.mapNotNull { it.senderName }.distinct()
                val lines = page.items.count { !it.recalled }
                val hint = if (page.coverage.kind == CoverageKind.FULL) "" else "（记录可能不完整）"

                src.reply(
                    "过去 24 小时：$lines 条消息，${stats.participantCount} 人参与$hint\n" +
                        "活跃：" + speakers.take(5).joinToString("、"),
                )
                SINGLE_SUCCESS
            }
        }
    }
}
```

注意 `commands(...)` 是 `XkBotPlugin` 的 DSL（不是 `context.commands.command(...)`），
执行体拿到的是 `CommandSource`，用 `src.reply(...)` 回复，返回 `SINGLE_SUCCESS` 表示成功。

---

## 12. 坑位清单

| 坑 | 说明 |
|---|---|
| 用 `recordId` 数条数 | **错**。它是全局自增、跨会话共享，必然跳号；数量用 `statistics().count` |
| 只取一页就以为拿全了 | `nextCursor != null` 时还有更多；翻页要复用 `page.snapshot` |
| 用 `messageId` 当幂等键 | 平台消息 ID 可能为空（如超时确认失败），空值时不去重；本地位点用 `(effectiveAt, recordId)` |
| 忘记 `scope.botId` | OneBot 是 QQ 号、官方 Bot 是 AppID；填错会读到空页 |
| 把 `Message` 存进插件 KV | 可以，但注意 `MessageSegment.Custom` 的类型字段序列化名是 `custom_type`（与多态判别键 `type` 区分），用 kotlinx 默认配置即可往返 |
| 假设媒体内容永久可用 | 框架**不下载**媒体，只存引用；URL/file id 可能失效 |
| 假设撤回后内容消失 | 当前策略是**只打标记**，正文仍在；要隐藏请自行按 `recalled` 处理 |
| 假设历史永久保存 | 受 `retention-days`（默认 30 天）与 `max-rows-total`（默认 200 万）清理，旧数据会消失 |
| 关键词检索不设时间窗 | 会抛 `InvalidQuery`：`keyword` 必须配 `fromInclusive`，且窗口 ≤ `keyword-max-lookback-days`（默认 30 天） |
| 在热路径里做全量统计 | `statistics` 与 `keyword` 查询是扫表操作，放到命令/定时任务里，别放在每条消息的回调里 |

---

## 13. 本地自测（不接真机也能验）

1. 起一个 H2 实例（`history.enabled = true`），`/history enable`；
2. 写个临时命令把 `query()` 结果打出来（见 [OneBot 验收教程](chat-history-acceptance.md) 的 `/hdump`）；
3. 覆盖这几条：空数据、单页、翻页、时间窗、`get` 命中/未命中、`context` 边界、`recalled` 展示。

框架侧的语义已由 `HistoryRuntimeTest`（H2 真实库）+ `MessageSerializationTest` 覆盖；
你的插件只要验证"取出来的数据怎么用"这部分即可。
